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

    private static final String TARGET =
        "mrriegel/storagenetwork/network/InsertMessage$1";
    private static final String TILE_MASTER =
        "mrriegel/storagenetwork/block/master/TileMaster";
    private static final String PLAYER_DESC =
        "Lnet/minecraft/entity/player/EntityPlayerMP;";
    private static final String HOOK_OWNER =
        "com/mikael8367/projectestoragebridge/integration/ManualNetworkEmcHooks";

    @Test
    public void transformsBothLeftAndRightClickInsertionPaths() {
        byte[] original = createInsertMessageClass(2);

        byte[] transformed =
            new InsertMessageTransformer().transform(TARGET.replace('/', '.'), TARGET.replace('/', '.'), original);

        assertNotSame(original, transformed);

        ClassNode node = new ClassNode();
        new ClassReader(transformed).accept(node, 0);

        int hookCalls = 0;
        int originalCalls = 0;
        for (Object methodObject : node.methods) {
            MethodNode method = (MethodNode) methodObject;
            if (!"run".equals(method.name)) {
                continue;
            }
            for (AbstractInsnNode instruction : method.instructions.toArray()) {
                if (instruction instanceof MethodInsnNode) {
                    MethodInsnNode call = (MethodInsnNode) instruction;
                    if (HOOK_OWNER.equals(call.owner) && "insertManualStack".equals(call.name)) {
                        hookCalls++;
                    }
                    if (TILE_MASTER.equals(call.owner) && "insertStack".equals(call.name)) {
                        originalCalls++;
                    }
                }
            }
        }

        assertEquals(2, hookCalls);
        assertEquals(0, originalCalls);
    }

    @Test
    public void transformsTheActualSimpleStorageNetworkDependencyClass() throws Exception {
        String resourceName = "mrriegel/storagenetwork/network/InsertMessage$1.class";
        InputStream input = Thread.currentThread().getContextClassLoader()
            .getResourceAsStream(resourceName);
        assertNotNull("The required Simple Storage Network handler class must be on the test classpath", input);

        byte[] original;
        try (InputStream in = input; ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int read;
            while ((read = in.read(buffer)) != -1) {
                output.write(buffer, 0, read);
            }
            original = output.toByteArray();
        }

        byte[] transformed = new InsertMessageTransformer().transform(
            TARGET.replace('/', '.'),
            TARGET.replace('/', '.'),
            original
        );
        assertNotSame("The pinned SSN bytecode must match the expected insertion structure", original, transformed);

        ClassNode node = new ClassNode();
        new ClassReader(transformed).accept(node, 0);
        int hookCalls = 0;
        for (Object methodObject : node.methods) {
            MethodNode method = (MethodNode) methodObject;
            if (!"run".equals(method.name)) {
                continue;
            }
            for (AbstractInsnNode instruction : method.instructions.toArray()) {
                if (instruction instanceof MethodInsnNode) {
                    MethodInsnNode call = (MethodInsnNode) instruction;
                    if (HOOK_OWNER.equals(call.owner) && "insertManualStack".equals(call.name)) {
                        hookCalls++;
                    }
                }
            }
        }
        assertEquals("Both left-click and right-click paths must be transformed", 2, hookCalls);
    }

    @Test
    public void doesNotTransformTheSameClassTwice() {
        byte[] original = createInsertMessageClass(2);
        byte[] transformed =
            new InsertMessageTransformer().transform(TARGET.replace('/', '.'), TARGET.replace('/', '.'), original);
        byte[] transformedAgain =
            new InsertMessageTransformer().transform(TARGET.replace('/', '.'), TARGET.replace('/', '.'), transformed);

        assertSame(transformed, transformedAgain);
    }

    @Test
    public void failsClosedWhenUpstreamBytecodeHasOnlyOneInsertionCall() {
        byte[] original = createInsertMessageClass(1);

        byte[] transformed =
            new InsertMessageTransformer().transform(TARGET.replace('/', '.'), TARGET.replace('/', '.'), original);

        assertSame(original, transformed);
    }

    @Test
    public void failsClosedWhenCapturedPlayerFieldIsMissing() {
        byte[] original = createInsertMessageClassWithoutPlayerField();

        byte[] transformed =
            new InsertMessageTransformer().transform(TARGET.replace('/', '.'), TARGET.replace('/', '.'), original);

        assertSame(original, transformed);
    }

    private static byte[] createInsertMessageClass(int calls) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, TARGET, null, "java/lang/Object", null);
        writer.visitField(
            Opcodes.ACC_PRIVATE | Opcodes.ACC_FINAL | Opcodes.ACC_SYNTHETIC,
            "val$player",
            PLAYER_DESC,
            null,
            null
        ).visitEnd();

        MethodVisitorBuilder.writeRunMethod(writer, calls);
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static byte[] createInsertMessageClassWithoutPlayerField() {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, TARGET, null, "java/lang/Object", null);
        MethodVisitorBuilder.writeRunMethod(writer, 2);
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static final class MethodVisitorBuilder {
        private static void writeRunMethod(ClassWriter writer, int calls) {
            org.objectweb.asm.MethodVisitor method =
                writer.visitMethod(Opcodes.ACC_PUBLIC, "run", "()V", null, null);
            method.visitCode();
            for (int i = 0; i < calls; i++) {
                method.visitInsn(Opcodes.ACONST_NULL);
                method.visitInsn(Opcodes.ACONST_NULL);
                method.visitInsn(Opcodes.ICONST_0);
                method.visitMethodInsn(
                    Opcodes.INVOKEVIRTUAL,
                    TILE_MASTER,
                    "insertStack",
                    "(Lnet/minecraft/item/ItemStack;Z)I",
                    false
                );
                method.visitInsn(Opcodes.POP);
            }
            method.visitInsn(Opcodes.RETURN);
            method.visitMaxs(3, 1);
            method.visitEnd();
        }
    }
}
