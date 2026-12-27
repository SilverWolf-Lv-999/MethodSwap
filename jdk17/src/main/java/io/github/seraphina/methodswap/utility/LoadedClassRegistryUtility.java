package io.github.seraphina.methodswap.utility;

import java.lang.instrument.Instrumentation;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.security.ProtectionDomain;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

public final class LoadedClassRegistryUtility {
    private static final Map<ClassLoader, Map<String, LoadedClassRecord>> LOADED_CLASSES_BY_LOADER = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<String, List<DirectCallerRecord>> DIRECT_CALLERS_BY_TARGET = Collections.synchronizedMap(new HashMap<>());

    public static void record(ClassLoader classLoader, String internalClassName, ProtectionDomain protectionDomain) {
        record(classLoader, internalClassName, protectionDomain, null);
    }

    public static void record(ClassLoader classLoader, String internalClassName, ProtectionDomain protectionDomain, byte[] classfileBuffer) {
        if (classLoader == null || internalClassName == null || protectionDomain == null || protectionDomain.getCodeSource() == null) {
            return;
        }
        try {
            Path codeSource = Path.of(protectionDomain.getCodeSource().getLocation().toURI()).toAbsolutePath().normalize();
            Set<String> directMethodOwnerNames = ClassFileReferenceUtility.findDirectMethodOwnerNames(classfileBuffer);
            synchronized (LOADED_CLASSES_BY_LOADER) {
                Map<String, LoadedClassRecord> classes = LOADED_CLASSES_BY_LOADER.computeIfAbsent(classLoader, ignored -> new HashMap<>());
                LoadedClassRecord previousRecord = classes.put(internalClassName, new LoadedClassRecord(codeSource, directMethodOwnerNames));
                if (previousRecord != null) {
                    removeDirectCallerRecords(classLoader, internalClassName, previousRecord.directMethodOwnerNames());
                }
                for (String directMethodOwnerName : directMethodOwnerNames) {
                    DIRECT_CALLERS_BY_TARGET.computeIfAbsent(directMethodOwnerName, ignored -> new ArrayList<>())
                            .add(new DirectCallerRecord(new WeakReference<>(classLoader), internalClassName));
                }
            }
        } catch (URISyntaxException | RuntimeException ignored) {
        }
    }

    public static void capture(Instrumentation instrumentation) {
        for (Class<?> loadedClass : instrumentation.getAllLoadedClasses()) {
            if (loadedClass.getClassLoader() != null) {
                record(loadedClass.getClassLoader(), loadedClass.getName().replace('.', '/'), loadedClass.getProtectionDomain(), readClassfileBuffer(loadedClass));
            }
        }
    }

    public static List<Class<?>> findLoadedClasses(String internalClassName, Path classRoot) {
        List<ClassLoader> classLoaders = new ArrayList<>();
        Path normalizedClassRoot = classRoot.toAbsolutePath().normalize();
        synchronized (LOADED_CLASSES_BY_LOADER) {
            for (Map.Entry<ClassLoader, Map<String, LoadedClassRecord>> entry : LOADED_CLASSES_BY_LOADER.entrySet()) {
                LoadedClassRecord record = entry.getValue().get(internalClassName);
                if (record != null && normalizedClassRoot.equals(record.codeSource())) {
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

    public static List<ClassLoader> findDirectCallerClassLoaders(String internalClassName) {
        List<ClassLoader> classLoaders = new ArrayList<>();
        Map<ClassLoader, Boolean> seenClassLoaders = new IdentityHashMap<>();
        synchronized (LOADED_CLASSES_BY_LOADER) {
            List<DirectCallerRecord> callerRecords = DIRECT_CALLERS_BY_TARGET.get(internalClassName);
            if (callerRecords == null) {
                return classLoaders;
            }
            callerRecords.removeIf(callerRecord -> {
                ClassLoader classLoader = callerRecord.classLoader().get();
                if (classLoader == null) {
                    return true;
                }
                Map<String, LoadedClassRecord> classes = LOADED_CLASSES_BY_LOADER.get(classLoader);
                if (classes == null || !classes.containsKey(callerRecord.internalClassName())) {
                    return true;
                }
                if (seenClassLoaders.put(classLoader, Boolean.TRUE) == null) {
                    classLoaders.add(classLoader);
                }
                return false;
            });
            if (callerRecords.isEmpty()) {
                DIRECT_CALLERS_BY_TARGET.remove(internalClassName);
            }
        }
        return classLoaders;
    }

    public static List<Class<?>> findDirectCallerClasses(String internalClassName, Path classRoot) {
        List<Map.Entry<ClassLoader, String>> callerEntries = new ArrayList<>();
        Path normalizedClassRoot = classRoot.toAbsolutePath().normalize();
        synchronized (LOADED_CLASSES_BY_LOADER) {
            List<DirectCallerRecord> callerRecords = DIRECT_CALLERS_BY_TARGET.get(internalClassName);
            if (callerRecords == null) {
                return List.of();
            }
            for (DirectCallerRecord callerRecord : callerRecords) {
                ClassLoader classLoader = callerRecord.classLoader().get();
                if (classLoader == null) {
                    continue;
                }
                Map<String, LoadedClassRecord> classes = LOADED_CLASSES_BY_LOADER.get(classLoader);
                LoadedClassRecord callerClass = classes == null ? null : classes.get(callerRecord.internalClassName());
                if (callerClass != null && normalizedClassRoot.equals(callerClass.codeSource())) {
                    callerEntries.add(Map.entry(classLoader, callerRecord.internalClassName()));
                }
            }
        }
        List<Class<?>> callerClasses = new ArrayList<>();
        Map<Class<?>, Boolean> seenClasses = new IdentityHashMap<>();
        for (Map.Entry<ClassLoader, String> callerEntry : callerEntries) {
            try {
                Class<?> callerClass = Class.forName(callerEntry.getValue().replace('/', '.'), false, callerEntry.getKey());
                if (callerClass.getClassLoader() == callerEntry.getKey() && seenClasses.put(callerClass, Boolean.TRUE) == null) {
                    callerClasses.add(callerClass);
                }
            } catch (ClassNotFoundException ignored) {
            }
        }
        return callerClasses;
    }

    private static byte[] readClassfileBuffer(Class<?> loadedClass) {
        String resourceName = loadedClass.getName().replace('.', '/') + ".class";
        ClassLoader classLoader = loadedClass.getClassLoader();
        try (var input = classLoader.getResourceAsStream(resourceName)) {
            return input == null ? null : input.readAllBytes();
        } catch (IOException | RuntimeException exception) {
            return null;
        }
    }

    private static void removeDirectCallerRecords(ClassLoader classLoader, String internalClassName, Set<String> directMethodOwnerNames) {
        for (String directMethodOwnerName : directMethodOwnerNames) {
            List<DirectCallerRecord> callerRecords = DIRECT_CALLERS_BY_TARGET.get(directMethodOwnerName);
            if (callerRecords == null) {
                continue;
            }
            callerRecords.removeIf(callerRecord -> callerRecord.classLoader().get() == classLoader
                    && callerRecord.internalClassName().equals(internalClassName));
            if (callerRecords.isEmpty()) {
                DIRECT_CALLERS_BY_TARGET.remove(directMethodOwnerName);
            }
        }
    }

    private record LoadedClassRecord(Path codeSource, Set<String> directMethodOwnerNames) {
    }

    private record DirectCallerRecord(WeakReference<ClassLoader> classLoader, String internalClassName) {
    }
}
