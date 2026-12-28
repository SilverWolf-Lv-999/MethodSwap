package io.github.seraphina.methodswap.instrumentation;

import com.sun.jna.Library;
import com.sun.jna.Native;

import java.nio.file.Path;

public final class JvmtiFrameService {
    private static final System.Logger LOGGER = System.getLogger(JvmtiFrameService.class.getName());
    private static volatile JvmtiAccess jvmtiAccess;

    public static void install(Path nativeAgentPath) {
        if (nativeAgentPath == null) {
            return;
        }
        try {
            jvmtiAccess = Native.load(nativeAgentPath.toAbsolutePath().toString(), JvmtiAccess.class);
        } catch (RuntimeException | LinkageError exception) {
            LOGGER.log(System.Logger.Level.WARNING, "JVMTI frame processing is unavailable: " + exception);
        }
    }

    public static int popTopLambdaFrames(String internalClassName) {
        return popTopLambdaFrames(internalClassName, false);
    }

    public static int popTopLambdaFrames(String internalClassName, boolean beforeDeletion) {
        JvmtiAccess access = jvmtiAccess;
        if (access == null) {
            return beforeDeletion ? -1 : 0;
        }
        try {
            int popped = access.popTopLambdaFrames("L" + internalClassName + ";", beforeDeletion ? 1 : 0);
            if (popped > 0) {
                LOGGER.log(System.Logger.Level.INFO, "Popped active frames for " + internalClassName + ": " + popped);
            } else if (popped < 0) {
                LOGGER.log(System.Logger.Level.WARNING, "JVMTI could not pop active frames for " + internalClassName + ": " + popped + " " + access.getLastFrameName());
            }
            return popped;
        } catch (RuntimeException | LinkageError exception) {
            LOGGER.log(System.Logger.Level.WARNING, "JVMTI frame processing failed for " + internalClassName + ": " + exception);
            return beforeDeletion ? -1 : 0;
        }
    }

    private interface JvmtiAccess extends Library {
        int popTopLambdaFrames(String classSignature, int beforeDeletion);
        String getLastFrameName();
    }
}
