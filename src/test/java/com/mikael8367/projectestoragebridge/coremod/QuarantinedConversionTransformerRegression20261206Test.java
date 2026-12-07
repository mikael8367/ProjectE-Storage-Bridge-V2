package com.mikael8367.projectestoragebridge.coremod;

import java.lang.reflect.Field;
import org.junit.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * Regression tests for the checked-in HEAD transformer only. These use compact,
 * synthetic SSN-shaped bytecode so they do not depend on loading SSN classes.
 */
public class QuarantinedConversionTransformerRegression20261206Test {

    private static final String CURSOR =
        "mrriegel/storagenetwork/network/InsertMessage$1";
    private static final String SHIFT_CLICK =
        "mrriegel/storagenetwork/gui/ContainerNetworkBase";
    private static final String TILE_MASTER =
        "mrriegel/storagenetwork/block/master/TileMaster";
    private static final String REQUEST =
        "mrriegel/storagenetwork/network/RequestMessage";
    private static final String MANUAL_HOOK =
        "com/mikael8367/projectestoragebridge/integration/ManualNetworkEmcHooks";
    private static final String VIRTUAL_HOOK =
        "com/mikael8367/projectestoragebridge/integration/VirtualKnowledgeNetworkHooks";
    private static final String ITEM_STACK = "net/minecraft/item/ItemStack";
    private static final String PLAYER = "net/minecraft/entity/player/EntityPlayerMP";
    private static final String ITEM_STACK_DESC = "L" + ITEM_STACK + ";";
    private static final String TILE_MASTER_DESC = "L" + TILE_MASTER + ";";

    @Test
    public void manualCursorAndShiftClickAreTransformedWhenConversionIsEnabled() throws Exception {
        assertTrue("The guarded production conversion gate must be enabled", conversionHooksEnabled());
        InsertMessageTransformer transformer = new InsertMessageTransformer();
        assertTransformedManualPath(transformer, CURSOR, syntheticManualInsert(CURSOR, true, 2), 2);
        assertTransformedManualPath(transformer, SHIFT_CLICK,
            syntheticManualInsert(SHIFT_CLICK, false, 1), 1);
    }

    @Test
    public void automatedUpdateImportsRemainsUnchangedWhileManualPlayerConversionIsEnabled() throws Exception {
        byte[] original = syntheticUpdateImportsWithoutOwner();
        InsertMessageTransformer transformer = new InsertMessageTransformer();
        byte[] transformed = transform(transformer, TILE_MASTER, original);

        // updateImports has no user/player local. It must remain native; only
        // cursor and player-inventory shift-click deposits are converted.
        assertSame(original, transformed);
        assertEquals(1, countCalls(transformed, TILE_MASTER, "insertStack"));
        assertEquals(0, countCalls(transformed, MANUAL_HOOK, "insertManualStack"));
        assertTrue("Manual conversion is enabled only for explicit player deposits",
            conversionHooksEnabled());
    }

    @Test
    public void virtualRequestHooksStillTransformSyntheticRequestMessage() {
        byte[] original = syntheticRequestMessage();
        byte[] transformed = transform(new InsertMessageTransformer(), REQUEST, original);

        assertNotSame("The virtual-stock hook must remain enabled", original, transformed);
        assertEquals(1, countCalls(transformed, VIRTUAL_HOOK, "appendKnownStacks"));
        assertEquals(1, countCalls(transformed, VIRTUAL_HOOK, "resolveVirtualRequest"));
        assertEquals("Virtual stock must not become the manual EMC conversion hook", 0,
            countCalls(transformed, MANUAL_HOOK, "insertManualStack"));

        int requestCalls = 0;
        int lastRequestIndex = -1;
        int appendIndex = -1;
        int resolveIndex = -1;
        int finalStackCheckIndex = -1;
        int getStacksIndex = -1;
        ClassNode node = readClass(transformed);
        for (Object methodObject : node.methods) {
            MethodNode method = (MethodNode) methodObject;
            AbstractInsnNode[] instructions = method.instructions.toArray();
            for (int i = 0; i < instructions.length; i++) {
                if (!(instructions[i] instanceof MethodInsnNode)) continue;
                MethodInsnNode call = (MethodInsnNode) instructions[i];
                if (TILE_MASTER.equals(call.owner) && "request".equals(call.name)) {
                    requestCalls++;
                    lastRequestIndex = i;
                }
                if (TILE_MASTER.equals(call.owner) && "getStacks".equals(call.name)) getStacksIndex = i;
                if (VIRTUAL_HOOK.equals(call.owner) && "appendKnownStacks".equals(call.name)) appendIndex = i;
                if (VIRTUAL_HOOK.equals(call.owner) && "resolveVirtualRequest".equals(call.name)) resolveIndex = i;
                if (ITEM_STACK.equals(call.owner) && "isEmpty".equals(call.name)) finalStackCheckIndex = i;
            }
        }
        assertEquals("Synthetic SSN packet has the two native extraction attempts", 2, requestCalls);
        assertTrue("Virtual resolution follows both native request attempts",
            requestCalls == 2 && resolveIndex > lastRequestIndex);
        assertTrue("Virtual resolution precedes SSN's final empty-stack check",
            resolveIndex < finalStackCheckIndex);
        assertTrue("Virtual stock is appended to the network list after getStacks",
            appendIndex > getStacksIndex);
    }

