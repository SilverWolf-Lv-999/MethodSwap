package io.github.seraphina.methodswap.hotspot;

import io.github.seraphina.methodswap.utility.JdkAccessUtility;
import java.io.IOException;
import java.nio.file.Files;

public final class JVM {
    private static native JVM probeLayout(JVM[] target);
    public static native long methodChangeFlag();

    public static JVM getInstance() {
        return Holder.INSTANCE;
    }

    private static JVM initialize() {
        JVM instance = new JVM();
        try (var stream = JVM.class.getResourceAsStream("/native/windows-x86-64/methodswap_layout.dll")) {
            if (stream == null) throw new IllegalStateException("Missing HotSpot 17 layout library");
            var library = Files.createTempFile("methodswap-layout-", ".dll");
            library.toFile().deleteOnExit();
            Files.copy(stream, library, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            System.load(library.toString());
        } catch (IOException exception) {
            throw new IllegalStateException(exception);
        }
        JVM result = probeLayout(new JVM[]{instance});
        if (result != instance) {
            throw new IllegalStateException("The native JVM layout probe returned a different instance");
        }
        instance.requireValid();
        return instance;
    }

    private static final class Holder {
        private static final JVM INSTANCE = initialize();
    }

    public final long resolvedMethodNameVmtargetOffset;
    public final long methodConstMethodOffset;
    public final long methodVtableIndexOffset;
    public final int methodNonvirtualVtableIndex;

    public final long constMethodConstantsOffset;
    public final long constMethodCodeSizeOffset;
    public final long constMethodNameIndexOffset;
    public final long constMethodMethodIdnumOffset;
    public final long constMethodOriginalMethodIdnumOffset;
    public final long constMethodCodeOffset;

    public final long constantPoolLengthOffset;
    public final long constantPoolEntriesOffset;
    public final long constantPoolTagsOffset;
    public final long klassConstantsOffset;

    public final long metadataArrayLengthOffset;

    public final long metadataArrayElementsOffset;
    public final long metadataU1ArrayElementsOffset;

    public final long metadataU2ArrayElementsOffset;

    public final long javaArrayLengthOffset;

    public final long javaArrayElementsOffset;

    public final long shortArrayElementsOffset;

    public final long arrayLengthOffset;

    public final long arrayElementsOffset;

    public final long symbolLengthOffset;
    public final long symbolBodyOffset;

    public final long classKlassOffset;
    public final long objectKlassOffset;
    public final long klassJavaMirrorOffset;
    public final long klassSubklassOffset;
    public final long klassNextSiblingOffset;
    public final long klassNameOffset;
    public final long klassSuperOffset;
    public final long klassNextLinkOffset;
    public final long klassClassLoaderDataOffset;
    public final long klassVtableLenOffset;
    public final long klassAccessFlagsOffset;
    public final long klassLayoutHelperOffset;
    public final long instanceKlassNonstaticFieldSizeOffset;
    public final long instanceKlassStaticFieldSizeOffset;
    public final long instanceKlassNonstaticOopMapSizeOffset;
    public final long instanceKlassItableLenOffset;
    public final long instanceKlassInitStateOffset;
    public final long constantPoolHolderOffset;
    public final long constantPoolCacheOffset;
    public final long constantPoolResolvedKlassesOffset;
    public final long constantPoolCacheLengthOffset;
    public final long constantPoolCacheConstantPoolOffset;
    public final long constantPoolCacheResolvedReferencesOffset;
    public final long constantPoolCacheReferenceMapOffset;
    public final long constantPoolCacheEntrySize;
    public final long classLoaderDataClassLoaderOffset;
    public final long classLoaderDataKlassesOffset;
    public final long classLoaderDataDictionaryOffset;
    public final long classLoaderDataNextOffset;
    public final long classLoaderDataGraphHeadAddress;
    public final long dictionaryTableSizeOffset;
    public final long dictionaryBucketsOffset;
    public final long dictionaryBucketSize;
    public final long hashtableBucketEntryOffset;
    public final long basicHashtableEntryHashOffset;
    public final long basicHashtableEntryNextOffset;
    public final long dictionaryEntryLiteralOffset;
    public final long dictionaryEntryPdSetOffset;
    public final long methodCodeOffset;
    public final long methodAccessFlagsOffset;

    public final long directMethodHandleMemberOffset;
    public final long memberNameResolvedMethodOffset;
    public final long referenceSlotValueOffset;

    public final long narrowOopBase;
    public final int narrowOopShift;
    public final boolean compressedOops;

    public final long narrowKlassBase;
    public final int narrowKlassShift;
    public final boolean compressedKlasses;
    public final long klassWordSize;

    public final long vtableStartOffset;
    public final long methodsOffset;
    public final long fieldsOffset;
    public final long javaFieldsCountOffset;
    public final long classReflectionDataOffset;
    public final long metadataAddressPrefix;

    public final int fieldAccessFlagsOffset;
    public final int fieldNameIndexOffset;
    public final int fieldSignatureIndexOffset;
    public final int fieldLowPackedOffset;
    public final int fieldHighPackedOffset;
    public final int fieldSlots;

    public final int addressSize;
    public final boolean valid;
    public final String errorMessage;

    private JVM() {
        resolvedMethodNameVmtargetOffset = 0L;
        methodConstMethodOffset = 0L;
        methodVtableIndexOffset = 0L;
        methodNonvirtualVtableIndex = 0;
        constMethodConstantsOffset = 0L;
        constMethodCodeSizeOffset = 0L;
        constMethodNameIndexOffset = 0L;
        constMethodMethodIdnumOffset = 0L;
        constMethodOriginalMethodIdnumOffset = 0L;
        constMethodCodeOffset = 0L;
        constantPoolLengthOffset = 0L;
        constantPoolEntriesOffset = 0L;
        constantPoolTagsOffset = 0L;
        klassConstantsOffset = 0L;
        metadataArrayLengthOffset = 0L;
        metadataArrayElementsOffset = 0L;
        metadataU1ArrayElementsOffset = 0L;
        metadataU2ArrayElementsOffset = 0L;
        javaArrayLengthOffset = 0L;
        javaArrayElementsOffset = 0L;
        shortArrayElementsOffset = 0L;
        arrayLengthOffset = 0L;
        arrayElementsOffset = 0L;
        symbolLengthOffset = 0L;
        symbolBodyOffset = 0L;
        classKlassOffset = 0L;
        objectKlassOffset = 0L;
        klassJavaMirrorOffset = 0L;
        klassSubklassOffset = 0L;
        klassNextSiblingOffset = 0L;
        klassNameOffset = 0L;
        klassSuperOffset = 0L;
        klassNextLinkOffset = 0L;
        klassClassLoaderDataOffset = 0L;
        klassVtableLenOffset = 0L;
        klassAccessFlagsOffset = 0L;
        klassLayoutHelperOffset = 0L;
        instanceKlassNonstaticFieldSizeOffset = 0L;
        instanceKlassStaticFieldSizeOffset = 0L;
        instanceKlassNonstaticOopMapSizeOffset = 0L;
        instanceKlassItableLenOffset = 0L;
        instanceKlassInitStateOffset = 0L;
        constantPoolHolderOffset = 0L;
        constantPoolCacheOffset = 0L;
        constantPoolResolvedKlassesOffset = 0L;
        constantPoolCacheLengthOffset = 0L;
        constantPoolCacheConstantPoolOffset = 0L;
        constantPoolCacheResolvedReferencesOffset = 0L;
        constantPoolCacheReferenceMapOffset = 0L;
        constantPoolCacheEntrySize = 0L;
        classLoaderDataClassLoaderOffset = 0L;
        classLoaderDataKlassesOffset = 0L;
        classLoaderDataDictionaryOffset = 0L;
        classLoaderDataNextOffset = 0L;
        classLoaderDataGraphHeadAddress = 0L;
        dictionaryTableSizeOffset = 0L;
        dictionaryBucketsOffset = 0L;
        dictionaryBucketSize = 0L;
        hashtableBucketEntryOffset = 0L;
        basicHashtableEntryHashOffset = 0L;
        basicHashtableEntryNextOffset = 0L;
        dictionaryEntryLiteralOffset = 0L;
        dictionaryEntryPdSetOffset = 0L;
        methodCodeOffset = 0L;
        methodAccessFlagsOffset = 0L;
        directMethodHandleMemberOffset = 0L;
        memberNameResolvedMethodOffset = 0L;
        referenceSlotValueOffset = 0L;
        narrowOopBase = 0L;
        narrowOopShift = 0;
        compressedOops = false;
        narrowKlassBase = 0L;
        narrowKlassShift = 0;
        compressedKlasses = false;
        klassWordSize = 0L;
        vtableStartOffset = 0L;
        methodsOffset = 0L;
        fieldsOffset = 0L;
        javaFieldsCountOffset = 0L;
        classReflectionDataOffset = 0L;
        metadataAddressPrefix = 0L;
        fieldAccessFlagsOffset = 0;
        fieldNameIndexOffset = 0;
        fieldSignatureIndexOffset = 0;
        fieldLowPackedOffset = 0;
        fieldHighPackedOffset = 0;
        fieldSlots = 0;
        addressSize = 0;
        valid = false;
        errorMessage = null;
    }

    public boolean isValid() {
        return valid;
    }

    public void requireValid() {
        if (!valid) {
            throw new IllegalStateException(
                    errorMessage == null ? "The JVM layout snapshot is invalid" : errorMessage);
        }
    }

    private static int layoutProbe() {
        return 0;
    }

    private static int layoutProbeOne() {
        return 1;
    }

    private static Object layoutProbeNull() {
        return null;
    }

    private static int layoutProbeConstant() {
        return 42;
    }

    private static int layoutProbeShort() {
        return 300;
    }

    private static class KlassLayoutParent {
    }

    private static final class KlassLayoutChild extends KlassLayoutParent {
    }

    private static final class KlassLayoutSibling extends KlassLayoutParent {
    }

    private static class KlassSubklassRootOne {
    }

    private static final class KlassSubklassChildOne extends KlassSubklassRootOne {
    }

    private static class KlassSubklassRootTwo {
    }

    private static final class KlassSubklassChildTwo extends KlassSubklassRootTwo {
    }

    private static class KlassSiblingRootOne {
    }

    private static final class KlassSiblingChildOne extends KlassSiblingRootOne {
    }

    private static final class KlassSiblingChildTwo extends KlassSiblingRootOne {
    }

    private static class KlassSiblingRootTwo {
    }

    private static final class KlassSiblingChildThree extends KlassSiblingRootTwo {
    }

    private static final class KlassSiblingChildFour extends KlassSiblingRootTwo {
    }

    private static class VtableLayoutProbe {
        int first() {
            return 1;
        }

        int second() {
            return 2;
        }

        int third() {
            return 3;
        }
    }

    private static final class MethodTableLayoutProbe {
        static void first() {
        }

        static void second() {
        }

        static void third() {
        }
    }

    private static final class FieldTableLayoutProbe {
        private static int staticField;
        private long instanceLongField;
        private Object instanceObjectField;
    }

    private static final class FieldCountExtendedLayoutProbe {
        private static int staticField;
        private long instanceLongField;
        private Object instanceObjectField;
        private int extraInstanceIntField;
    }

    private static final class FieldCountStaticLayoutProbe {
        private static int staticIntField;
        private static long staticLongField;
        private static Object staticObjectField;
    }

    private static final class ReferenceSlot {
        private volatile Object value;
    }

    private static final class NativeProbe {
        private static final java.lang.invoke.VarHandle METHOD_SLOT = methodSlotHandle();
        private static final java.lang.invoke.MethodHandle INTERNAL_MEMBER_NAME =
                internalMemberNameHandle();
        private static final java.lang.invoke.VarHandle MEMBER_NAME_METHOD =
                memberNameMethodHandle();

        private static Object resolvedMethod(java.lang.reflect.Method method) throws Throwable {
            java.lang.invoke.MethodHandle direct =
                    JdkAccessUtility.getTrustedLookup().unreflect(method);
            Object memberName = INTERNAL_MEMBER_NAME.invoke(direct);
            return MEMBER_NAME_METHOD.get(memberName);
        }

        private static int methodSlot(java.lang.reflect.Method method) {
            return (int) METHOD_SLOT.get(method);
        }

        private static java.lang.invoke.VarHandle methodSlotHandle() {
            try {
                return JdkAccessUtility.getTrustedLookup().findVarHandle(
                        java.lang.reflect.Method.class, "slot", int.class);
            } catch (ReflectiveOperationException exception) {
                throw new IllegalStateException(
                        "Could not resolve java.lang.reflect.Method.slot", exception);
            }
        }

        private static java.lang.invoke.MethodHandle internalMemberNameHandle() {
            try {
                java.lang.reflect.Method method =
                        java.lang.invoke.MethodHandle.class.getDeclaredMethod("internalMemberName");
                return JdkAccessUtility.getTrustedLookup()
                        .unreflect(method)
                        .asType(java.lang.invoke.MethodType.methodType(
                                Object.class, java.lang.invoke.MethodHandle.class));
            } catch (ReflectiveOperationException exception) {
                throw new IllegalStateException(
                        "Could not resolve MethodHandle.internalMemberName", exception);
            }
        }

        private static java.lang.invoke.VarHandle memberNameMethodHandle() {
            try {
                Class<?> memberNameClass = Class.forName("java.lang.invoke.MemberName");
                java.lang.reflect.Field field = memberNameClass.getDeclaredField("method");
                return JdkAccessUtility.getTrustedLookup().findVarHandle(
                        memberNameClass, "method", field.getType());
            } catch (ReflectiveOperationException exception) {
                throw new IllegalStateException(
                        "Could not resolve MemberName.method", exception);
            }
        }
    }
}
