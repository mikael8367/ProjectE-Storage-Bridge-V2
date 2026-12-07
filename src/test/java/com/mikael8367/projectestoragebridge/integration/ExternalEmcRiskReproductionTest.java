package com.mikael8367.projectestoragebridge.integration;

import java.util.Collections;
import moze_intel.projecte.api.item.IItemEmc;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraftforge.items.IItemHandler;
import org.junit.Test;
import static org.junit.Assert.*;

/** Demonstrates the limits of nontransactional, third-party IItemEmc callbacks. */
public class ExternalEmcRiskReproductionTest {
    @org.junit.BeforeClass public static void bootstrap() {
        if (!net.minecraft.init.Bootstrap.isRegistered()) net.minecraft.init.Bootstrap.register();
    }
    private static class PartialThirdPartyItem extends Item implements IItemEmc {
        long balance = 10;
        int storedReads;
        int maximumReads;
        int extractions;
        int refunds;
        boolean throwAfterDebit;
        public long getStoredEmc(ItemStack stack) { storedReads++; return balance; }
        public long getMaximumEmc(ItemStack stack) { maximumReads++; return 1000; }
        public long addEmc(ItemStack stack, long amount) { refunds++; balance += amount; return amount; }
        public long extractEmc(ItemStack stack, long amount) {
            extractions++;
            long actual = Math.min(amount, 3);
            balance -= actual;
            if (throwAfterDebit) throw new IllegalStateException("simulated failure after debit");
            return actual;
        }
    }
    private VirtualEmcDebit.Result debit(final PartialThirdPartyItem item) {
        final ItemStack stack = new ItemStack(item);
        IItemHandler handler = new IItemHandler() {
            public int getSlots() { return 1; }
            public ItemStack getStackInSlot(int slot) { return slot == 0 ? stack : ItemStack.EMPTY; }
            public ItemStack insertItem(int slot, ItemStack other, boolean simulate) { return other; }
            public ItemStack extractItem(int slot, int amount, boolean simulate) { return ItemStack.EMPTY; }
            public int getSlotLimit(int slot) { return 1; }
        };
        VirtualEmcDebit.Source source = new VirtualKnowledgeNetworkHooks.ProjectEStarSource(handler, 0, stack, item);
        return VirtualEmcDebit.execute(Collections.singletonList(new VirtualEmcDebit.Step(source, 7)), 7);
    }
    private static void assertRejectedBeforeAnyEmcCallback(VirtualEmcDebit.Result result,
                                                            PartialThirdPartyItem item) {
        assertFalse("unknown EMC item must not authorize delivery", result.isDebited());
        assertFalse("an unknown source must fail before debit is attempted", result.wasAttempted());
        assertEquals("rejected source balance remains untouched", 10L, item.balance);
        assertEquals("balance getter must not be called", 0, item.storedReads);
        assertEquals("maximum getter must not be called", 0, item.maximumReads);
        assertEquals("extract callback must not be called", 0, item.extractions);
        assertEquals("no speculative add/refund callback", 0, item.refunds);
    }

    @Test public void unknownProviderIsRejectedBeforeShortExtractionCallback() {
        PartialThirdPartyItem item = new PartialThirdPartyItem();
        VirtualEmcDebit.Result result = debit(item);
        assertRejectedBeforeAnyEmcCallback(result, item);
    }

    @Test public void unknownProviderIsRejectedBeforeThrowingExtractionCallback() {
        PartialThirdPartyItem item = new PartialThirdPartyItem();
        item.throwAfterDebit = true;
        VirtualEmcDebit.Result result = debit(item);
        assertRejectedBeforeAnyEmcCallback(result, item);
    }

    @Test public void legacyUnprotectedCallbackStillReproducesPartialDebitInIsolation() {
        PartialThirdPartyItem item = new PartialThirdPartyItem();
        ItemStack stack = new ItemStack(item);
        assertEquals(10L, item.getStoredEmc(stack));
        long reported = item.extractEmc(stack, 7L);
        assertFalse("legacy path cannot deliver on a short extraction", reported == 7L);
        assertEquals("legacy third-party callback can report only a partial debit", 3L, reported);
        assertEquals("isolated old path demonstrates EMC lost without delivery", 7L, item.balance);
        assertEquals(1, item.storedReads);
        assertEquals(1, item.extractions);
        assertEquals("the isolated reproduction never runs a speculative refund", 0, item.refunds);
    }
}
