package io.github.seraphina.methodswap.instrumentation;

import java.lang.instrument.Instrumentation;

public final class InstrumentationStorage {
    private static volatile Instrumentation instrumentation;

    public static void install(Instrumentation currentInstrumentation) {
        instrumentation = currentInstrumentation;
    }

    public static Instrumentation getInstrumentation() {
        return instrumentation;
    }
}
