package io.github.seraphina.methodswap.process;

import com.sun.tools.attach.VirtualMachine;
import com.sun.tools.attach.VirtualMachineDescriptor;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.ZipFile;

public final class JvmUpdateClient {
    public static Discovery discover(Path projectRoot, String mainClass) {
        Path normalizedProject = projectRoot.toAbsolutePath().normalize();
        List<Target> targets = new ArrayList<>();
        List<String> diagnostics = new ArrayList<>();
        for (VirtualMachineDescriptor descriptor : VirtualMachine.list()) {
            String command = descriptor.displayName().strip();
            String entryPoint = command.split("\\s+", 2)[0];
            if (descriptor.id().equals(Long.toString(ProcessHandle.current().pid()))) {
                continue;
            }
            if (mainClass != null && !entryPoint.equals(mainClass) && !entryPoint.endsWith("/" + mainClass)) {
                continue;
            }
            if (mainClass == null && (entryPoint.startsWith("org.gradle.") || entryPoint.startsWith("worker.org.gradle.")
                    || entryPoint.startsWith("org.jetbrains.jps.") || entryPoint.equals("com.intellij.idea.Main")
                    || entryPoint.startsWith("jdk.jcmd/"))) {
                continue;
            }
            VirtualMachine virtualMachine = null;
            try {
                virtualMachine = VirtualMachine.attach(descriptor);
                Properties properties = virtualMachine.getSystemProperties();
                Path workingDirectory = Path.of(properties.getProperty("user.dir")).toAbsolutePath().normalize();
                String classPath = properties.getProperty("java.class.path", "");
                String separator = properties.getProperty("path.separator");
                String modulePath = properties.getProperty("jdk.module.path", "");
                Set<Path> classRoots = new LinkedHashSet<>();
                for (String entry : (classPath + separator + modulePath).split(Pattern.quote(separator))) {
                    if (!entry.isBlank()) {
                        classRoots.add(workingDirectory.resolve(entry).toAbsolutePath().normalize());
                    }
                }
                String configuredProject = properties.getProperty("methodswap.projectPath");
                boolean belongsToProject = configuredProject == null
                        ? classRoots.stream().anyMatch(root -> root.startsWith(normalizedProject))
                        : Path.of(configuredProject).toAbsolutePath().normalize().equals(normalizedProject);
                if (belongsToProject) {
                    targets.add(new Target(descriptor.id(), entryPoint, List.copyOf(classRoots)));
                } else if (mainClass != null) {
                    diagnostics.add("PID " + descriptor.id() + ": classpath does not belong to " + normalizedProject);
                }
            } catch (Exception exception) {
                diagnostics.add("PID " + descriptor.id() + " (" + entryPoint + "): " + exception.getClass().getSimpleName() + ": " + exception.getMessage());
            } finally {
                if (virtualMachine != null) {
                    try {
                        virtualMachine.detach();
                    } catch (IOException exception) {
                        diagnostics.add("PID " + descriptor.id() + " detach: " + exception.getMessage());
                    }
                }
            }
        }
        return new Discovery(List.copyOf(targets), List.copyOf(diagnostics));
    }

