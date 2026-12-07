package com.mikael8367.projectestoragebridge.integration;

import com.mikael8367.projectestoragebridge.ProjectEStorageBridge;
import com.mikael8367.projectestoragebridge.block.TileGreenStorageCable;
import moze_intel.projecte.api.ProjectEAPI;
import moze_intel.projecte.api.capabilities.IKnowledgeProvider;
import moze_intel.projecte.api.item.IItemEmc;
import moze_intel.projecte.gameObjs.container.inventory.TransmutationInventory;
import moze_intel.projecte.gameObjs.items.KleinStar;
import moze_intel.projecte.utils.EMCHelper;
import moze_intel.projecte.utils.PlayerHelper;
import moze_intel.projecte.utils.ItemHelper;
import mrriegel.storagenetwork.data.ItemStackMatcher;
import mrriegel.storagenetwork.block.master.TileMaster;
import mrriegel.storagenetwork.gui.IStorageContainer;
import mrriegel.storagenetwork.network.StackRefreshClientMessage;
import mrriegel.storagenetwork.registry.PacketRegistry;
import mrriegel.storagenetwork.util.UtilTileEntity;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.MathHelper;
import net.minecraftforge.items.ItemHandlerHelper;
import net.minecraftforge.items.IItemHandler;

import java.math.BigInteger;
import java.util.List;
import java.util.UUID;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import net.minecraft.item.Item;


/**
 * Exposes a player's persistent ProjectE knowledge as virtual SSN stock.
 *
 * Physical SSN stock always has priority. Virtual withdrawals use ProjectE's
 * TransmutationInventory.removeEmc so Klein Stars and the provider balance follow
 * the same accounting path as the native transmutation table. Manual item-to-EMC
 * conversion is handled by ManualNetworkEmcHooks for player cursor/shift-click deposits.
 */
public final class VirtualKnowledgeNetworkHooks {

    // Enable virtual stock and EMC-backed withdrawals on bridge-cable networks.
    // Manual item-to-EMC conversion is handled by ManualNetworkEmcHooks and is
    // enabled only for explicit server-side cursor and player-inventory shift-click deposits.
    static final boolean VIRTUAL_KNOWLEDGE_HOOKS_ENABLED = true;

    private static final ThreadLocal<Boolean> CAPTURE_CRAFTING_DEBIT = new ThreadLocal<>();
    private static final ThreadLocal<CraftingDebitReceipt> CRAFTING_DEBIT_RECEIPT = new ThreadLocal<>();

    private static final ReferenceQueue<List<ItemStack>> PHYSICAL_LIST_QUEUE = new ReferenceQueue<>();
    private static final Map<IdentityWeakListKey, Map<PhysicalItemKey, List<ItemStack>>> PHYSICAL_MERGE_INDEX =
        new HashMap<>();

    private VirtualKnowledgeNetworkHooks() {
    }

    /**
     * Optimized replacement for SSN TileMaster.addOrMergeIntoList.
     * The per-list index avoids rescanning every previously collected item for
     * each storage stack, while Forge still decides exact NBT stackability.
     */
    public static void appendPhysicalStack(List<ItemStack> stacks, ItemStack stackToAdd) {
        if (stacks == null || stackToAdd == null || stackToAdd.isEmpty()) {
            return;
        }

        synchronized (PHYSICAL_MERGE_INDEX) {
            IdentityWeakListKey expired;
            while ((expired = (IdentityWeakListKey) PHYSICAL_LIST_QUEUE.poll()) != null) {
                PHYSICAL_MERGE_INDEX.remove(expired);
            }

            IdentityWeakListKey lookupKey = new IdentityWeakListKey(stacks, null);
            Map<PhysicalItemKey, List<ItemStack>> buckets = PHYSICAL_MERGE_INDEX.get(lookupKey);
            if (buckets == null) {
                buckets = new HashMap<>();
                for (ItemStack existing : stacks) {
                    if (existing != null && !existing.isEmpty()) {
                        bucketFor(buckets, existing).add(existing);
                    }
                }
                PHYSICAL_MERGE_INDEX.put(
                    new IdentityWeakListKey(stacks, PHYSICAL_LIST_QUEUE), buckets
                );
            }

            List<ItemStack> candidates = bucketFor(buckets, stackToAdd);
            for (ItemStack existing : candidates) {
                if (canSafelyMergePhysicalStacks(existing, stackToAdd)) {
                    existing.setCount(VirtualKnowledgeStackMath.saturatedAdd(
                        existing.getCount(), stackToAdd.getCount()
                    ));
                    return;
                }
            }

            stacks.add(stackToAdd);
            candidates.add(stackToAdd);
        }
    }

    private static List<ItemStack> bucketFor(
        Map<PhysicalItemKey, List<ItemStack>> buckets, ItemStack stack
    ) {
        PhysicalItemKey key = new PhysicalItemKey(stack.getItem(), stack.getMetadata());
        List<ItemStack> candidates = buckets.get(key);
        if (candidates == null) {
            candidates = new ArrayList<>();
            buckets.put(key, candidates);
        }
        return candidates;
    }

    private static final class IdentityWeakListKey extends WeakReference<List<ItemStack>> {
        private final int identityHash;

        private IdentityWeakListKey(List<ItemStack> list, ReferenceQueue<List<ItemStack>> queue) {
            super(list, queue);
            identityHash = System.identityHashCode(list);
        }

