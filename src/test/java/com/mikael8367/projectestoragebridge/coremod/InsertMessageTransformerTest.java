package com.mikael8367.projectestoragebridge.coremod;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;

public class InsertMessageTransformerTest {

    private static final String CURSOR_TARGET =
        "mrriegel/storagenetwork/network/InsertMessage$1";
    private static final String SHIFT_CLICK_TARGET =
        "mrriegel/storagenetwork/gui/ContainerNetworkBase";
    private static final String REQUEST_TARGET =
        "mrriegel/storagenetwork/network/RequestMessage";
    private static final String TILE_MASTER =
        "mrriegel/storagenetwork/block/master/TileMaster";
    private static final String PLAYER_DESC =
        "Lnet/minecraft/entity/player/EntityPlayerMP;";
    private static final String ENTITY_PLAYER_DESC =
        "Lnet/minecraft/entity/player/EntityPlayer;";
    private static final String ITEM_STACK_DESC =
        "Lnet/minecraft/item/ItemStack;";
    private static final String HOOK_OWNER =
        "com/mikael8367/projectestoragebridge/integration/ManualNetworkEmcHooks";
    private static final String VIRTUAL_HOOK_OWNER =
        "com/mikael8367/projectestoragebridge/integration/VirtualKnowledgeNetworkHooks";

    @Test
    public void transformsTheActualSimpleStorageNetworkRequestHandler() throws Exception {
        byte[] original = readDependencyClass(REQUEST_TARGET + ".class");
        byte[] transformed = new InsertMessageTransformer().transform(
            REQUEST_TARGET.replace('/', '.'), REQUEST_TARGET.replace('/', '.'), original
        );

        assertNotSame("The pinned SSN RequestMessage bytecode must match the expected 1.12.2 layout",
            original, transformed);
        ClassNode node = new ClassNode();
        new ClassReader(transformed).accept(node, 0);
        int append = 0;
        int resolve = 0;
        boolean masterArgumentPresent = false;
        int lastPhysicalRequestIndex = -1;
        int resolveIndex = -1;
        int finalEmptyCheckIndex = -1;
        int refreshListIndex = -1;
        for (Object methodObject : node.methods) {
            MethodNode method = (MethodNode) methodObject;
            AbstractInsnNode[] instructions = method.instructions.toArray();
            for (int index = 0; index < instructions.length; index++) {
                AbstractInsnNode instruction = instructions[index];
                if (instruction instanceof MethodInsnNode) {
                    MethodInsnNode call = (MethodInsnNode) instruction;
                    if (TILE_MASTER.equals(call.owner) && "request".equals(call.name)) {
                        lastPhysicalRequestIndex = index;
                    }
                    if (TILE_MASTER.equals(call.owner) && "getStacks".equals(call.name)) {
                        refreshListIndex = index;
                    }
                    if ("net/minecraft/item/ItemStack".equals(call.owner)
                        && "isEmpty".equals(call.name) && "()Z".equals(call.desc)
                        && (refreshListIndex < 0 || index < refreshListIndex)) {
                        finalEmptyCheckIndex = index;
                    }
                    if (VIRTUAL_HOOK_OWNER.equals(call.owner) && "appendKnownStacks".equals(call.name)) append++;
                    if (VIRTUAL_HOOK_OWNER.equals(call.owner) && "resolveVirtualRequest".equals(call.name)) {
                        resolve++;
                        resolveIndex = index;
                    }
                    if (VIRTUAL_HOOK_OWNER.equals(call.owner)
                        && "appendKnownStacks".equals(call.name)
                        && call.desc.contains("Lmrriegel/storagenetwork/block/master/TileMaster;")) {
                        masterArgumentPresent = true;
                    }
                }
            }
        }
        assertEquals(1, append);
        assertEquals(1, resolve);
        org.junit.Assert.assertTrue("virtual stock hook must be scoped to the active SSN master", masterArgumentPresent);
        org.junit.Assert.assertTrue("resolver must run after both physical request attempts",
            lastPhysicalRequestIndex < resolveIndex);
        org.junit.Assert.assertTrue("resolver must run before the final SSN delivery check",
            resolveIndex < finalEmptyCheckIndex);
        org.junit.Assert.assertTrue("resolver must run before the network refresh list is built",
            finalEmptyCheckIndex < refreshListIndex);
    }

