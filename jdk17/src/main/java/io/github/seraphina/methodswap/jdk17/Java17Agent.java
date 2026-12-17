package io.github.seraphina.methodswap.jdk17;

import io.github.seraphina.methodswap.instrumentation.InstrumentationStorage;

import java.lang.instrument.Instrumentation;

public final class Java17Agent {
    public static void premain(String agentArguments, Instrumentation instrumentation) {
        InstrumentationStorage.install(instrumentation);
    }

    public static void agentmain(String agentArguments, Instrumentation instrumentation) {
        InstrumentationStorage.install(instrumentation);
    }
}
