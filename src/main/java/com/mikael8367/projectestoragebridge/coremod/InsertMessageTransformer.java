package com.mikael8367.projectestoragebridge.coremod;

import net.minecraft.launchwrapper.IClassTransformer;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.LocalVariableNode;
import org.objectweb.asm.tree.VarInsnNode;

/**
 * Hooks manual SSN item deposits only:
 * - left/right cursor insertion through InsertMessage
 * - inventory shift-click through ContainerNetworkBase
 *
 * SSN automation imports use other TileMaster call sites and remain untouched.
 * Minecraft descriptors are read from target bytecode for runtime remapping safety.
 */
public final class InsertMessageTransformer implements IClassTransformer {

    private static final String CURSOR_TARGET =
        "mrriegel.storagenetwork.network.InsertMessage$1";
    private static final String STACK_REFRESH_MESSAGE =
        "mrriegel/storagenetwork/network/StackRefreshClientMessage";
    private static final String SHIFT_CLICK_TARGET =
        "mrriegel.storagenetwork.gui.ContainerNetworkBase";
    private static final String REQUEST_TARGET =
        "mrriegel.storagenetwork.network.RequestMessage";
    private static final String JEI_RECIPE_TARGET =
        "mrriegel.storagenetwork.network.RecipeMessage$1";
    private static final String CRAFTING_RESTOCK_TARGET =
        "mrriegel.storagenetwork.gui.ContainerNetworkBase$SlotCraftingNetwork";
    private static final String CLEAR_RECIPE_TARGET =
        "mrriegel.storagenetwork.network.ClearRecipeMessage";
    private static final String TILE_MASTER_TARGET =
        "mrriegel.storagenetwork.block.master.TileMaster";

    // These containers periodically replace the terminal's list with TileMaster.getStacks().
    // That list is physical-only unless the same virtual-stock hook is applied there too.
    private static final String REQUEST_CONTAINER_TARGET =
        "mrriegel.storagenetwork.block.request.ContainerRequest";
    private static final String FAST_REQUEST_CONTAINER_TARGET =
        "mrriegel.storagenetwork.gui.fb.ContainerFastRequest";
    private static final String REMOTE_CONTAINER_TARGET =
        "mrriegel.storagenetwork.item.remote.ContainerRemote";
    private static final String FAST_REMOTE_CONTAINER_TARGET =
        "mrriegel.storagenetwork.gui.fb.ContainerFastRemote";
    private static final String INVENTORY_CONTAINER_TARGET =
        "mrriegel.storagenetwork.block.inventory.ContainerInventory";
    private static final String TILE_MASTER =
        "mrriegel/storagenetwork/block/master/TileMaster";
    private static final String TILE_MASTER_DESC = "L" + TILE_MASTER + ";";
    private static final String PLAYER_CAPTURE_FIELD = "val$player";
    private static final String HOOK_OWNER =
        "com/mikael8367/projectestoragebridge/integration/ManualNetworkEmcHooks";
    private static final String HOOK_NAME = "insertManualStack";
    private static final String VIRTUAL_HOOK_OWNER =
        "com/mikael8367/projectestoragebridge/integration/VirtualKnowledgeNetworkHooks";

    @Override
    public byte[] transform(String name, String transformedName, byte[] basicClass) {
        if (basicClass == null) {
            return basicClass;
        }

        // Intercept only player-driven cursor and shift-click deposits. Automated
        // SSN imports and every other TileMaster insertion path remain untouched.
        if (matches(CURSOR_TARGET, name, transformedName)) {
            byte[] cursorInsert = transformCursorInsert(basicClass);
            return transformCursorRefresh(cursorInsert);
        }
        if (matches(SHIFT_CLICK_TARGET, name, transformedName)) {
            return transformShiftClick(basicClass);
        }

        if (matches(REQUEST_TARGET, name, transformedName)) {
            return transformRequestMessage(basicClass);
        }
        if (matches(JEI_RECIPE_TARGET, name, transformedName)) {
            return transformJeiRecipeMessage(basicClass);
        }

        if (matches(CRAFTING_RESTOCK_TARGET, name, transformedName)) {
            return transformCraftingRestock(basicClass);
        }
        if (matches(CLEAR_RECIPE_TARGET, name, transformedName)) {
            return transformClearRecipeMessage(basicClass);
        }
        if (matches(TILE_MASTER_TARGET, name, transformedName)) {
            return transformTileMasterStackMerge(basicClass);
        }

        if (matches(REQUEST_CONTAINER_TARGET, name, transformedName)) {
            return transformPeriodicRefresh(basicClass, "ContainerRequest");
        }

        if (matches(FAST_REQUEST_CONTAINER_TARGET, name, transformedName)) {
            return transformPeriodicRefresh(basicClass, "ContainerFastRequest");
        }

        if (matches(REMOTE_CONTAINER_TARGET, name, transformedName)) {
            return transformPeriodicRefresh(basicClass, "ContainerRemote");
        }

        if (matches(FAST_REMOTE_CONTAINER_TARGET, name, transformedName)) {
            return transformPeriodicRefresh(basicClass, "ContainerFastRemote");
        }

        if (matches(INVENTORY_CONTAINER_TARGET, name, transformedName)) {
            return transformPeriodicRefresh(basicClass, "ContainerInventory");
        }

        return basicClass;
    }

    /**
     * SSN clears the request-table matrix before JEI fills a different recipe and
     * when the terminal's X button is pressed. Its native clear routine only
     * reinserts physical network stock, so EMC-created ingredients remain behind.
     * Let the bridge return unaccepted ingredients to the player instead.
     */
    private static byte[] transformClearRecipeMessage(byte[] basicClass) {
        try {
            ClassNode node = new ClassNode();
            new ClassReader(basicClass).accept(node, ClassReader.EXPAND_FRAMES);
            final String descriptor = "(Lnet/minecraft/entity/player/EntityPlayerMP;Z)V";
            MethodNode target = null;
            int matches = 0;
            int existingHooks = 0;
            for (Object methodObject : node.methods) {
                MethodNode method = (MethodNode) methodObject;
                if ("clearContainerRecipe".equals(method.name) && descriptor.equals(method.desc)
                    && (method.access & Opcodes.ACC_STATIC) != 0) {
                    target = method;
                    matches++;
                    for (AbstractInsnNode instruction : method.instructions.toArray()) {
                        if (instruction instanceof MethodInsnNode) {
                            MethodInsnNode call = (MethodInsnNode) instruction;
                            if (VIRTUAL_HOOK_OWNER.equals(call.owner)
                                && "clearBridgeCraftingRecipe".equals(call.name)) {
                                existingHooks++;
                            }
                        }
                    }
                }
            }
            if (matches != 1 || target == null || existingHooks > 1) {
                log("SSN ClearRecipeMessage clearContainerRecipe method was missing or ambiguous; clear hook skipped.");
                return basicClass;
            }
            if (existingHooks == 1) {
                return basicClass;
            }

            // Replace the body rather than adding a conditional branch. The
            // transformer writes COMPUTE_MAXS only, so retaining original
            // StackMapTable frames while introducing a new branch is unsafe.
            target.instructions.clear();
            target.tryCatchBlocks.clear();
            target.localVariables = null;
            target.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
            target.instructions.add(new VarInsnNode(Opcodes.ILOAD, 1));
            target.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, VIRTUAL_HOOK_OWNER,
                "clearBridgeCraftingRecipe", descriptor, false));
            target.instructions.add(new InsnNode(Opcodes.RETURN));