    private static void assertTransformedManualPath(InsertMessageTransformer transformer,
                                                      String internalName, byte[] original,
                                                      int expectedHookCalls) {
        byte[] transformed = transform(transformer, internalName, original);
        assertNotSame("Manual insertion must route through the guarded conversion hook for "
            + internalName, original, transformed);
        assertEquals(expectedHookCalls, countCalls(transformed, MANUAL_HOOK, "insertManualStack"));
        assertEquals(0, countCalls(transformed, TILE_MASTER, "insertStack"));
        assertSame("Manual insertion transformation must be idempotent",
            transformed, transform(transformer, internalName, transformed));
    }

    private static byte[] transform(InsertMessageTransformer transformer,
                                    String internalName, byte[] bytes) {
        String binaryName = internalName.replace('/', '.');
        return transformer.transform(binaryName, binaryName, bytes);
    }

    private static byte[] syntheticManualInsert(String owner, boolean cursor, int calls) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V1_6, Opcodes.ACC_PUBLIC, owner, null, "java/lang/Object", null);
        writer.visitField(Opcodes.ACC_PRIVATE, "tileMaster", TILE_MASTER_DESC, null, null).visitEnd();
        if (cursor) {
            writer.visitField(Opcodes.ACC_PRIVATE, "val$player", "L" + PLAYER + ";", null, null).visitEnd();
        }
        String methodName = cursor ? "run" : "transferStackInSlot";
        String methodDesc = cursor ? "()V"
            : "(Lnet/minecraft/entity/player/EntityPlayer;" + ITEM_STACK_DESC + ")I";
        org.objectweb.asm.MethodVisitor method = writer.visitMethod(
            Opcodes.ACC_PUBLIC, methodName, methodDesc, null, null);
        method.visitCode();
        for (int i = 0; i < calls; i++) {
            method.visitVarInsn(Opcodes.ALOAD, 0);
            method.visitFieldInsn(Opcodes.GETFIELD, owner, "tileMaster", TILE_MASTER_DESC);
            method.visitInsn(Opcodes.ACONST_NULL);
            method.visitInsn(Opcodes.ICONST_0);
            method.visitMethodInsn(Opcodes.INVOKEVIRTUAL, TILE_MASTER, "insertStack",
                "(" + ITEM_STACK_DESC + "Z)I", false);
            method.visitInsn(Opcodes.POP);
        }
        if (cursor) {
            method.visitInsn(Opcodes.RETURN);
        } else {
            method.visitInsn(Opcodes.ICONST_0);
            method.visitInsn(Opcodes.IRETURN);
        }
        method.visitMaxs(0, 0);
        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static byte[] syntheticUpdateImportsWithoutOwner() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V1_6, Opcodes.ACC_PUBLIC, TILE_MASTER, null, "java/lang/Object", null);
        org.objectweb.asm.MethodVisitor method = writer.visitMethod(
            Opcodes.ACC_PUBLIC, "updateImports", "()V", null, null);
        method.visitCode();
        method.visitVarInsn(Opcodes.ALOAD, 0);
        method.visitInsn(Opcodes.ACONST_NULL);
        method.visitInsn(Opcodes.ICONST_0);
        method.visitMethodInsn(Opcodes.INVOKEVIRTUAL, TILE_MASTER, "insertStack",
            "(" + ITEM_STACK_DESC + "Z)I", false);
        method.visitInsn(Opcodes.POP);
        method.visitInsn(Opcodes.RETURN);
        method.visitMaxs(0, 0);
        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static byte[] syntheticRequestMessage() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V1_6, Opcodes.ACC_PUBLIC, REQUEST, null, "java/lang/Object", null);
        writer.visitField(Opcodes.ACC_PUBLIC, "stack", ITEM_STACK_DESC, null, null).visitEnd();
        writer.visitField(Opcodes.ACC_PUBLIC, "mouseButton", "I", null, null).visitEnd();
        writer.visitField(Opcodes.ACC_PUBLIC, "ctrl", "Z", null, null).visitEnd();
        writer.visitField(Opcodes.ACC_PUBLIC, "shift", "Z", null, null).visitEnd();

        String descriptor = "(L" + PLAYER + ";" + TILE_MASTER_DESC + "L" + REQUEST + ";"
            + ITEM_STACK_DESC + ")V";
        org.objectweb.asm.MethodVisitor method = writer.visitMethod(
            Opcodes.ACC_PUBLIC, "process", descriptor, null, null);
        org.objectweb.asm.Label start = new org.objectweb.asm.Label();
        org.objectweb.asm.Label end = new org.objectweb.asm.Label();
        method.visitCode();
        method.visitLabel(start);
        method.visitInsn(Opcodes.ICONST_1);
        method.visitVarInsn(Opcodes.ISTORE, 5);
        method.visitVarInsn(Opcodes.ALOAD, 2);
        method.visitMethodInsn(Opcodes.INVOKEVIRTUAL, TILE_MASTER, "request",
            "()" + ITEM_STACK_DESC, false);
        method.visitVarInsn(Opcodes.ASTORE, 4);
        method.visitVarInsn(Opcodes.ALOAD, 2);
        method.visitMethodInsn(Opcodes.INVOKEVIRTUAL, TILE_MASTER, "request",
            "()" + ITEM_STACK_DESC, false);
        method.visitVarInsn(Opcodes.ASTORE, 4);
        method.visitVarInsn(Opcodes.ALOAD, 4);
        method.visitMethodInsn(Opcodes.INVOKEVIRTUAL, ITEM_STACK, "isEmpty", "()Z", false);
        method.visitInsn(Opcodes.POP);
        method.visitVarInsn(Opcodes.ALOAD, 2);
        method.visitMethodInsn(Opcodes.INVOKEVIRTUAL, TILE_MASTER, "getStacks",
            "()Ljava/util/List;", false);
        method.visitInsn(Opcodes.POP);
        method.visitInsn(Opcodes.RETURN);
        method.visitLabel(end);
        method.visitLocalVariable("this", "L" + REQUEST + ";", null, start, end, 0);
        method.visitLocalVariable("player", "L" + PLAYER + ";", null, start, end, 1);
        method.visitLocalVariable("tileMaster", TILE_MASTER_DESC, null, start, end, 2);
        method.visitLocalVariable("message", "L" + REQUEST + ";", null, start, end, 3);
        method.visitLocalVariable("stack", ITEM_STACK_DESC, null, start, end, 4);
        method.visitLocalVariable("sizeRequested", "I", null, start, end, 5);
        method.visitMaxs(0, 0);
        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static boolean conversionHooksEnabled() throws Exception {
        Class<?> hookClass = Class.forName(MANUAL_HOOK.replace('/', '.'));
        Field field = hookClass.getDeclaredField("CONVERSION_HOOKS_ENABLED");
        field.setAccessible(true);
        return field.getBoolean(null);
    }

    private static int countCalls(byte[] bytes, String owner, String name) {
        int count = 0;
        ClassNode node = readClass(bytes);
        for (Object methodObject : node.methods) {
            MethodNode method = (MethodNode) methodObject;
            for (AbstractInsnNode instruction = method.instructions.getFirst(); instruction != null;
                 instruction = instruction.getNext()) {
                if (instruction instanceof MethodInsnNode) {
                    MethodInsnNode call = (MethodInsnNode) instruction;
                    if (owner.equals(call.owner) && name.equals(call.name)) count++;
                }
            }
        }
        return count;
    }

    private static ClassNode readClass(byte[] bytes) {
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, ClassReader.EXPAND_FRAMES);
        return node;
    }
}
