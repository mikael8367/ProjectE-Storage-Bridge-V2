package com.mikael8367.projectestoragebridge.integration;

import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Item;
import moze_intel.projecte.api.item.IItemEmc;
import net.minecraft.nbt.NBTTagCompound;
import org.junit.BeforeClass;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;

public class VirtualKnowledgeStackListTest {

    @BeforeClass
    public static void bootstrapMinecraft() {
        if (!Bootstrap.isRegistered()) {
            Bootstrap.register();
        }
    }

    @Test
    public void affordableCountUsesAvailableEmcAndRejectsInvalidValues() {
        assertEquals(0, VirtualKnowledgeStackMath.affordableCount(0L, 1L));
        assertEquals(0, VirtualKnowledgeStackMath.affordableCount(100L, 0L));
        assertEquals(0, VirtualKnowledgeStackMath.affordableCount(-1L, 1L));
        assertEquals(12, VirtualKnowledgeStackMath.affordableCount(125L, 10L));
    }

    @Test
    public void affordableCountSaturatesAtMaximumInteger() {
        assertEquals(Integer.MAX_VALUE,
            VirtualKnowledgeStackMath.affordableCount(Long.MAX_VALUE, 1L));
    }

    @Test
    public void physicalStockIsUsedBeforeVirtualStockFillsLeftClick() {
        assertEquals(59, VirtualKnowledgeStackMath.topUpCount(64, 5, 1000L, 10L));
        assertEquals(0, VirtualKnowledgeStackMath.topUpCount(64, 64, 1000L, 10L));
        assertEquals(0, VirtualKnowledgeStackMath.topUpCount(64, 5, 0L, 10L));
    }

    @Test
    public void oneItemRequestDoesNotOverfillWhenPhysicalStockAlreadyExists() {
        assertEquals(1, VirtualKnowledgeStackMath.topUpCount(1, 0, 100L, 1L));
        assertEquals(0, VirtualKnowledgeStackMath.topUpCount(1, 1, 100L, 1L));
    }

    @Test
    public void rightClickUsesHalfOfCombinedPhysicalAndVirtualStock() {
        assertEquals(5, VirtualKnowledgeStackMath.rightClickCount(64, 10, 0));
        assertEquals(32, VirtualKnowledgeStackMath.rightClickCount(64, 0, 100));
        assertEquals(32, VirtualKnowledgeStackMath.rightClickCount(64, 10, 100));
        assertEquals(1, VirtualKnowledgeStackMath.rightClickCount(64, 1, 0));
    }

    @Test
    public void rightClickClampsInvalidAndLargeCounts() {
        assertEquals(1, VirtualKnowledgeStackMath.rightClickCount(64, -10, -20));
        assertEquals(32, VirtualKnowledgeStackMath.rightClickCount(
            64, Integer.MAX_VALUE, Integer.MAX_VALUE));
        assertEquals(1, VirtualKnowledgeStackMath.rightClickCount(1, 100, 100));
    }

    @Test
    public void saturatedAddCannotOverflowAnItemCount() {
        assertEquals(15, VirtualKnowledgeStackMath.saturatedAdd(10, 5));
        assertEquals(Integer.MAX_VALUE,
            VirtualKnowledgeStackMath.saturatedAdd(Integer.MAX_VALUE - 2, 10));
    }

    @Test(expected = IllegalArgumentException.class)
    public void negativeItemCountsAreRejected() {
        VirtualKnowledgeStackMath.saturatedAdd(-1, 1);
    }

    @Test
    public void physicalMergeIndexesAreIsolatedByListIdentity() {
        List<ItemStack> firstNetwork = new java.util.ArrayList<>();
        List<ItemStack> secondNetwork = new java.util.ArrayList<>();

        VirtualKnowledgeNetworkHooks.appendPhysicalStack(firstNetwork, new ItemStack(Items.DIAMOND, 2));
        VirtualKnowledgeNetworkHooks.appendPhysicalStack(secondNetwork, new ItemStack(Items.DIAMOND, 5));
        VirtualKnowledgeNetworkHooks.appendPhysicalStack(firstNetwork, new ItemStack(Items.DIAMOND, 3));
        VirtualKnowledgeNetworkHooks.appendPhysicalStack(secondNetwork, new ItemStack(Items.DIAMOND, 7));

        assertEquals(1, firstNetwork.size());
        assertEquals(5, firstNetwork.get(0).getCount());
        assertEquals(1, secondNetwork.size());
        assertEquals(12, secondNetwork.get(0).getCount());
    }

