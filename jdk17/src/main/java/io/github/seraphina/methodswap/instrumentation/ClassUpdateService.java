package io.github.seraphina.methodswap.instrumentation;

import io.github.seraphina.methodswap.utility.LoadedClassRegistryUtility;

import java.io.File;
import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.lang.instrument.UnmodifiableClassException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.security.ProtectionDomain;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

public final class ClassUpdateService {
    private static final System.Logger LOGGER = System.getLogger(ClassUpdateService.class.getName());
    private static ClassUpdateService classUpdateService;
    private final Instrumentation instrumentation;
    private final Map<Class<?>, byte[]> pendingBytecode = Collections.synchronizedMap(new WeakHashMap<>());
    private final ClassFileTransformer classFileTransformer;

    private ClassUpdateService(Instrumentation instrumentation) {
        this.instrumentation = instrumentation;
        this.classFileTransformer = new ClassFileTransformer() {
            @Override
            public byte[] transform(Module module, ClassLoader loader, String className, Class<?> classBeingRedefined, ProtectionDomain protectionDomain, byte[] classfileBuffer) {
                if (classBeingRedefined == null) {
                    LoadedClassRegistryUtility.record(loader, className, protectionDomain);
                    return null;
                }
                synchronized (pendingBytecode) {
                    return pendingBytecode.remove(classBeingRedefined);
                }
            }
        };
    }

    public static synchronized void install(Instrumentation instrumentation, boolean captureExistingClasses) {
        if (classUpdateService != null) {
            return;
        }
        ClassUpdateService service = new ClassUpdateService(instrumentation);
        instrumentation.addTransformer(service.classFileTransformer, true);
        InstrumentationStorage.install(instrumentation);
        if (captureExistingClasses) {
            LoadedClassRegistryUtility.capture(instrumentation);
        }
        classUpdateService = service;
    }

    public static void applyUpdates(Path manifestPath) {
        ClassUpdateService service = classUpdateService;
        if (service == null || manifestPath == null) {
            return;
        }
        try (BufferedReader manifestReader = Files.newBufferedReader(manifestPath, StandardCharsets.UTF_8)) {
            String entry;
            while ((entry = manifestReader.readLine()) != null) {
                String[] paths = entry.split("\\t", 2);
                Path classRoot = Path.of(new String(Base64.getUrlDecoder().decode(paths[0]), StandardCharsets.UTF_8));
                Path relativeClassFile = Path.of(new String(Base64.getUrlDecoder().decode(paths[1]), StandardCharsets.UTF_8));
                service.apply(classRoot, classRoot.resolve(relativeClassFile));
            }
        } catch (IOException | RuntimeException exception) {
            LOGGER.log(System.Logger.Level.ERROR, "Unable to read class update manifest " + manifestPath, exception);
        }
    }

    private void apply(Path classRoot, Path classFile) {
        try {
            Path relativeClassFile = classRoot.relativize(classFile);
            String internalClassName = relativeClassFile.toString().replace(File.separatorChar, '/');
            internalClassName = internalClassName.substring(0, internalClassName.length() - ".class".length());
            if (internalClassName.equals("module-info")) {
                return;
            }
            byte[] bytecode = Files.readAllBytes(classFile);
            for (Class<?> loadedClass : LoadedClassRegistryUtility.findLoadedClasses(internalClassName, classRoot)) {
                if (!instrumentation.isModifiableClass(loadedClass)) {
                    continue;
                }
                synchronized (pendingBytecode) {
                    pendingBytecode.put(loadedClass, bytecode);
                }
                try {
                    instrumentation.retransformClasses(loadedClass);
                    LOGGER.log(System.Logger.Level.INFO, "Applied local class update: " + loadedClass.getName());
                } catch (UnmodifiableClassException | RuntimeException | LinkageError exception) {
                    synchronized (pendingBytecode) {
                        pendingBytecode.remove(loadedClass);
                    }
                    LOGGER.log(System.Logger.Level.ERROR, "Unable to apply local class update: " + loadedClass.getName(), exception);
                }
            }
        } catch (IOException exception) {
            LOGGER.log(System.Logger.Level.ERROR, "Unable to read local class update " + classFile, exception);
        }
    }
}
