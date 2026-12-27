package io.github.seraphina.methodswap.hotspot;

import io.github.seraphina.methodswap.utility.JdkAccessUtility;
import sun.misc.Unsafe;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

final class MethodTable {
    private static final Unsafe MEMORY = JdkAccessUtility.getUnsafe();
    private final JVM layout = JVM.getInstance();
    private final Class<?> owner;

    MethodTable(Class<?> owner) {
        this.owner = owner;
    }

    Map<String, Long> entries() throws IOException {
        long klass = MEMORY.getLong(owner, layout.classKlassOffset);
        long methods = MEMORY.getLong(klass + layout.methodsOffset);
        int count = MEMORY.getInt(methods + layout.metadataArrayLengthOffset);
        if (count < 0 || count > 65535) throw new IOException("Invalid HotSpot method count");
        Map<String, Long> entries = new HashMap<>();
        for (int i = 0; i < count; i++) {
            long method = MEMORY.getLong(methods + layout.metadataArrayElementsOffset + i * 8L);
            long metadata = MEMORY.getLong(method + layout.methodConstMethodOffset);
            long pool = MEMORY.getLong(metadata + layout.constMethodConstantsOffset);
            long index = metadata + layout.constMethodNameIndexOffset;
            String key = symbol(pool, index) + symbol(pool, index + 2);
            if (entries.put(key, method) != null) throw new IOException("Duplicate method " + key);
        }
        return entries;
    }

    private String symbol(long pool, long indexAddress) throws IOException {
        int index = Short.toUnsignedInt(MEMORY.getShort(indexAddress));
        if (index == 0 || index >= MEMORY.getInt(pool + layout.constantPoolLengthOffset)) {
            throw new IOException("Invalid HotSpot method symbol");
        }
        long symbol = MEMORY.getLong(pool + layout.constantPoolEntriesOffset + index * 8L);
        int size = Short.toUnsignedInt(MEMORY.getShort(symbol + layout.symbolLengthOffset));
        byte[] data = new byte[size + 2];
        data[0] = (byte) (size >>> 8);
        data[1] = (byte) size;
        MEMORY.copyMemory(null, symbol + layout.symbolBodyOffset, data, Unsafe.ARRAY_BYTE_BASE_OFFSET + 2L, size);
        return new DataInputStream(new ByteArrayInputStream(data)).readUTF();
    }

    int modifiers(long method) {
        return MEMORY.getIntVolatile(null, method + layout.methodAccessFlagsOffset) & 31;
    }

    boolean virtual(long method) {
        return MEMORY.getInt(method + layout.methodVtableIndexOffset) >= 0;
    }

    void setModifiers(long method, int modifiers) {
        long address = method + layout.methodAccessFlagsOffset;
        int flags;
        do {
            flags = MEMORY.getIntVolatile(null, address);
        } while (!MEMORY.compareAndSwapInt(null, address, flags, (flags & ~31) | (modifiers & 31)));
    }

    void invalidateReflection() {
        MEMORY.putObjectVolatile(owner, layout.classReflectionDataOffset, null);
    }
}