    @Test
    public void requestMessageVirtualHooksAreIdempotent() throws Exception {
        byte[] original = readDependencyClass(REQUEST_TARGET + ".class");
        InsertMessageTransformer transformer = new InsertMessageTransformer();

        byte[] transformed = transformer.transform(
            REQUEST_TARGET.replace('/', '.'), REQUEST_TARGET.replace('/', '.'), original
        );
        assertNotSame(original, transformed);

        byte[] transformedAgain = transformer.transform(
            REQUEST_TARGET.replace('/', '.'), REQUEST_TARGET.replace('/', '.'), transformed
        );
        assertSame(transformed, transformedAgain);
    }

    @Test
    public void transformsBothLeftAndRightClickInsertionPaths() {
        byte[] original = createCursorInsertClass(2);
        byte[] transformed = new InsertMessageTransformer().transform(
            CURSOR_TARGET.replace('/', '.'), CURSOR_TARGET.replace('/', '.'), original
        );

        assertNotSame(original, transformed);
        assertHookCount(transformed, 2, "run");
    }

    @Test
    public void transformsTheActualSimpleStorageNetworkCursorHandler() throws Exception {
        byte[] original = readDependencyClass(CURSOR_TARGET + ".class");
        byte[] transformed = new InsertMessageTransformer().transform(
            CURSOR_TARGET.replace('/', '.'), CURSOR_TARGET.replace('/', '.'), original
        );

        assertNotSame("The pinned SSN cursor bytecode must match the expected structure", original, transformed);
        assertHookCount(transformed, 2, "run");
    }

    @Test
    public void transformsTheActualSimpleStorageNetworkShiftClickHandler() throws Exception {
        byte[] original = readDependencyClass(SHIFT_CLICK_TARGET + ".class");
        byte[] transformed = new InsertMessageTransformer().transform(
            SHIFT_CLICK_TARGET.replace('/', '.'), SHIFT_CLICK_TARGET.replace('/', '.'), original
        );

        assertNotSame("The pinned SSN ContainerNetworkBase bytecode must match the expected structure",
            original, transformed);
        assertHookCount(transformed, 1, null);
    }

    @Test
    public void transformsSyntheticShiftClickAndKeepsPlayerArgument() {
        byte[] original = createShiftClickClass(1);
        byte[] transformed = new InsertMessageTransformer().transform(
            SHIFT_CLICK_TARGET.replace('/', '.'), SHIFT_CLICK_TARGET.replace('/', '.'), original
        );

        assertNotSame(original, transformed);
        assertHookCount(transformed, 1, null);
        assertHookDescriptorContains(transformed, ENTITY_PLAYER_DESC);
    }

    @Test
    public void doesNotTransformEitherTargetClassTwice() {
        byte[] cursor = new InsertMessageTransformer().transform(
            CURSOR_TARGET.replace('/', '.'), CURSOR_TARGET.replace('/', '.'), createCursorInsertClass(2)
        );
        assertSame(cursor, new InsertMessageTransformer().transform(
            CURSOR_TARGET.replace('/', '.'), CURSOR_TARGET.replace('/', '.'), cursor
        ));

        byte[] shift = new InsertMessageTransformer().transform(
            SHIFT_CLICK_TARGET.replace('/', '.'), SHIFT_CLICK_TARGET.replace('/', '.'), createShiftClickClass(1)
        );
        assertSame(shift, new InsertMessageTransformer().transform(
            SHIFT_CLICK_TARGET.replace('/', '.'), SHIFT_CLICK_TARGET.replace('/', '.'), shift
        ));
    }

    @Test
    public void failsClosedWhenCursorBytecodeHasOnlyOneInsertionCall() {
        byte[] original = createCursorInsertClass(1);
        byte[] transformed = new InsertMessageTransformer().transform(
            CURSOR_TARGET.replace('/', '.'), CURSOR_TARGET.replace('/', '.'), original
        );
        assertSame(original, transformed);
    }

    @Test
    public void failsClosedWhenCapturedPlayerFieldIsStatic() {
        byte[] original = createCursorInsertClass(2, true);
        byte[] transformed = new InsertMessageTransformer().transform(
            CURSOR_TARGET.replace('/', '.'), CURSOR_TARGET.replace('/', '.'), original
        );

        // The injected GETFIELD assumes a per-handler capture. Using GETFIELD on
        // a static field would produce invalid bytecode and can fail class loading.
        assertSame(original, transformed);
    }

    @Test
    public void failsClosedWhenShiftClickHasUnexpectedNumberOfInsertions() {
        byte[] original = createShiftClickClass(2);
        byte[] transformed = new InsertMessageTransformer().transform(
            SHIFT_CLICK_TARGET.replace('/', '.'), SHIFT_CLICK_TARGET.replace('/', '.'), original
        );
        assertSame(original, transformed);
    }

