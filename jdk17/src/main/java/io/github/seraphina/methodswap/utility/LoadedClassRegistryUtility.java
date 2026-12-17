package io.github.seraphina.methodswap.utility;

import java.lang.instrument.Instrumentation;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.security.ProtectionDomain;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

public final class LoadedClassRegistryUtility {
    private static final Map<ClassLoader, Map<String, Path>> LOADED_CLASSES_BY_LOADER = Collections.synchronizedMap(new WeakHashMap<>());

    public static void record(ClassLoader classLoader, String internalClassName, ProtectionDomain protectionDomain) {
        if (classLoader == null || internalClassName == null || protectionDomain == null || protectionDomain.getCodeSource() == null) {
            return;
        }
        try {
            Path codeSource = Path.of(protectionDomain.getCodeSource().getLocation().toURI()).toAbsolutePath().normalize();
            synchronized (LOADED_CLASSES_BY_LOADER) {
                LOADED_CLASSES_BY_LOADER.computeIfAbsent(classLoader, ignored -> new HashMap<>()).put(internalClassName, codeSource);
            }
        } catch (URISyntaxException | RuntimeException ignored) {
        }
    }

    public static void capture(Instrumentation instrumentation) {
        for (Class<?> loadedClass : instrumentation.getAllLoadedClasses()) {
            if (loadedClass.getClassLoader() != null && instrumentation.isModifiableClass(loadedClass)) {
                record(loadedClass.getClassLoader(), loadedClass.getName().replace('.', '/'), loadedClass.getProtectionDomain());
            }
        }
    }

    public static List<Class<?>> findLoadedClasses(String internalClassName, Path classRoot) {
        List<ClassLoader> classLoaders = new ArrayList<>();
        Path normalizedClassRoot = classRoot.toAbsolutePath().normalize();
        synchronized (LOADED_CLASSES_BY_LOADER) {
            for (Map.Entry<ClassLoader, Map<String, Path>> entry : LOADED_CLASSES_BY_LOADER.entrySet()) {
                if (normalizedClassRoot.equals(entry.getValue().get(internalClassName))) {
                    classLoaders.add(entry.getKey());
                }
            }
        }

        List<Class<?>> loadedClasses = new ArrayList<>();
        String className = internalClassName.replace('/', '.');
        for (ClassLoader classLoader : classLoaders) {
            try {
                Class<?> loadedClass = Class.forName(className, false, classLoader);
                if (loadedClass.getClassLoader() == classLoader) {
                    loadedClasses.add(loadedClass);
                }
            } catch (ClassNotFoundException ignored) {
            }
        }
        return loadedClasses;
    }
}
