package io.github.seraphina.methodswap.jdk17;

import io.github.seraphina.methodswap.instrumentation.ClassUpdateService;
import io.github.seraphina.methodswap.instrumentation.JvmtiFrameService;

import java.lang.instrument.Instrumentation;
import java.io.IOException;
import java.nio.file.Path;

public final class Java17Agent {
    public static void premain(String agentArguments, Instrumentation instrumentation) {
        ClassUpdateService.install(instrumentation, false);
    }

    public static void agentmain(String agentArguments, Instrumentation instrumentation) throws IOException {
        ClassUpdateService.install(instrumentation, true);
        if (agentArguments != null && !agentArguments.isBlank()) {
            String[] arguments = agentArguments.split("\t", 2);
            if (arguments.length == 2) {
                JvmtiFrameService.install(Path.of(arguments[1]));
            }
            ClassUpdateService.applyUpdates(Path.of(arguments[0]));
        }
    }
}