            log("SSN recipe clear now uses the bridge-safe crafting matrix return handler.");
            return writeClass(node);
        } catch (Throwable error) {
            log("Could not transform SSN ClearRecipeMessage: " + error);
            return basicClass;
        }
    }

    /**
     * Replaces SSN's quadratic list merge in TileMaster.getStacks().
     * The target helper is private and is used only while rebuilding the physical
     * network snapshot. The optimized hook preserves ItemHandlerHelper's exact
     * item/NBT stackability check but indexes candidates by item identity+metadata.
     */
    private static byte[] transformTileMasterStackMerge(byte[] basicClass) {
        try {
            ClassNode node = new ClassNode();
            new ClassReader(basicClass).accept(node, ClassReader.EXPAND_FRAMES);
            MethodNode target = null;
            int existingHooks = 0;

            for (Object methodObject : node.methods) {
                MethodNode candidate = (MethodNode) methodObject;
                if ("addOrMergeIntoList".equals(candidate.name)
                    && "(Ljava/util/List;Lnet/minecraft/item/ItemStack;)V".equals(candidate.desc)) {
                    if (target != null) {
                        log("TileMaster has ambiguous addOrMergeIntoList methods; optimization skipped.");
                        return basicClass;
                    }
                    target = candidate;
                }
            }

            if (target == null || (target.access & Opcodes.ACC_STATIC) != 0
                || (target.access & Opcodes.ACC_PRIVATE) == 0) {
                log("TileMaster private stack merge helper was missing or had an unexpected signature.");
                return basicClass;
            }

            for (AbstractInsnNode instruction : target.instructions.toArray()) {
                if (instruction instanceof MethodInsnNode) {
                    MethodInsnNode call = (MethodInsnNode) instruction;
                    if (VIRTUAL_HOOK_OWNER.equals(call.owner)
                        && "appendPhysicalStack".equals(call.name)) {
                        existingHooks++;
                    }
                }
            }
            if (existingHooks == 1) {
                return basicClass;
            }
            if (existingHooks != 0) {
                log("TileMaster stack merge helper contains ambiguous bridge hooks; left untouched.");
                return basicClass;
            }

            target.instructions.clear();
            target.instructions.add(new VarInsnNode(Opcodes.ALOAD, 1));
            target.instructions.add(new VarInsnNode(Opcodes.ALOAD, 2));
            target.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, VIRTUAL_HOOK_OWNER,
                "appendPhysicalStack",
                "(Ljava/util/List;Lnet/minecraft/item/ItemStack;)V", false));
            target.instructions.add(new org.objectweb.asm.tree.InsnNode(Opcodes.RETURN));

            log("SSN TileMaster physical stack merge optimization installed.");
            return writeClass(node);
        } catch (Throwable error) {
            log("Could not optimize SSN TileMaster physical stack merge: " + error);
            return basicClass;
        }
    }

    /**
     * Hooks only the SSN terminal request packet. Automated imports and physical
     * storage operations outside RequestMessage are not changed.
     */
    private static byte[] transformRequestMessage(byte[] basicClass) {
        try {
            ClassNode node = new ClassNode();
            new ClassReader(basicClass).accept(node, ClassReader.EXPAND_FRAMES);
            MethodNode target = null;
            int player = -1, master = -1, message = -1, stack = -1, sizeRequested = -1;
            int getStacks = 0, requests = 0, appendHooks = 0, resolveHooks = 0;

            for (Object obj : node.methods) {
                MethodNode method = (MethodNode) obj;
                int gs = 0, rq = 0, ah = 0, rh = 0;
                for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                    if (!(insn instanceof MethodInsnNode)) continue;
                    MethodInsnNode call = (MethodInsnNode) insn;
                    if (TILE_MASTER.equals(call.owner) && "getStacks".equals(call.name)
                        && "()Ljava/util/List;".equals(call.desc)) gs++;
                    if (TILE_MASTER.equals(call.owner) && "request".equals(call.name)
                        && call.desc.endsWith(")Lnet/minecraft/item/ItemStack;")) rq++;
                    if (VIRTUAL_HOOK_OWNER.equals(call.owner) && "appendKnownStacks".equals(call.name)) ah++;
                    if (VIRTUAL_HOOK_OWNER.equals(call.owner) && "resolveVirtualRequest".equals(call.name)) rh++;
                }
                if (gs == 0 && rq == 0 && ah == 0 && rh == 0) continue;
                if (target != null) {
                    log("Ambiguous SSN RequestMessage request methods; virtual integration skipped.");
                    return basicClass;
                }
                target = method;
                getStacks = gs; requests = rq; appendHooks = ah; resolveHooks = rh;
                if (method.localVariables != null) {
                    for (Object localObj : method.localVariables) {
                        LocalVariableNode local = (LocalVariableNode) localObj;
                        if ("Lnet/minecraft/entity/player/EntityPlayerMP;".equals(local.desc)) player = local.index;
                        if ("Lmrriegel/storagenetwork/block/master/TileMaster;".equals(local.desc)
                            && "tileMaster".equals(local.name)) master = local.index;
                        if ("Lmrriegel/storagenetwork/network/RequestMessage;".equals(local.desc)) message = local.index;
                        if ("Lnet/minecraft/item/ItemStack;".equals(local.desc) && "stack".equals(local.name)) stack = local.index;
                        if ("I".equals(local.desc) && "sizeRequested".equals(local.name)) sizeRequested = local.index;
                    }
                }
            }

            if (target == null) {
                log("SSN RequestMessage method not found; virtual integration skipped.");
                return basicClass;
            }
            if (appendHooks == 1 && resolveHooks == 1) return basicClass;
            if (appendHooks != 0 || resolveHooks != 0 || getStacks != 1 || requests != 2
                || player < 0 || master < 0 || message < 0 || stack < 0 || sizeRequested < 0) {
                log("SSN RequestMessage bytecode mismatch (getStacks=" + getStacks + ", request="
                    + requests + ", player=" + player + ", master=" + master + ", message=" + message + ", stack=" + stack + ").");
                return basicClass;
            }

            // Sneak-click requests one full stack. A straight-line helper avoids adding
            // new branch targets/StackMapTable frames to the third-party network handler.
            MethodInsnNode firstPhysicalRequest = null;
            for (AbstractInsnNode requestInstruction = target.instructions.getFirst();
                 requestInstruction != null; requestInstruction = requestInstruction.getNext()) {
                if (requestInstruction instanceof MethodInsnNode) {
                    MethodInsnNode call = (MethodInsnNode) requestInstruction;
                    if (TILE_MASTER.equals(call.owner) && "request".equals(call.name)
                        && call.desc.endsWith(")Lnet/minecraft/item/ItemStack;")) {
                        firstPhysicalRequest = call;
                        break;
                    }
                }
            }
            if (firstPhysicalRequest == null) {
                log("Could not locate SSN physical request for sneak stack sizing; request integration skipped.");
                return basicClass;
            }
            InsnList sneakStackSize = new InsnList();
            sneakStackSize.add(new VarInsnNode(Opcodes.ILOAD, sizeRequested));
            sneakStackSize.add(new VarInsnNode(Opcodes.ALOAD, message));
            sneakStackSize.add(new FieldInsnNode(Opcodes.GETFIELD, node.name,
                "stack", "Lnet/minecraft/item/ItemStack;"));
            sneakStackSize.add(new VarInsnNode(Opcodes.ALOAD, message));
            sneakStackSize.add(new FieldInsnNode(Opcodes.GETFIELD, node.name, "shift", "Z"));
            sneakStackSize.add(new VarInsnNode(Opcodes.ALOAD, message));
            sneakStackSize.add(new FieldInsnNode(Opcodes.GETFIELD, node.name, "ctrl", "Z"));
            sneakStackSize.add(new MethodInsnNode(Opcodes.INVOKESTATIC, VIRTUAL_HOOK_OWNER,
                "normalizeTerminalRequestSize",
                "(ILnet/minecraft/item/ItemStack;ZZ)I", false));
            sneakStackSize.add(new VarInsnNode(Opcodes.ISTORE, sizeRequested));
            target.instructions.insertBefore(firstPhysicalRequest, sneakStackSize);

            int appended = 0;
            AbstractInsnNode insn = target.instructions.getFirst();
            while (insn != null) {
                AbstractInsnNode next = insn.getNext();
                if (insn instanceof MethodInsnNode) {
                    MethodInsnNode call = (MethodInsnNode) insn;
                    if (TILE_MASTER.equals(call.owner) && "getStacks".equals(call.name)
                        && "()Ljava/util/List;".equals(call.desc)) {
                        InsnList hook = new InsnList();
                        hook.add(new VarInsnNode(Opcodes.ALOAD, player));
                        hook.add(new VarInsnNode(Opcodes.ALOAD, master));
                        hook.add(new MethodInsnNode(Opcodes.INVOKESTATIC, VIRTUAL_HOOK_OWNER,
                            "appendKnownStacks",
                            "(Ljava/util/List;Lnet/minecraft/entity/player/EntityPlayerMP;"
                                + "Lmrriegel/storagenetwork/block/master/TileMaster;)Ljava/util/List;", false));
                        target.instructions.insert(call, hook);
                        appended++;
                    }
                }
                insn = next;
            }

            // Insert after the exact-NBT and relaxed-NBT physical request branches
            // have joined, immediately before SSN tests the final stack for delivery.
            // Inserting after the second ASTORE would run only when the first request
            // returned empty and would skip partial physical results.
            AbstractInsnNode finalStackCheckLoad = null;
            AbstractInsnNode firstGetStacksCall = null;
            for (insn = target.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof MethodInsnNode) {
                    MethodInsnNode call = (MethodInsnNode) insn;
                    if (TILE_MASTER.equals(call.owner) && "getStacks".equals(call.name)
                        && "()Ljava/util/List;".equals(call.desc)) {
                        firstGetStacksCall = insn;
                        break;
                    }
                }
            }
            if (firstGetStacksCall != null) {
                for (insn = target.instructions.getFirst(); insn != firstGetStacksCall; insn = insn.getNext()) {
                    if (!(insn instanceof MethodInsnNode)) {
                        continue;
                    }
                    MethodInsnNode call = (MethodInsnNode) insn;
                    if (!"net/minecraft/item/ItemStack".equals(call.owner)
                        || !"()Z".equals(call.desc)) {
                        continue;
                    }
                    AbstractInsnNode previous = insn.getPrevious();
                    while (previous != null && (previous.getType() == AbstractInsnNode.LABEL
                        || previous.getType() == AbstractInsnNode.LINE
                        || previous.getType() == AbstractInsnNode.FRAME)) {
                        previous = previous.getPrevious();
                    }
                    if (previous instanceof VarInsnNode
                        && previous.getOpcode() == Opcodes.ALOAD
                        && ((VarInsnNode) previous).var == stack) {
                        finalStackCheckLoad = previous;
                    }
                }
            }
            if (appended != 1 || finalStackCheckLoad == null) {
                log("Could not locate SSN's post-extraction stack check; virtual integration skipped.");
                return basicClass;
            }

            InsnList resolve = new InsnList();
            resolve.add(new VarInsnNode(Opcodes.ALOAD, stack));
            resolve.add(new VarInsnNode(Opcodes.ALOAD, player));
            resolve.add(new VarInsnNode(Opcodes.ALOAD, master));
            resolve.add(new VarInsnNode(Opcodes.ALOAD, message));
            resolve.add(new FieldInsnNode(Opcodes.GETFIELD, node.name, "stack", "Lnet/minecraft/item/ItemStack;"));
            resolve.add(new VarInsnNode(Opcodes.ALOAD, message));
            resolve.add(new FieldInsnNode(Opcodes.GETFIELD, node.name, "mouseButton", "I"));
            resolve.add(new VarInsnNode(Opcodes.ALOAD, message));
            resolve.add(new FieldInsnNode(Opcodes.GETFIELD, node.name, "ctrl", "Z"));
            resolve.add(new VarInsnNode(Opcodes.ALOAD, message));
            resolve.add(new FieldInsnNode(Opcodes.GETFIELD, node.name, "shift", "Z"));
            resolve.add(new MethodInsnNode(Opcodes.INVOKESTATIC, VIRTUAL_HOOK_OWNER,
                "resolveVirtualRequest",
                "(Lnet/minecraft/item/ItemStack;Lnet/minecraft/entity/player/EntityPlayerMP;"
                    + "Lmrriegel/storagenetwork/block/master/TileMaster;Lnet/minecraft/item/ItemStack;IZZ)"
                    + "Lnet/minecraft/item/ItemStack;",
                false));
            resolve.add(new VarInsnNode(Opcodes.ASTORE, stack));
            target.instructions.insertBefore(finalStackCheckLoad, resolve);

            log("SSN RequestMessage ProjectE virtual-stock hooks installed.");
            return writeClass(node);
        } catch (Throwable error) {
            log("Could not transform SSN RequestMessage: " + error);
            return basicClass;
        }
    }


    /**
     * SSN 2.0.1 handles JEI's "+" button in RecipeMessage, independently of its
     * normal RequestMessage click path. The recipe handler asks TileMaster for
     * physical stock directly, so ProjectE-backed virtual stock is otherwise
     * visible in the terminal but cannot be moved into the 3x3 crafting matrix.
     *
     * Resolve only the missing ingredient after SSN's physical request. Passing
     * ctrl=true deliberately limits each recipe slot to exactly one virtual item;
     * the existing ProjectE debit and verification path remains authoritative.
     */
    private static byte[] transformJeiRecipeMessage(byte[] basicClass) {
        try {
            ClassNode node = new ClassNode();
            new ClassReader(basicClass).accept(node, ClassReader.EXPAND_FRAMES);

            FieldNode playerField = null;
            int playerFields = 0;
            for (Object fieldObject : node.fields) {
                FieldNode field = (FieldNode) fieldObject;
                if ("val$player".equals(field.name)) {
                    playerFields++;
                    playerField = field;
                }
            }
            if (playerFields != 1 || playerField == null
                || (playerField.access & Opcodes.ACC_STATIC) != 0
                || !"Lnet/minecraft/entity/player/EntityPlayerMP;".equals(playerField.desc)) {
                log("SSN JEI RecipeMessage captured player field was missing or ambiguous; JEI hook skipped.");
                return basicClass;
            }

            MethodNode target = null;
            int runMethods = 0;
            for (Object methodObject : node.methods) {
                MethodNode method = (MethodNode) methodObject;
                if ("run".equals(method.name) && "()V".equals(method.desc)) {
                    target = method;
                    runMethods++;
                }
            }
            if (runMethods != 1 || target == null || target.localVariables == null) {
                log("SSN JEI RecipeMessage run method or local-variable table was missing; JEI hook skipped.");
                return basicClass;
            }

            MethodInsnNode requestCall = null;
            int requestCalls = 0;
            int existingHooks = 0;
            for (AbstractInsnNode instruction : target.instructions.toArray()) {
                if (!(instruction instanceof MethodInsnNode)) {
                    continue;
                }
                MethodInsnNode call = (MethodInsnNode) instruction;
                if (TILE_MASTER.equals(call.owner) && "request".equals(call.name)
                    && call.desc.endsWith(")Lnet/minecraft/item/ItemStack;")) {
                    requestCalls++;
                    requestCall = call;
                }
                if (VIRTUAL_HOOK_OWNER.equals(call.owner)
                    && "resolveVirtualRequest".equals(call.name)) {
                    existingHooks++;
                }
            }

            if (requestCalls == 1 && existingHooks == 1) {
                return basicClass;
            }
            if (requestCalls != 1 || existingHooks != 0 || requestCall == null) {
                log("SSN JEI RecipeMessage bytecode mismatch (physicalRequests="
                    + requestCalls + ", virtualHooks=" + existingHooks + "); class left untouched.");
                return basicClass;
            }

            int masterLocal = -1;
            int candidateLocal = -1;
            int masterMatches = 0;
            int candidateMatches = 0;
            for (Object localObject : target.localVariables) {
                LocalVariableNode local = (LocalVariableNode) localObject;
                boolean inScope = isBefore(local.start, requestCall)
                    && isBefore(requestCall, local.end);
                if (!inScope) {
                    continue;
                }
                if ("master".equals(local.name) && TILE_MASTER_DESC.equals(local.desc)) {
                    masterLocal = local.index;
                    masterMatches++;
                }
                if ("stackCurrent".equals(local.name)
                    && "Lnet/minecraft/item/ItemStack;".equals(local.desc)) {
                    candidateLocal = local.index;
                    candidateMatches++;
                }
            }

            if (masterMatches != 1 || candidateMatches != 1
                || masterLocal < 0 || candidateLocal < 0) {
                log("SSN JEI RecipeMessage master/candidate locals were missing or ambiguous; class left untouched.");
                return basicClass;
            }

            AbstractInsnNode next = requestCall.getNext();
            while (next != null && (next.getType() == AbstractInsnNode.LABEL
                || next.getType() == AbstractInsnNode.LINE
                || next.getType() == AbstractInsnNode.FRAME)) {
                next = next.getNext();
            }
            if (!(next instanceof VarInsnNode) || next.getOpcode() != Opcodes.ASTORE
                || ((VarInsnNode) next).var != candidateLocal) {
                log("SSN JEI RecipeMessage physical request result was not stored in the expected candidate local; class left untouched.");
                return basicClass;
            }

            int temporaryLocal = target.maxLocals++;
            String resolverDescriptor =
                "(Lnet/minecraft/item/ItemStack;Lnet/minecraft/entity/player/EntityPlayerMP;"
                    + TILE_MASTER_DESC + "Lnet/minecraft/item/ItemStack;IZZ)"
                    + "Lnet/minecraft/item/ItemStack;";

            InsnList resolve = new InsnList();
            resolve.add(new VarInsnNode(Opcodes.ALOAD, 0));
            resolve.add(new FieldInsnNode(Opcodes.GETFIELD, node.name,
                playerField.name, playerField.desc));
            resolve.add(new VarInsnNode(Opcodes.ALOAD, masterLocal));
            resolve.add(new VarInsnNode(Opcodes.ALOAD, candidateLocal));
            resolve.add(new org.objectweb.asm.tree.InsnNode(Opcodes.ICONST_0));
            resolve.add(new org.objectweb.asm.tree.InsnNode(Opcodes.ICONST_1));
            resolve.add(new org.objectweb.asm.tree.InsnNode(Opcodes.ICONST_0));
            resolve.add(new MethodInsnNode(Opcodes.INVOKESTATIC, VIRTUAL_HOOK_OWNER,
                "resolveVirtualRequest", resolverDescriptor, false));
            // request() leaves its physical result on the operand stack. It is
            // consumed as the first resolver argument; after storing the resolved
            // result, reload it for the original ASTORE candidateLocal instruction.
            // An extra POP here underflows the operand stack and VerifyError-disconnects
            // clients as soon as the JEI transfer packet is handled.
            resolve.add(new VarInsnNode(Opcodes.ASTORE, temporaryLocal));
            resolve.add(new VarInsnNode(Opcodes.ALOAD, temporaryLocal));
            target.instructions.insert(requestCall, resolve);

            log("SSN JEI RecipeMessage ProjectE virtual-ingredient hook installed.");
            return writeClass(node);
        } catch (Throwable error) {
            log("Could not transform SSN JEI RecipeMessage: " + error);
            return basicClass;
        }
    }

    /**
     * SSN's crafting-result slot refills each empty matrix cell from TileMaster
     * after vanilla consumes the recipe. The native refill sees physical stock only.
     * Resolve its missing result through the same guarded ProjectE withdrawal path,
     * after the physical request and before SSN stores the ItemStack.
     */
    private static byte[] transformCraftingRestock(byte[] basicClass) {
        try {
            ClassNode node = new ClassNode();
            new ClassReader(basicClass).accept(node, ClassReader.EXPAND_FRAMES);

            final String onTakeDescriptor =
                "(Lnet/minecraft/entity/player/EntityPlayer;Lnet/minecraft/item/ItemStack;)"
                    + "Lnet/minecraft/item/ItemStack;";
            final String requestDescriptor =
                "(Lmrriegel/storagenetwork/api/data/IItemStackMatcher;IZ)"
                    + "Lnet/minecraft/item/ItemStack;";
            final String restockDescriptor =
                "(Lnet/minecraft/item/ItemStack;"
                    + "Lnet/minecraft/entity/player/EntityPlayerMP;"
                    + TILE_MASTER_DESC
                    + "Lnet/minecraft/item/ItemStack;"
                    + "Lnet/minecraft/inventory/InventoryCrafting;IIZZ)"
                    + "Lnet/minecraft/item/ItemStack;";
            final String outerContainer = SHIFT_CLICK_TARGET.replace('.', '/');

            MethodNode target = null;
            MethodInsnNode physicalRequest = null;
            int requestCalls = 0;
            int existingHooks = 0;
            int matchingMethods = 0;

            for (Object methodObject : node.methods) {
                MethodNode method = (MethodNode) methodObject;
                if (!onTakeDescriptor.equals(method.desc)) {
                    continue;
                }
                int methodRequests = 0;
                int methodHooks = 0;
                MethodInsnNode methodRequest = null;
                for (AbstractInsnNode instruction : method.instructions.toArray()) {
                    if (!(instruction instanceof MethodInsnNode)) {
                        continue;
                    }
                    MethodInsnNode call = (MethodInsnNode) instruction;
                    if (TILE_MASTER.equals(call.owner) && "request".equals(call.name)
                        && requestDescriptor.equals(call.desc)) {
                        methodRequests++;
                        methodRequest = call;
                    }
                    if (VIRTUAL_HOOK_OWNER.equals(call.owner)
                        && "resolveCraftingRestock".equals(call.name)) {
                        methodHooks++;
                    }
                }
                if (methodRequests == 0 && methodHooks == 0) {
                    continue;
                }
                matchingMethods++;
                if (matchingMethods > 1) {
                    log("SSN crafting result has ambiguous onTake request methods; restock hook skipped.");
                    return basicClass;
                }
                target = method;
                physicalRequest = methodRequest;
                requestCalls = methodRequests;
                existingHooks = methodHooks;
            }

            if (target == null) {
                log("SSN SlotCraftingNetwork.onTake physical refill request was not found.");
                return basicClass;
            }
            if (requestCalls == 1 && existingHooks == 1) {
                return basicClass;
            }
            if (requestCalls != 1 || existingHooks != 0 || physicalRequest == null
                || target.localVariables == null) {
                log("SSN crafting restock bytecode mismatch (physicalRequests="
                    + requestCalls + ", virtualHooks=" + existingHooks
                    + "); class left untouched.");
                return basicClass;
            }

            int recipeSnapshotLocal = -1;
            int matrixIndexLocal = -1;
            int recipeSnapshotMatches = 0;
            boolean matrixIndexAmbiguous = false;
            for (Object localObject : target.localVariables) {
                LocalVariableNode local = (LocalVariableNode) localObject;
                boolean inScope = isBefore(local.start, physicalRequest)
                    && isBefore(physicalRequest, local.end);
                if (!inScope) {
                    continue;
                }
                if ("lis".equals(local.name) && "Ljava/util/List;".equals(local.desc)) {
                    recipeSnapshotLocal = local.index;
                    recipeSnapshotMatches++;
                }
                if ("i".equals(local.name) && "I".equals(local.desc)) {
                    // The pinned SSN class reuses the same local index for both
                    // loops; javac emits duplicate LVT entries for that same slot.
                    // Accept repeated entries only when they point to the same index.
                    if (matrixIndexLocal < 0) {
                        matrixIndexLocal = local.index;
                    } else if (matrixIndexLocal != local.index) {
                        matrixIndexAmbiguous = true;
                    }
                }
            }
            if (recipeSnapshotMatches != 1 || matrixIndexAmbiguous
                || recipeSnapshotLocal < 0 || matrixIndexLocal < 0) {
                log("SSN crafting restock recipe snapshot/index locals were missing or ambiguous; class left untouched.");
                return basicClass;
            }

            AbstractInsnNode next = physicalRequest.getNext();
            while (next != null && (next.getType() == AbstractInsnNode.LABEL
                || next.getType() == AbstractInsnNode.LINE
                || next.getType() == AbstractInsnNode.FRAME)) {
                next = next.getNext();
            }
            if (!(next instanceof VarInsnNode) || next.getOpcode() != Opcodes.ASTORE) {
                log("SSN crafting restock physical result was not stored in the expected local; class left untouched.");
                return basicClass;
            }

            int accessors = 0;
            for (Object methodObject : node.methods) {
                MethodNode method = (MethodNode) methodObject;
                if ("getTileMaster".equals(method.name)
                    && ("()" + TILE_MASTER_DESC).equals(method.desc)
                    && (method.access & Opcodes.ACC_STATIC) == 0) {
                    accessors++;
                }
            }
            if (accessors != 1) {
                log("SSN SlotCraftingNetwork TileMaster accessor was missing or ambiguous; class left untouched.");
                return basicClass;
            }

            FieldNode outerField = null;
            int outerFieldMatches = 0;
            for (Object fieldObject : node.fields) {
                FieldNode field = (FieldNode) fieldObject;
                if (("L" + outerContainer + ";").equals(field.desc)
                    && (field.access & Opcodes.ACC_STATIC) == 0
                    && (field.access & Opcodes.ACC_SYNTHETIC) != 0) {
                    outerField = field;
                    outerFieldMatches++;
                }
            }
            if (outerFieldMatches != 1 || outerField == null) {
                log("SSN SlotCraftingNetwork synthetic outer-container field was missing or ambiguous; class left untouched.");
                return basicClass;
            }

            InsnList resolve = new InsnList();
            // TileMaster.request leaves the physical result on the operand stack.
            // The helper places it (or the EMC-backed replacement) itself and
            // returns EMPTY so SSN's original conditional setter cannot place twice.
            resolve.add(new VarInsnNode(Opcodes.ALOAD, 1));
            resolve.add(new org.objectweb.asm.tree.TypeInsnNode(
                Opcodes.CHECKCAST, "net/minecraft/entity/player/EntityPlayerMP"));
            resolve.add(new VarInsnNode(Opcodes.ALOAD, 0));
            resolve.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, node.name,
                "getTileMaster", "()" + TILE_MASTER_DESC, false));
            resolve.add(new VarInsnNode(Opcodes.ALOAD, recipeSnapshotLocal));
            resolve.add(new VarInsnNode(Opcodes.ILOAD, matrixIndexLocal));
            resolve.add(new MethodInsnNode(Opcodes.INVOKEINTERFACE,
                "java/util/List", "get", "(I)Ljava/lang/Object;", true));
            resolve.add(new org.objectweb.asm.tree.TypeInsnNode(
                Opcodes.CHECKCAST, "net/minecraft/item/ItemStack"));
            resolve.add(new VarInsnNode(Opcodes.ALOAD, 0));
            resolve.add(new FieldInsnNode(Opcodes.GETFIELD, node.name,
                outerField.name, outerField.desc));
            resolve.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, outerContainer,
                "getCraftMatrix", "()Lnet/minecraft/inventory/InventoryCrafting;", false));
            resolve.add(new VarInsnNode(Opcodes.ILOAD, matrixIndexLocal));
            resolve.add(new org.objectweb.asm.tree.InsnNode(Opcodes.ICONST_0));
            resolve.add(new org.objectweb.asm.tree.InsnNode(Opcodes.ICONST_1));
            resolve.add(new org.objectweb.asm.tree.InsnNode(Opcodes.ICONST_0));
            resolve.add(new MethodInsnNode(Opcodes.INVOKESTATIC, VIRTUAL_HOOK_OWNER,
                "resolveCraftingRestock", restockDescriptor, false));
            target.instructions.insert(physicalRequest, resolve);

            log("SSN crafting result restock transaction hook installed.");
            return writeClass(node);
        } catch (Throwable error) {
            log("Could not transform SSN crafting result auto-restock: " + error);
            return basicClass;
        }
    }

    /**
     * SSN's request containers refresh the terminal every 40 ticks by sending
     * TileMaster.getStacks() directly. That bypasses RequestMessage, so without
     * this hook the first virtual list is later overwritten by physical stock.
     *
     * The five target containers cover the normal/fast request table, remote, and inventory.
     * This method is deliberately fail-closed: it patches only one canInteractWith
     * method with one direct TileMaster.getStacks call and a unique TileMaster local.
     */
    private static byte[] transformPeriodicRefresh(byte[] basicClass, String containerName) {
        try {
            ClassNode node = new ClassNode();
            new ClassReader(basicClass).accept(node, ClassReader.EXPAND_FRAMES);

            MethodNode target = null;
            MethodInsnNode getStacksCall = null;
            int existingAppendHooks = 0;
            int getStacksCalls = 0;
            int masterLocal = -1;

            for (Object methodObject : node.methods) {
                MethodNode method = (MethodNode) methodObject;
                if (!"(Lnet/minecraft/entity/player/EntityPlayer;)Z".equals(method.desc)
                    || (method.access & Opcodes.ACC_STATIC) != 0) {
                    continue;
                }

                int methodGetStacks = 0;
                int methodAppendHooks = 0;
                MethodInsnNode methodGetStacksCall = null;
                for (AbstractInsnNode instruction = method.instructions.getFirst();
                     instruction != null; instruction = instruction.getNext()) {
                    if (!(instruction instanceof MethodInsnNode)) {
                        continue;
                    }
                    MethodInsnNode call = (MethodInsnNode) instruction;
                    if (TILE_MASTER.equals(call.owner) && "getStacks".equals(call.name)
                        && "()Ljava/util/List;".equals(call.desc)) {
                        methodGetStacks++;
                        methodGetStacksCall = call;
                    }
                    if (VIRTUAL_HOOK_OWNER.equals(call.owner)
                        && "appendKnownStacks".equals(call.name)) {
                        methodAppendHooks++;
                    }
                }

                if (methodGetStacks == 0 && methodAppendHooks == 0) {
                    continue;
                }
                if (target != null) {
                    log(containerName + " has ambiguous periodic stack-refresh methods; left untouched.");
                    return basicClass;
                }

                target = method;
                getStacksCalls = methodGetStacks;
                existingAppendHooks = methodAppendHooks;
                getStacksCall = methodGetStacksCall;
            }

            if (target == null) {
                log(containerName + " periodic getStacks refresh method was not found.");
                return basicClass;
            }

            if (getStacksCalls == 1 && existingAppendHooks == 1) {
                return basicClass;
            }
            if (getStacksCalls != 1 || existingAppendHooks != 0
                || target.localVariables == null) {
                log(containerName + " periodic refresh bytecode mismatch (getStacks="
                    + getStacksCalls + ", appendHooks=" + existingAppendHooks
                    + "); class left untouched.");
                return basicClass;
            }

            int masterLocals = 0;
            for (Object localObject : target.localVariables) {
                LocalVariableNode local = (LocalVariableNode) localObject;
                if (TILE_MASTER_DESC.equals(local.desc)) {
                    masterLocal = local.index;
                    masterLocals++;
                }
            }
            if (masterLocals != 1 || masterLocal < 0 || getStacksCall == null) {
                log(containerName + " TileMaster local was missing or ambiguous; class left untouched.");
                return basicClass;
            }

            AbstractInsnNode previous = getStacksCall.getPrevious();
            while (previous != null && (previous.getType() == AbstractInsnNode.LABEL
                || previous.getType() == AbstractInsnNode.LINE
                || previous.getType() == AbstractInsnNode.FRAME)) {
                previous = previous.getPrevious();
            }
            if (!(previous instanceof VarInsnNode)
                || previous.getOpcode() != Opcodes.ALOAD
                || ((VarInsnNode) previous).var != masterLocal) {
                log(containerName + " getStacks receiver did not match the TileMaster local; class left untouched.");
                return basicClass;
            }

            InsnList hook = new InsnList();
            hook.add(new VarInsnNode(Opcodes.ALOAD, 1));
            hook.add(new org.objectweb.asm.tree.TypeInsnNode(
                Opcodes.CHECKCAST, "net/minecraft/entity/player/EntityPlayerMP"));
            hook.add(new VarInsnNode(Opcodes.ALOAD, masterLocal));
            hook.add(new MethodInsnNode(Opcodes.INVOKESTATIC, VIRTUAL_HOOK_OWNER,
                "appendKnownStacks",
                "(Ljava/util/List;Lnet/minecraft/entity/player/EntityPlayerMP;"
                    + "Lmrriegel/storagenetwork/block/master/TileMaster;)Ljava/util/List;",
                false));
            target.instructions.insert(getStacksCall, hook);

            log("SSN " + containerName + " periodic virtual-stock refresh hook installed.");
            return writeClass(node);
        } catch (Throwable error) {
            log("Could not transform SSN " + containerName + " periodic refresh: " + error);
            return basicClass;
        }
    }

    /**
     * SSN's InsertMessage response refresh sends TileMaster.getStacks() directly,
     * so the client loses the virtual-stock entries added by RequestMessage.
     * Append the same known stacks to that response list, immediately after the
     * physical snapshot is produced. This does not alter insertion or EMC logic.
     */
    private static byte[] transformCursorRefresh(byte[] basicClass) {
        try {
            ClassNode classNode = new ClassNode();
            new ClassReader(basicClass).accept(classNode, ClassReader.EXPAND_FRAMES);

            FieldNode playerField = null;
            int playerFields = 0;
            for (Object fieldObject : classNode.fields) {
                FieldNode field = (FieldNode) fieldObject;
                if (PLAYER_CAPTURE_FIELD.equals(field.name)) {
                    playerFields++;
                    playerField = field;
                }
            }
            if (playerFields != 1 || playerField == null
                || (playerField.access & Opcodes.ACC_STATIC) != 0
                || !isSupportedPlayerDescriptor(playerField.desc)) {
                log("SSN InsertMessage response captures were missing or ambiguous; refresh left untouched.");
                return basicClass;
            }

            MethodNode target = null;
            int runMethods = 0;
            for (Object methodObject : classNode.methods) {
                MethodNode method = (MethodNode) methodObject;
                if ("run".equals(method.name) && "()V".equals(method.desc)) {
                    target = method;
                    runMethods++;
                }
            }
            if (runMethods != 1 || target == null || (target.access & Opcodes.ACC_STATIC) != 0) {
                log("SSN InsertMessage response run method was missing or ambiguous; refresh left untouched.");
                return basicClass;
            }

            MethodInsnNode getStacksCall = null;
            MethodInsnNode refreshConstructor = null;
            MethodInsnNode existingHook = null;
            int getStacksCalls = 0;
            int refreshConstructors = 0;
            int existingHooks = 0;
            for (AbstractInsnNode instruction : target.instructions.toArray()) {
                if (!(instruction instanceof MethodInsnNode)) {
                    continue;
                }
                MethodInsnNode call = (MethodInsnNode) instruction;
                if (TILE_MASTER.equals(call.owner) && "getStacks".equals(call.name)
                    && "()Ljava/util/List;".equals(call.desc)) {
                    getStacksCalls++;
                    getStacksCall = call;
                }
                if (STACK_REFRESH_MESSAGE.equals(call.owner) && "<init>".equals(call.name)) {
                    refreshConstructors++;
                    refreshConstructor = call;
                }
                if (VIRTUAL_HOOK_OWNER.equals(call.owner)
                    && "appendKnownStacks".equals(call.name)) {
                    existingHooks++;
                    existingHook = call;
                }
            }

            if (getStacksCalls != 1 || refreshConstructors != 1
                || getStacksCall == null || refreshConstructor == null
                || !isBefore(getStacksCall, refreshConstructor)) {
                log("SSN InsertMessage response bytecode was missing or ambiguous; refresh left untouched.");
                return basicClass;
            }

            String hookDescriptor = "(Ljava/util/List;Lnet/minecraft/entity/player/EntityPlayerMP;"
                + TILE_MASTER_DESC + ")Ljava/util/List;";
            if (existingHooks == 1) {
                if (hookDescriptor.equals(existingHook.desc)
                    && isBetween(existingHook, getStacksCall, refreshConstructor)) {
                    return basicClass;
                }
                log("SSN InsertMessage response already has an ambiguous virtual-stock hook; left untouched.");
                return basicClass;
            }
            if (existingHooks != 0) {
                log("SSN InsertMessage response has ambiguous virtual-stock hooks; left untouched.");
                return basicClass;
            }

            AbstractInsnNode receiver = previousOpcode(getStacksCall);
            if (!(receiver instanceof VarInsnNode) || receiver.getOpcode() != Opcodes.ALOAD) {
                log("SSN InsertMessage getStacks receiver was not a local variable; left untouched.");
                return basicClass;
            }
            int masterSlot = ((VarInsnNode) receiver).var;
            int matchingLocals = 0;
            if (target.localVariables != null) {
                for (Object object : target.localVariables) {
                    LocalVariableNode local = (LocalVariableNode) object;
                    if (local.index == masterSlot && TILE_MASTER_DESC.equals(local.desc)
                        && isBefore(local.start, getStacksCall) && isBefore(getStacksCall, local.end)) {
                        matchingLocals++;
                    }
                }
            }
            if (masterSlot == 0 || matchingLocals != 1) {
                log("SSN InsertMessage master local was missing or ambiguous; refresh left untouched.");
                return basicClass;
            }

            InsnList hook = new InsnList();
            hook.add(new VarInsnNode(Opcodes.ALOAD, 0));
            hook.add(new FieldInsnNode(Opcodes.GETFIELD, classNode.name,
                playerField.name, playerField.desc));
            hook.add(new org.objectweb.asm.tree.TypeInsnNode(Opcodes.CHECKCAST,
                "net/minecraft/entity/player/EntityPlayerMP"));
            hook.add(new VarInsnNode(Opcodes.ALOAD, masterSlot));
            hook.add(new MethodInsnNode(Opcodes.INVOKESTATIC, VIRTUAL_HOOK_OWNER,
                "appendKnownStacks", hookDescriptor, false));
            target.instructions.insert(getStacksCall, hook);

            log("SSN InsertMessage response virtual-stock refresh hook installed.");
            return writeClass(classNode);
        } catch (Throwable error) {
            log("Could not transform SSN InsertMessage response refresh: " + error);
            return basicClass;
        }
    }

    private static AbstractInsnNode previousOpcode(AbstractInsnNode instruction) {
        AbstractInsnNode previous = instruction == null ? null : instruction.getPrevious();
        while (previous != null && (previous.getType() == AbstractInsnNode.LABEL
            || previous.getType() == AbstractInsnNode.LINE
            || previous.getType() == AbstractInsnNode.FRAME)) {
            previous = previous.getPrevious();
        }
        return previous;
    }

    private static boolean isBefore(AbstractInsnNode first, AbstractInsnNode second) {
        for (AbstractInsnNode instruction = first; instruction != null;
             instruction = instruction.getNext()) {
            if (instruction == second) {
                return true;
            }
        }
        return false;
    }

    private static boolean isBetween(AbstractInsnNode middle, AbstractInsnNode first,
                                     AbstractInsnNode last) {
        return isBefore(first, middle) && isBefore(middle, last);
    }

    private static byte[] transformCursorInsert(byte[] basicClass) {
        try {
            ClassNode classNode = new ClassNode();
            new ClassReader(basicClass).accept(classNode, ClassReader.EXPAND_FRAMES);

            FieldNode playerField = null;
            for (Object fieldObject : classNode.fields) {
                FieldNode field = (FieldNode) fieldObject;
                if (PLAYER_CAPTURE_FIELD.equals(field.name)) {
                    if ((field.access & Opcodes.ACC_STATIC) != 0
                        || !isSupportedPlayerDescriptor(field.desc)
                        || playerField != null) {
                        log("Captured player field is static, invalid, or ambiguous; "
                            + "cursor insertion was not transformed.");
                        return basicClass;
                    }
                    playerField = field;
                }
            }

            if (playerField == null) {
                log("Captured player field was not found; cursor insertion was not transformed.");
                return basicClass;
            }

            int originalCalls = 0;
            int existingHooks = 0;
            String stackDescriptor = null;

            for (Object methodObject : classNode.methods) {
                MethodNode method = (MethodNode) methodObject;
                if (!"run".equals(method.name) || !"()V".equals(method.desc)) {
                    continue;
                }

                for (AbstractInsnNode instruction = method.instructions.getFirst();
                     instruction != null; instruction = instruction.getNext()) {
                    if (!(instruction instanceof MethodInsnNode)) {
                        continue;
                    }
                    MethodInsnNode call = (MethodInsnNode) instruction;
                    if (isHookCall(call)) {
                        existingHooks++;
                    } else if (isManualTileInsert(call)) {
                        String currentDescriptor = extractStackDescriptor(call.desc);
                        if (currentDescriptor == null
                            || (stackDescriptor != null && !stackDescriptor.equals(currentDescriptor))) {
                            log("SSN cursor insertStack descriptor changed; class left untouched.");
                            return basicClass;
                        }
                        stackDescriptor = currentDescriptor;
                        originalCalls++;
                    }
                }
            }

            if (existingHooks == 2 && originalCalls == 0) {
                return basicClass;
            }
            if (existingHooks != 0 || originalCalls != 2 || stackDescriptor == null) {
                log("Expected 2 cursor insertion calls; found " + originalCalls
                    + ". Cursor handler left untouched.");
                return basicClass;
            }

            String hookDescriptor = "(" + TILE_MASTER_DESC + stackDescriptor + "Z"
                + playerField.desc + ")I";
            int replaced = 0;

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
                        if (isManualTileInsert(call)
                            && ("(" + stackDescriptor + "Z)I").equals(call.desc)) {
                            InsnList loadPlayer = new InsnList();
                            loadPlayer.add(new VarInsnNode(Opcodes.ALOAD, 0));
                            loadPlayer.add(new FieldInsnNode(
                                Opcodes.GETFIELD, classNode.name, playerField.name, playerField.desc
                            ));
                            method.instructions.insertBefore(call, loadPlayer);
                            method.instructions.set(call, new MethodInsnNode(
                                Opcodes.INVOKESTATIC, HOOK_OWNER, HOOK_NAME, hookDescriptor, false
                            ));
                            replaced++;
                        }
                    }
                    instruction = next;
                }
            }

            if (replaced != 2) {
                log("Replaced " + replaced + " of 2 cursor insertion calls; class left untouched.");
                return basicClass;
            }

            log("SSN cursor insertion hook installed.");
            return writeClass(classNode);
        } catch (Throwable error) {
            log("Could not transform SSN cursor InsertMessage: " + error);
            return basicClass;
        }
    }

    private static byte[] transformShiftClick(byte[] basicClass) {
        try {
            ClassNode classNode = new ClassNode();
            new ClassReader(basicClass).accept(classNode, ClassReader.EXPAND_FRAMES);

            MethodNode targetMethod = null;
            String stackDescriptor = null;
            String playerDescriptor = null;
            int playerLocal = -1;
            int originalCalls = 0;
            int existingHooks = 0;

            // The method overrides a Minecraft Container method, so its name can be
            // reobfuscated. Locate it by the TileMaster.insertStack call and the
            // first EntityPlayer-like object argument, not by its Java source name.
            for (Object methodObject : classNode.methods) {
                MethodNode method = (MethodNode) methodObject;
                int methodOriginalCalls = 0;
                int methodHookCalls = 0;
                String methodStackDescriptor = null;

                for (AbstractInsnNode instruction = method.instructions.getFirst();
                     instruction != null; instruction = instruction.getNext()) {
                    if (!(instruction instanceof MethodInsnNode)) {
                        continue;
                    }
                    MethodInsnNode call = (MethodInsnNode) instruction;
                    if (isHookCall(call)) {
                        methodHookCalls++;
                    } else if (isManualTileInsert(call)) {
                        String currentDescriptor = extractStackDescriptor(call.desc);
                        if (currentDescriptor == null
                            || (methodStackDescriptor != null
                                && !methodStackDescriptor.equals(currentDescriptor))) {
                            log("SSN shift-click insertStack descriptor changed; class left untouched.");
                            return basicClass;
                        }
                        methodStackDescriptor = currentDescriptor;
                        methodOriginalCalls++;
                    }
                }

                if (methodOriginalCalls == 0 && methodHookCalls == 0) {
                    continue;
                }

                if (targetMethod != null) {
                    log("Multiple methods contain SSN manual insert calls; shift-click transform refused.");
                    return basicClass;
                }

                Type[] arguments = Type.getArgumentTypes(method.desc);
                if (arguments.length < 1
                    || arguments[0].getSort() != Type.OBJECT
                    || !isSupportedPlayerDescriptor(arguments[0].getDescriptor())
                    || (method.access & Opcodes.ACC_STATIC) != 0) {
                    log("SSN shift-click method has no supported instance player argument; class left untouched.");
                    return basicClass;
                }

                targetMethod = method;
                playerDescriptor = arguments[0].getDescriptor();
                playerLocal = 1;
                stackDescriptor = methodStackDescriptor;
                originalCalls = methodOriginalCalls;
                existingHooks = methodHookCalls;
            }

            if (targetMethod == null) {
                log("SSN ContainerNetworkBase shift-click insertion method was not found.");
                return basicClass;
            }

            if (existingHooks == 1 && originalCalls == 0) {
                return basicClass;
            }
            if (existingHooks != 0 || originalCalls != 1 || stackDescriptor == null) {
                log("Expected 1 shift-click insertion call; found " + originalCalls
                    + ". Shift-click method left untouched.");
                return basicClass;
            }

            String hookDescriptor = "(" + TILE_MASTER_DESC + stackDescriptor + "Z"
                + playerDescriptor + ")I";
            int replaced = 0;

            AbstractInsnNode instruction = targetMethod.instructions.getFirst();
            while (instruction != null) {
                AbstractInsnNode next = instruction.getNext();
                if (instruction instanceof MethodInsnNode) {
                    MethodInsnNode call = (MethodInsnNode) instruction;
                    if (isManualTileInsert(call)
                        && ("(" + stackDescriptor + "Z)I").equals(call.desc)) {
                        InsnList loadPlayer = new InsnList();
                        loadPlayer.add(new VarInsnNode(Opcodes.ALOAD, playerLocal));
                        targetMethod.instructions.insertBefore(call, loadPlayer);
                        targetMethod.instructions.set(call, new MethodInsnNode(
                            Opcodes.INVOKESTATIC, HOOK_OWNER, HOOK_NAME, hookDescriptor, false
                        ));
                        replaced++;
                    }
                }
                instruction = next;
            }

            if (replaced != 1) {
                log("Replaced " + replaced + " of 1 shift-click insertion calls; class left untouched.");
                return basicClass;
            }

            log("SSN player-inventory shift-click insertion hook installed.");
            return writeClass(classNode);
        } catch (Throwable error) {
            log("Could not transform SSN ContainerNetworkBase shift-click: " + error);
            return basicClass;
        }
    }

    private static boolean matches(String target, String name, String transformedName) {
        return target.equals(name) || target.equals(transformedName);
    }

    private static boolean isHookCall(MethodInsnNode call) {
        return Opcodes.INVOKESTATIC == call.getOpcode()
            && HOOK_OWNER.equals(call.owner)
            && HOOK_NAME.equals(call.name);
    }

    private static boolean isManualTileInsert(MethodInsnNode call) {
        return Opcodes.INVOKEVIRTUAL == call.getOpcode()
            && TILE_MASTER.equals(call.owner)
            && "insertStack".equals(call.name);
    }

    private static String extractStackDescriptor(String methodDescriptor) {
        if (methodDescriptor == null
            || !methodDescriptor.startsWith("(L")
            || !methodDescriptor.endsWith("Z)I")) {
            return null;
        }

        int semicolon = methodDescriptor.indexOf(';', 2);
        if (semicolon != methodDescriptor.length() - 4) {
            return null;
        }

        return methodDescriptor.substring(1, semicolon + 1);
    }

    private static boolean isSupportedPlayerDescriptor(String descriptor) {
        return "Lnet/minecraft/entity/player/EntityPlayer;".equals(descriptor)
            || "Lnet/minecraft/entity/player/EntityPlayerMP;".equals(descriptor);
    }

    private static byte[] writeClass(ClassNode classNode) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        classNode.accept(writer);
        return writer.toByteArray();
    }

    private static void log(String message) {
        System.err.println("[ProjectE Storage Bridge] " + message);
    }
}