        @Override
        public int hashCode() {
            return identityHash;
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) return true;
            if (!(other instanceof IdentityWeakListKey)) return false;
            List<ItemStack> mine = get();
            List<ItemStack> theirs = ((IdentityWeakListKey) other).get();
            return mine != null && mine == theirs;
        }
    }

    private static final class PhysicalItemKey {
        private final Item item;
        private final int metadata;

        private PhysicalItemKey(Item item, int metadata) {
            this.item = item;
            this.metadata = metadata;
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) return true;
            if (!(other instanceof PhysicalItemKey)) return false;
            PhysicalItemKey key = (PhysicalItemKey) other;
            return item == key.item && metadata == key.metadata;
        }

        @Override
        public int hashCode() {
            return 31 * System.identityHashCode(item) + metadata;
        }
    }


    /**
     * EMC values in ProjectE do not account for arbitrary NBT or serialized
     * Forge capability payloads. Keep such stacks physical-only to prevent
     * converting valuable container contents/data for the base item's EMC.
     */
    public static boolean isSafeVirtualTemplate(ItemStack stack) {
        // ProjectE EMCHelper.getEmcValue() calls IItemEmc.getStoredEmc() when
        // the stack has no StoredEMC tag. That is an arbitrary third-party callback,
        // so EMC-holder items must stay physical unless their callback is explicitly audited.
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        boolean hasTag = stack.hasTagCompound();
        boolean emcHolder = stack.getItem() instanceof IItemEmc;
        if (!isSafeVirtualTemplateState(hasTag, emcHolder, false)) {
            return false;
        }
        return isSafeVirtualTemplateState(hasTag, emcHolder, hasForgeCapabilityPayload(stack));
    }

    static boolean isSafeVirtualTemplateState(boolean hasTag, boolean emcHolder, boolean hasForgeCaps) {
        return !hasTag && !emcHolder && !hasForgeCaps;
    }

    static boolean hasForgeCapabilityPayload(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        try {
            return stack.serializeNBT().hasKey("ForgeCaps");
        } catch (RuntimeException error) {
            logWarn("Could not inspect item capabilities; treating the stack as capability-bearing.", error);
            return true;
        }
    }

    static boolean canSafelyMergePhysicalStacks(ItemStack existing, ItemStack incoming) {
        return existing != null && !existing.isEmpty()
            && incoming != null && !incoming.isEmpty()
            && !(existing.getItem() instanceof IItemEmc)
            && !(incoming.getItem() instanceof IItemEmc)
            && !hasForgeCapabilityPayload(existing)
            && !hasForgeCapabilityPayload(incoming)
            && ItemHandlerHelper.canItemStacksStack(existing, incoming);
    }

    static boolean canSafelyMergePlayerInventoryStacks(ItemStack existing, ItemStack incoming) {
        return existing != null && !existing.isEmpty()
            && incoming != null && !incoming.isEmpty()
            && isSafeVirtualTemplate(existing) && isSafeVirtualTemplate(incoming)
            && ItemHandlerHelper.canItemStacksStack(existing, incoming);
    }

    /**
     * Adds affordable learned items to the list sent to the SSN terminal.
     * The returned list is a defensive snapshot; storage-owned stacks are never mutated.
     */
    public static List<ItemStack> appendKnownStacks(List<ItemStack> networkStacks, EntityPlayerMP player, TileMaster master) {
        if (!VIRTUAL_KNOWLEDGE_HOOKS_ENABLED) {
            return networkStacks;
        }
        if (networkStacks == null || player == null || player.world == null || player.world.isRemote
            || !TileGreenStorageCable.networkContainsBridgeCable(master)) {
            return networkStacks;
        }

        try {
            VirtualKnowledgeStackList.Builder stackBuilder = VirtualKnowledgeStackList.builder(networkStacks);
            List<ItemStack> resultStacks = stackBuilder.getStacks();

            IKnowledgeProvider provider = player.getCapability(ProjectEAPI.KNOWLEDGE_CAPABILITY, null);
            if (!areProviderSlotsSafe(provider)) {
                return resultStacks;
            }

            // Validate immediately before ProjectE may consult any EMC item callbacks.
            TransmutationInventory transmutation = new TransmutationInventory(player);
            long availableEmc = transmutation.getAvailableEMC();
            if (!areProviderSlotsSafe(provider) || availableEmc <= 0L) {
                return resultStacks;
            }

            // A capability/item-handler mutation during the preceding callback fails closed.
            if (!areProviderSlotsSafe(provider)) {
                return resultStacks;
            }
            List<ItemStack> knowledge = provider.getKnowledge();
            if (!areProviderSlotsSafe(provider) || knowledge == null) {
                return resultStacks;
            }
            for (ItemStack known : knowledge) {
                if (known == null || known.isEmpty()) {
                    continue;
                }

                ItemStack virtualStack = ItemHelper.getNormalizedStack(known.copy());
                if (!isSafeVirtualTemplate(virtualStack)) {
                    continue;
                }
                virtualStack.setCount(1);

                long unitEmc = EMCHelper.getEmcValue(virtualStack);
                if (unitEmc <= 0L || unitEmc > availableEmc) {
                    continue;
                }

                int virtualCount = VirtualKnowledgeStackMath.affordableCount(availableEmc, unitEmc);
                if (virtualCount <= 0) {
                    continue;
                }

                stackBuilder.append(virtualStack, virtualCount);
            }
            return resultStacks;
        } catch (RuntimeException error) {
            logWarn("Could not append ProjectE knowledge to the SSN terminal; physical network contents remain available.", error);
            return networkStacks;
        }
    }

    /**
     * Sneak-click in the SSN terminal asks for one full stack. The actual SSN
     * TileMaster request still limits delivery to physical stock available, and
     * resolveVirtualRequest may fill only the remainder backed by real EMC.
     */
    public static int normalizeTerminalRequestSize(int currentSize,
                                                    ItemStack requested,
                                                    boolean shift,
                                                    boolean ctrl) {
        if (shift && !ctrl && requested != null && !requested.isEmpty()) {
            return Math.max(1, requested.getMaxStackSize());
        }
        return Math.max(1, currentSize);
    }

    /**
     * Resolves an empty physical SSN request from the player's ProjectE knowledge.
     * Returns EMPTY after shift-click delivery; otherwise returns the virtual stack
     * for RequestMessage to place on the cursor.
     */
    public static ItemStack resolveVirtualRequest(ItemStack physicalResult,
                                                   EntityPlayerMP player,
                                                   TileMaster master,
                                                   ItemStack requested,
                                                   int mouseButton,
                                                   boolean ctrl,
                                                   boolean shift) {
        if (!VIRTUAL_KNOWLEDGE_HOOKS_ENABLED) {
            return physicalResult;
        }
        if (physicalResult == null || player == null || player.world == null || player.world.isRemote
            || !TileGreenStorageCable.networkContainsBridgeCable(master)
            || requested == null || requested.isEmpty()) {
            return physicalResult == null ? ItemStack.EMPTY : physicalResult;
        }

        UUID playerId = player.getUniqueID();
        if (!VirtualWithdrawalGuard.tryAcquire(playerId)) {
            return physicalResult;
        }

        try {
            IKnowledgeProvider provider = player.getCapability(ProjectEAPI.KNOWLEDGE_CAPABILITY, null);
            if (!areProviderSlotsSafe(provider)) {
                return physicalResult;
            }

            // ProjectE's hasKnowledge only tests item identity/metadata. Resolve from
            // its authoritative learned list instead, so client NBT can never become
            // the template used to price or issue a virtual item. Validate immediately
            // before and after the provider callback; physical results stay untouched.
            List<ItemStack> knowledge = provider.getKnowledge();
            if (!areProviderSlotsSafe(provider) || knowledge == null) {
                return physicalResult;
            }
            ItemStack template = VirtualTemplateMatcher.findExactMatch(requested, knowledge);
            if (!isSafeVirtualTemplate(template)) {
                return physicalResult;
            }

            // SSN already extracted physical items before this hook. Only combine
            // virtual units with an exactly stackable physical variant; do not mix
            // different NBT variants just because ProjectE's knowledge ignores NBT.
            if (!physicalResult.isEmpty()
                && (!isSafeVirtualTemplate(physicalResult)
                    || !ItemHandlerHelper.canItemStacksStack(physicalResult, template))) {
                // Forge capability payloads are not part of ordinary item/NBT
                // stackability checks. Never top up a physical capability-bearing
                // stack with virtual copies of its base item.
                return physicalResult;
            }

            long unitEmc = EMCHelper.getEmcValue(template);
            if (unitEmc <= 0L) {
                return physicalResult;
            }

            if (!areProviderSlotsSafe(provider)) {
                return physicalResult;
            }
            TransmutationInventory transmutation = new TransmutationInventory(player);
            long availableBefore = transmutation.getAvailableEMC();
            if (!areProviderSlotsSafe(provider)) {
                return physicalResult;
            }
            BigInteger totalEmcBefore = getRawAvailableEmc(provider);
            if (!areProviderSlotsSafe(provider)) {
                return physicalResult;
            }
            if (availableBefore < unitEmc) {
                return physicalResult;
            }

            int physicalCount = physicalResult.isEmpty() ? 0 : physicalResult.getCount();
            int requestedCount;
            if (ctrl || mouseButton == UtilTileEntity.MOUSE_BTN_MIDDLE_CLICK) {
                requestedCount = 1;
            } else if (shift) {
                requestedCount = template.getMaxStackSize();
            } else if (mouseButton == UtilTileEntity.MOUSE_BTN_LEFT) {
                requestedCount = Math.max(1, template.getMaxStackSize());
            } else if (mouseButton == UtilTileEntity.MOUSE_BTN_RIGHT) {
                // SSN's native right-click uses half of its physical count. Since
                // virtual stock is not stored in TileMaster, restore the physical
                // amount already extracted and add the EMC-affordable virtual amount.
                int physicalRemaining = master.getAmount(
                    new ItemStackMatcher(template, true, false, true)
                );
                int physicalAvailable = VirtualKnowledgeStackMath.saturatedAdd(
                    Math.max(0, physicalRemaining), physicalCount
                );
                int virtualAvailable = VirtualKnowledgeStackMath.affordableCount(
                    availableBefore, unitEmc
                );
                requestedCount = VirtualKnowledgeStackMath.rightClickCount(
                    template.getMaxStackSize(), physicalAvailable, virtualAvailable
                );
            } else {
                requestedCount = 1;
            }

            int amount = VirtualKnowledgeStackMath.topUpCount(
                requestedCount, physicalCount, availableBefore, unitEmc
            );
            if (amount <= 0) {
                return physicalResult;
            }

            long totalCost = Math.multiplyExact(unitEmc, (long) amount);
            int resultCount = Math.addExact(physicalCount, amount);
            ItemStack result = physicalResult.isEmpty() ? template.copy() : physicalResult.copy();
            result.setCount(resultCount);

            // Match ProjectE 1.12.2-PE1.4.1's source priority, but verify every
            // IItemEmc extraction's returned amount against that exact source's
            // pre/post balance. A short coherent extraction is restored only to
            // that same unchanged source; ambiguous callbacks fail closed.
            final List<VirtualEmcDebit.Step> debitPlan;
            try {
                if (!areProviderSlotsSafe(provider)) {
                    return physicalResult;
                }
                debitPlan = buildProjectEDebitPlan(provider, transmutation, totalCost);
            } catch (RuntimeException planError) {
                logWarn("Could not validate ProjectE EMC sources before virtual withdrawal; player="
                    + player.getName() + ", item=" + template + ", requestedVirtualCount=" + amount
                    + ", expectedCost=" + totalCost + ". No virtual EMC was debited.", planError);
                return physicalResult;
            }
            // Recheck after planning and immediately before any debit callback. Each
            // source also pins its original slot stack to reject slot swaps thereafter.
            if (!areProviderSlotsSafe(provider)) {
                return physicalResult;
            }
            VirtualEmcDebit.Result debitResult = VirtualEmcDebit.execute(debitPlan, totalCost);
            if (debitResult.isDebited() && !debitResult.getFailures().isEmpty()) {
                for (RuntimeException failure : debitResult.getFailures()) {
                    logWarn("ProjectE default-provider setter threw after an exact final EMC debit was verified; "
                        + "player=" + player.getName() + ", item=" + template + ". The verified withdrawal will be delivered once.",
                        failure);
                }
            }
            if (!debitResult.isDebited()) {
                boolean aggregateRestored = !debitResult.wasAttempted();
                if (debitResult.wasAttempted()) {
                    try {
                        aggregateRestored = totalEmcBefore.equals(getRawAvailableEmc(provider));
                    } catch (RuntimeException readError) {
                        logWarn("Could not verify aggregate EMC after a rejected virtual debit; player="
                            + player.getName() + ", item=" + template + ".", readError);
                    }
                    syncProviderSafely(provider, player, "after a rejected virtual EMC debit");
                }
                boolean rollbackVerified = debitResult.isRollbackVerified() && aggregateRestored;
                for (RuntimeException failure : debitResult.getFailures()) {
                    logWarn("ProjectE source debit/rollback diagnostic; player=" + player.getName()
                        + ", item=" + template + ", reason=" + debitResult.getReason() + ".", failure);
                }
                logWarn("Virtual withdrawal rejected before item delivery; player="
                    + player.getName() + ", item=" + template + ", requestedVirtualCount=" + amount
                    + ", expectedCost=" + totalCost + ", reason=" + debitResult.getReason()
                    + ", sourceRollbackVerified=" + debitResult.isRollbackVerified()
                    + ", aggregateRestored=" + aggregateRestored + ", rollbackVerified="
                    + rollbackVerified + ". If rollback is not verified, inspect EMC before retrying.");
                return physicalResult;
            }

            final BigInteger totalEmcAfter;
            try {
                totalEmcAfter = getRawAvailableEmc(provider);
            } catch (RuntimeException readError) {
                // Try to compensate only if every selected source still has its exact
                // post-debit balance. Never overwrite an intervening EMC mutation.
                boolean sourcesRestored = rollbackCommittedWithdrawal(
                    debitResult, provider, player, totalEmcBefore,
                    "aggregate EMC read failed after virtual withdrawal"
                );
                if (debitResult.isDebitPreservedAfterFailedRollback()) {
                    // Compensation was attempted but its partial mutation was
                    // reversed exactly; the original full debit is still present.
                    logWarn("Aggregate EMC read failed, but every source returned to its exact committed-debit balance. Delivering the already-paid virtual item once.", readError);
                    return result;
                }
                logWarn("Uncertain virtual withdrawal: cannot read aggregate EMC after verified source debits; player="
                    + player.getName() + ", item=" + template + ", virtualCount=" + amount
                    + ", expectedCost=" + totalCost + ", EMC before=" + totalEmcBefore
                    + ", sourceRollbackVerified=" + sourcesRestored
                    + ". No virtual item was delivered. Inspect EMC before retrying.", readError);
                return physicalResult;
            }

            if (!VirtualDebitVerification.isExactDebit(totalEmcBefore, totalEmcAfter, totalCost)) {
                // Restore only when all selected sources remain at the exact values
                // written by this debit. External source changes block compensation.
                boolean sourcesRestored = rollbackCommittedWithdrawal(
                    debitResult, provider, player, totalEmcBefore,
                    "aggregate EMC delta mismatch after virtual withdrawal"
                );
                if (debitResult.isDebitPreservedAfterFailedRollback()) {
                    logWarn("Aggregate EMC delta mismatch persisted, but selected EMC sources are back at their exact committed-debit balances. Delivering the already-paid virtual item once.");
                    return result;
                }
                logWarn("Uncertain virtual withdrawal: verified source debits but aggregate EMC delta differs; player="
                    + player.getName() + ", item=" + template + ", virtualCount=" + amount
                    + ", expectedCost=" + totalCost + ", EMC before=" + totalEmcBefore
                    + ", EMC after=" + totalEmcAfter + ", sourceRollbackVerified="
                    + sourcesRestored + ". No virtual item was delivered; inspect EMC before retrying.");
                return physicalResult;
            }

            // Preserve ProjectE's scoreboard update performed by native removeEmc.
            // Sync/scoreboard failures do not reverse an already verified debit.
            syncProviderSafely(provider, player, "after a committed virtual EMC debit");

            // Crafting restock uses a dedicated placement helper. Keep a one-call,
            // thread-local receipt so it can compensate this exact debit if the
            // crafting matrix does not actually accept the item. Ordinary terminal
            // requests never create or retain this receipt.
            if (Boolean.TRUE.equals(CAPTURE_CRAFTING_DEBIT.get())) {
                CRAFTING_DEBIT_RECEIPT.set(new CraftingDebitReceipt(
                    debitResult, provider, player, totalEmcBefore
                ));
            }

            // SSN delivers the result for both shift-click and cursor requests.
            // A separate delivery here could be repeated after a partial failure.
            return result;
        } catch (ArithmeticException overflow) {
            logWarn("Virtual SSN withdrawal amount overflowed; no item was issued.", overflow);
        } catch (RuntimeException error) {
            logWarn("Virtual SSN withdrawal failed; no virtual item was issued.", error);
        } finally {
            VirtualWithdrawalGuard.release(playerId);
        }

        return physicalResult;
    }

    private static final class CraftingDebitReceipt {
        private final VirtualEmcDebit.Result debit;
        private final IKnowledgeProvider provider;
        private final EntityPlayerMP player;
        private final BigInteger aggregateBefore;

        private CraftingDebitReceipt(VirtualEmcDebit.Result debit,
                                     IKnowledgeProvider provider,
                                     EntityPlayerMP player,
                                     BigInteger aggregateBefore) {
            this.debit = debit;
            this.provider = provider;
            this.player = player;
            this.aggregateBefore = aggregateBefore;
        }
    }

    /**
     * Handles SSN's shared clear path for the request-table X button and JEI recipe
     * replacement. Physical ingredients are reinserted first; any remainder (most
     * importantly EMC-created virtual stock) is returned to the player instead of
     * being left in the matrix to contaminate the next recipe.
     *
     * @return true when this bridge-network clear path handled the request.
     */
    public static void clearBridgeCraftingRecipe(EntityPlayerMP player, boolean doRefresh) {
        if (player == null || player.world == null || player.world.isRemote
            || !(player.openContainer instanceof IStorageContainer)) {
            return;
        }
        IStorageContainer container = (IStorageContainer) player.openContainer;
        TileMaster master = container.getTileMaster();
        InventoryCrafting matrix = container.getCraftMatrix();
        if (master == null || matrix == null || matrix.getSizeInventory() < 9) {
            logWarn("Could not inspect the SSN crafting matrix during clear; leaving it untouched.");
            return;
        }
        boolean bridgeNetwork = TileGreenStorageCable.networkContainsBridgeCable(master);

        for (int slot = 0; slot < 9; slot++) {
            final ItemStack current;
            try {
                current = matrix.getStackInSlot(slot);
            } catch (RuntimeException readError) {
                logWarn("Could not inspect SSN crafting slot " + slot + " during clear; leaving it untouched.", readError);
                continue;
            }
            if (current == null || current.isEmpty()) {
                continue;
            }

            final ItemStack snapshot = current.copy();
            final ItemStackMatcher matcher = new ItemStackMatcher(snapshot.copy(), true, false, true);
            final int stockBefore;
            try {
                stockBefore = getExactPhysicalStockCount(master, matcher, snapshot);
            } catch (RuntimeException countError) {
                logWarn("Could not snapshot SSN storage before clearing crafting slot " + slot
                    + "; the item was not inserted into storage.", countError);
                if (bridgeNetwork) {
                    ItemStack pending = returnCraftingRemainderToPlayer(player, snapshot);
                    if (!pending.isEmpty()) {
                        setCraftingSlotVerified(matrix, slot, pending);
                    } else {
                        setCraftingSlotVerified(matrix, slot, ItemStack.EMPTY);
                    }
                }
                continue;
            }

            int remaining = -1;
            try {
                remaining = master.insertStack(snapshot.copy(), false);
                if (remaining < 0 || remaining > snapshot.getCount()) {
                    logWarn("SSN returned an invalid remainder while clearing crafting slot " + slot
                        + "; attempting exact stock reconciliation.");
                    remaining = -1;
                }
            } catch (RuntimeException insertError) {
                logWarn("SSN insertion threw while clearing crafting slot " + slot
                    + "; measuring the physical network delta before returning any items.", insertError);
            }

            if (remaining < 0) {
                try {
                    int stockAfter = getExactPhysicalStockCount(master, matcher, snapshot);
                    long accepted = (long) stockAfter - stockBefore;
                    if (accepted >= 0L && accepted <= snapshot.getCount()) {
                        remaining = snapshot.getCount() - (int) accepted;
                    }
                } catch (RuntimeException verifyError) {
                    logWarn("Could not verify SSN storage after an uncertain clear; slot " + slot
                        + " was not given to another destination.", verifyError);
                }
            }
            if (remaining < 0 || remaining > snapshot.getCount()) {
                // Storage may have partially accepted the item. Keep the original
                // matrix stack visible and never send a second copy to the player.
                logWarn("Crafting clear outcome is uncertain for slot " + slot
                    + "; no duplicate recovery copy was issued.");
                continue;
            }

            ItemStack leftover = ItemStack.EMPTY;
            if (remaining > 0) {
                leftover = snapshot.copy();
                leftover.setCount(remaining);
            }
            if (!setCraftingSlotVerified(matrix, slot, leftover)) {
                // The storage insertion has already happened. Do not issue any
                // second copy if the matrix refuses to reflect its exact remainder.
                logWarn("Could not verify crafting slot " + slot
                    + " after SSN insertion; refusing a second item delivery.");
                continue;
            }

            if (bridgeNetwork && !leftover.isEmpty()) {
                ItemStack pending = returnCraftingRemainderToPlayer(player, leftover);
                if (!pending.isEmpty()) {
                    if (!setCraftingSlotVerified(matrix, slot, pending)) {
                        logWarn("Some unaccepted crafting ingredients could not be returned or restored to slot "
                            + slot + "; keep a backup of the world and inspect this slot.");
                    }
                } else if (!setCraftingSlotVerified(matrix, slot, ItemStack.EMPTY)) {
                    logWarn("Ingredients were delivered to the player but crafting slot " + slot
                        + " could not be cleared; inspect the slot before another clear.");
                }
            }
        }

        if (doRefresh) {
            try {
                List<ItemStack> list = master.getStacks();
                PacketRegistry.INSTANCE.sendTo(new StackRefreshClientMessage(list, new ArrayList<>()), player);
                player.openContainer.detectAndSendChanges();
            } catch (RuntimeException refreshError) {
                logWarn("Could not refresh SSN after clearing its crafting matrix.", refreshError);
            }
        }
    }

    private static int getExactPhysicalStockCount(TileMaster master,
                                                   ItemStackMatcher matcher,
                                                   ItemStack template) {
        List<ItemStack> stacks = master.getStacks();
        int total = 0;
        if (stacks == null) {
            throw new IllegalStateException("SSN returned a null physical stock list");
        }
        for (ItemStack stack : stacks) {
            if (stack != null && !stack.isEmpty() && matcher.match(stack)
                && sameExactPhysicalVariant(stack, template)) {
                total = Math.addExact(total, stack.getCount());
            }
        }
        return total;
    }

    /**
     * SSN's ItemStackMatcher and Forge's normal stackability checks do not include
     * Forge capability payloads. Count reconciliation must compare those payloads
     * too, or a different capability-bearing stack could be mistaken for the item
     * inserted by this transaction. Unknown EMC-holder callbacks fail closed.
     */
    static boolean sameExactPhysicalVariant(ItemStack first, ItemStack second) {
        // This comparison never calls IItemEmc methods. It uses only the serialized
        // stack identity so physical stock deltas can still be measured for EMC
        // holders without invoking their untrusted EMC callbacks.
        return sameExactSerializedVariant(first, second);
    }

    /** Compares the item, metadata, ordinary NBT and serialized Forge capability data. */
    static boolean sameExactSerializedVariant(ItemStack first, ItemStack second) {
        if (first == null || first.isEmpty() || second == null || second.isEmpty()
            || first.getItem() != second.getItem()
            || first.getMetadata() != second.getMetadata()
            || !ItemStack.areItemStackTagsEqual(first, second)) {
            return false;
        }
        try {
            NBTTagCompound firstNbt = first.serializeNBT();
            NBTTagCompound secondNbt = second.serializeNBT();
            boolean firstHasCaps = firstNbt.hasKey("ForgeCaps");
            boolean secondHasCaps = secondNbt.hasKey("ForgeCaps");
            if (firstHasCaps != secondHasCaps) {
                return false;
            }
            return !firstHasCaps
                || firstNbt.getCompoundTag("ForgeCaps").equals(secondNbt.getCompoundTag("ForgeCaps"));
        } catch (RuntimeException error) {
            logWarn("Could not compare full item and capability data; exact variant check refused.", error);
            return false;
        }
    }

    private static boolean setCraftingSlotVerified(InventoryCrafting matrix, int slot, ItemStack expected) {
        ItemStack target = expected == null || expected.isEmpty() ? ItemStack.EMPTY : expected.copy();
        try {
            // InventoryCraftingNetwork stores the same ItemStack reference before
            // firing onCraftMatrixChanged. Mutate a compatible live reference first
            // so a callback exception cannot leave an older, larger duplicate stack.
            ItemStack live = matrix.getStackInSlot(slot);
            if (live != null && !live.isEmpty()) {
                if (target.isEmpty()) {
                    live.setCount(0);
                } else if (sameExactSerializedVariant(live, target)) {
                    live.setCount(target.getCount());
                }
            }
        } catch (RuntimeException prepareError) {
            logWarn("Could not prepare SSN crafting slot " + slot + " for a verified update.", prepareError);
            return false;
        }
        try {
            matrix.setInventorySlotContents(slot, target);
        } catch (RuntimeException setError) {
            logWarn("Crafting matrix setter threw for slot " + slot + "; verifying its actual contents.", setError);
        }
        try {
            ItemStack actual = matrix.getStackInSlot(slot);
            return sameStackAndCount(actual, target);
        } catch (RuntimeException readError) {
            logWarn("Could not verify crafting matrix slot " + slot + " after updating it.", readError);
            return false;
        }
    }

    private static boolean sameStackAndCount(ItemStack first, ItemStack second) {
        boolean firstEmpty = first == null || first.isEmpty();
        boolean secondEmpty = second == null || second.isEmpty();
        if (firstEmpty || secondEmpty) {
            return firstEmpty == secondEmpty;
        }
        return sameExactSerializedVariant(first, second)
            && first.getCount() == second.getCount();
    }

    /**
     * Completes SSN's post-craft ingredient refill as one synchronous operation.
     * It owns matrix placement so a virtual EMC debit is never separated from its
     * delivery check. The method always returns EMPTY after handling a valid matrix;
     * SSN's original conditional setter is therefore skipped and cannot place twice.
     */
    public static ItemStack resolveCraftingRestock(ItemStack physicalResult,
                                                    EntityPlayerMP player,
                                                    TileMaster master,
                                                    ItemStack requested,
                                                    InventoryCrafting matrix,
                                                    int matrixSlot,
                                                    int mouseButton,
                                                    boolean ctrl,
                                                    boolean shift) {
        if (player == null || player.world == null || player.world.isRemote
            || matrix == null || matrixSlot < 0 || matrixSlot >= matrix.getSizeInventory()) {
            return physicalResult == null ? ItemStack.EMPTY : physicalResult;
        }

        if (physicalResult != null && !physicalResult.isEmpty()) {
            placeCraftingResultOrReturn(player, matrix, matrixSlot, physicalResult);
            return ItemStack.EMPTY;
        }
        if (!VIRTUAL_KNOWLEDGE_HOOKS_ENABLED || master == null
            || requested == null || requested.isEmpty()) {
            return ItemStack.EMPTY;
        }

        CRAFTING_DEBIT_RECEIPT.remove();
        CAPTURE_CRAFTING_DEBIT.set(Boolean.TRUE);
        final ItemStack virtualResult;
        final CraftingDebitReceipt receipt;
        try {
            virtualResult = resolveVirtualRequest(
                ItemStack.EMPTY, player, master, requested, mouseButton, ctrl, shift
            );
            receipt = CRAFTING_DEBIT_RECEIPT.get();
        } finally {
            CAPTURE_CRAFTING_DEBIT.remove();
            CRAFTING_DEBIT_RECEIPT.remove();
        }

        if (virtualResult == null || virtualResult.isEmpty()) {
            return ItemStack.EMPTY;
        }

        int placed = placeCraftingResult(matrix, matrixSlot, virtualResult);
        if (placed < 0) {
            // The matrix cannot be inspected; the candidate may already be present.
            // Keep the debit and do not issue another copy to the player.
            logWarn("Could not verify virtual crafting ingredient placement; retaining its EMC debit and refusing a second delivery.");
            return ItemStack.EMPTY;
        }
        if (placed == virtualResult.getCount()) {
            return ItemStack.EMPTY;
        }

        int missing = Math.max(0, virtualResult.getCount() - placed);
        if (missing == 0) {
            return ItemStack.EMPTY;
        }

        // If placement did not complete, first restore every EMC source only when
        // all remain at the exact post-debit values. If any source changed, keep the
        // debit and deliver just the missing item count to the player instead.
        boolean rolledBack = placed == 0 && receipt != null && rollbackCommittedWithdrawal(
            receipt.debit, receipt.provider, receipt.player, receipt.aggregateBefore,
            "crafting matrix rejected a virtual ingredient"
        );
        if (rolledBack) {
            logWarn("Virtual crafting restock was cancelled and EMC was restored because the matrix did not accept the ingredient.");
            return ItemStack.EMPTY;
        }
        if (receipt != null && receipt.debit.wasRollbackAttempted()
            && !receipt.debit.isDebitPreservedAfterFailedRollback()) {
            logWarn("CRITICAL: EMC rollback partially changed one or more sources and the original debit could not be re-established. No item was delivered; reconcile the affected ProjectE EMC sources before retrying.");
            return ItemStack.EMPTY;
        }

        ItemStack remainder = virtualResult.copy();
        remainder.setCount(missing);
        ItemStack pending = returnCraftingRemainderToPlayer(player, remainder);
        if (!pending.isEmpty() && !restoreCraftingRemainderToMatrix(matrix, matrixSlot, pending)) {
            logWarn("CRITICAL: unplaced virtual crafting items could not be delivered to the player or restored to the crafting matrix.");
        }
        logWarn("Crafting matrix accepted only " + placed + " of " + virtualResult.getCount()
            + " virtual ingredient(s); the unplaced remainder was handled without issuing a second copy.");
        return ItemStack.EMPTY;
    }

    private static void placeCraftingResultOrReturn(EntityPlayerMP player,
                                                     InventoryCrafting matrix,
                                                     int matrixSlot,
                                                     ItemStack result) {
        int placed = placeCraftingResult(matrix, matrixSlot, result);
        if (placed < 0) {
            logWarn("Could not inspect physical crafting ingredient placement; refusing another delivery to avoid duplication.");
            return;
        }
        int missing = Math.max(0, result.getCount() - placed);
        if (missing > 0) {
            ItemStack remainder = result.copy();
            remainder.setCount(missing);
            ItemStack pending = returnCraftingRemainderToPlayer(player, remainder);
            if (!pending.isEmpty() && !restoreCraftingRemainderToMatrix(matrix, matrixSlot, pending)) {
                logWarn("CRITICAL: unplaced physical crafting items could not be delivered or restored to the crafting matrix.");
            }
            logWarn("Physical crafting ingredient could not be fully placed; its exact remainder was returned or retained for recovery.");
        }
    }

    /**
     * Returns the count confirmed in the target slot. -1 means the slot could not
     * be inspected, so the caller must not return another copy to the player.
     */
    private static int placeCraftingResult(InventoryCrafting matrix, int matrixSlot,
                                           ItemStack result) {
        if (result == null || result.isEmpty()) {
            return 0;
        }
        try {
            matrix.setInventorySlotContents(matrixSlot, result.copy());
        } catch (RuntimeException setError) {
            logWarn("Could not place an ingredient in the SSN crafting matrix; checking the slot before recovery.",
                setError);
        }

        final ItemStack actual;
        try {
            actual = matrix.getStackInSlot(matrixSlot);
        } catch (RuntimeException readError) {
            logWarn("Could not inspect the SSN crafting slot after placement; refusing a second delivery to avoid duplication.",
                readError);
            return -1;
        }
        if (!sameExactSerializedVariant(actual, result)) {
            return 0;
        }

        int expected = result.getCount();
        if (actual.getCount() > expected) {
            // The target slot was empty immediately before SSN's restock branch.
            // Cap an unexpected increase so the same transaction cannot create extras.
            actual.setCount(expected);
            try {
                matrix.setInventorySlotContents(matrixSlot, actual);
            } catch (RuntimeException notifyError) {
                logWarn("Could not notify the crafting matrix after capping an unexpected ingredient count.",
                    notifyError);
            }
        }
        return Math.min(expected, Math.max(0, actual.getCount()));
    }

    /**
     * Delivers an item stack to the player's main inventory, then drops only the
     * exact unaccepted remainder. The returned stack is never silently discarded.
     */
    private static ItemStack returnCraftingRemainderToPlayer(EntityPlayerMP player, ItemStack remainder) {
        if (remainder == null || remainder.isEmpty()) {
            return ItemStack.EMPTY;
        }
        ItemStack pending = remainder.copy();
        if (player == null || player.world == null || player.world.isRemote) {
            return pending;
        }

        try {
            int inventoryLimit = Math.max(1, player.inventory.getInventoryStackLimit());
            boolean safeToMergeOrSplit = isSafeVirtualTemplate(pending);
            if (safeToMergeOrSplit) {
                for (int slot = 0; slot < player.inventory.mainInventory.size() && !pending.isEmpty(); slot++) {
                    ItemStack existing = player.inventory.mainInventory.get(slot);
                    if (!canSafelyMergePlayerInventoryStacks(existing, pending)) {
                        continue;
                    }
                    int limit = Math.min(inventoryLimit, existing.getMaxStackSize());
                    int space = Math.max(0, limit - existing.getCount());
                    int moved = Math.min(space, pending.getCount());
                    if (moved > 0) {
                        existing.grow(moved);
                        pending.shrink(moved);
                    }
                }
            }
            for (int slot = 0; slot < player.inventory.mainInventory.size() && !pending.isEmpty(); slot++) {
                ItemStack existing = player.inventory.mainInventory.get(slot);
                if (existing != null && !existing.isEmpty()) {
                    continue;
                }
                int limit = Math.min(inventoryLimit, pending.getMaxStackSize());
                // Item NBT, EMC-holder state and ForgeCaps may belong to the whole
                // stack. Do not split unsafe stacks into copies with duplicated data.
                if (!safeToMergeOrSplit && pending.getCount() > limit) {
                    break;
                }
                int moved = Math.min(Math.max(1, limit), pending.getCount());
                ItemStack placed = pending.copy();
                placed.setCount(moved);
                player.inventory.mainInventory.set(slot, placed);
                pending.shrink(moved);
            }
            player.inventory.markDirty();
            player.inventoryContainer.detectAndSendChanges();
        } catch (RuntimeException inventoryError) {
            // Direct slot writes above only decrement pending after a confirmed
            // mutation; any unaccepted amount remains available for the drop attempt.
            logWarn("Could not fully return a crafting ingredient to the player's inventory.", inventoryError);
        }

        if (!pending.isEmpty()) {
            try {
                if (player.dropItem(pending.copy(), false) != null) {
                    pending = ItemStack.EMPTY;
                }
            } catch (RuntimeException dropError) {
                logWarn("Could not drop the remaining crafting ingredient; it remains queued for matrix recovery.", dropError);
            }
        }
        return pending;
    }

    /** Restores an undelivered remainder into an empty or matching crafting slot. */
    private static boolean restoreCraftingRemainderToMatrix(InventoryCrafting matrix, int slot, ItemStack remainder) {
        if (matrix == null || remainder == null || remainder.isEmpty()
            || slot < 0 || slot >= matrix.getSizeInventory()) {
            return false;
        }
        try {
            ItemStack current = matrix.getStackInSlot(slot);
            ItemStack combined;
            if (current == null || current.isEmpty()) {
                combined = remainder.copy();
            } else if (sameExactSerializedVariant(current, remainder)) {
                combined = current.copy();
                int capacity = Math.max(0, combined.getMaxStackSize() - combined.getCount());
                int moved = Math.min(capacity, remainder.getCount());
                if (moved != remainder.getCount()) {
                    return false;
                }
                combined.grow(moved);
            } else {
                return false;
            }
            return setCraftingSlotVerified(matrix, slot, combined);
        } catch (RuntimeException error) {
            logWarn("Could not restore an undelivered ingredient to crafting slot " + slot + ".", error);
            return false;
        }
    }

    /**
     * Builds the priority order used by the pinned ProjectE 1.12.2 release.
     * When EMC is maxed, slot 8 is first; if the remainder exceeds provider EMC,
     * slots 0..7 follow and provider EMC is last. Otherwise stars 0..7 are used
     * only for the amount exceeding the provider balance.
     */
    private static List<VirtualEmcDebit.Step> buildProjectEDebitPlan(
        final IKnowledgeProvider provider,
        TransmutationInventory transmutation,
        long totalCost
    ) {
        if (provider == null || transmutation == null || totalCost <= 0L
            || !isTrustedProjectEDefaultProvider(provider)) {
            throw new IllegalArgumentException("Invalid or untrusted ProjectE EMC debit request");
        }
        final IItemHandler inputs = provider.getInputAndLocks();
        if (inputs == null || !areEmcSlotsSafe(inputs)) {
            throw new IllegalStateException("ProjectE input slots contain an unsafe EMC item");
        }
        final long providerBalance = provider.getEmc();
        if (providerBalance < 0L) {
            throw new IllegalStateException("ProjectE provider EMC is negative");
        }

        List<VirtualEmcDebit.Step> plan = new ArrayList<>();
        long remaining = totalCost;
        if (!areEmcSlotsSafe(inputs)) {
            throw new IllegalStateException("ProjectE input slots changed before availability check");
        }
        boolean maxedEmc = transmutation.hasMaxedEmc();
        if (!areEmcSlotsSafe(inputs)) {
            throw new IllegalStateException("ProjectE input slots changed during availability check");
        }
        if (maxedEmc) {
            if (inputs.getSlots() <= 8) {
                throw new IllegalStateException("ProjectE maxed EMC has no special slot 8");
            }
            ItemStack special = inputs.getStackInSlot(8);
            if (special != null && !special.isEmpty() && special.getItem() instanceof IItemEmc) {
                if (!areEmcSlotsSafe(inputs) || inputs.getStackInSlot(8) != special
                    || !isTrustedKleinStarClass(special.getItem().getClass())) {
                    throw new IllegalStateException("ProjectE slot 8 changed before EMC inspection");
                }
                KleinStar emc = (KleinStar) special.getItem();
                long stored = emc.getStoredEmc(special);
                if (stored < 0L) {
                    throw new IllegalStateException("ProjectE star slot 8 has a negative EMC balance");
                }
                long fromSpecial = Math.min(remaining, stored);
                if (fromSpecial > 0L) {
                    plan.add(new VirtualEmcDebit.Step(
                        new ProjectEStarSource(inputs, 8, special, emc), fromSpecial
                    ));
                    remaining -= fromSpecial;
                }
            }
        }

        if (remaining > providerBalance) {
            long starEmcNeeded = remaining - providerBalance;
            for (int slot = 0; slot < inputs.getSlots() && starEmcNeeded > 0L; slot++) {
                if (slot == 8) {
                    continue;
                }
                ItemStack star = inputs.getStackInSlot(slot);
                if (star == null || star.isEmpty() || !(star.getItem() instanceof IItemEmc)) {
                    continue;
                }
                if (!areEmcSlotsSafe(inputs) || inputs.getStackInSlot(slot) != star
                    || !isTrustedKleinStarClass(star.getItem().getClass())) {
                    throw new IllegalStateException("ProjectE input slot " + slot + " changed before EMC inspection");
                }
                KleinStar emc = (KleinStar) star.getItem();
                long stored = emc.getStoredEmc(star);
                if (stored < 0L) {
                    throw new IllegalStateException("ProjectE star slot " + slot + " has a negative EMC balance");
                }
                long fromStar = Math.min(starEmcNeeded, stored);
                if (fromStar > 0L) {
                    plan.add(new VirtualEmcDebit.Step(
                        new ProjectEStarSource(inputs, slot, star, emc), fromStar
                    ));
                    starEmcNeeded -= fromStar;
                    remaining -= fromStar;
                }
            }
            if (starEmcNeeded != 0L || remaining > providerBalance) {
                throw new IllegalStateException("ProjectE sources cannot cover the requested EMC cost");
            }
        }

        if (remaining > 0L) {
            plan.add(new VirtualEmcDebit.Step(new ProjectEProviderSource(provider), remaining));
        }
        return plan;
    }

    /** The inspected ProjectE PE1.4.1 KleinStar methods mutate only this stack's StoredEMC NBT. */
    static boolean isTrustedKleinStarClass(Class<?> itemClass) {
        return itemClass == KleinStar.class;
    }

    /**
     * PE1.4.1's default provider is package-private, so compare its exact binary
     * class name and ProjectE class loader. Its inspected getEmc/setEmc bytecode is
     * a plain field read/write with no callbacks; custom providers are never trusted.
     */
    static boolean isTrustedProjectEDefaultProvider(IKnowledgeProvider provider) {
        return provider != null && isTrustedProjectEDefaultProviderClass(provider.getClass());
    }

    static boolean isTrustedProjectEDefaultProviderClass(Class<?> providerClass) {
        return providerClass != null
            && "moze_intel.projecte.impl.KnowledgeImpl$DefaultImpl".equals(providerClass.getName())
            && providerClass.getClassLoader() == IKnowledgeProvider.class.getClassLoader();
    }

    /**
     * Fail-closed callback gate. It deliberately inspects only handler structure and
     * stack/item identities: no IItemEmc method is called until every slot is trusted.
     */
    static boolean areProviderSlotsSafe(IKnowledgeProvider provider) {
        if (provider == null || !isTrustedProjectEDefaultProvider(provider)) {
            return false;
        }
        try {
            return areEmcSlotsSafe(provider.getInputAndLocks());
        } catch (RuntimeException error) {
            return false;
        }
    }

    static boolean isSafeProviderClassAndSlots(Class<?> providerClass, IItemHandler inputs) {
        return isTrustedProjectEDefaultProviderClass(providerClass) && areEmcSlotsSafe(inputs);
    }

    static boolean isValidKleinStarMetadataAndCount(int metadata, int count) {
        return metadata >= 0 && metadata < KleinStar.EnumKleinTier.values().length && count == 1;
    }
    static boolean areEmcSlotsSafe(IItemHandler inputs) {
        if (inputs == null) {
            return false;
        }
        try {
            int slots = inputs.getSlots();
            if (slots < 0) {
                return false;
            }
            for (int slot = 0; slot < slots; slot++) {
                ItemStack stack = inputs.getStackInSlot(slot);
                if (stack == null) {
                    return false;
                }
                if (!stack.isEmpty() && stack.getItem() instanceof IItemEmc) {
                    if (!isTrustedKleinStarClass(stack.getItem().getClass())
                        || !isValidKleinStarMetadataAndCount(stack.getMetadata(), stack.getCount())) {
                        return false;
                    }
                    // Only the exact audited ProjectE KleinStar implementation is
                    // allowed through this gate; validate its stored value against
                    // the safe metadata-indexed capacity before any debit is planned.
                    KleinStar star = (KleinStar) stack.getItem();
                    long stored = star.getStoredEmc(stack);
                    long maximum = star.getMaximumEmc(stack);
                    if (stored < 0L || maximum < 0L || stored > maximum) {
                        return false;
                    }
                }
            }
            return true;
        } catch (RuntimeException error) {
            return false;
        }
    }

    static final class ProjectEStarSource implements VirtualEmcDebit.Source {
        private final IItemHandler inputs;
        private final int slot;
        private final ItemStack originalStack;
        private final IItemEmc emc;

        ProjectEStarSource(IItemHandler inputs, int slot, ItemStack originalStack, IItemEmc emc) {
            this.inputs = inputs;
            this.slot = slot;
            this.originalStack = originalStack;
            this.emc = emc;
        }

        @Override
        public String description() {
            Class<?> itemClass = originalStack.getItem().getClass();
        return "ProjectE star input slot " + slot + " (" + itemClass.getName()
            + (isTrustedKleinStarClass(itemClass) ? "; exact KleinStar" : "; restore unproven, addEmc disabled") + ")";
        }

        private ItemStack requireSameStack() {
            ItemStack live = inputs.getStackInSlot(slot);
            if (live == null || live != originalStack || live.isEmpty()
                || live.getItem() != originalStack.getItem()) {
                throw new IllegalStateException("ProjectE star source changed at input slot " + slot);
            }
            return live;
        }

        private boolean isVerifiedKleinStar(ItemStack live) {
            if (live == null || live.isEmpty() || live.getItem() != originalStack.getItem()
                || !isTrustedKleinStarClass(live.getItem().getClass())
                || !isValidKleinStarMetadataAndCount(live.getMetadata(), live.getCount())) {
                return false;
            }
            KleinStar star = (KleinStar) live.getItem();
            long stored = star.getStoredEmc(live);
            long maximum = star.getMaximumEmc(live);
            return stored >= 0L && maximum >= 0L && stored <= maximum;
        }

        @Override
        public boolean canRestore() {
            return isVerifiedKleinStar(originalStack);
        }

        @Override
        public boolean canRecoverAfterThrow() {
            // A thrown provider setter has no trustworthy return value. Even on
            // the default provider, an observed partial delta may include an
            // unrelated concurrent mutation. Only an exact full final debit can
            // be committed by canCommitAfterThrow(); never compensate a guessed delta.
            return false;
        }

        @Override
        public long readBalance() {
            ItemStack live = requireSameStack();
            if (!isVerifiedKleinStar(live)) {
                throw new IllegalStateException("ProjectE Klein Star source metadata, count or EMC value is invalid");
            }
            return ((KleinStar) live.getItem()).getStoredEmc(live);
        }

        @Override
        public long extract(long requested, long expectedBefore) {
            ItemStack live = requireSameStack();
            if (!isVerifiedKleinStar(live)) {
                throw new IllegalStateException("ProjectE Klein Star source metadata, count or EMC value is invalid");
            }
            KleinStar verified = (KleinStar) live.getItem();
            if (verified.getStoredEmc(live) != expectedBefore) {
                throw new IllegalStateException("ProjectE star changed before extraction at slot " + slot);
            }
            return verified.extractEmc(live, requested);
        }

        @Override
        public boolean restore(long amount, long expectedAfter, long expectedBefore) {
            ItemStack live = requireSameStack();
            // Third-party IItemEmc.addEmc may have arbitrary side effects (including
            // creating EMC elsewhere). Preserve extraction, but never call it to refund.
            if (!isVerifiedKleinStar(live)) {
                return false;
            }
            KleinStar verified = (KleinStar) live.getItem();
            long current = verified.getStoredEmc(live);
            if (amount <= 0L || current != expectedAfter || expectedAfter < 0L
                || expectedBefore < 0L || expectedBefore < expectedAfter
                || expectedBefore - expectedAfter != amount) {
                return false;
            }
            long maximum = verified.getMaximumEmc(live);
            if (maximum < expectedBefore || maximum < current || maximum - current < amount) {
                return false;
            }
            long added = verified.addEmc(live, amount);
            ItemStack verifiedLive = requireSameStack();
            return isVerifiedKleinStar(verifiedLive) && added == amount
                && verified.getStoredEmc(verifiedLive) == expectedBefore;
        }
    }

    private static final class ProjectEProviderSource implements VirtualEmcDebit.Source {
        private final IKnowledgeProvider provider;

        private ProjectEProviderSource(IKnowledgeProvider provider) {
            this.provider = provider;
        }

        @Override
        public String description() {
            return "ProjectE provider EMC";
        }

        @Override
        public long readBalance() {
            return provider.getEmc();
        }

        @Override
        public long extract(long requested, long expectedBefore) {
            if (requested <= 0L || provider.getEmc() != expectedBefore || expectedBefore < requested) {
                throw new IllegalStateException("ProjectE provider changed before EMC extraction");
            }
            provider.setEmc(expectedBefore - requested);
            return requested;
        }

        @Override
        public boolean canRestore() {
            // The exact PE1.4.1 DefaultImpl was inspected: getEmc/setEmc are plain
            // field accessors with no third-party callbacks. Subclasses/providers
            // are never trusted by this adapter.
            return isTrustedProjectEDefaultProvider(provider);
        }

        @Override
        public boolean canRecoverAfterThrow() {
            return canRestore();
        }

        @Override
        public boolean canCommitAfterThrow() {
            return canRestore();
        }

        @Override
        public boolean restore(long amount, long expectedAfter, long expectedBefore) {
            if (!canRestore() || amount <= 0L || expectedAfter < 0L
                || expectedBefore < 0L || expectedBefore < expectedAfter
                || expectedBefore - expectedAfter != amount
                || provider.getEmc() != expectedAfter) {
                return false;
            }
            provider.setEmc(expectedBefore);
            return provider.getEmc() == expectedBefore;
        }
    }

    /**
     * Attempts a one-shot rollback after a verified virtual debit only if every
     * selected source still has its exact post-debit balance. Concurrent mutations
     * make compensation fail closed rather than overwriting another mod's EMC.
     */
    private static boolean rollbackCommittedWithdrawal(VirtualEmcDebit.Result debitResult,
                                                       IKnowledgeProvider provider,
                                                       EntityPlayerMP player,
                                                       BigInteger expectedAggregateBefore,
                                                       String context) {
        if (debitResult == null || !debitResult.isDebited()) {
            return false;
        }
        boolean restored = debitResult.rollbackCommittedIfUnchanged();
        if (!restored) {
            for (RuntimeException failure : debitResult.getRollbackFailures()) {
                logWarn("Virtual EMC compensation diagnostic (" + context + "): "
                    + failure.getMessage(), failure);
            }
            logWarn("Virtual EMC source rollback did not complete (" + context
                + "). Check the debit receipt to determine whether the original debit was exactly re-established before any item delivery.");
            syncProviderSafely(provider, player, "after an unverified virtual EMC compensation");
            return false;
        }

        boolean aggregateRestored = false;
        try {
            aggregateRestored = expectedAggregateBefore != null
                && expectedAggregateBefore.equals(getRawAvailableEmc(provider));
        } catch (RuntimeException readError) {
            logWarn("Selected EMC sources were restored, but aggregate EMC could not be re-read ("
                + context + ").", readError);
        }
        syncProviderSafely(provider, player, "after verified virtual EMC compensation");
        if (!aggregateRestored) {
            logWarn("Selected EMC sources were restored (" + context
                + "), but the whole-account aggregate did not verify against its prior snapshot.");
        }
        return true;
    }

    private static void syncProviderSafely(IKnowledgeProvider provider, EntityPlayerMP player, String context) {
        try {
            PlayerHelper.updateScore(
                player, PlayerHelper.SCOREBOARD_EMC, MathHelper.floor((float) provider.getEmc())
            );
        } catch (RuntimeException scoreError) {
            logWarn("Could not update ProjectE EMC scoreboard " + context + ".", scoreError);
        }
        try {
            provider.sync(player);
        } catch (RuntimeException syncError) {
            logWarn("Could not sync ProjectE EMC " + context + ".", syncError);
        }
    }

    /**
     * Raw EMC includes all ProjectE Klein Star input slots. The public
     * getAvailableEMC() value is capped at the table maximum and cannot verify
     * withdrawals made while the player's provider is already full.
     */
    private static BigInteger getRawAvailableEmc(IKnowledgeProvider provider) {
        if (!isTrustedProjectEDefaultProvider(provider)) {
            throw new IllegalStateException("Refusing raw EMC read from a non-default ProjectE provider");
        }
        final IItemHandler inputs = provider.getInputAndLocks();
        if (!areEmcSlotsSafe(inputs)) {
            throw new IllegalStateException("Refusing raw EMC read with an unsafe ProjectE input item");
        }
        BigInteger total = BigInteger.valueOf(provider.getEmc());
        for (int slot = 0; slot < inputs.getSlots(); slot++) {
            if (!isTrustedProjectEDefaultProvider(provider) || !areEmcSlotsSafe(inputs)) {
                throw new IllegalStateException("ProjectE provider or input slots changed during raw EMC read");
            }
            ItemStack stack = inputs.getStackInSlot(slot);
            if (stack != null && !stack.isEmpty() && stack.getItem() instanceof IItemEmc) {
                if (!areEmcSlotsSafe(inputs) || inputs.getStackInSlot(slot) != stack
                    || !isTrustedKleinStarClass(stack.getItem().getClass())) {
                    throw new IllegalStateException("ProjectE input slot changed before raw EMC callback: " + slot);
                }
                long stored = ((KleinStar) stack.getItem()).getStoredEmc(stack);
                if (stored > 0L) {
                    total = total.add(BigInteger.valueOf(stored));
                }
            }
        }
        return total;
    }

    private static void logWarn(String message) {
        if (ProjectEStorageBridge.LOGGER != null) {
            ProjectEStorageBridge.LOGGER.warn(message);
        } else {
            System.err.println("[ProjectE Storage Bridge] " + message);
        }
    }

    private static void logWarn(String message, Throwable error) {
        if (ProjectEStorageBridge.LOGGER != null) {
            ProjectEStorageBridge.LOGGER.warn(message, error);
        } else {
            System.err.println("[ProjectE Storage Bridge] " + message + " " + error);
        }
    }
}
