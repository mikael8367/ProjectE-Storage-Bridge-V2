package com.mikael8367.projectestoragebridge.integration;

import moze_intel.projecte.api.item.IItemEmc;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import org.junit.BeforeClass;
import org.junit.Test;

import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class VirtualTemplateMatcherTest {

    @BeforeClass
    public static void bootstrap() {
        if (!Bootstrap.isRegistered()) {
            Bootstrap.register();
        }
    }

    @Test
    public void requestMustMatchCanonicalNbtAndReturnsTheLearnedTemplate() {
        ItemStack learned = new ItemStack(Items.DIAMOND);
        NBTTagCompound learnedTag = new NBTTagCompound();
        learnedTag.setString("variant", "learned");
        learned.setTagCompound(learnedTag);

        ItemStack expectedVisibleStack = learned.copy();
        expectedVisibleStack.setCount(1);
        ItemStack request = expectedVisibleStack.copy();
        request.setCount(32);
        ItemStack resolved = VirtualTemplateMatcher.findExactMatch(request, Collections.singletonList(learned));

        assertFalse(resolved.isEmpty());
        assertEquals(1, resolved.getCount());
        assertEquals(expectedVisibleStack.getTagCompound(), resolved.getTagCompound());
        assertTrue(ItemStack.areItemStackTagsEqual(expectedVisibleStack, resolved));
    }

    @Test
    public void sameItemAndMetadataWithDifferentNbtIsRejected() {
        ItemStack learned = new ItemStack(Items.DIAMOND);
        NBTTagCompound learnedTag = new NBTTagCompound();
        learnedTag.setString("variant", "learned");
        learned.setTagCompound(learnedTag);

        ItemStack request = new ItemStack(Items.DIAMOND);
        NBTTagCompound requestTag = new NBTTagCompound();
        requestTag.setString("variant", "client-forged");
        request.setTagCompound(requestTag);

        assertTrue(VirtualTemplateMatcher.findExactMatch(request, Collections.singletonList(learned)).isEmpty());
    }

    @Test
    public void differentMetadataVariantIsRejected() {
        ItemStack learned = new ItemStack(Items.DYE, 1, 1);
        ItemStack request = new ItemStack(Items.DYE, 1, 2);

        assertTrue(VirtualTemplateMatcher.findExactMatch(request, Collections.singletonList(learned)).isEmpty());
    }

    @Test
    public void untaggedExternalEmcHolderIsRejectedBeforeItsCallbacksCanRun() {
        ExternalEmcItem item = new ExternalEmcItem();
        ItemStack stack = new ItemStack(item);

        assertFalse("test item must have no NBT", stack.hasTagCompound());
        assertFalse("untrusted IItemEmc items must remain physical",
            VirtualKnowledgeNetworkHooks.isSafeVirtualTemplate(stack));
        assertEquals("the safety check must not call external EMC methods", 0, item.callbackCalls);
    }

    @Test
    public void forgeCapabilityPayloadIsRejectedBeforeVirtualStackMerge() {
        ItemStack capabilityStack = new ItemStack(Items.DIAMOND) {
            @Override
            public NBTTagCompound serializeNBT() {
                NBTTagCompound serialized = super.serializeNBT();
                serialized.setTag("ForgeCaps", new NBTTagCompound());
                return serialized;
            }
        };

        assertFalse("ForgeCaps must not be eligible for virtual EMC representation",
            VirtualKnowledgeNetworkHooks.isSafeVirtualTemplate(capabilityStack));
    }

    @Test
    public void playerInventoryMergeRequiresSafeNbtFreeStacks() {
        ItemStack first = new ItemStack(Items.DIAMOND, 4);
        ItemStack incoming = new ItemStack(Items.DIAMOND, 5);
        assertTrue(VirtualKnowledgeNetworkHooks.canSafelyMergePlayerInventoryStacks(first, incoming));

        NBTTagCompound tag = new NBTTagCompound();
        tag.setString("payload", "preserve");
        first.setTagCompound(tag);
        incoming.setTagCompound(tag.copy());
        assertFalse("tagged stacks are returned separately rather than merged",
            VirtualKnowledgeNetworkHooks.canSafelyMergePlayerInventoryStacks(first, incoming));
    }

    @Test
    public void ordinaryNbtFreeItemRemainsEligible() {
        assertTrue(VirtualKnowledgeNetworkHooks.isSafeVirtualTemplate(new ItemStack(Items.DIAMOND)));
    }

    private static final class ExternalEmcItem extends Item implements IItemEmc {
        private int callbackCalls;

        @Override
        public long addEmc(ItemStack stack, long amount) {
            callbackCalls++;
            return amount;
        }

        @Override
        public long extractEmc(ItemStack stack, long amount) {
            callbackCalls++;
            return amount;
        }

        @Override
        public long getStoredEmc(ItemStack stack) {
            callbackCalls++;
            return 0L;
        }

        @Override
        public long getMaximumEmc(ItemStack stack) {
            callbackCalls++;
            return 1L;
        }
    }

    @Test
    public void unknownAndInvalidRequestsFailClosed() {
        ItemStack request = new ItemStack(Items.DIAMOND);
        assertTrue(VirtualTemplateMatcher.findExactMatch(request, Collections.<ItemStack>emptyList()).isEmpty());
        assertTrue(VirtualTemplateMatcher.findExactMatch(null, Collections.<ItemStack>emptyList()).isEmpty());
        assertTrue(VirtualTemplateMatcher.findExactMatch(ItemStack.EMPTY, Collections.singletonList(request)).isEmpty());
    }
}
