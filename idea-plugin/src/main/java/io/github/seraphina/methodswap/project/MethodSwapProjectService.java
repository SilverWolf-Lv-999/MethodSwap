package io.github.seraphina.methodswap.project;

import com.intellij.execution.ExecutionListener;
import com.intellij.execution.ExecutionManager;
import com.intellij.execution.configurations.RunConfigurationBase;
import com.intellij.execution.process.ProcessHandler;
import com.intellij.execution.runners.ExecutionEnvironment;
import com.intellij.notification.Notification;
import com.intellij.notification.NotificationAction;
import com.intellij.notification.NotificationGroupManager;
import com.intellij.notification.NotificationType;
import com.intellij.openapi.application.ApplicationManager;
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
import com.intellij.openapi.util.Key;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.vfs.VirtualFileManager;
import com.intellij.openapi.vfs.newvfs.BulkFileListener;
import com.intellij.openapi.vfs.newvfs.events.VFileEvent;
import com.intellij.util.messages.MessageBusConnection;
import com.intellij.execution.process.ProcessEvent;
import com.intellij.execution.process.ProcessListener;
import com.sun.tools.attach.VirtualMachine;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

public final class MethodSwapProjectService {
    public static final Key<Boolean> METHODSWAP_RUN_CONFIGURATION = Key.create("io.github.seraphina.methodswap.runConfiguration");
    private static final String NOTIFICATION_GROUP = "MethodSwap";
    private static final String AGENT_CLASS_NAME = "io.github.seraphina.methodswap.jdk17.Java17Agent";

    private final Project project;
    private final Set<VirtualFile> changedSourceFiles = ConcurrentHashMap.newKeySet();
    private final Object changedSourceFilesLock = new Object();
    private final ConcurrentHashMap<ProcessHandler, Long> targetProcesses = new ConcurrentHashMap<>();
    private final AtomicBoolean compilationActive = new AtomicBoolean();
    private volatile Notification pendingNotification;