    @Test
    public void physicalCountReconciliationRequiresExactItemMetadataAndNbt() {
        ItemStack expected = new ItemStack(Items.DIAMOND, 1);
        ItemStack same = expected.copy();
        ItemStack different = new ItemStack(Items.DIAMOND, 1);
        NBTTagCompound data = new NBTTagCompound();
        data.setString("variant", "different");
        different.setTagCompound(data);

        org.junit.Assert.assertTrue(VirtualKnowledgeNetworkHooks.sameExactPhysicalVariant(expected, same));
        org.junit.Assert.assertTrue(VirtualKnowledgeNetworkHooks.sameExactSerializedVariant(expected, same));
        org.junit.Assert.assertFalse(VirtualKnowledgeNetworkHooks.sameExactPhysicalVariant(expected, different));
        org.junit.Assert.assertFalse(VirtualKnowledgeNetworkHooks.sameExactSerializedVariant(expected, different));
        org.junit.Assert.assertFalse(VirtualKnowledgeNetworkHooks.sameExactPhysicalVariant(
            expected, new ItemStack(Items.GOLD_INGOT)));
    }

    @Test
    public void physicalMergeRejectsEmcHolderStacksAndAcceptsPlainStacks() {
        ItemStack plainFirst = new ItemStack(Items.DIAMOND, 2);
        ItemStack plainSecond = new ItemStack(Items.DIAMOND, 3);
        org.junit.Assert.assertTrue(
            VirtualKnowledgeNetworkHooks.canSafelyMergePhysicalStacks(plainFirst, plainSecond));

        ItemStack emcFirst = new ItemStack(new EmcHolderItem(), 1);
        ItemStack emcSecond = new ItemStack(emcFirst.getItem(), 1);
        org.junit.Assert.assertFalse(
            VirtualKnowledgeNetworkHooks.canSafelyMergePhysicalStacks(emcFirst, emcSecond));
        org.junit.Assert.assertTrue(
            "physical stock reconciliation compares serialized EMC-holder data without invoking EMC callbacks",
            VirtualKnowledgeNetworkHooks.sameExactPhysicalVariant(emcFirst, emcSecond));
    }

    @Test
    public void builderMergesVirtualStockIntoACopyOfPhysicalStock() {
        ItemStack physical = new ItemStack(Items.DIAMOND, 4);
        VirtualKnowledgeStackList.Builder builder =
            VirtualKnowledgeStackList.builder(Collections.singletonList(physical));

        builder.append(new ItemStack(Items.DIAMOND, 1), 60);

        List<ItemStack> result = builder.getStacks();
        assertEquals(1, result.size());
        assertEquals(64, result.get(0).getCount());
        assertEquals("The SSN-owned source stack must not be mutated", 4, physical.getCount());
        assertNotSame(physical, result.get(0));
    }

    @Test
    public void builderDoesNotMergeVirtualStockIntoUnsafeTaggedPhysicalStack() {
        ItemStack physical = new ItemStack(Items.DIAMOND, 4);
        NBTTagCompound tag = new NBTTagCompound();
        tag.setString("variant", "physical-payload");
        physical.setTagCompound(tag);

        ItemStack virtual = physical.copy();
        VirtualKnowledgeStackList.Builder builder =
            VirtualKnowledgeStackList.builder(Collections.singletonList(physical));
        builder.append(virtual, 60);

        List<ItemStack> result = builder.getStacks();
        assertEquals("unsafe physical payload must remain separate from virtual items", 2, result.size());
        assertEquals(4, result.get(0).getCount());
        assertEquals(60, result.get(1).getCount());
    }

    @Test
    public void builderKeepsDifferentNbtVariantsSeparate() {
        ItemStack first = new ItemStack(Items.DIAMOND, 3);
        NBTTagCompound firstTag = new NBTTagCompound();
        firstTag.setString("variant", "first");
        first.setTagCompound(firstTag);

        ItemStack second = new ItemStack(Items.DIAMOND, 1);
        NBTTagCompound secondTag = new NBTTagCompound();
        secondTag.setString("variant", "second");
        second.setTagCompound(secondTag);

        VirtualKnowledgeStackList.Builder builder =
            VirtualKnowledgeStackList.builder(Arrays.asList(first));
        builder.append(second, 5);

        List<ItemStack> result = builder.getStacks();
        assertEquals(2, result.size());
        assertEquals(3, result.get(0).getCount());
        assertEquals(5, result.get(1).getCount());
    }

    @Test
    public void builderMergesRepeatedVirtualEntriesInTheSameBucket() {
        VirtualKnowledgeStackList.Builder builder =
            VirtualKnowledgeStackList.builder(Collections.<ItemStack>emptyList());

        builder.append(new ItemStack(Items.DIAMOND, 1), 2);
        builder.append(new ItemStack(Items.DIAMOND, 1), 3);

        assertEquals(1, builder.getStacks().size());
        assertEquals(5, builder.getStacks().get(0).getCount());
    }

    private static final class EmcHolderItem extends Item implements IItemEmc {
        @Override public long getStoredEmc(ItemStack stack) { return 0L; }
        @Override public long getMaximumEmc(ItemStack stack) { return 1L; }
        @Override public long addEmc(ItemStack stack, long amount) { return amount; }
        @Override public long extractEmc(ItemStack stack, long amount) { return amount; }
    }
}
