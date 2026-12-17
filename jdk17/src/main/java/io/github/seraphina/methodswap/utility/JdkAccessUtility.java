package io.github.seraphina.methodswap.utility;

import sun.misc.Unsafe;

import java.lang.invoke.MethodHandles;
import java.lang.reflect.Field;

public final class JdkAccessUtility {
    private static final Unsafe UNSAFE = acquireUnsafe();
    private static final MethodHandles.Lookup TRUSTED_LOOKUP = acquireTrustedLookup();

    public static Unsafe getUnsafe() {
        return UNSAFE;
    }

    public static MethodHandles.Lookup getTrustedLookup() {
        return TRUSTED_LOOKUP;
    }

    private static Unsafe acquireUnsafe() {
        try {
            Field unsafeField = Unsafe.class.getDeclaredField("theUnsafe");
            unsafeField.setAccessible(true);
            return (Unsafe) unsafeField.get(null);
        } catch (ReflectiveOperationException exception) {
            throw new ExceptionInInitializerError(exception);
        }
    }

    private static MethodHandles.Lookup acquireTrustedLookup() {
        try {
            Field lookupField = MethodHandles.Lookup.class.getDeclaredField("IMPL_LOOKUP");
            Object fieldBase = UNSAFE.staticFieldBase(lookupField);
            long fieldOffset = UNSAFE.staticFieldOffset(lookupField);
            return (MethodHandles.Lookup) UNSAFE.getObject(fieldBase, fieldOffset);
        } catch (ReflectiveOperationException exception) {
            throw new ExceptionInInitializerError(exception);
        }
    }
}