    private static byte[] readDependencyClass(String resourceName) throws Exception {
        InputStream input = Thread.currentThread().getContextClassLoader()
            .getResourceAsStream(resourceName);
        assertNotNull("Required Simple Storage Network class must be on the test classpath: " + resourceName, input);

        try (InputStream in = input; ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int read;
            while ((read = in.read(buffer)) != -1) {
                output.write(buffer, 0, read);
            }
            return output.toByteArray();
        }
    }

    private static void assertHookCount(byte[] bytes, int expected, String methodName) {
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, 0);

        int hookCalls = 0;
        int originalCalls = 0;
        for (Object methodObject : node.methods) {
            MethodNode method = (MethodNode) methodObject;
            if (methodName != null && !methodName.equals(method.name)) {
                continue;
            }

            for (AbstractInsnNode instruction : method.instructions.toArray()) {
                if (!(instruction instanceof MethodInsnNode)) {
                    continue;
                }
                MethodInsnNode call = (MethodInsnNode) instruction;
                if (HOOK_OWNER.equals(call.owner) && "insertManualStack".equals(call.name)) {
                    hookCalls++;
                }
                if (TILE_MASTER.equals(call.owner) && "insertStack".equals(call.name)) {
                    originalCalls++;
                }
            }
        }

        assertEquals(expected, hookCalls);
        assertEquals(0, originalCalls);
    }

    private static void assertHookDescriptorContains(byte[] bytes, String expected) {
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, 0);

        boolean found = false;
        for (Object methodObject : node.methods) {
            MethodNode method = (MethodNode) methodObject;
            for (AbstractInsnNode instruction : method.instructions.toArray()) {
                if (instruction instanceof MethodInsnNode) {
                    MethodInsnNode call = (MethodInsnNode) instruction;
                    if (HOOK_OWNER.equals(call.owner)
                        && "insertManualStack".equals(call.name)
                        && call.desc.contains(expected)) {
                        found = true;
                    }
                }
            }
        }
        if (!found) {
            throw new AssertionError("Shift-click hook did not preserve player argument descriptor: " + expected);
        }
    }

    private static byte[] createCursorInsertClass(int calls) {
        return createCursorInsertClass(calls, false);
    }

    private static byte[] createCursorInsertClass(int calls, boolean staticPlayerField) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, CURSOR_TARGET, null, "java/lang/Object", null);
        writer.visitField(
            Opcodes.ACC_PRIVATE | Opcodes.ACC_FINAL | Opcodes.ACC_SYNTHETIC
                | (staticPlayerField ? Opcodes.ACC_STATIC : 0),
            "val$player",
            PLAYER_DESC,
            null,
            null
        ).visitEnd();

        org.objectweb.asm.MethodVisitor method =
            writer.visitMethod(Opcodes.ACC_PUBLIC, "run", "()V", null, null);
        method.visitCode();
        for (int i = 0; i < calls; i++) {
            method.visitInsn(Opcodes.ACONST_NULL);
            method.visitInsn(Opcodes.ACONST_NULL);
            method.visitInsn(Opcodes.ICONST_0);
            method.visitMethodInsn(
                Opcodes.INVOKEVIRTUAL, TILE_MASTER, "insertStack",
                "(" + ITEM_STACK_DESC + "Z)I", false
            );
            method.visitInsn(Opcodes.POP);
        }
        method.visitInsn(Opcodes.RETURN);
        method.visitMaxs(3, 1);
        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static byte[] createShiftClickClass(int calls) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, SHIFT_CLICK_TARGET, null, "java/lang/Object", null);

        org.objectweb.asm.MethodVisitor method = writer.visitMethod(
            Opcodes.ACC_PUBLIC,
            "transferStackInSlot",
            "(" + ENTITY_PLAYER_DESC + "I)" + ITEM_STACK_DESC,
            null,
            null
        );
        method.visitCode();
        for (int i = 0; i < calls; i++) {
            method.visitInsn(Opcodes.ACONST_NULL);
            method.visitInsn(Opcodes.ACONST_NULL);
            method.visitInsn(Opcodes.ICONST_0);
            method.visitMethodInsn(
                Opcodes.INVOKEVIRTUAL, TILE_MASTER, "insertStack",
                "(" + ITEM_STACK_DESC + "Z)I", false
            );
            method.visitInsn(Opcodes.POP);
        }
        method.visitInsn(Opcodes.ACONST_NULL);
        method.visitInsn(Opcodes.ARETURN);
        method.visitMaxs(3, 3);
        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }
}
