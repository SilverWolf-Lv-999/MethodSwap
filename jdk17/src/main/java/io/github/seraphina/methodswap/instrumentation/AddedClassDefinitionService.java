package io.github.seraphina.methodswap.instrumentation;

import io.github.seraphina.methodswap.utility.JdkAccessUtility;
import io.github.seraphina.methodswap.utility.LoadedClassRegistryUtility;

import java.net.MalformedURLException;
import java.nio.file.Path;
import java.security.CodeSource;
import java.security.PermissionCollection;
import java.security.Permissions;
import java.security.ProtectionDomain;
import java.security.cert.Certificate;
import java.util.List;

public final class AddedClassDefinitionService {
    public static Class<?> define(Path classRoot, String internalClassName, byte[] bytecode) {
        String className = internalClassName.replace('/', '.');
        ClassLoader classLoader = selectClassLoader(internalClassName);
        Class<?> loadedClass = JdkAccessUtility.findLoadedClass(classLoader, className);
        if (loadedClass != null) {
            return loadedClass;
        }
        return JdkAccessUtility.defineClass(classLoader, className, bytecode, createProtectionDomain(classRoot, classLoader));
    }

    public static Class<?> defineForDirectCallerIfAbsent(Path classRoot, String internalClassName, byte[] bytecode) {
        ClassLoader classLoader = selectDirectCallerClassLoader(internalClassName);
        if (classLoader == null || classLoader == ClassLoader.getSystemClassLoader()) {
            return null;
        }
        String className = internalClassName.replace('/', '.');
        if (JdkAccessUtility.findLoadedClass(classLoader, className) != null) {
            return null;
        }
        return JdkAccessUtility.defineClass(classLoader, className, bytecode, createProtectionDomain(classRoot, classLoader));
    }

    private static ClassLoader selectClassLoader(String internalClassName) {
        ClassLoader directCallerClassLoader = selectDirectCallerClassLoader(internalClassName);
        return directCallerClassLoader == null ? ClassLoader.getSystemClassLoader() : directCallerClassLoader;
    }

    private static ClassLoader selectDirectCallerClassLoader(String internalClassName) {
        List<ClassLoader> callerClassLoaders = LoadedClassRegistryUtility.findDirectCallerClassLoaders(internalClassName);
        if (callerClassLoaders.isEmpty()) {
            return null;
        }
        ClassLoader selectedClassLoader = callerClassLoaders.get(0);
        int selectedDepth = getDepth(selectedClassLoader);
        for (int index = 1; index < callerClassLoaders.size(); index++) {
            ClassLoader candidateClassLoader = callerClassLoaders.get(index);
            int candidateDepth = getDepth(candidateClassLoader);
            if (candidateDepth > selectedDepth) {
                selectedClassLoader = candidateClassLoader;
                selectedDepth = candidateDepth;
            }
        }
        return selectedClassLoader;
    }

    private static int getDepth(ClassLoader classLoader) {
        int depth = 0;
        for (ClassLoader parent = classLoader.getParent(); parent != null; parent = parent.getParent()) {
            depth++;
        }
        return depth;
    }

    private static ProtectionDomain createProtectionDomain(Path classRoot, ClassLoader classLoader) {
        try {
            PermissionCollection permissions = new Permissions();
            return new ProtectionDomain(new CodeSource(classRoot.toUri().toURL(), (Certificate[]) null), permissions, classLoader, null);
        } catch (MalformedURLException exception) {
            throw new IllegalArgumentException(classRoot.toString(), exception);
        }
    }
}