    public static Result apply(Target target, List<ClassFile> classFiles, Path agentPath) throws Exception {
        Path updateDirectory = Files.createTempDirectory("methodswap-update-");
        Path manifestPath = updateDirectory.resolve("update.manifest");
        Path resultPath = Path.of(manifestPath + "." + target.processId() + ".result");
        List<Path> temporaryFiles = new ArrayList<>(List.of(manifestPath, resultPath));
        try {
            List<String> entries = new ArrayList<>();
            List<String> errors = new ArrayList<>();
            int skipped = 0;
            for (ClassFile classFile : classFiles) {
                if (classFile.relativePath().toString().equals("module-info.class")) {
                    skipped++;
                    continue;
                }
                List<Path> roots = new ArrayList<>();
                for (Path root : target.classRoots()) {
                    if (Files.isDirectory(root) && Files.isRegularFile(root.resolve(classFile.relativePath()))) {
                        roots.add(root);
                    } else if (Files.isRegularFile(root) && root.toString().endsWith(".jar")) {
                        try (ZipFile jar = new ZipFile(root.toFile())) {
                            if (jar.getEntry(classFile.relativePath().toString().replace(java.io.File.separatorChar, '/')) != null) {
                                roots.add(root);
                            }
                        }
                    }
                }
                Path outputRoot = classFile.outputRoot().toAbsolutePath().normalize();
                if (roots.contains(outputRoot)) {
                    roots = List.of(outputRoot);
                }
                if (roots.isEmpty()) {
                    List<Path> directoryRoots = target.classRoots().stream().filter(Files::isDirectory).toList();
                    if (directoryRoots.contains(outputRoot)) {
                        roots = List.of(outputRoot);
                    } else if (directoryRoots.size() == 1) {
                        roots = directoryRoots;
                    } else {
                        errors.add("Cannot determine runtime class root for newly added " + classFile.relativePath() + ": " + directoryRoots);
                        continue;
                    }
                }
                if (roots.size() != 1) {
                    errors.add("Ambiguous runtime class roots for " + classFile.relativePath() + ": " + roots);
                    continue;
                }
                Path snapshot = updateDirectory.resolve(entries.size() + ".class");
                temporaryFiles.add(snapshot);
                Files.copy(outputRoot.resolve(classFile.relativePath()), snapshot);
                entries.add(encode(roots.getFirst().toString()) + "\t" + encode(classFile.relativePath().toString()) + "\t" + encode(snapshot.toString()));
            }
            if (entries.isEmpty()) {
                return new Result(target.processId(), 0, skipped, List.copyOf(errors));
            }
            Files.write(manifestPath, entries, StandardCharsets.UTF_8);
            Path nativeAgentPath = extractNativeAgent(agentPath);
            VirtualMachine virtualMachine = VirtualMachine.attach(target.processId());
            try {
                if (nativeAgentPath != null) {
                    virtualMachine.loadAgentPath(nativeAgentPath.toString());
                }
                virtualMachine.loadAgent(agentPath.toAbsolutePath().toString(), nativeAgentPath == null
                        ? manifestPath.toString()
                        : manifestPath + "\t" + nativeAgentPath);
            } finally {
                virtualMachine.detach();
            }
            if (!Files.isRegularFile(resultPath)) {
                throw new IOException("PID " + target.processId() + " did not return an update result. Restart the target application with the updated MethodSwap agent.");
            }
            int applied = 0;
            for (String line : Files.readAllLines(resultPath, StandardCharsets.UTF_8)) {
                String[] parts = line.split("\t", 2);
                switch (parts[0]) {
                    case "applied" -> applied = Integer.parseInt(parts[1]);
                    case "skipped" -> skipped += Integer.parseInt(parts[1]);
                    case "error" -> errors.add(new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8));
                    default -> throw new IOException("Unknown MethodSwap response: " + line);
                }
            }
            return new Result(target.processId(), applied, skipped, List.copyOf(errors));
        } finally {
            for (Path temporaryFile : temporaryFiles) {
                Files.deleteIfExists(temporaryFile);
            }
            Files.deleteIfExists(updateDirectory);
        }
    }

    private static String encode(String value) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    public static synchronized Path extractNativeAgent(Path agentPath) throws IOException {
        if (!System.getProperty("os.name", "").toLowerCase().contains("win")
                || !System.getProperty("os.arch", "").toLowerCase().matches("(amd64|x86_64)")) {
            return null;
        }
        Path nativeDirectory = Path.of(System.getProperty("java.io.tmpdir"), "methodswap-native");
        Files.createDirectories(nativeDirectory);
        String nativeFileName = "methodswap-jvmti-" + Files.size(agentPath) + "-" + Files.getLastModifiedTime(agentPath).toMillis() + ".dll";
        Path nativeAgentPath = nativeDirectory.resolve(nativeFileName);
        if (!Files.exists(nativeAgentPath)) {
            try (ZipFile agentZip = new ZipFile(agentPath.toFile())) {
                var nativeEntry = agentZip.getEntry("native/windows-x86-64/methodswap-jvmti.dll");
                if (nativeEntry == null) {
                    return null;
                }
                try (var nativeInput = agentZip.getInputStream(nativeEntry)) {
                    Files.copy(nativeInput, nativeAgentPath);
                }
            }
        }
        return nativeAgentPath;
    }

    public record Target(String processId, String mainClass, List<Path> classRoots) {
    }

    public record Discovery(List<Target> targets, List<String> diagnostics) {
    }

    public record ClassFile(Path outputRoot, Path relativePath) {
    }

    public record Result(String processId, int applied, int skipped, List<String> errors) {
    }
}
