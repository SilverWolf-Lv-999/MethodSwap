package io.github.seraphina.methodswap.project;

import com.intellij.execution.RunManager;
import com.intellij.execution.application.ApplicationConfiguration;
import com.intellij.notification.Notification;
import com.intellij.notification.NotificationAction;
import com.intellij.notification.NotificationGroupManager;
import com.intellij.notification.NotificationType;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.editor.event.DocumentEvent;
import com.intellij.openapi.editor.event.DocumentListener;
import com.intellij.openapi.editor.EditorFactory;
import com.intellij.openapi.compiler.CompilationStatusListener;
import com.intellij.openapi.compiler.CompilerTopics;
import com.intellij.openapi.compiler.CompileStatusNotification;
import com.intellij.openapi.compiler.CompilerManager;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ProjectFileIndex;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.vfs.VirtualFileManager;
import com.intellij.openapi.vfs.newvfs.BulkFileListener;
import com.intellij.openapi.vfs.newvfs.events.VFileEvent;
import com.intellij.util.messages.MessageBusConnection;
import io.github.seraphina.methodswap.process.JvmUpdateClient;
import io.github.seraphina.methodswap.utility.AgentFileUtility;
import org.jspecify.annotations.NonNull;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

@Service(Service.Level.PROJECT)
public final class MethodSwapProjectService implements Disposable {
    private static final String NOTIFICATION_GROUP = "MethodSwap";

    private final Project project;
    private final Set<VirtualFile> changedSourceFiles = ConcurrentHashMap.newKeySet();
    private final Object changedSourceFilesLock = new Object();
    private final AtomicBoolean compilationActive = new AtomicBoolean();
    private volatile Notification pendingNotification;

    public MethodSwapProjectService(Project project) {
        this.project = project;
        MessageBusConnection connection = project.getMessageBus().connect(this);
        connection.subscribe(VirtualFileManager.VFS_CHANGES, new BulkFileListener() {
            @Override
            public void after(@NonNull List<? extends VFileEvent> events) {
                onFilesChanged(events);
            }
        });
        EditorFactory.getInstance().getEventMulticaster().addDocumentListener(new DocumentListener() {
            @Override
            public void documentChanged(@NonNull DocumentEvent event) {
                VirtualFile file = FileDocumentManager.getInstance().getFile(event.getDocument());
                if (isProjectJavaFile(file)) {
                    recordChangedSourceFile(file);
                    ApplicationManager.getApplication().invokeLater(MethodSwapProjectService.this::showApplyNotification);
                }
            }
        }, this);
    }

    private void onFilesChanged(List<? extends VFileEvent> events) {
        ProjectFileIndex fileIndex = ProjectFileIndex.getInstance(project);
        boolean changed = false;
        for (VFileEvent event : events) {
            VirtualFile file = event.getFile();
            if (file != null && file.isValid() && file.getName().endsWith(".java") && fileIndex.isInContent(file)) {
                recordChangedSourceFile(file);
                changed = true;
            }
        }
        if (changed) {
            ApplicationManager.getApplication().invokeLater(this::showApplyNotification);
        }
    }

    private boolean isProjectJavaFile(VirtualFile file) {
        return file != null && file.isValid() && file.getName().endsWith(".java") && ProjectFileIndex.getInstance(project).isInContent(file);
    }

    private void recordChangedSourceFile(VirtualFile file) {
        synchronized (changedSourceFilesLock) {
            changedSourceFiles.add(file);
        }
    }

    private void showApplyNotification() {
        if (project.isDisposed() || changedSourceFiles.isEmpty() || compilationActive.get()) {
            return;
        }
        Notification activeNotification = pendingNotification;
        if (activeNotification != null && !activeNotification.isExpired()) {
            activeNotification.setContent("检测到 " + changedSourceFiles.size() + " 个 Java 源文件更改，点击应用后编译并热替换。");
            return;
        }
        Notification notification = NotificationGroupManager.getInstance().getNotificationGroup(NOTIFICATION_GROUP)
                .createNotification("Java 源码已更改", "检测到 " + changedSourceFiles.size() + " 个 Java 源文件更改，点击应用后编译并热替换。", NotificationType.INFORMATION)
                .addAction(NotificationAction.createExpiring("应用", (event, currentNotification) -> compileAndApply(currentNotification)));
        Notification previousNotification = pendingNotification;
        pendingNotification = notification;
        if (previousNotification != null) {
            previousNotification.expire();
        }
        notification.notify(project);
    }

