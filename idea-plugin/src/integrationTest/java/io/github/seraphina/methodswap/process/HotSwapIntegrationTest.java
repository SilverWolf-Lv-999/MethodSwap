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
                            jvmArgs '-javaagent:%s'
                            args 'values.txt', 'stop', 'retransform'
                            workingDir = projectDir
                        }
                        """.formatted(agent.toString().replace('\\', '/'), javaExecutable.replace('\\', '/'),
                        agent.toString().replace('\\', '/'), agent.toString().replace('\\', '/')));
                command.addAll(List.of("cmd.exe", "/c", args[3], "-p", project.toString(), "--console=plain", "run"));
            } else {
                command.add(javaExecutable);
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
    }

    private static void compile(Path project, Path output, String source, Path agent) throws Exception {
        Path sourceFile = project.resolve("src/main/java/sample/Target.java");
        Files.createDirectories(sourceFile.getParent());
        Files.createDirectories(output);
        Files.writeString(sourceFile, source);
        int result = ToolProvider.getSystemJavaCompiler().run(null, null, null, "--release", "17", "-cp", agent.toString(), "-d", output.toString(), sourceFile.toString());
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
