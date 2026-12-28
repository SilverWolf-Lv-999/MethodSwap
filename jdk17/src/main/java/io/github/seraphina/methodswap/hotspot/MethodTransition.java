package io.github.seraphina.methodswap.hotspot;

import io.github.seraphina.methodswap.instrumentation.JvmtiFrameService;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.tree.ClassNode;

import java.lang.instrument.ClassDefinition;
import java.io.IOException;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.lang.instrument.UnmodifiableClassException;
import java.security.ProtectionDomain;
import java.util.Map;
import java.util.Set;

final class MethodTransition {
    static byte[] write(ClassNode node) {
        ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        return writer.toByteArray();
    }

    static byte[] switchLambda(Instrumentation instrumentation, Class<?> owner, byte[] previous,
                               Map<Class<?>, byte[]> replacements, ClassNode next, Set<String> removed,
                               byte[] installed, boolean additions, UnsupportedOperationException failure)
            throws UnmodifiableClassException, ClassNotFoundException, IOException {
        if (previous == null) {
            class Capture implements ClassFileTransformer {
                byte[] bytes;

                @Override
                public byte[] transform(ClassLoader loader, String name, Class<?> type, ProtectionDomain domain, byte[] data) {
                    if (type == owner) bytes = data.clone();
                    return null;
                }
            }
            Capture capture = new Capture();
            replacements.remove(owner);
            instrumentation.addTransformer(capture, true);
            try {
                instrumentation.retransformClasses(owner);
            } finally {
                instrumentation.removeTransformer(capture);
            }
            previous = capture.bytes;
        }
        ClassNode old = new ClassNode();
        new ClassReader(previous).accept(old, 0);
        int size = next.methods.size();
        for (var method : old.methods) {
            if (removed.contains(method.name + method.desc)) next.methods.add(method);
        }
        if (next.methods.size() != size + removed.size()) throw new IllegalStateException("Missing previous method bodies");
        byte[] bridge = write(next);
        next.methods.subList(size, next.methods.size()).clear();
        if (additions) {
            bridge = MethodChangeService.apply(instrumentation, owner, bridge, previous, replacements, failure, false);
        } else {
            replacements.put(owner, bridge);
            instrumentation.redefineClasses(new ClassDefinition(owner, bridge));
        }
        replacements.put(owner, bridge);
        try {
            if (JvmtiFrameService.popTopLambdaFrames(next.name, true) < 0) {
                throw new IllegalStateException("Could not switch all lambda frames before deleting " + removed);
            }
            return MethodChangeService.apply(instrumentation, owner, installed, bridge, replacements, failure, false);
        } catch (IOException | UnmodifiableClassException | ClassNotFoundException | RuntimeException | LinkageError exception) {
            if (additions) {
                replacements.put(owner, bridge);
                throw new MethodChangeService.PendingDeletion(removed, exception);
            }
            replacements.put(owner, previous);
            instrumentation.redefineClasses(new ClassDefinition(owner, previous));
            throw exception;
        }
    }
}
