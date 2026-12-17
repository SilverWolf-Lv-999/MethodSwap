package io.github.seraphina.methodswap.jdk17;

import io.github.seraphina.methodswap.instrumentation.ClassUpdateService;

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
            ClassUpdateService.applyUpdates(Path.of(agentArguments));
        }
    }
}
