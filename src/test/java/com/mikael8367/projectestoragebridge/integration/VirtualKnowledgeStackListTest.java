package com.mikael8367.projectestoragebridge.integration;

import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;

public class VirtualKnowledgeStackListTest {

    private static final Item TEST_ITEM = new Item();
    private static final Item OTHER_ITEM = new Item();

    @Test
    public void snapshotDoesNotMutateStorageOwnedStacksWhenVirtualStockIsMerged() {
        ItemStack physical = new ItemStack(TEST_ITEM, 3);
        List<ItemStack> source = Arrays.asList(physical);

        List<ItemStack> response = VirtualKnowledgeStackList.snapshot(source);
        VirtualKnowledgeStackList.append(response, new ItemStack(TEST_ITEM), 5);

        assertEquals(3, physical.getCount());
        assertEquals(1, response.size());
        assertEquals(8, response.get(0).getCount());
        assertNotSame(physical, response.get(0));
    }

    @Test
    public void virtualStockDoesNotMergeDifferentNbtVariants() {
        ItemStack physical = new ItemStack(TEST_ITEM, 3);
        NBTTagCompound physicalTag = new NBTTagCompound();
        physicalTag.setString("variant", "physical");
        physical.setTagCompound(physicalTag);

        ItemStack virtual = new ItemStack(TEST_ITEM);
        NBTTagCompound virtualTag = new NBTTagCompound();
        virtualTag.setString("variant", "virtual");
        virtual.setTagCompound(virtualTag);

        List<ItemStack> response = VirtualKnowledgeStackList.snapshot(Arrays.asList(physical));
        VirtualKnowledgeStackList.append(response, virtual, 5);

        assertEquals(2, response.size());
        assertEquals(3, response.get(0).getCount());
        assertEquals(5, response.get(1).getCount());
    }

    @Test
    public void mergedVirtualCountSaturatesInsteadOfOverflowing() {
        ItemStack physical = new ItemStack(TEST_ITEM, Integer.MAX_VALUE - 2);
        List<ItemStack> response = VirtualKnowledgeStackList.snapshot(Arrays.asList(physical));

        VirtualKnowledgeStackList.append(response, new ItemStack(TEST_ITEM), 10);

        assertEquals(Integer.MAX_VALUE, response.get(0).getCount());
        assertEquals(Integer.MAX_VALUE - 2, physical.getCount());
    }

    @Test
    public void emptyAndInvalidVirtualStacksAreIgnored() {
        List<ItemStack> response = VirtualKnowledgeStackList.snapshot(Arrays.asList(new ItemStack(TEST_ITEM, 2)));
        VirtualKnowledgeStackList.append(response, ItemStack.EMPTY, 4);
        VirtualKnowledgeStackList.append(response, new ItemStack(OTHER_ITEM), 0);

        assertEquals(1, response.size());
        assertEquals(2, response.get(0).getCount());
    }
}
