package com.mikael8367.projectestoragebridge.integration;

import net.minecraft.item.ItemStack;
import net.minecraftforge.items.ItemHandlerHelper;

import java.util.ArrayList;
import java.util.List;

/**
 * Builds isolated SSN response lists containing both physical and virtual stock.
 * Never mutates the ItemStack instances returned by connected storage adapters.
 */
final class VirtualKnowledgeStackList {

    private VirtualKnowledgeStackList() {
    }

    static List<ItemStack> snapshot(List<ItemStack> physicalStacks) {
        List<ItemStack> result = new ArrayList<>();
        if (physicalStacks == null) {
            return result;
        }

        for (ItemStack stack : physicalStacks) {
            if (stack != null && !stack.isEmpty()) {
                result.add(stack.copy());
            }
        }
        return result;
    }

    static void append(List<ItemStack> stacks, ItemStack virtualStack, int virtualCount) {
        if (stacks == null || virtualStack == null || virtualStack.isEmpty() || virtualCount <= 0) {
            return;
        }

        for (ItemStack existing : stacks) {
            if (existing != null && !existing.isEmpty()
                && ItemHandlerHelper.canItemStacksStack(existing, virtualStack)) {
                long combined = (long) existing.getCount() + virtualCount;
                existing.setCount((int) Math.min(Integer.MAX_VALUE, combined));
                return;
            }
        }

        ItemStack added = virtualStack.copy();
        added.setCount(virtualCount);
        stacks.add(added);
    }
}
