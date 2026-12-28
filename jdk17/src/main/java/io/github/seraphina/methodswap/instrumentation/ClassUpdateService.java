package io.github.seraphina.methodswap.instrumentation;

import io.github.seraphina.methodswap.utility.LoadedClassRegistryUtility;
import io.github.seraphina.methodswap.hotspot.MethodChangeService;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.lang.instrument.ClassDefinition;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.lang.instrument.UnmodifiableClassException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.ProtectionDomain;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

public final class ClassUpdateService {
    private static final System.Logger LOGGER = System.getLogger(ClassUpdateService.class.getName());
    private static ClassUpdateService classUpdateService;
    private final Instrumentation instrumentation;
    private final Map<Class<?>, byte[]> replacementBytecode = Collections.synchronizedMap(new WeakHashMap<>());
    private final ClassFileTransformer classFileTransformer;

    private ClassUpdateService(Instrumentation instrumentation) {
        this.instrumentation = instrumentation;
        this.classFileTransformer = new ClassFileTransformer() {
            @Override
            public byte[] transform(Module module, ClassLoader loader, String className, Class<?> classBeingRedefined, ProtectionDomain protectionDomain, byte[] classfileBuffer) {
                if (classBeingRedefined == null) {
                    LoadedClassRegistryUtility.record(loader, className, protectionDomain, classfileBuffer);
                    return null;
                }
                synchronized (replacementBytecode) {
                    return replacementBytecode.get(classBeingRedefined);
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

    public static synchronized void applyUpdates(Path manifestPath) throws IOException {
        ClassUpdateService service = classUpdateService;
        if (service == null || manifestPath == null) {
            throw new IllegalStateException("MethodSwap agent is not initialized");
        }
        int applied = 0;
        int skipped = 0;
        List<String> failures = new ArrayList<>();
        try (BufferedReader manifestReader = Files.newBufferedReader(manifestPath, StandardCharsets.UTF_8)) {
            String entry;
            while ((entry = manifestReader.readLine()) != null) {
                try {
                    String[] paths = entry.split("\t", 3);
                    Path classRoot = Path.of(new String(Base64.getUrlDecoder().decode(paths[0]), StandardCharsets.UTF_8));
                    Path relativeClassFile = Path.of(new String(Base64.getUrlDecoder().decode(paths[1]), StandardCharsets.UTF_8));
                    Path classFile = paths.length == 3
                            ? Path.of(new String(Base64.getUrlDecoder().decode(paths[2]), StandardCharsets.UTF_8))
                            : classRoot.resolve(relativeClassFile);
                    int count = service.apply(classRoot, relativeClassFile, classFile, failures);
                    applied += count;
                    if (count == 0) {
                        skipped++;
                    }
                } catch (IOException | RuntimeException | LinkageError exception) {
                    failures.add(exception.toString());
                }
            }
        } catch (IOException | RuntimeException exception) {
            failures.add(exception.toString());
        }
        List<String> response = new ArrayList<>();
        response.add("applied\t" + applied);
        response.add("skipped\t" + skipped);
        for (String failure : failures) {
            LOGGER.log(System.Logger.Level.ERROR, failure);
            response.add("error\t" + Base64.getUrlEncoder().encodeToString(failure.getBytes(StandardCharsets.UTF_8)));
        }
        Files.write(Path.of(manifestPath + "." + ProcessHandle.current().pid() + ".result"), response, StandardCharsets.UTF_8);
    }

    private int apply(Path classRoot, Path relativeClassFile, Path classFile, List<String> failures) throws IOException {
        String internalClassName = relativeClassFile.toString().replace(File.separatorChar, '/');
        internalClassName = internalClassName.substring(0, internalClassName.length() - ".class".length());
        if (internalClassName.equals("module-info")) {
            return 0;
        }
        int applied = 0;
        byte[] bytecode = Files.readAllBytes(classFile);
        Class<?> directCallerClass = AddedClassDefinitionService.defineForDirectCallerIfAbsent(classRoot, internalClassName, bytecode);
        if (directCallerClass != null) {
            LOGGER.log(System.Logger.Level.INFO, "Defined newly added class for direct caller: " + directCallerClass.getName() + " via " + directCallerClass.getClassLoader());
            return 1;
        }
        List<Class<?>> loadedClasses = LoadedClassRegistryUtility.findLoadedClasses(internalClassName, classRoot);
        if (loadedClasses.isEmpty()) {
            Class<?> definedClass = AddedClassDefinitionService.define(classRoot, internalClassName, bytecode);
            LOGGER.log(System.Logger.Level.INFO, "Defined newly added class: " + definedClass.getName() + " via " + definedClass.getClassLoader());
            return 1;
        }
        for (Class<?> loadedClass : loadedClasses) {
            if (!instrumentation.isModifiableClass(loadedClass)) {
                failures.add(loadedClass.getName() + ": class is not modifiable");
                continue;
            }
            byte[] previousBytecode;
            synchronized (replacementBytecode) {
                previousBytecode = replacementBytecode.put(loadedClass, bytecode);
            }
            try {
                try {
                    instrumentation.redefineClasses(new ClassDefinition(loadedClass, bytecode));
                } catch (UnsupportedOperationException failure) {
                    byte[] installed = MethodChangeService.apply(instrumentation, loadedClass, bytecode, previousBytecode, replacementBytecode, failure);
                    replacementBytecode.put(loadedClass, installed);
                }
                LoadedClassRegistryUtility.record(loadedClass.getClassLoader(), internalClassName, loadedClass.getProtectionDomain(), bytecode);
                applied++;
                LOGGER.log(System.Logger.Level.INFO, "Applied local class update: " + loadedClass.getName());
            } catch (MethodChangeService.PendingDeletion pending) {
                LoadedClassRegistryUtility.record(loadedClass.getClassLoader(), internalClassName, loadedClass.getProtectionDomain(), replacementBytecode.get(loadedClass));
                failures.add(loadedClass.getName() + ": " + pending.getMessage());
            } catch (IOException | ClassNotFoundException | UnmodifiableClassException | RuntimeException | LinkageError exception) {
                synchronized (replacementBytecode) {
                    if (previousBytecode == null) {
                        replacementBytecode.remove(loadedClass);
                    } else {
                        replacementBytecode.put(loadedClass, previousBytecode);
                    }
                }
                failures.add(loadedClass.getName() + ": " + exception);
            }
        }
        if (applied > 0) {
            JvmtiFrameService.popTopLambdaFrames(internalClassName);
            for (Class<?> callerClass : LoadedClassRegistryUtility.findDirectCallerClasses(internalClassName, classRoot)) {
                if (!loadedClasses.contains(callerClass)) {
                    JvmtiFrameService.popTopLambdaFrames(callerClass.getName().replace('.', '/'));
                }
            }
        }
        return applied;
    }
}
