package io.github.seraphina.methodswap.utility;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.HashSet;
import java.util.Set;

public final class ClassFileReferenceUtility {
    public static Set<String> findDirectMethodOwnerNames(byte[] bytecode) {
        if (bytecode == null) {
            return Set.of();
        }
        try (DataInputStream input = new DataInputStream(new ByteArrayInputStream(bytecode))) {
            if (input.readInt() != 0xCAFEBABE) {
                return Set.of();
            }
            input.readUnsignedShort();
            input.readUnsignedShort();
            int constantPoolCount = input.readUnsignedShort();
            int[] tags = new int[constantPoolCount];
            Object[] values = new Object[constantPoolCount];
            for (int index = 1; index < constantPoolCount; index++) {
                int tag = input.readUnsignedByte();
                tags[index] = tag;
                switch (tag) {
                    case 1 -> values[index] = input.readUTF();
                    case 3, 4 -> input.skipBytes(4);
                    case 5, 6 -> {
                        input.skipBytes(8);
                        index++;
                    }
                    case 7, 8, 16, 19, 20 -> values[index] = input.readUnsignedShort();
                    case 9, 10, 11, 12, 17, 18 -> values[index] = new int[]{input.readUnsignedShort(), input.readUnsignedShort()};
                    case 15 -> {
                        input.readUnsignedByte();
                        input.readUnsignedShort();
                    }
                    default -> {
                        return Set.of();
                    }
                }
            }
            Set<String> ownerNames = new HashSet<>();
            for (int index = 1; index < constantPoolCount; index++) {
                if (tags[index] != 10 && tags[index] != 11) {
                    continue;
                }
                int classIndex = ((int[]) values[index])[0];
                if (classIndex <= 0 || classIndex >= constantPoolCount || tags[classIndex] != 7) {
                    continue;
                }
                int nameIndex = (int) values[classIndex];
                if (nameIndex > 0 && nameIndex < constantPoolCount && tags[nameIndex] == 1) {
                    ownerNames.add((String) values[nameIndex]);
                }
            }
            return Set.copyOf(ownerNames);
        } catch (IOException | RuntimeException exception) {
            return Set.of();
        }
    }
}
