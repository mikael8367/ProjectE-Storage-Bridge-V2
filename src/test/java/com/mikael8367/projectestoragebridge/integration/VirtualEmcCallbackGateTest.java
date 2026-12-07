package com.mikael8367.projectestoragebridge.integration;

import moze_intel.projecte.api.item.IItemEmc;
import moze_intel.projecte.api.capabilities.IKnowledgeProvider;
import moze_intel.projecte.gameObjs.items.KleinStar;
import net.minecraft.init.Bootstrap;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraftforge.items.IItemHandler;
import org.junit.BeforeClass;
import org.junit.Test;
import java.lang.reflect.Proxy;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Regression coverage for the pre-callback provider and every input-slot gate. */
public final class VirtualEmcCallbackGateTest {
    @BeforeClass
    public static void bootstrap() {
        if (!Bootstrap.isRegistered()) Bootstrap.register();
    }

    @Test
    public void fakeProviderIsRejectedBeforeInputHandlerOrEmcCallbacks() {
        CallbackCountingEmcItem thirdParty = new CallbackCountingEmcItem();
        final ItemStack stack = new ItemStack(thirdParty);
        final int[] handlerReads = {0};
        IItemHandler handler = handler(stack, 1, handlerReads);

        assertFalse(VirtualKnowledgeNetworkHooks.isSafeProviderClassAndSlots(
            FakeProvider.class, handler));
        assertEquals("untrusted provider must gate before slot inspection", 0, handlerReads[0]);
        assertEquals("provider gate must not call IItemEmc", 0, thirdParty.callbacks);
    }

    @Test
    public void thirdPartyEmcItemIsRejectedBeforeItsCallbacks() {
        CallbackCountingEmcItem thirdParty = new CallbackCountingEmcItem();
        IItemHandler handler = handler(new ItemStack(thirdParty), 1, new int[] {0});

        assertFalse(VirtualKnowledgeNetworkHooks.areEmcSlotsSafe(handler));
        assertEquals("slot scan must identify class without invoking it", 0, thirdParty.callbacks);
    }

    @Test
    public void slotEightIsIncludedInThePreCallbackGate() {
        CallbackCountingEmcItem thirdParty = new CallbackCountingEmcItem();
        IItemHandler handler = handler(new ItemStack(thirdParty), 9, new int[] {0}, 8);

        assertFalse(VirtualKnowledgeNetworkHooks.areEmcSlotsSafe(handler));
        assertEquals("special slot 8 must be scanned without callbacks", 0, thirdParty.callbacks);
    }

    @Test
    public void temporaryTransmutationRejectsIItemEmcBeforeStoredEmcCallback() {
        CallbackCountingEmcItem thirdParty = new CallbackCountingEmcItem();
        assertFalse(NetworkTransmutationEvents.isSafeTransmutationKnowledgeCandidate(new ItemStack(thirdParty)));
        assertEquals("temporary knowledge preflight must not invoke getStoredEmc", 0, thirdParty.callbacks);
    }

    @Test
    public void temporaryTransmutationRequiresTheExactProjectEProvider() {
        final int[] callbacks = {0};
        IKnowledgeProvider customProvider = (IKnowledgeProvider) Proxy.newProxyInstance(
            IKnowledgeProvider.class.getClassLoader(), new Class<?>[] {IKnowledgeProvider.class},
            (proxy, method, args) -> {
                callbacks[0]++;
                throw new AssertionError("untrusted provider callback must not run");
            });
        assertFalse(NetworkTransmutationEvents.isSafeTemporaryKnowledgeProvider(customProvider));
        assertEquals("provider gate must inspect the provider class without invoking it", 0, callbacks[0]);
    }

    @Test
    public void malformedKleinStarMetadataAndStackCountsAreRejected() {
        assertFalse(VirtualKnowledgeNetworkHooks.isValidKleinStarMetadataAndCount(-1, 1));
        assertFalse(VirtualKnowledgeNetworkHooks.isValidKleinStarMetadataAndCount(6, 1));
        assertFalse(VirtualKnowledgeNetworkHooks.isValidKleinStarMetadataAndCount(0, 0));
        assertFalse(VirtualKnowledgeNetworkHooks.isValidKleinStarMetadataAndCount(0, 2));
        assertTrue(VirtualKnowledgeNetworkHooks.isValidKleinStarMetadataAndCount(5, 1));
    }

    @Test
    public void exactKleinStarClassIsWhitelistedWithoutInstantiatingBaublesItem() {
        // ProjectE's KleinStar implements Baubles' IBauble. The item class literal is
        // sufficient to verify the exact-class allowlist without requiring Baubles at
        // test runtime or introducing a fake Baubles API into production/test sources.
        assertTrue(VirtualKnowledgeNetworkHooks.isTrustedKleinStarClass(KleinStar.class));
    }

    private static IItemHandler handler(final ItemStack item, final int slots, final int[] reads) {
        return handler(item, slots, reads, 0);
    }

    private static IItemHandler handler(final ItemStack item, final int slots, final int[] reads,
                                        final int occupiedSlot) {
        return new IItemHandler() {
            @Override public int getSlots() { return slots; }
            @Override public ItemStack getStackInSlot(int slot) {
                reads[0]++;
                return slot == occupiedSlot ? item : ItemStack.EMPTY;
            }
            @Override public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) { return stack; }
            @Override public ItemStack extractItem(int slot, int amount, boolean simulate) { return ItemStack.EMPTY; }
            @Override public int getSlotLimit(int slot) { return 1; }
        };
    }

    private static final class CallbackCountingEmcItem extends Item implements IItemEmc {
        private int callbacks;
        @Override public long getStoredEmc(ItemStack stack) { callbacks++; return 1L; }
        @Override public long getMaximumEmc(ItemStack stack) { callbacks++; return 64L; }
        @Override public long addEmc(ItemStack stack, long amount) { callbacks++; return amount; }
        @Override public long extractEmc(ItemStack stack, long amount) { callbacks++; return amount; }
    }

    private static final class FakeProvider { }
}
