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
import mrriegel.storagenetwork.util.UtilTileEntity;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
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
        // ProjectE EMCHelper.getEmcValue() calls IItemEmc.getStoredEmc() when
        // the stack has no StoredEMC tag. That is an arbitrary third-party callback,
        // so EMC-holder items must stay physical unless their callback is explicitly audited.
        if (stack == null || stack.isEmpty() || stack.hasTagCompound()
            || stack.getItem() instanceof IItemEmc) {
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
                && !ItemHandlerHelper.canItemStacksStack(physicalResult, template)) {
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
                // Per-source checks passed, but an unreadable aggregate or callback
                // effect prevents proving the whole-account delta. Do not issue items
                // and do not reverse sources whose current state is now unknown.
                logWarn("Uncertain virtual withdrawal: cannot read aggregate EMC after verified source debits; player="
                    + player.getName() + ", item=" + template + ", virtualCount=" + amount
                    + ", expectedCost=" + totalCost + ", EMC before=" + totalEmcBefore
                    + ". No item or speculative refund was issued.", readError);
                syncProviderSafely(provider, player, "after an uncertain virtual EMC debit");
                return physicalResult;
            }

            if (!VirtualDebitVerification.isExactDebit(totalEmcBefore, totalEmcAfter, totalCost)) {
                // A callback may have changed another source after the verified debit.
                // Never refund this ambiguous aggregate delta or issue virtual items.
                logWarn("Uncertain virtual withdrawal: verified source debits but aggregate EMC delta differs; player="
                    + player.getName() + ", item=" + template + ", virtualCount=" + amount
                    + ", expectedCost=" + totalCost + ", EMC before=" + totalEmcBefore
                    + ", EMC after=" + totalEmcAfter + ". No item or speculative refund was issued.");
                syncProviderSafely(provider, player, "after an unexpected aggregate EMC delta");
                return physicalResult;
            }

            // Preserve ProjectE's scoreboard update performed by native removeEmc.
            // Sync/scoreboard failures do not reverse an already verified debit.
            syncProviderSafely(provider, player, "after a committed virtual EMC debit");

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
                if (!stack.isEmpty() && stack.getItem() instanceof IItemEmc
                    && !isTrustedKleinStarClass(stack.getItem().getClass())) {
                    return false;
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
            return live != null && !live.isEmpty()
                && isTrustedKleinStarClass(live.getItem().getClass())
                && live.getItem() == originalStack.getItem();
        }

        @Override
        public boolean canRestore() {
            return isVerifiedKleinStar(originalStack);
        }

        @Override
        public boolean canRecoverAfterThrow() {
            return canRestore();
        }

        @Override
        public long readBalance() {
            ItemStack live = requireSameStack();
            if (!isTrustedKleinStarClass(live.getItem().getClass())) {
                throw new IllegalStateException("Refusing IItemEmc callback for a non-KleinStar item");
            }
            return ((KleinStar) live.getItem()).getStoredEmc(live);
        }

        @Override
        public long extract(long requested, long expectedBefore) {
            ItemStack live = requireSameStack();
            if (!isTrustedKleinStarClass(live.getItem().getClass())) {
                throw new IllegalStateException("Refusing IItemEmc callback for a non-KleinStar item");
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
            if (amount <= 0L || current != expectedAfter || expectedBefore < expectedAfter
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
        public boolean canCommitAfterThrow() {
            // Only the inspected PE1.4.1 DefaultImpl has a callback-free get/set
            // pair. Custom capability providers remain fail-closed after any throw.
            return isTrustedProjectEDefaultProvider(provider);
        }

        @Override
        public boolean restore(long amount, long expectedAfter, long expectedBefore) {
            // Provider capability callbacks have not been audited for safe compensation.
            // Extraction remains available; never call setEmc speculatively to refund.
            return false;
        }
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
