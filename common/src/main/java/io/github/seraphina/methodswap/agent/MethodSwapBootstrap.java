package io.github.seraphina.methodswap.agent;

import java.lang.instrument.Instrumentation;

public final class MethodSwapBootstrap {
    public static void premain(String agentArguments, Instrumentation instrumentation) throws Exception {
        launch("premain", agentArguments, instrumentation);
    }

    public static void agentmain(String agentArguments, Instrumentation instrumentation) throws Exception {
        launch("agentmain", agentArguments, instrumentation);
    }

    private static void launch(String entryPoint, String agentArguments, Instrumentation instrumentation) throws Exception {
        String version = System.getProperty("java.specification.version");
        if (version.startsWith("1.")) {
            return;
        }
        int separator = version.indexOf('.');
        if (separator >= 0) {
            version = version.substring(0, separator);
        }
        if (Integer.parseInt(version) < 17) {
            return;
        }
        Class<?> java17Agent = Class.forName("io.github.seraphina.methodswap.jdk17.Java17Agent", true, MethodSwapBootstrap.class.getClassLoader());
        java17Agent.getMethod(entryPoint, String.class, Instrumentation.class).invoke(null, agentArguments, instrumentation);
    }
}
