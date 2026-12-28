package io.github.seraphina.methodswap.hotspot;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;
import io.github.seraphina.methodswap.utility.JdkAccessUtility;

import java.io.IOException;
import java.lang.instrument.ClassDefinition;
import java.lang.instrument.Instrumentation;
import java.lang.instrument.UnmodifiableClassException;
import java.lang.reflect.Modifier;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.HashSet;
import java.util.WeakHashMap;

public final class MethodChangeService {
    public static final class PendingDeletion extends IllegalStateException {
        PendingDeletion(Set<String> removed, Throwable cause) {
            super("Both method versions retained; retry deletion of " + removed + ": " + cause, cause);
        }
    }

    private static final Map<Class<?>, Set<String>> NON_VIRTUAL_ADDITIONS = new WeakHashMap<>();

    public static synchronized byte[] apply(Instrumentation instrumentation, Class<?> owner, byte[] bytecode, byte[] previousBytes,
                               Map<Class<?>, byte[]> replacements, UnsupportedOperationException failure)
            throws IOException, ClassNotFoundException, UnmodifiableClassException {
        return apply(instrumentation, owner, bytecode, previousBytes, replacements, failure, true);
    }

    static byte[] apply(Instrumentation instrumentation, Class<?> owner, byte[] bytecode, byte[] previousBytes,
                        Map<Class<?>, byte[]> replacements, UnsupportedOperationException failure, boolean transition)
            throws IOException, ClassNotFoundException, UnmodifiableClassException {
        if (Runtime.version().feature() != 17 || !System.getProperty("os.name").startsWith("Windows")
                || !System.getProperty("os.arch").equals("amd64") || owner.isInterface()
                || !System.getProperty("java.vm.name").contains("Server VM")
                || (!String.valueOf(failure.getMessage()).contains("method") && !NON_VIRTUAL_ADDITIONS.containsKey(owner))) throw failure;
        MethodTable table = new MethodTable(owner);
        var current = table.entries();
        ClassNode next = new ClassNode();
        new ClassReader(bytecode).accept(next, 0);
        Map<String, Integer> removed = new HashMap<>();
        Map<String, Integer> added = new HashMap<>();
        Set<String> keys = new HashSet<>();
        Set<String> nonVirtual = new HashSet<>(NON_VIRTUAL_ADDITIONS.getOrDefault(owner, Set.of()));
        boolean normalized = false;
        for (var method : next.methods) {
            String key = method.name + method.desc;
            keys.add(key);
            if (current.containsKey(key)) {
                if (nonVirtual.contains(key) && !Modifier.isFinal(method.access)) {
                    method.access |= Modifier.FINAL;
                    normalized = true;
                }
                continue;
            }
            if (key.startsWith("<") || Modifier.isNative(method.access) || Modifier.isAbstract(method.access)) {
                throw new UnsupportedOperationException("Cannot add constructor, initializer, native or abstract method: " + key);
            }
            if (!Modifier.isStatic(method.access)) {
                method.access |= Modifier.FINAL;
                nonVirtual.add(key);
            }
            added.put(key, method.access);
        }
        nonVirtual.retainAll(keys);
        for (var entry : current.entrySet()) {
            String key = entry.getKey();
            if (keys.contains(key)) continue;
            if (key.startsWith("<") || table.virtual(entry.getValue())) {
                throw new UnsupportedOperationException("Cannot remove constructor, initializer or vtable method: " + key);
            }
            removed.put(key, table.modifiers(entry.getValue()));
        }
        if (removed.isEmpty() && added.isEmpty() && !normalized) throw failure;
        byte[] installed = MethodTransition.write(next);
        if (transition && !removed.isEmpty() && current.keySet().stream().anyMatch(key -> key.startsWith("lambda$"))) {
            if (removed.keySet().stream().anyMatch(key -> key.startsWith("lambda$"))) {
                throw new UnsupportedOperationException("Cannot delete a lambda implementation while its call site may still be active");
            }
            return MethodTransition.switchLambda(instrumentation, owner, previousBytes, replacements, next,
                    removed.keySet(), installed, !added.isEmpty(), failure);
        }
        for (var method : next.methods) {
            if (added.containsKey(method.name + method.desc)) method.access = (method.access & ~7) | Modifier.PRIVATE;
        }
        byte[] staged = added.isEmpty() ? installed : MethodTransition.write(next);
        long flag = JVM.methodChangeFlag();
        if (flag == 0) throw new UnsupportedOperationException("Missing HotSpot method change flag", failure);
        var memory = JdkAccessUtility.getUnsafe();
        byte previous = memory.getByteVolatile(null, flag);
        boolean committed = false;
        replacements.put(owner, staged);
        try {
            removed.forEach((key, flags) -> table.setModifiers(current.get(key),
                    Modifier.PRIVATE | (Modifier.isStatic(flags) ? Modifier.STATIC : Modifier.FINAL)));
            memory.putByteVolatile(null, flag, (byte) 1);
            instrumentation.redefineClasses(new ClassDefinition(owner, staged));
            committed = true;
        } finally {
            memory.putByteVolatile(null, flag, previous);
            if (!committed) {
                removed.forEach((key, flags) -> table.setModifiers(current.get(key), flags));
            }
            table.invalidateReflection();
        }
        if (nonVirtual.isEmpty()) NON_VIRTUAL_ADDITIONS.remove(owner);
        else NON_VIRTUAL_ADDITIONS.put(owner, nonVirtual);
        var updated = table.entries();
        for (var entry : added.entrySet()) {
            table.setModifiers(updated.get(entry.getKey()), entry.getValue());
        }
        table.invalidateReflection();
        if (!updated.keySet().equals(keys)) throw new IOException("HotSpot method set mismatch");
        return installed;
    }
}
