package com.mikael8367.projectestoragebridge.coremod;

import net.minecraft.launchwrapper.IClassTransformer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

/**
 * Replaces only the two manual insertStack calls made by the SSN terminal's
 * InsertMessage handler. TileMaster imports and other automation are untouched.
 */
public final class InsertMessageTransformer implements IClassTransformer {

    private static final String TARGET =
        "mrriegel.storagenetwork.network.InsertMessage$1";
    private static final String TILE_MASTER =
        "mrriegel/storagenetwork/block/master/TileMaster";
    private static final String HOOK_OWNER =
        "com/mikael8367/projectestoragebridge/integration/ManualNetworkEmcHooks";

    @Override
    public byte[] transform(String name, String transformedName, byte[] basicClass) {
        if (basicClass == null
            || (!TARGET.equals(name) && !TARGET.equals(transformedName))) {
            return basicClass;
        }

        try {
            // Use descriptors from runtime Class objects. ForgeGradle reobfuscates
            // Minecraft class references in this mod JAR for production.
            final String playerDescriptor = Type.getDescriptor(EntityPlayerMP.class);
            final String itemStackDescriptor = Type.getDescriptor(ItemStack.class);
            final String hookDescriptor = Type.getMethodDescriptor(
                Type.INT_TYPE,
                Type.getObjectType(TILE_MASTER),
                Type.getType(ItemStack.class),
                Type.BOOLEAN_TYPE,
                Type.getType(EntityPlayerMP.class)
            );

            ClassNode classNode = new ClassNode();
            new ClassReader(basicClass).accept(classNode, ClassReader.EXPAND_FRAMES);

            FieldNode playerField = null;
            for (Object fieldObject : classNode.fields) {
                FieldNode field = (FieldNode) fieldObject;
                if (playerDescriptor.equals(field.desc)) {
                    if (playerField != null) {
                        System.err.println(
                            "[ProjectE Storage Bridge] More than one captured player field; "
                                + "SSN InsertMessage was not transformed."
                        );
                        return basicClass;
                    }
                    playerField = field;
                }
            }

            if (playerField == null) {
                System.err.println(
                    "[ProjectE Storage Bridge] Captured EntityPlayerMP field not found; "
                        + "SSN InsertMessage was not transformed."
                );
                return basicClass;
            }

            int transformedCalls = 0;
            int alreadyTransformedCalls = 0;

            for (Object methodObject : classNode.methods) {
                MethodNode method = (MethodNode) methodObject;
                if (!"run".equals(method.name) || !"()V".equals(method.desc)) {
                    continue;
                }

                AbstractInsnNode instruction = method.instructions.getFirst();
                while (instruction != null) {
                    AbstractInsnNode next = instruction.getNext();

                    if (instruction instanceof MethodInsnNode) {
                        MethodInsnNode call = (MethodInsnNode) instruction;

                        if (Opcodes.INVOKESTATIC == call.getOpcode()
                            && HOOK_OWNER.equals(call.owner)
                            && "insertManualStack".equals(call.name)
                            && hookDescriptor.equals(call.desc)) {
                            alreadyTransformedCalls++;
                        } else if (Opcodes.INVOKEVIRTUAL == call.getOpcode()
                            && TILE_MASTER.equals(call.owner)
                            && "insertStack".equals(call.name)
                            && ("(" + itemStackDescriptor + "Z)I").equals(call.desc)) {

                            InsnList loadPlayer = new InsnList();
                            loadPlayer.add(new VarInsnNode(Opcodes.ALOAD, 0));
                            loadPlayer.add(new FieldInsnNode(
                                Opcodes.GETFIELD,
                                classNode.name,
                                playerField.name,
                                playerField.desc
                            ));
                            method.instructions.insertBefore(call, loadPlayer);
                            method.instructions.set(call, new MethodInsnNode(
                                Opcodes.INVOKESTATIC,
                                HOOK_OWNER,
                                "insertManualStack",
                                hookDescriptor,
                                false
                            ));
                            transformedCalls++;
                        }
                    }

                    instruction = next;
                }
            }

            if (alreadyTransformedCalls == 2 && transformedCalls == 0) {
                return basicClass;
            }

            // The upstream 1.12.2 handler has exactly two manual insertion paths:
            // left-click and right-click. Fail closed if its bytecode changes.
            if (transformedCalls != 2) {
                System.err.println(
                    "[ProjectE Storage Bridge] Expected 2 SSN manual insertion calls but found "
                        + transformedCalls + "; leaving the original class unchanged."
                );
                return basicClass;
            }

            ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
            classNode.accept(writer);
            System.out.println(
                "[ProjectE Storage Bridge] SSN manual insertion hook installed."
            );
            return writer.toByteArray();
        } catch (Throwable error) {
            System.err.println(
                "[ProjectE Storage Bridge] Could not transform SSN InsertMessage: " + error
            );
            return basicClass;
        }
    }
}
