package com.mikael8367.projectestoragebridge.integration;

import com.mikael8367.projectestoragebridge.ProjectEStorageBridge;
import com.mikael8367.projectestoragebridge.block.TileGreenStorageCable;
import moze_intel.projecte.api.ProjectEAPI;
import moze_intel.projecte.api.capabilities.IKnowledgeProvider;
import moze_intel.projecte.api.item.IItemEmc;
import moze_intel.projecte.gameObjs.container.inventory.TransmutationInventory;
import moze_intel.projecte.utils.EMCHelper;
import moze_intel.projecte.utils.ItemHelper;
import mrriegel.storagenetwork.data.ItemStackMatcher;
import mrriegel.storagenetwork.block.master.TileMaster;
import mrriegel.storagenetwork.util.UtilTileEntity;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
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
                if (ItemHandlerHelper.canItemStacksStack(stackToAdd, existing)) {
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
        if (stack == null || stack.isEmpty() || stack.hasTagCompound()) {
            return false;
        }
        try {
            return !stack.serializeNBT().hasKey("ForgeCaps");
        } catch (RuntimeException error) {
            logWarn("Could not inspect item data before virtual EMC use; rejecting the template.", error);
            return false;
        }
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
            if (provider == null) {
                return resultStacks;
            }

            TransmutationInventory transmutation = new TransmutationInventory(player);
            long availableEmc = transmutation.getAvailableEMC();
            if (availableEmc <= 0L) {
                return resultStacks;
            }

            for (ItemStack known : provider.getKnowledge()) {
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
            if (provider == null) {
                return physicalResult;
            }

            // ProjectE's hasKnowledge only tests item identity/metadata. Resolve from
            // its authoritative learned list instead, so client NBT can never become
            // the template used to price or issue a virtual item.
            ItemStack template = VirtualTemplateMatcher.findExactMatch(requested, provider.getKnowledge());
            if (!isSafeVirtualTemplate(template)) {
                return physicalResult;
            }

            // SSN already extracted physical items before this hook. Only combine
            // virtual units with an exactly stackable physical variant; do not mix
            // different NBT variants just because ProjectE's knowledge ignores NBT.
            if (!physicalResult.isEmpty()
                && !ItemHandlerHelper.canItemStacksStack(physicalResult, template)) {
                return physicalResult;
            }

            long unitEmc = EMCHelper.getEmcValue(template);
            if (unitEmc <= 0L) {
                return physicalResult;
            }

            TransmutationInventory transmutation = new TransmutationInventory(player);
            long availableBefore = transmutation.getAvailableEMC();
            BigInteger totalEmcBefore = getRawAvailableEmc(provider);
            if (availableBefore < unitEmc) {
                return physicalResult;
            }

            int physicalCount = physicalResult.isEmpty() ? 0 : physicalResult.getCount();
            int requestedCount;
            if (ctrl || mouseButton == UtilTileEntity.MOUSE_BTN_MIDDLE_CLICK) {
                requestedCount = 1;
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
            ItemStack result = physicalResult.isEmpty() ? template.copy() : physicalResult.copy();
            result.setCount(physicalCount + amount);

            // removeEmc handles ProjectE's provider EMC and Klein Star input slots.
            RuntimeException debitError = null;
            try {
                transmutation.removeEmc(totalCost);
            } catch (RuntimeException error) {
                // The call may throw before, during, or after mutating EMC. Measure
                // the outcome once rather than assuming the debit did not happen.
                debitError = error;
            }

            final BigInteger totalEmcAfter;
            try {
                totalEmcAfter = getRawAvailableEmc(provider);
            } catch (RuntimeException readError) {
                // An unreadable balance cannot prove whether a debit happened. Do not
                // issue virtual items or guess a refund; log enough for reconciliation.
                logWarn("Uncertain virtual withdrawal: cannot read EMC after debit attempt; player="
                    + player.getName() + ", item=" + template + ", virtualCount=" + amount
                    + ", expectedCost=" + totalCost + ", EMC before=" + totalEmcBefore
                    + ". Inspect the player and storage before retrying.", readError);
                if (debitError != null) {
                    logWarn("The same virtual withdrawal's EMC debit call also failed.", debitError);
                }
                return physicalResult;
            }

            if (!VirtualDebitVerification.isExactDebit(totalEmcBefore, totalEmcAfter, totalCost)) {
                // A net balance change does not prove which operation caused it.
                // Refunding it could duplicate EMC or fail partway through.
                logWarn("Uncertain virtual withdrawal: unexpected EMC delta; player="
                    + player.getName() + ", item=" + template + ", virtualCount=" + amount
                    + ", expectedCost=" + totalCost + ", EMC before=" + totalEmcBefore
                    + ", EMC after=" + totalEmcAfter
                    + ". No automatic refund or virtual item was issued; inspect before retrying.");
                if (debitError != null) {
                    logWarn("The same virtual withdrawal's EMC debit call also failed.", debitError);
                }
                try {
                    provider.sync(player);
                } catch (RuntimeException syncError) {
                    logWarn("Could not sync the ProjectE balance after an uncertain EMC debit.", syncError);
                }
                return physicalResult;
            }
            if (debitError != null) {
                // The aggregate debit matches, although this cannot prove atomicity
                // across the provider, Klein Stars, delivery, and third-party callbacks.
                logWarn("ProjectE reported an exact aggregate EMC debit after its call threw; completing item delivery.", debitError);
            }

            try {
                provider.sync(player);
            } catch (RuntimeException syncError) {
                // Server-side debit is already committed. Do not suppress item delivery
                // merely because the client sync packet failed.
                logWarn("ProjectE EMC was debited, but its client sync failed.", syncError);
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

    /**
     * Raw EMC includes all ProjectE Klein Star input slots. The public
     * getAvailableEMC() value is capped at the table maximum and cannot verify
     * withdrawals made while the player's provider is already full.
     */
    private static BigInteger getRawAvailableEmc(IKnowledgeProvider provider) {
        BigInteger total = BigInteger.valueOf(provider.getEmc());
        IItemHandler inputs = provider.getInputAndLocks();
        for (int slot = 0; slot < inputs.getSlots(); slot++) {
            ItemStack stack = inputs.getStackInSlot(slot);
            if (!stack.isEmpty() && stack.getItem() instanceof IItemEmc) {
                long stored = ((IItemEmc) stack.getItem()).getStoredEmc(stack);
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
