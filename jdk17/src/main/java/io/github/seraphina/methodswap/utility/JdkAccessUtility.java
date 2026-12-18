package io.github.seraphina.methodswap.utility;

import sun.misc.Unsafe;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.security.ProtectionDomain;

public final class JdkAccessUtility {
    private static final Unsafe UNSAFE = acquireUnsafe();
    private static final MethodHandles.Lookup TRUSTED_LOOKUP = acquireTrustedLookup();
    private static final MethodHandle DEFINE_CLASS = acquireDefineClass();
    private static final MethodHandle FIND_LOADED_CLASS = acquireFindLoadedClass();

    public static Unsafe getUnsafe() {
        return UNSAFE;
    }

    public static MethodHandles.Lookup getTrustedLookup() {
        return TRUSTED_LOOKUP;
    }

    public static Class<?> defineClass(ClassLoader classLoader, String className, byte[] bytecode, ProtectionDomain protectionDomain) {
        try {
            return (Class<?>) DEFINE_CLASS.invoke(classLoader, className, bytecode, 0, bytecode.length, protectionDomain);
        } catch (RuntimeException | LinkageError exception) {
            throw exception;
        } catch (Throwable throwable) {
            throw new IllegalStateException(throwable);
        }
    }

    public static Class<?> findLoadedClass(ClassLoader classLoader, String className) {
        try {
            return (Class<?>) FIND_LOADED_CLASS.invoke(classLoader, className);
        } catch (RuntimeException exception) {
            throw exception;
        } catch (Throwable throwable) {
            throw new IllegalStateException(throwable);
        }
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

    private static MethodHandle acquireDefineClass() {
        try {
            return TRUSTED_LOOKUP.findVirtual(ClassLoader.class, "defineClass", MethodType.methodType(Class.class, String.class, byte[].class, int.class, int.class, ProtectionDomain.class));
        } catch (NoSuchMethodException | IllegalAccessException exception) {
            throw new ExceptionInInitializerError(exception);
        }
    }

    private static MethodHandle acquireFindLoadedClass() {
        try {
            return TRUSTED_LOOKUP.findVirtual(ClassLoader.class, "findLoadedClass", MethodType.methodType(Class.class, String.class));
        } catch (NoSuchMethodException | IllegalAccessException exception) {
            throw new ExceptionInInitializerError(exception);
        }
    }
}