    private void compileAndApply(Notification notification) {
        if (!compilationActive.compareAndSet(false, true)) {
            return;
        }
        if (CompilerManager.getInstance(project).isCompilationActive()) {
            compilationActive.set(false);
            showResult("编译正在进行", "请在当前编译结束后再次应用，待更新文件已保留。", NotificationType.WARNING);
            showApplyNotification();
            return;
        }
        FileDocumentManager.getInstance().saveAllDocuments();
        List<VirtualFile> sourceFiles;
        synchronized (changedSourceFilesLock) {
            changedSourceFiles.removeIf(file -> !file.isValid());
            sourceFiles = new ArrayList<>(changedSourceFiles);
            changedSourceFiles.clear();
        }

        if (sourceFiles.isEmpty()) {
            compilationActive.set(false);
            showResult("没有待编译源码", "先前更改的源文件已不存在。", NotificationType.WARNING);
            return;
        }
        var selectedConfiguration = RunManager.getInstance(project).getSelectedConfiguration();
        String mainClass = selectedConfiguration != null && selectedConfiguration.getConfiguration() instanceof ApplicationConfiguration application
                ? application.getMainClassName() : null;
        String projectPath = project.getBasePath();
        notification.expire();
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            try {
                if (projectPath == null) {
                    throw new IllegalStateException("当前项目没有本地目录");
                }
                JvmUpdateClient.Discovery discovery = JvmUpdateClient.discover(Path.of(projectPath), mainClass);
                Logger.getInstance(MethodSwapProjectService.class).info("MethodSwap discovery: project=" + projectPath
                        + ", main=" + mainClass + ", targets=" + discovery.targets() + ", diagnostics=" + discovery.diagnostics());
                if (discovery.targets().isEmpty()) {
                    String detail = discovery.diagnostics().isEmpty()
                            ? "没有发现此项目正在运行的 JVM" + (mainClass == null ? "。" : "，主类：" + mainClass + "。")
                            : String.join("\n", discovery.diagnostics());
                    finishUpdate(sourceFiles, false, "无法连接目标 JVM", detail, NotificationType.WARNING);
                    return;
                }
                ApplicationManager.getApplication().invokeLater(() -> {
                    if (!project.isDisposed()) {
                        compileSources(sourceFiles, discovery.targets());
                    }
                });
            } catch (Exception exception) {
                finishUpdate(sourceFiles, false, "无法连接目标 JVM", exception.toString(), NotificationType.ERROR);
            }
        });
    }

    private void compileSources(List<VirtualFile> sourceFiles, List<JvmUpdateClient.Target> targets) {
        if (CompilerManager.getInstance(project).isCompilationActive()) {
            finishUpdate(sourceFiles, false, "编译正在进行", "待更新文件已保留，请稍后重新应用。", NotificationType.WARNING);
            return;
        }
        Set<JvmUpdateClient.ClassFile> generatedClasses = ConcurrentHashMap.newKeySet();
        CompilerManager compilerManager = CompilerManager.getInstance(project);
        CompilationStatusListener compilationListener = new CompilationStatusListener() {
            @Override
            public void fileGenerated(String outputRoot, String relativePath) {
                if (relativePath.endsWith(".class")) {
                    generatedClasses.add(new JvmUpdateClient.ClassFile(Path.of(outputRoot), Path.of(relativePath)));
                }
            }
        };
        MessageBusConnection compilationConnection = project.getMessageBus().connect(this);
        compilationConnection.subscribe(CompilerTopics.COMPILATION_STATUS, compilationListener);
        try {
            compilerManager.compile(sourceFiles.toArray(VirtualFile[]::new), new CompileStatusNotification() {
                @Override
                public void finished(boolean aborted, int errors, int warnings, com.intellij.openapi.compiler.CompileContext compileContext) {
                    compilationConnection.disconnect();
                    if (aborted || errors > 0) {
                        finishUpdate(sourceFiles, false, "编译未完成", "编译已取消或存在错误；待更新文件已保留。", NotificationType.ERROR);
                        return;
                    }
                    if (generatedClasses.isEmpty()) {
                        finishUpdate(sourceFiles, false, "未生成 class 文件", "IDEA 编译器没有报告输出文件；待更新文件已保留。", NotificationType.WARNING);
                        return;
                    }
                    applyToRunningProcesses(sourceFiles, List.copyOf(generatedClasses), targets);
                }
            });
        } catch (RuntimeException exception) {
            compilationConnection.disconnect();
            finishUpdate(sourceFiles, false, "无法启动编译", exception.toString(), NotificationType.ERROR);
        }
    }

    private void applyToRunningProcesses(List<VirtualFile> sourceFiles, List<JvmUpdateClient.ClassFile> generatedClasses, List<JvmUpdateClient.Target> targets) {
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            try {
                Path agentPath = AgentFileUtility.getAgentPath();
                int applied = 0;
                List<String> results = new ArrayList<>();
                boolean failed = false;
                for (JvmUpdateClient.Target target : targets) {
                    try {
                        JvmUpdateClient.Result result = JvmUpdateClient.apply(target, generatedClasses, agentPath);
                        applied += result.applied();
                        failed |= !result.errors().isEmpty() || result.applied() == 0;
                        results.add("PID " + result.processId() + ": 已替换 " + result.applied() + " 个类，跳过 " + result.skipped() + " 个未匹配/未加载类。");
                        results.addAll(result.errors());
                    } catch (Exception exception) {
                        failed = true;
                        results.add("PID " + target.processId() + ": " + exception);
                    }
                }
                finishUpdate(sourceFiles, !failed && applied > 0, failed ? "更新未全部应用" : "代码更新已应用",
                        String.join("\n", results), failed ? NotificationType.WARNING : NotificationType.INFORMATION);
            } catch (Exception exception) {
                finishUpdate(sourceFiles, false, "无法应用更新", exception.toString(), NotificationType.ERROR);
            }
        });
    }

    private void finishUpdate(List<VirtualFile> sourceFiles, boolean succeeded, String title, String content, NotificationType type) {
        Logger.getInstance(MethodSwapProjectService.class).info(title + ": " + content);
        ApplicationManager.getApplication().invokeLater(() -> {
            if (project.isDisposed()) {
                return;
            }
            if (!succeeded) {
                synchronized (changedSourceFilesLock) {
                    changedSourceFiles.addAll(sourceFiles);
                }
            }
            compilationActive.set(false);
            showResult(title, content, type);
            showApplyNotification();
        });
    }

    private void showResult(String title, String content, NotificationType notificationType) {
        ApplicationManager.getApplication().invokeLater(() -> {
            if (!project.isDisposed()) {
                NotificationGroupManager.getInstance().getNotificationGroup(NOTIFICATION_GROUP)
                        .createNotification(title, StringUtil.escapeXmlEntities(content).replace("\n", "<br>"), notificationType)
                        .notify(project);
            }
        });
    }

    @Override
    public void dispose() {
        Notification notification = pendingNotification;
        if (notification != null) {
            notification.expire();
        }
    }
}