    public MethodSwapProjectService(Project project) {
        this.project = project;
        MessageBusConnection connection = project.getMessageBus().connect();
        connection.subscribe(VirtualFileManager.VFS_CHANGES, new BulkFileListener() {
            @Override
            public void after(List<? extends VFileEvent> events) {
                onFilesChanged(events);
            }
        });
        EditorFactory.getInstance().getEventMulticaster().addDocumentListener(new DocumentListener() {
            @Override
            public void documentChanged(DocumentEvent event) {
                VirtualFile file = FileDocumentManager.getInstance().getFile(event.getDocument());
                if (isProjectJavaFile(file)) {
                    recordChangedSourceFile(file);
                    ApplicationManager.getApplication().invokeLater(MethodSwapProjectService.this::showApplyNotification);
                }
            }
        }, project);
        connection.subscribe(ExecutionManager.EXECUTION_TOPIC, new ExecutionListener() {
            @Override
            public void processStarted(String executorId, ExecutionEnvironment environment, ProcessHandler handler) {
                if (environment.getRunProfile() instanceof RunConfigurationBase<?> configuration && Boolean.TRUE.equals(configuration.getUserData(METHODSWAP_RUN_CONFIGURATION))) {
                    handler.getNativePid().thenAccept(processId -> {
                        if (processId != null && processId > 0) {
                            targetProcesses.put(handler, processId);
                            ApplicationManager.getApplication().invokeLater(MethodSwapProjectService.this::showApplyNotification);
                        }
                    });
                    handler.addProcessListener(new ProcessListener() {
                        @Override
                        public void processTerminated(ProcessEvent event) {
                            targetProcesses.remove(handler);
                        }
                    });
                }
            }

            @Override
            public void processTerminated(String executorId, ExecutionEnvironment environment, ProcessHandler handler, int exitCode) {
                targetProcesses.remove(handler);
            }
        });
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
        if (changed && !targetProcesses.isEmpty()) {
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
        if (project.isDisposed() || changedSourceFiles.isEmpty() || targetProcesses.isEmpty()) {
            return;
        }
        Notification activeNotification = pendingNotification;
        if (activeNotification != null && !activeNotification.isExpired()) {
            activeNotification.setContent(changedSourceFiles.size() + " changed source file(s) are ready to compile and apply.");
            return;
        }
        Notification notification = NotificationGroupManager.getInstance().getNotificationGroup(NOTIFICATION_GROUP)
                .createNotification("Java code changed", changedSourceFiles.size() + " changed source file(s) are ready to compile and apply.", NotificationType.INFORMATION)
                .addAction(NotificationAction.createExpiring("Apply", (event, currentNotification) -> compileAndApply(currentNotification)));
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
        if (targetProcesses.isEmpty()) {
            compilationActive.set(false);
            showResult("No MethodSwap process running", "Start the application with a MethodSwap run configuration before applying code changes.", NotificationType.WARNING);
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
            showResult("No source files to compile", "The changed source files are no longer available.", NotificationType.WARNING);
            return;
        }

        List<GeneratedClass> generatedClasses = Collections.synchronizedList(new ArrayList<>());
        CompilerManager compilerManager = CompilerManager.getInstance(project);
        CompilationStatusListener compilationListener = new CompilationStatusListener() {
            @Override
            public void fileGenerated(String outputRoot, String relativePath) {
                if (relativePath.endsWith(".class")) {
                    generatedClasses.add(new GeneratedClass(Path.of(outputRoot), Path.of(relativePath)));
                }
            }
        };
        MessageBusConnection compilationConnection = project.getMessageBus().connect();
        compilationConnection.subscribe(CompilerTopics.COMPILATION_STATUS, compilationListener);
        notification.expire();

        compilerManager.compile(sourceFiles.toArray(VirtualFile[]::new), new CompileStatusNotification() {
            @Override
            public void finished(boolean aborted, int errors, int warnings, com.intellij.openapi.compiler.CompileContext compileContext) {
                compilationConnection.disconnect();
                compilationActive.set(false);
                if (aborted || errors > 0) {
                    synchronized (changedSourceFilesLock) {
                        changedSourceFiles.addAll(sourceFiles);
                    }
                    showResult("Compilation failed", "Resolve the compilation errors before applying the update.", NotificationType.ERROR);
                    ApplicationManager.getApplication().invokeLater(MethodSwapProjectService.this::showApplyNotification);
                    return;
                }
                if (generatedClasses.isEmpty()) {
                    synchronized (changedSourceFilesLock) {
                        changedSourceFiles.addAll(sourceFiles);
                    }
                    showResult("No class files generated", "IDEA did not report compiled class files for the changed sources.", NotificationType.WARNING);
                    ApplicationManager.getApplication().invokeLater(MethodSwapProjectService.this::showApplyNotification);
                    return;
                }
                applyToRunningProcesses(generatedClasses);
                if (!changedSourceFiles.isEmpty()) {
                    ApplicationManager.getApplication().invokeLater(MethodSwapProjectService.this::showApplyNotification);
                }
            }
        });
    }

    private void applyToRunningProcesses(List<GeneratedClass> generatedClasses) {
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            Path manifestPath = null;
            try {
                manifestPath = Files.createTempFile("methodswap-update-", ".manifest");
                List<String> entries = new ArrayList<>();
                synchronized (generatedClasses) {
                    for (GeneratedClass generatedClass : generatedClasses) {
                        entries.add(encode(generatedClass.outputRoot().toString()) + "\t" + encode(generatedClass.relativePath().toString()));
                    }
                }
                Files.write(manifestPath, entries, StandardCharsets.UTF_8);
                Path agentPath = Path.of(Class.forName(AGENT_CLASS_NAME).getProtectionDomain().getCodeSource().getLocation().toURI());
                int appliedProcesses = 0;
                List<String> failedProcesses = new ArrayList<>();
                for (Long processId : new ArrayList<>(targetProcesses.values())) {
                    try (AttachedVirtualMachine attachedVirtualMachine = AttachedVirtualMachine.attach(processId)) {
                        attachedVirtualMachine.virtualMachine().loadAgent(agentPath.toString(), manifestPath.toString());
                        appliedProcesses++;
                    } catch (Exception exception) {
                        failedProcesses.add(processId + ": " + exception.getMessage());
                    }
                }
                int finalAppliedProcesses = appliedProcesses;
                NotificationType resultType = failedProcesses.isEmpty() && finalAppliedProcesses > 0 ? NotificationType.INFORMATION : NotificationType.WARNING;
                showResult("MethodSwap update sent", "Sent " + generatedClasses.size() + " class file(s) to " + finalAppliedProcesses + " running process(es). " + (failedProcesses.isEmpty() ? "" : failedProcesses.size() + " process(es) failed to attach."), resultType);
            } catch (Exception exception) {
                showResult("Unable to apply update", exception.getMessage(), NotificationType.ERROR);
            } finally {
                if (manifestPath != null) {
                    try {
                        Files.deleteIfExists(manifestPath);
                    } catch (IOException ignored) {
                    }
                }
            }
        });
    }

    private void showResult(String title, String content, NotificationType notificationType) {
        ApplicationManager.getApplication().invokeLater(() -> {
            if (!project.isDisposed()) {
                NotificationGroupManager.getInstance().getNotificationGroup(NOTIFICATION_GROUP)
                        .createNotification(title, content, notificationType)
                        .notify(project);
            }
        });
    }

    private static String encode(String value) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    private record GeneratedClass(Path outputRoot, Path relativePath) {
    }

    private record AttachedVirtualMachine(VirtualMachine virtualMachine) implements AutoCloseable {
        private static AttachedVirtualMachine attach(Long processId) throws Exception {
            return new AttachedVirtualMachine(VirtualMachine.attach(Long.toString(processId)));
        }

        @Override
        public void close() throws IOException {
            virtualMachine.detach();
        }
    }
}
