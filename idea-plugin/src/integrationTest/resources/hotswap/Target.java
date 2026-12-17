package sample;

import io.github.seraphina.methodswap.instrumentation.InstrumentationStorage;
import io.github.seraphina.methodswap.utility.JdkAccessUtility;
import java.lang.invoke.MethodType;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

public class Target {
    public static void main(String[] args) throws Throwable {
        if (JdkAccessUtility.getUnsafe() == null || (int) JdkAccessUtility.getTrustedLookup()
                .findStatic(Target.class, "value", MethodType.methodType(int.class)).invokeExact() != 0) {
            throw new AssertionError("JDK access acquisition failed");
        }
        Path output = Path.of(args[0]);
        Path stop = Path.of(args[1]);
        Path retransform = Path.of(args[2]);
        while (!Files.exists(stop)) {
            if (Files.exists(retransform)) {
                InstrumentationStorage.getInstrumentation().retransformClasses(Target.class);
                Files.delete(retransform);
            }
            Files.writeString(output, ProcessHandle.current().pid() + ":" + value() + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            Thread.sleep(50);
        }
    }

    private static int value() {
        return 0;
    }
}
