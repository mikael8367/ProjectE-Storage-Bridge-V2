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
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.BasicValue;
import org.objectweb.asm.tree.analysis.BasicVerifier;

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
    private static final String JEI_RECIPE_TARGET =
        "mrriegel/storagenetwork/network/RecipeMessage$1";
    private static final String CRAFTING_RESTOCK_TARGET =
        "mrriegel/storagenetwork/gui/ContainerNetworkBase$SlotCraftingNetwork";
    private static final String CLEAR_RECIPE_TARGET =
        "mrriegel/storagenetwork/network/ClearRecipeMessage";
    private static final String TILE_MASTER_TARGET =
        "mrriegel/storagenetwork/block/master/TileMaster";
    private static final String TILE_MASTER =
        "mrriegel/storagenetwork/block/master/TileMaster";
    private static final String STACK_REFRESH_MESSAGE =
        "mrriegel/storagenetwork/network/StackRefreshClientMessage";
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
                        && "()Z".equals(call.desc)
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
        boolean sneakSizeHelperCalled = false;
        for (Object methodObject : node.methods) {
            MethodNode method = (MethodNode) methodObject;
            for (AbstractInsnNode instruction : method.instructions.toArray()) {
                if (instruction instanceof MethodInsnNode) {
                    MethodInsnNode call = (MethodInsnNode) instruction;
                    if (VIRTUAL_HOOK_OWNER.equals(call.owner)
                        && "normalizeTerminalRequestSize".equals(call.name)
                        && "(ILnet/minecraft/item/ItemStack;ZZ)I".equals(call.desc)) {
                        sneakSizeHelperCalled = true;
                    }
                }
            }
            new Analyzer(new BasicVerifier()).analyze(node.name, method);
        }
        org.junit.Assert.assertTrue("Sneak-click must normalize the requested count to one full stack",
            sneakSizeHelperCalled);
        org.junit.Assert.assertTrue("virtual stock hook must be scoped to the active SSN master", masterArgumentPresent);
        org.junit.Assert.assertTrue("resolver must run after both physical request attempts",
            lastPhysicalRequestIndex < resolveIndex);
        org.junit.Assert.assertTrue("resolver must run before the final SSN delivery check",
            resolveIndex < finalEmptyCheckIndex);
        org.junit.Assert.assertTrue("resolver must run before the network refresh list is built",
            finalEmptyCheckIndex < refreshListIndex);
    }


    @Test
    public void transformsTheActualSimpleStorageNetworkJeiRecipeTransferHandler() throws Exception {
        byte[] original = readDependencyClass(JEI_RECIPE_TARGET + ".class");
        InsertMessageTransformer transformer = new InsertMessageTransformer();
        byte[] transformed = transformer.transform(
            JEI_RECIPE_TARGET.replace('/', '.'), JEI_RECIPE_TARGET.replace('/', '.'), original
        );

        assertNotSame("SSN JEI RecipeMessage must receive the ProjectE virtual-ingredient hook",
            original, transformed);

        ClassNode node = new ClassNode();
        new ClassReader(transformed).accept(node, 0);
        int physicalRequests = 0;
        int virtualResolutions = 0;
        int physicalRequestIndex = -1;
        int virtualResolutionIndex = -1;
        int candidateStoreIndex = -1;
        int index = 0;
        int candidateLocal = -1;

        for (Object methodObject : node.methods) {
            MethodNode method = (MethodNode) methodObject;
            if (!"run".equals(method.name) || !"()V".equals(method.desc)) {
                continue;
            }
            if (method.localVariables != null) {
                for (Object localObject : method.localVariables) {
                    org.objectweb.asm.tree.LocalVariableNode local =
                        (org.objectweb.asm.tree.LocalVariableNode) localObject;
                    if ("stackCurrent".equals(local.name)
                        && ITEM_STACK_DESC.equals(local.desc)) {
                        candidateLocal = local.index;
                    }
                }
            }

            for (AbstractInsnNode instruction : method.instructions.toArray()) {
                if (instruction instanceof MethodInsnNode) {
                    MethodInsnNode call = (MethodInsnNode) instruction;
                    if (TILE_MASTER.equals(call.owner) && "request".equals(call.name)) {
                        physicalRequests++;
                        physicalRequestIndex = index;
                    }
                    if (VIRTUAL_HOOK_OWNER.equals(call.owner)
                        && "resolveVirtualRequest".equals(call.name)) {
                        virtualResolutions++;
                        virtualResolutionIndex = index;
                        org.junit.Assert.assertTrue(
                            "JEI hook must use the existing EMC-backed resolver",
                            call.desc.contains("Lnet/minecraft/entity/player/EntityPlayerMP;")
                                && call.desc.contains("Lmrriegel/storagenetwork/block/master/TileMaster;")
                                && call.desc.endsWith("IZZ)Lnet/minecraft/item/ItemStack;")
                        );
                    }
                }
                if (instruction instanceof org.objectweb.asm.tree.VarInsnNode
                    && instruction.getOpcode() == Opcodes.ASTORE
                    && candidateLocal >= 0
                    && ((org.objectweb.asm.tree.VarInsnNode) instruction).var == candidateLocal
                    && virtualResolutionIndex >= 0 && index > virtualResolutionIndex) {
                    candidateStoreIndex = index;
                }
                index++;
            }
        }

        assertEquals("JEI transfer should contain one physical SSN request site", 1, physicalRequests);
        assertEquals("JEI transfer should resolve each missing candidate through the bridge", 1, virtualResolutions);
        org.junit.Assert.assertTrue("Virtual EMC resolution must run after SSN physical extraction",
            physicalRequestIndex >= 0 && physicalRequestIndex < virtualResolutionIndex);
        org.junit.Assert.assertTrue("Resolved item must be stored back into the JEI recipe candidate slot",
            candidateStoreIndex > virtualResolutionIndex);

        // Structural hook-count assertions alone cannot detect operand-stack mistakes.
        // Run ASM's data-flow verifier over the transformed real SSN method so an
        // extra POP or a missing resolver argument fails in CI before a client test.
        for (Object methodObject : node.methods) {
            MethodNode method = (MethodNode) methodObject;
            if ("run".equals(method.name) && "()V".equals(method.desc)) {
                new Analyzer(new BasicVerifier()).analyze(node.name, method);
            }
        }

        assertSame("JEI RecipeMessage transformation must be idempotent", transformed,
            transformer.transform(JEI_RECIPE_TARGET.replace('/', '.'),
                JEI_RECIPE_TARGET.replace('/', '.'), transformed));
    }

    @Test
    public void transformsTheActualSimpleStorageNetworkCraftingResultAutoRestock() throws Exception {
        byte[] original = readDependencyClass(CRAFTING_RESTOCK_TARGET + ".class");
        InsertMessageTransformer transformer = new InsertMessageTransformer();
        byte[] transformed = transformer.transform(
            CRAFTING_RESTOCK_TARGET.replace('/', '.'),
            CRAFTING_RESTOCK_TARGET.replace('/', '.'),
            original
        );
        assertNotSame("Craft output pickup must receive ProjectE virtual restocking",
            original, transformed);

        ClassNode node = new ClassNode();
        new ClassReader(transformed).accept(node, 0);
        int requestCount = 0;
        int resolverCount = 0;
        int requestIndex = -1;
        int resolverIndex = -1;
        boolean foundOnTake = false;
        boolean matrixAccessor = false;
        int instructionIndex = 0;
        for (Object methodObject : node.methods) {
            MethodNode method = (MethodNode) methodObject;
            if (!"(Lnet/minecraft/entity/player/EntityPlayer;Lnet/minecraft/item/ItemStack;)"
                .concat("Lnet/minecraft/item/ItemStack;").equals(method.desc)) {
                continue;
            }
            foundOnTake = true;
            for (AbstractInsnNode instruction : method.instructions.toArray()) {
                if (instruction instanceof MethodInsnNode) {
                    MethodInsnNode call = (MethodInsnNode) instruction;
                    if (TILE_MASTER.equals(call.owner) && "request".equals(call.name)) {
                        requestCount++;
                        requestIndex = instructionIndex;
                    }
                    if ("mrriegel/storagenetwork/gui/ContainerNetworkBase".equals(call.owner)
                        && "getCraftMatrix".equals(call.name)
                        && "()Lnet/minecraft/inventory/InventoryCrafting;".equals(call.desc)) {
                        matrixAccessor = true;
                    }
                    if (VIRTUAL_HOOK_OWNER.equals(call.owner)
                        && "resolveCraftingRestock".equals(call.name)) {
                        resolverCount++;
                        resolverIndex = instructionIndex;
                        org.junit.Assert.assertTrue("Craft restock must use guarded transactional matrix placement",
                            call.desc.endsWith("IIZZ)Lnet/minecraft/item/ItemStack;")
                                && call.desc.contains("Lnet/minecraft/entity/player/EntityPlayerMP;")
                                && call.desc.contains("Lmrriegel/storagenetwork/block/master/TileMaster;")
                                && call.desc.contains("Lnet/minecraft/inventory/InventoryCrafting;"));
                    }
                }
                instructionIndex++;
            }
            new Analyzer(new BasicVerifier()).analyze(node.name, method);
        }
        assertEquals(1, requestCount);
        assertEquals(1, resolverCount);
        org.junit.Assert.assertTrue("Pinned SSN crafting result inner class must be found", foundOnTake);
        org.junit.Assert.assertTrue("Transactional restock must run after physical network extraction",
            requestIndex >= 0 && requestIndex < resolverIndex);
        org.junit.Assert.assertTrue("Transactional restock must use the active container's crafting matrix",
            matrixAccessor);
        assertSame("Craft restock transform must be idempotent", transformed,
            transformer.transform(CRAFTING_RESTOCK_TARGET.replace('/', '.'),
                CRAFTING_RESTOCK_TARGET.replace('/', '.'), transformed));
    }

    @Test
    public void transformsPinnedInsertMessageResponseRefreshAndIsIdempotent() throws Exception {
        byte[] original = readDependencyClass(CURSOR_TARGET + ".class");
        InsertMessageTransformer transformer = new InsertMessageTransformer();
        byte[] transformed = transformer.transform(
            CURSOR_TARGET.replace('/', '.'), CURSOR_TARGET.replace('/', '.'), original);

        assertNotSame("Pinned SSN response bytecode must receive the virtual-list refresh hook",
            original, transformed);
        assertHookCount(transformed, 2, "run");
        assertCursorRefreshHook(transformed);
        assertSame("Cursor response refresh transformation must be idempotent", transformed,
            transformer.transform(CURSOR_TARGET.replace('/', '.'),
                CURSOR_TARGET.replace('/', '.'), transformed));
    }

    @Test
    public void transformsUnambiguousRefreshWithoutChangingInsertLogic() {
        byte[] original = createRefreshOnlyClass(0, 1);
        InsertMessageTransformer transformer = new InsertMessageTransformer();
        byte[] transformed = transformer.transform(
            CURSOR_TARGET.replace('/', '.'), CURSOR_TARGET.replace('/', '.'), original);
        assertNotSame("Valid refresh must be transformed", original, transformed);
        assertCursorRefreshHook(transformed);
        assertSame("Refresh transformation must be idempotent", transformed,
            transformer.transform(CURSOR_TARGET.replace('/', '.'),
                CURSOR_TARGET.replace('/', '.'), transformed));
    }

    @Test
    public void failsClosedWhenInsertMessageRefreshCallsAreAmbiguous() {
        byte[] original = createRefreshOnlyClass(1, 1);
        byte[] transformed = new InsertMessageTransformer().transform(
            CURSOR_TARGET.replace('/', '.'), CURSOR_TARGET.replace('/', '.'), original);
        assertSame("Multiple getStacks refresh sites must not be guessed", original, transformed);
    }

    @Test
    public void failsClosedWhenInsertMessageHasMultipleResponseRefreshes() {
        byte[] original = createRefreshOnlyClass(0, 2);
        byte[] transformed = new InsertMessageTransformer().transform(
            CURSOR_TARGET.replace('/', '.'), CURSOR_TARGET.replace('/', '.'), original);
        assertSame("Multiple refresh messages must not be guessed", original, transformed);
    }

    @Test
    public void optimizesTheActualSimpleStorageNetworkPhysicalStackMerge() throws Exception {
        byte[] original = readDependencyClass(TILE_MASTER_TARGET + ".class");
        InsertMessageTransformer transformer = new InsertMessageTransformer();
        byte[] transformed = transformer.transform(
            TILE_MASTER_TARGET.replace('/', '.'), TILE_MASTER_TARGET.replace('/', '.'), original
        );

        assertNotSame("TileMaster's quadratic physical list merge must be optimized", original, transformed);
        ClassNode node = new ClassNode();
        new ClassReader(transformed).accept(node, 0);
        int hooks = 0;
        for (Object methodObject : node.methods) {
            MethodNode method = (MethodNode) methodObject;
            if (!"addOrMergeIntoList".equals(method.name)) continue;
            for (AbstractInsnNode instruction : method.instructions.toArray()) {
                if (instruction instanceof MethodInsnNode) {
                    MethodInsnNode call = (MethodInsnNode) instruction;
                    if (VIRTUAL_HOOK_OWNER.equals(call.owner)
                        && "appendPhysicalStack".equals(call.name)
                        && "(Ljava/util/List;Lnet/minecraft/item/ItemStack;)V".equals(call.desc)) {
                        hooks++;
                    }
                }
            }
        }
        assertEquals(1, hooks);
        assertSame("TileMaster stack merge transformation must be idempotent", transformed,
            transformer.transform(TILE_MASTER_TARGET.replace('/', '.'), TILE_MASTER_TARGET.replace('/', '.'), transformed));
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
    public void transformsAllPeriodicTerminalRefreshPathsFromPinnedSsnDependency() throws Exception {
        String[] targets = {
            "mrriegel/storagenetwork/block/request/ContainerRequest",
            "mrriegel/storagenetwork/gui/fb/ContainerFastRequest",
            "mrriegel/storagenetwork/item/remote/ContainerRemote",
            "mrriegel/storagenetwork/gui/fb/ContainerFastRemote",
            "mrriegel/storagenetwork/block/inventory/ContainerInventory"
        };

        for (String target : targets) {
            byte[] original = readDependencyClass(target + ".class");
            InsertMessageTransformer transformer = new InsertMessageTransformer();
            byte[] transformed = transformer.transform(
                target.replace('/', '.'), target.replace('/', '.'), original
            );

            assertNotSame("Periodic terminal refresh must be patched for " + target, original, transformed);
            assertPeriodicAppendHook(transformed, target);

            byte[] transformedAgain = transformer.transform(
                target.replace('/', '.'), target.replace('/', '.'), transformed
            );
            assertSame("Periodic refresh transformation must be idempotent for " + target,
                transformed, transformedAgain);
        }
    }

    private static void assertPeriodicAppendHook(byte[] bytes, String target) {
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, 0);

        int getStacks = 0;
        int appendHooks = 0;
        boolean hookUsesPlayerAndMaster = false;
        boolean checkedPlayerCast = false;

        for (Object methodObject : node.methods) {
            MethodNode method = (MethodNode) methodObject;
            if (!"(Lnet/minecraft/entity/player/EntityPlayer;)Z".equals(method.desc)) {
                continue;
            }

            AbstractInsnNode[] instructions = method.instructions.toArray();
            for (int index = 0; index < instructions.length; index++) {
                AbstractInsnNode instruction = instructions[index];
                if (!(instruction instanceof MethodInsnNode)) {
                    continue;
                }

                MethodInsnNode call = (MethodInsnNode) instruction;
                if (TILE_MASTER.equals(call.owner) && "getStacks".equals(call.name)) {
                    getStacks++;
                    int next = index + 1;
                    while (next < instructions.length
                        && (instructions[next].getType() == AbstractInsnNode.LABEL
                            || instructions[next].getType() == AbstractInsnNode.LINE
                            || instructions[next].getType() == AbstractInsnNode.FRAME)) {
                        next++;
                    }
                    if (next + 3 < instructions.length
                        && instructions[next] instanceof org.objectweb.asm.tree.VarInsnNode
                        && instructions[next].getOpcode() == Opcodes.ALOAD
                        && ((org.objectweb.asm.tree.VarInsnNode) instructions[next]).var == 1
                        && instructions[next + 1] instanceof org.objectweb.asm.tree.TypeInsnNode
                        && instructions[next + 1].getOpcode() == Opcodes.CHECKCAST
                        && "net/minecraft/entity/player/EntityPlayerMP".equals(
                            ((org.objectweb.asm.tree.TypeInsnNode) instructions[next + 1]).desc)
                        && instructions[next + 2] instanceof org.objectweb.asm.tree.VarInsnNode
                        && instructions[next + 2].getOpcode() == Opcodes.ALOAD) {
                        checkedPlayerCast = true;
                    }
                }

                if (VIRTUAL_HOOK_OWNER.equals(call.owner) && "appendKnownStacks".equals(call.name)) {
                    appendHooks++;
                    hookUsesPlayerAndMaster =
                        call.desc.contains("Lnet/minecraft/entity/player/EntityPlayerMP;")
                        && call.desc.contains("Lmrriegel/storagenetwork/block/master/TileMaster;");
                }
            }
        }

        assertEquals("Expected one periodic getStacks call for " + target, 1, getStacks);
        assertEquals("Expected one periodic virtual-stock hook for " + target, 1, appendHooks);
        org.junit.Assert.assertTrue("Hook must receive the server player and active master for " + target,
            hookUsesPlayerAndMaster && checkedPlayerCast);
    }

    @Test
    public void manualCursorAndShiftClickBytecodeUsesGuardedConversionHooks() throws Exception {
        InsertMessageTransformer transformer = new InsertMessageTransformer();
        byte[] cursor = readDependencyClass(CURSOR_TARGET + ".class");
        byte[] transformedCursor = transformer.transform(
            CURSOR_TARGET.replace('/', '.'), CURSOR_TARGET.replace('/', '.'), cursor);
        assertNotSame("Cursor insertion handler must be transformed", cursor, transformedCursor);
        assertHookCount(transformedCursor, 2, "run");
        assertHookDescriptorContains(transformedCursor, PLAYER_DESC);
        assertSame("Cursor transformation must be idempotent", transformedCursor,
            transformer.transform(CURSOR_TARGET.replace('/', '.'), CURSOR_TARGET.replace('/', '.'), transformedCursor));

        byte[] shift = readDependencyClass(SHIFT_CLICK_TARGET + ".class");
        byte[] transformedShift = transformer.transform(
            SHIFT_CLICK_TARGET.replace('/', '.'), SHIFT_CLICK_TARGET.replace('/', '.'), shift);
        assertNotSame("Player shift-click handler must be transformed", shift, transformedShift);
        assertHookCount(transformedShift, 1, null);
        assertHookDescriptorContains(transformedShift, ENTITY_PLAYER_DESC);
        assertSame("Shift-click transformation must be idempotent", transformedShift,
            transformer.transform(SHIFT_CLICK_TARGET.replace('/', '.'), SHIFT_CLICK_TARGET.replace('/', '.'), transformedShift));

        byte[] syntheticCursor = createCursorInsertClass(2);
        byte[] syntheticCursorResult = transformer.transform(
            CURSOR_TARGET.replace('/', '.'), CURSOR_TARGET.replace('/', '.'), syntheticCursor);
        assertNotSame(syntheticCursor, syntheticCursorResult);
        assertHookCount(syntheticCursorResult, 2, "run");

        byte[] syntheticShift = createShiftClickClass(1);
        byte[] syntheticShiftResult = transformer.transform(
            SHIFT_CLICK_TARGET.replace('/', '.'), SHIFT_CLICK_TARGET.replace('/', '.'), syntheticShift);
        assertNotSame(syntheticShift, syntheticShiftResult);
        assertHookCount(syntheticShiftResult, 1, null);
    }

    @Test
    public void virtualResolverLeavesDeliveryToSsn() throws Exception {
        ClassNode node = new ClassNode();
        new ClassReader(readDependencyClass(VIRTUAL_HOOK_OWNER + ".class")).accept(node, 0);
        boolean found = false;
        for (Object methodObject : node.methods) {
            MethodNode method = (MethodNode) methodObject;
            if (!"resolveVirtualRequest".equals(method.name)) continue;
            found = true;
            for (AbstractInsnNode instruction : method.instructions.toArray()) {
                if (instruction instanceof MethodInsnNode) {
                    MethodInsnNode call = (MethodInsnNode) instruction;
                    org.junit.Assert.assertFalse("Resolver must not deliver items itself",
                        "net/minecraftforge/items/ItemHandlerHelper".equals(call.owner)
                        && "giveItemToPlayer".equals(call.name));
                }
            }
        }
        org.junit.Assert.assertTrue("Virtual resolver must exist", found);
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
    public void failsClosedWhenCursorCapturedPlayerDescriptorIsUnsupported() {
        byte[] original = createCursorInsertClass(2, false, "Ljava/lang/Object;");
        byte[] transformed = new InsertMessageTransformer().transform(
            CURSOR_TARGET.replace('/', '.'), CURSOR_TARGET.replace('/', '.'), original
        );
        assertSame(original, transformed);
    }

    @Test
    public void failsClosedWhenShiftClickPlayerDescriptorIsUnsupported() {
        byte[] original = createShiftClickClass(1, "Ljava/lang/Object;");
        byte[] transformed = new InsertMessageTransformer().transform(
            SHIFT_CLICK_TARGET.replace('/', '.'), SHIFT_CLICK_TARGET.replace('/', '.'), original
        );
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

    private static void assertCursorRefreshHook(byte[] bytes) {
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, 0);

        int getStacks = 0;
        int appendKnownStacks = 0;
        int refreshConstructor = 0;
        int getStacksIndex = -1;
        int hookIndex = -1;
        int constructorIndex = -1;
        int index = 0;
        for (Object methodObject : node.methods) {
            MethodNode method = (MethodNode) methodObject;
            if (!"run".equals(method.name) || !"()V".equals(method.desc)) continue;
            for (AbstractInsnNode instruction : method.instructions.toArray()) {
                if (instruction instanceof MethodInsnNode) {
                    MethodInsnNode call = (MethodInsnNode) instruction;
                    if (TILE_MASTER.equals(call.owner) && "getStacks".equals(call.name)
                        && "()Ljava/util/List;".equals(call.desc)) {
                        getStacks++;
                        getStacksIndex = index;
                    }
                    if (VIRTUAL_HOOK_OWNER.equals(call.owner)
                        && "appendKnownStacks".equals(call.name)) {
                        appendKnownStacks++;
                        hookIndex = index;
                        assertEquals("Virtual stack hook must use the scoped server-player/master overload",
                            "(Ljava/util/List;Lnet/minecraft/entity/player/EntityPlayerMP;L"
                                + TILE_MASTER + ";)Ljava/util/List;", call.desc);
                    }
                    if (STACK_REFRESH_MESSAGE.equals(call.owner) && "<init>".equals(call.name)) {
                        refreshConstructor++;
                        constructorIndex = index;
                    }
                }
                index++;
            }
        }
        assertEquals("Expected exactly one physical response snapshot", 1, getStacks);
        assertEquals("Expected exactly one virtual-list append", 1, appendKnownStacks);
        assertEquals("Expected exactly one SSN refresh message", 1, refreshConstructor);
        org.junit.Assert.assertTrue("Virtual list must be appended after physical getStacks",
            getStacksIndex < hookIndex);
        org.junit.Assert.assertTrue("Virtual list must be appended before refresh message construction",
            hookIndex < constructorIndex);
    }

    private static byte[] createRefreshOnlyClass(int extraGetStacksCalls, int refreshMessages) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, CURSOR_TARGET, null,
            "java/lang/Object", null);
        writer.visitField(Opcodes.ACC_PRIVATE | Opcodes.ACC_FINAL | Opcodes.ACC_SYNTHETIC,
            "val$player", PLAYER_DESC, null, null).visitEnd();
        org.objectweb.asm.MethodVisitor method = writer.visitMethod(
            Opcodes.ACC_PUBLIC, "run", "()V", null, null);
        method.visitCode();
        org.objectweb.asm.Label start = new org.objectweb.asm.Label();
        org.objectweb.asm.Label end = new org.objectweb.asm.Label();
        method.visitInsn(Opcodes.ACONST_NULL);
        method.visitVarInsn(Opcodes.ASTORE, 1);
        method.visitLabel(start);
        for (int i = 0; i < extraGetStacksCalls; i++) {
            method.visitVarInsn(Opcodes.ALOAD, 1);
            method.visitMethodInsn(Opcodes.INVOKEVIRTUAL, TILE_MASTER, "getStacks",
                "()Ljava/util/List;", false);
            method.visitInsn(Opcodes.POP);
        }
        for (int i = 0; i < refreshMessages; i++) {
            method.visitVarInsn(Opcodes.ALOAD, 1);
            method.visitMethodInsn(Opcodes.INVOKEVIRTUAL, TILE_MASTER, "getStacks",
                "()Ljava/util/List;", false);
            method.visitVarInsn(Opcodes.ASTORE, 2);
            method.visitTypeInsn(Opcodes.NEW, STACK_REFRESH_MESSAGE);
            method.visitInsn(Opcodes.DUP);
            method.visitVarInsn(Opcodes.ALOAD, 2);
            method.visitMethodInsn(Opcodes.INVOKESPECIAL, STACK_REFRESH_MESSAGE, "<init>",
                "(Ljava/util/List;)V", false);
            method.visitInsn(Opcodes.POP);
        }
        method.visitLabel(end);
        method.visitInsn(Opcodes.RETURN);
        method.visitLocalVariable("tileMaster", "L" + TILE_MASTER + ";", null, start, end, 1);
        method.visitMaxs(0, 3);
        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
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
        return createCursorInsertClass(calls, staticPlayerField, PLAYER_DESC);
    }

    private static byte[] createCursorInsertClass(int calls, boolean staticPlayerField,
                                                  String playerDescriptor) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, CURSOR_TARGET, null, "java/lang/Object", null);
        writer.visitField(
            Opcodes.ACC_PRIVATE | Opcodes.ACC_FINAL | Opcodes.ACC_SYNTHETIC
                | (staticPlayerField ? Opcodes.ACC_STATIC : 0),
            "val$player",
            playerDescriptor,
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
        return createShiftClickClass(calls, ENTITY_PLAYER_DESC);
    }

    private static byte[] createShiftClickClass(int calls, String playerDescriptor) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, SHIFT_CLICK_TARGET, null, "java/lang/Object", null);

        org.objectweb.asm.MethodVisitor method = writer.visitMethod(
            Opcodes.ACC_PUBLIC,
            "transferStackInSlot",
            "(" + playerDescriptor + "I)" + ITEM_STACK_DESC,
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
    @Test
    public void transformsTheActualSimpleStorageNetworkCraftingClearPath() throws Exception {
        byte[] original = readDependencyClass(CLEAR_RECIPE_TARGET + ".class");
        InsertMessageTransformer transformer = new InsertMessageTransformer();
        byte[] transformed = transformer.transform(
            CLEAR_RECIPE_TARGET.replace('/', '.'), CLEAR_RECIPE_TARGET.replace('/', '.'), original
        );
        assertNotSame("SSN crafting clear must receive the bridge-safe ingredient return hook",
            original, transformed);

        ClassNode node = new ClassNode();
        new ClassReader(transformed).accept(node, 0);
        int hooks = 0;
        boolean originalPhysicalClearRemains = false;
        for (Object methodObject : node.methods) {
            MethodNode method = (MethodNode) methodObject;
            if (!"clearContainerRecipe".equals(method.name)
                || !"(Lnet/minecraft/entity/player/EntityPlayerMP;Z)V".equals(method.desc)) {
                continue;
            }
            for (AbstractInsnNode instruction : method.instructions.toArray()) {
                if (instruction instanceof MethodInsnNode) {
                    MethodInsnNode call = (MethodInsnNode) instruction;
                    if (VIRTUAL_HOOK_OWNER.equals(call.owner)
                        && "clearBridgeCraftingRecipe".equals(call.name)
                        && "(Lnet/minecraft/entity/player/EntityPlayerMP;Z)V".equals(call.desc)) {
                        hooks++;
                    }
                    if ("mrriegel/storagenetwork/block/master/TileMaster".equals(call.owner)
                        && "insertStack".equals(call.name)) {
                        originalPhysicalClearRemains = true;
                    }
                }
            }
            new Analyzer(new BasicVerifier()).analyze(node.name, method);
        }
        assertEquals("ClearRecipeMessage must invoke the bridge-safe clear hook once", 1, hooks);
        org.junit.Assert.assertFalse("Original clear body must be replaced so it cannot reinsert a second copy",
            originalPhysicalClearRemains);
        assertSame("Crafting clear transformation must be idempotent", transformed,
            transformer.transform(CLEAR_RECIPE_TARGET.replace('/', '.'),
                CLEAR_RECIPE_TARGET.replace('/', '.'), transformed));
    }

}
