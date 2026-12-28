package io.github.seraphina.methodswap.process;

import javax.tools.ToolProvider;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

public final class HotSwapIntegrationTest {
    public static void main(String[] args) throws Exception {
        Path testRoot = Files.createDirectories(Path.of(args[0]));
        Path agent = Path.of(args[1]).toAbsolutePath();
        Path nativeAgent = JvmUpdateClient.extractNativeAgent(agent);
        String source;
        try (var stream = HotSwapIntegrationTest.class.getResourceAsStream("/hotswap/Target.java")) {
            source = new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
        for (String mode : List.of("direct17", "attach17", "gradle17", "direct25")) {
            Path project = Files.createTempDirectory(testRoot, mode + " space 中文 ");
            Path runtimeRoot = project.resolve("build/classes/java/main");
            Path updateRoot = project.resolve("out/production/main");
            compile(project, runtimeRoot, source, agent);
            String javaExecutable = mode.equals("direct25") ? Path.of(System.getProperty("java.home"), "bin", "java.exe").toString() : args[2];
            Path log = project.resolve("process.log");
            List<String> command = new ArrayList<>();
            if (mode.equals("gradle17")) {
                Files.writeString(project.resolve("settings.gradle"), "rootProject.name = 'methodswap-integration'\n");
                Files.writeString(project.resolve("build.gradle"), """
                        plugins { id 'java'; id 'application' }
                        dependencies { compileOnly files('%s') }
                        tasks.withType(JavaCompile).configureEach { options.release = 17 }
                        application { mainClass = 'sample.Target' }
                        tasks.named('run', JavaExec) {
                            executable = '%s'
                            classpath = files('build/classes/java/main', '%s')
                            jvmArgs '-agentpath:%s', '-javaagent:%s'
                            args 'values.txt', 'stop', 'retransform'
                            workingDir = projectDir
                        }
                        """.formatted(agent.toString().replace('\\', '/'), javaExecutable.replace('\\', '/'),
                        agent.toString().replace('\\', '/'), nativeAgent.toString().replace('\\', '/'),
                        agent.toString().replace('\\', '/')));
                command.addAll(List.of("cmd.exe", "/c", args[3], "-p", project.toString(), "--console=plain", "run"));
            } else {
                command.add(javaExecutable);
                if (!mode.equals("direct25")) {
                    command.add("-agentpath:" + nativeAgent);
                }
                if (!mode.equals("attach17")) {
                    command.add("-javaagent:" + agent);
                }
                command.addAll(List.of("-cp", runtimeRoot + java.io.File.pathSeparator + agent, "sample.Target", "values.txt", "stop", "retransform"));
            }
            Process process = new ProcessBuilder(command).directory(project.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
            Process otherProcess = null;
            Path otherProject = null;
            try {
                String processId = awaitValue(project, "0", 60);
                if (mode.equals("direct17")) {
                    otherProject = Files.createTempDirectory(testRoot, "other-project-");
                    Path otherClasses = otherProject.resolve("build/classes/java/main");
                    compile(otherProject, otherClasses, source, agent);
                    otherProcess = new ProcessBuilder(javaExecutable, "-cp", otherClasses + java.io.File.pathSeparator + agent,
                            "sample.Target", "values.txt", "stop", "retransform").directory(otherProject.toFile())
                            .redirectErrorStream(true).redirectOutput(otherProject.resolve("process.log").toFile()).start();
                    awaitValue(otherProject, "0", 15);
                }
                JvmUpdateClient.Discovery discovery = JvmUpdateClient.discover(project, "sample.Target");
                if (discovery.targets().size() != 1 || !discovery.targets().getFirst().processId().equals(processId)) {
                    throw new AssertionError("Wrong target: " + discovery);
                }
                if (JvmUpdateClient.discover(project, null).targets().size() != 1) {
                    throw new AssertionError("Project-only discovery failed");
                }
                var target = discovery.targets().getFirst();
                var update = List.of(new JvmUpdateClient.ClassFile(updateRoot, Path.of("sample/Target.class")));
                compile(project, updateRoot, source.replace("return 0;", "return 1;"), agent);
                var first = JvmUpdateClient.apply(target, update, agent);
                if (first.applied() != 1 || !first.errors().isEmpty() || !awaitValue(project, "1", 10).equals(processId)) {
                    throw new AssertionError("First update failed: " + first);
                }
                if (otherProject != null) {
                    awaitValue(otherProject, "0", 3);
                }
                compile(project, updateRoot, source.replace("return 0;", "return 2;"), agent);
                var second = JvmUpdateClient.apply(target, update, agent);
                if (second.applied() != 1 || !second.errors().isEmpty() || !awaitValue(project, "2", 10).equals(processId)) {
                    throw new AssertionError("Second update failed: " + second);
                }
                Files.writeString(project.resolve("retransform"), "1");
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                while (Files.exists(project.resolve("retransform")) && System.nanoTime() < deadline) {
                    Thread.sleep(50);
                }
                if (Files.exists(project.resolve("retransform"))) {
                    throw new AssertionError("Retransform did not complete");
                }
                awaitValue(project, "2", 5);
                compile(project, updateRoot, source.replace("public class Target {", "public class Target { public int addedField;"), agent);
                var rejected = JvmUpdateClient.apply(target, update, agent);
                if (rejected.applied() != 0 || rejected.errors().isEmpty()) {
                    throw new AssertionError("Schema change was not reported: " + rejected);
                }
                awaitValue(project, "2", 5);
                compile(project, updateRoot, source.replace("return 0;", "return 3;"), agent);
                var recovered = JvmUpdateClient.apply(target, update, agent);
                if (recovered.applied() != 1 || !recovered.errors().isEmpty()) {
                    throw new AssertionError("Retry after rejection failed: " + recovered);
                }
                awaitValue(project, "3", 5);
                if (mode.endsWith("17")) {
                    String extended = source.replace("private static int value()", """
                            public static double z() { return 1.0D; }
                            public int z(int x) { return x + 2; }
                            private static int value()
                            """).replace("return 0;", """
                            try {
                                return (int) (z() + (double) Target.class.getMethod("z").invoke(null))
                                        + new Target().z(4);
                            } catch (ReflectiveOperationException ex) { return -1; }
                            """);
                    String deleted = source.replace("return 0;", """
                            try {
                                Target.class.getDeclaredMethod("z");
                                return -1;
                            } catch (NoSuchMethodException ex) { return 12; }
                            """);
                    for (int value : List.of(8, 10, 12, 8, 12)) {
                        if (value == 10) {
                            compile(project, updateRoot, deleted.replace("public class Target {",
                                    "public class Target { int unsupported;"), agent);
                            var invalid = JvmUpdateClient.apply(target, update, agent);
                            if (invalid.applied() != 0 || invalid.errors().isEmpty()) throw new AssertionError(invalid);
                            Files.writeString(project.resolve("retransform"), "1");
                            long retryDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                            while (Files.exists(project.resolve("retransform"))) {
                                if (System.nanoTime() > retryDeadline) throw new AssertionError("Retransform timeout");
                                Thread.sleep(20);
                            }
                            awaitValue(project, "8", 5);
                        }
                        compile(project, updateRoot, value == 12 ? deleted : value == 10
                                ? extended.replace("1.0D", "2.0D") : extended, agent);
                        var change = JvmUpdateClient.apply(target, update, agent);
                        if (change.applied() != 1 || !change.errors().isEmpty()) throw new AssertionError(change);
                        awaitValue(project, Integer.toString(value), 5);
                    }
                    System.out.println("PASS " + mode + " method changes 8 -> 10 -> 12 -> 8 -> 12");
                }
                System.out.println("PASS " + mode + " PID=" + processId + " values=0->1->2->3; out/build mapping; schema rejection; retransform persistence; project match; JDK access");
            } catch (Throwable exception) {
                System.err.println(Files.readString(log));
                throw exception;
            } finally {
                Files.writeString(project.resolve("stop"), "1");
                if (!process.waitFor(15, TimeUnit.SECONDS)) {
                    process.destroyForcibly();
                }
                if (otherProcess != null) {
                    Files.writeString(otherProject.resolve("stop"), "1");
                    if (!otherProcess.waitFor(10, TimeUnit.SECONDS)) {
                        otherProcess.destroyForcibly();
                    }
                }
            }
        }
        verifyAddedClassDefinition(testRoot, agent, args[2]);
        verifyActiveLambdaFrame(testRoot, agent, nativeAgent, args[2]);
    }

    private static void verifyActiveLambdaFrame(Path testRoot, Path agent, Path nativeAgent, String javaExecutable) throws Exception {
        Path project = Files.createTempDirectory(testRoot, "active-lambda-");
        Path runtimeRoot = project.resolve("build/classes/java/main");
        Path updateRoot = project.resolve("out/production/main");
        Path sourceRoot = project.resolve("src/main/java/sample");
        Path runnerSource = sourceRoot.resolve("Runner.java");
        Path callerSource = sourceRoot.resolve("A.java");
        Files.createDirectories(sourceRoot);
        Files.writeString(runnerSource, """
                package sample;
                import java.nio.file.Files;
                import java.nio.file.Path;
                public class Runner {
                    public static void main(String[] args) throws Exception {
                        A.start(Path.of(args[0]));
                        A.start(Path.of(args[0] + ".second"));
                        Files.writeString(Path.of(args[1]), "ready");
                        while (!Files.exists(Path.of(args[2]))) Thread.sleep(20);
                    }
                }
                """);
        String callerSourceText = """
                package sample;
                import java.nio.file.Files;
                import java.nio.file.Path;
                import java.nio.file.StandardOpenOption;
                public class A {
                    public static void start(Path output) {
                        new Thread(() -> {
                            int previous = -1;
                            while (true) {
                                try {
                                    Thread.sleep(50);
                                } catch (Exception exception) {
                                    exception.printStackTrace();
                                }
                                int current = 0;
                                if (current != previous) {
                                    try {
                                        Files.writeString(output, Integer.toString(current), StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
                                    } catch (Exception exception) {
                                        throw new RuntimeException(exception);
                                    }
                                    previous = current;
                                }
                            }
                        }).start();
                    }
                }
                """;
        Files.writeString(callerSource, callerSourceText);
        compile(runtimeRoot, agent, runnerSource, callerSource);
        Path output = project.resolve("value.txt");
        Path second = project.resolve("value.txt.second");
        Path ready = project.resolve("ready");
        Path stop = project.resolve("stop");
        Path log = project.resolve("process.log");
        Process process = new ProcessBuilder(javaExecutable, "-agentpath:" + nativeAgent, "-javaagent:" + agent, "-cp",
                runtimeRoot + java.io.File.pathSeparator + agent, "sample.Runner", output.toString(), ready.toString(), stop.toString())
                .directory(project.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            awaitFile(ready, 10);
            awaitValueFile(output, "0", 10);
            awaitValueFile(second, "0", 10);
            Files.writeString(callerSource, callerSourceText.replace("public class A {",
                    "public class A { public static double z() { return 1.0D; }")
                    .replace("int current = 0", "int current = (int) (5 + z())"));
            compile(updateRoot, agent, callerSource);
            var result = JvmUpdateClient.apply(new JvmUpdateClient.Target(Long.toString(process.pid()), "sample.Runner", List.of(runtimeRoot)),
                    List.of(new JvmUpdateClient.ClassFile(updateRoot, Path.of("sample/A.class"))), agent);
            if (result.applied() != 1 || !result.errors().isEmpty()) {
                throw new AssertionError("Active lambda update failed: " + result + "\n" + Files.readString(log));
            }
            awaitValueFile(output, "6", 10);
            awaitValueFile(second, "6", 10);
            for (int i = 1; i <= 5; i++) {
                String name = "cc" + i;
                Files.writeString(callerSource, callerSourceText.replace("public class A {",
                        "public class A { public static double " + name + "() { return " + (6 + i) + ".0D; }")
                        .replace("int current = 0", "int current = (int) " + name + "()"));
                compile(updateRoot, agent, callerSource);
                var renamed = JvmUpdateClient.apply(new JvmUpdateClient.Target(Long.toString(process.pid()), "sample.Runner", List.of(runtimeRoot)),
                        List.of(new JvmUpdateClient.ClassFile(updateRoot, Path.of("sample/A.class"))), agent);
                if (renamed.applied() != 1 || !renamed.errors().isEmpty()) throw new AssertionError(renamed);
                awaitValueFile(output, Integer.toString(6 + i), 5);
                awaitValueFile(second, Integer.toString(6 + i), 5);
            }
            Files.writeString(callerSource, callerSourceText.replace("int current = 0", "int current = 5"));
            compile(updateRoot, agent, callerSource);
            var deleted = JvmUpdateClient.apply(new JvmUpdateClient.Target(Long.toString(process.pid()), "sample.Runner", List.of(runtimeRoot)),
                    List.of(new JvmUpdateClient.ClassFile(updateRoot, Path.of("sample/A.class"))), agent);
            if (deleted.applied() != 1 || !deleted.errors().isEmpty()) throw new AssertionError(deleted);
            awaitValueFile(output, "5", 10);
            awaitValueFile(second, "5", 10);
            if (Files.readString(log).contains("NoSuchMethod")) throw new AssertionError(Files.readString(log));
            System.out.println("PASS active lambda frame 0 -> 6 -> 7..11 -> 5 with five method renames");
        } catch (Throwable exception) {
            System.err.println(Files.readString(log));
            throw exception;
        } finally {
            Files.writeString(stop, "1");
            if (!process.waitFor(10, TimeUnit.SECONDS)) {
                process.destroyForcibly();
            }
        }
    }

    private static void awaitFile(Path path, int seconds) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        while (!Files.exists(path) && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        if (!Files.exists(path)) {
            throw new AssertionError("Timed out waiting for " + path);
        }
    }

    private static void awaitValueFile(Path path, String expected, int seconds) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        while (System.nanoTime() < deadline) {
            if (Files.exists(path) && Files.readString(path).equals(expected)) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("Expected value " + expected + " in " + path + ", got " + (Files.exists(path) ? Files.readString(path) : "missing"));
    }

    private static void verifyAddedClassDefinition(Path testRoot, Path agent, String javaExecutable) throws Exception {
        Path project = Files.createTempDirectory(testRoot, "added-class-");
        Path runtimeRoot = project.resolve("build/classes/java/main");
        Path callerRoot = project.resolve("caller-classes");
        Path updateRoot = project.resolve("out/production/main");
        Path ready = project.resolve("ready");
        Path loadCaller = project.resolve("load-caller");
        Path callerReady = project.resolve("caller-ready");
        Path invoke = project.resolve("invoke");
        Path result = project.resolve("result");
        Path targetSource = project.resolve("src/main/java/sample/AddedClassTarget.java");
        Path callerSource = project.resolve("src/main/java/sample/DirectCaller.java");
        Path directAddedSource = project.resolve("src/main/java/sample/DirectAdded.java");
        Files.createDirectories(targetSource.getParent());
        Files.writeString(targetSource, """
                package sample;

                import java.net.URLClassLoader;
                import java.nio.file.Files;
                import java.nio.file.Path;

                public class AddedClassTarget {
                    public static void main(String[] args) throws Exception {
                        ClassLoader systemClassLoader = ClassLoader.getSystemClassLoader();
                        URLClassLoader callerClassLoader = new URLClassLoader(new java.net.URL[]{Path.of(args[0]).toUri().toURL()}, systemClassLoader);
                        Files.writeString(Path.of(args[1]), "ready");
                        while (!Files.exists(Path.of(args[2]))) {
                            Thread.sleep(25);
                        }
                        Class<?> directCaller = Class.forName("sample.DirectCaller", true, callerClassLoader);
                        Files.writeString(Path.of(args[3]), "ready");
                        while (!Files.exists(Path.of(args[4]))) {
                            Thread.sleep(25);
                        }
                        int directValue = (int) directCaller.getMethod("value").invoke(null);
                        Class<?> directAdded = Class.forName("sample.DirectAdded", false, callerClassLoader);
                        Class<?> systemAdded = Class.forName("sample.DirectAdded", false, systemClassLoader);
                        Files.writeString(Path.of(args[5]), directValue + ":" + (directAdded.getClassLoader() == callerClassLoader)
                                + ":" + (systemAdded.getClassLoader() == systemClassLoader));
                    }
                }
                """);
        Files.writeString(callerSource, """
                package sample;

                public final class DirectCaller {
                    public static int value() {
                        return DirectAdded.value();
                    }
                }
                """);
        Files.writeString(directAddedSource, """
                package sample;

                public final class DirectAdded {
                    public static int value() {
                        return 42;
                    }
                }
                """);
        compile(runtimeRoot, agent, targetSource);
        compile(callerRoot, agent, callerSource, directAddedSource);
        Files.delete(callerRoot.resolve("sample/DirectAdded.class"));
        compile(updateRoot, agent, directAddedSource);
        Process process = new ProcessBuilder(javaExecutable, "-javaagent:" + agent, "-cp", runtimeRoot + java.io.File.pathSeparator + agent,
                "sample.AddedClassTarget", callerRoot.toString(), ready.toString(), loadCaller.toString(), callerReady.toString(), invoke.toString(), result.toString())
                .directory(project.toFile()).redirectErrorStream(true).redirectOutput(project.resolve("process.log").toFile()).start();
        try {
            long readyDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
            while (!Files.exists(ready) && System.nanoTime() < readyDeadline) {
                Thread.sleep(50);
            }
            if (!Files.exists(ready)) {
                throw new AssertionError("Added class target did not start: " + Files.readString(project.resolve("process.log")));
            }
            JvmUpdateClient.Discovery discovery = JvmUpdateClient.discover(project, "sample.AddedClassTarget");
            if (discovery.targets().size() != 1) {
                throw new AssertionError("Added class target discovery failed: " + discovery);
            }
            List<JvmUpdateClient.ClassFile> update = List.of(new JvmUpdateClient.ClassFile(updateRoot, Path.of("sample/DirectAdded.class")));
            JvmUpdateClient.Result first = JvmUpdateClient.apply(discovery.targets().getFirst(), update, agent);
            if (first.applied() != 1 || !first.errors().isEmpty()) {
                throw new AssertionError("Initial system class definition failed: " + first);
            }
            Files.writeString(loadCaller, "1");
            long callerDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
            while (!Files.exists(callerReady) && System.nanoTime() < callerDeadline) {
                Thread.sleep(50);
            }
            if (!Files.exists(callerReady)) {
                throw new AssertionError("Direct caller did not load: " + Files.readString(project.resolve("process.log")));
            }
            JvmUpdateClient.Result second = JvmUpdateClient.apply(discovery.targets().getFirst(), update, agent);
            if (second.applied() != 1 || !second.errors().isEmpty()) {
                throw new AssertionError("Direct caller class definition failed: " + second);
            }
            Files.writeString(invoke, "1");
            long resultDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
            while (!Files.exists(result) && System.nanoTime() < resultDeadline) {
                Thread.sleep(50);
            }
            if (!Files.exists(result) || !Files.readString(result).equals("42:true:true")) {
                throw new AssertionError("Added class loader selection failed: " + (Files.exists(result) ? Files.readString(result) : Files.readString(project.resolve("process.log"))));
            }
            if (!process.waitFor(10, TimeUnit.SECONDS) || process.exitValue() != 0) {
                throw new AssertionError("Added class target did not exit cleanly: " + Files.readString(project.resolve("process.log")));
            }
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
            }
        }
    }

    private static void compile(Path project, Path output, String source, Path agent) throws Exception {
        Path sourceFile = project.resolve("src/main/java/sample/Target.java");
        Files.createDirectories(sourceFile.getParent());
        Files.writeString(sourceFile, source);
        compile(output, agent, sourceFile);
    }

    private static void compile(Path output, Path agent, Path... sourceFiles) throws Exception {
        Files.createDirectories(output);
        List<String> arguments = new ArrayList<>(List.of("--release", "17", "-cp", agent.toString(), "-d", output.toString()));
        for (Path sourceFile : sourceFiles) {
            arguments.add(sourceFile.toString());
        }
        int result = ToolProvider.getSystemJavaCompiler().run(null, null, null, arguments.toArray(String[]::new));
        if (result != 0) {
            throw new AssertionError("Fixture compilation failed: " + result);
        }
    }

    private static String awaitValue(Path project, String expected, int seconds) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        Path output = project.resolve("values.txt");
        String last = "";
        while (System.nanoTime() < deadline) {
            if (Files.exists(output)) {
                var lines = Files.readAllLines(output);
                if (!lines.isEmpty()) {
                    last = lines.getLast();
                    if (last.endsWith(":" + expected)) {
                        return last.substring(0, last.indexOf(':'));
                    }
                }
            }
            Thread.sleep(50);
        }
        throw new AssertionError("Expected value " + expected + " but got " + last + "; project=" + project);
    }
}
