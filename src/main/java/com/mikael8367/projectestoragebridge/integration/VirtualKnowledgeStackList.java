package com.mikael8367.projectestoragebridge.integration;

import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraftforge.items.ItemHandlerHelper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Builds isolated SSN response lists containing both physical and virtual stock.
 * Never mutates the ItemStack instances returned by connected storage adapters.
 *
 * The builder indexes candidates by item identity and metadata, then lets Forge
 * perform the full stackability/NBT check only inside that small bucket. This
 * avoids scanning the entire terminal list once for every learned ProjectE item.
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

    static Builder builder(List<ItemStack> physicalStacks) {
        return new Builder(physicalStacks);
    }

    static final class Builder {
        private final List<ItemStack> stacks;
        private final Map<ItemMetaKey, List<ItemStack>> buckets = new HashMap<>();

        private Builder(List<ItemStack> physicalStacks) {
            stacks = snapshot(physicalStacks);
            for (ItemStack stack : stacks) {
                bucketFor(stack).add(stack);
            }
        }

        List<ItemStack> getStacks() {
            return stacks;
        }

        void append(ItemStack virtualStack, int virtualCount) {
            if (virtualStack == null || virtualStack.isEmpty() || virtualCount <= 0) {
                return;
            }

            List<ItemStack> candidates = bucketFor(virtualStack);
            for (ItemStack existing : candidates) {
                if (ItemHandlerHelper.canItemStacksStack(existing, virtualStack)
                    && VirtualKnowledgeNetworkHooks.isSafeVirtualTemplate(existing)) {
                    existing.setCount(VirtualKnowledgeStackMath.saturatedAdd(
                        existing.getCount(), virtualCount
                    ));
                    return;
                }
            }

            ItemStack added = virtualStack.copy();
            added.setCount(virtualCount);
            stacks.add(added);
            candidates.add(added);
        }

        private List<ItemStack> bucketFor(ItemStack stack) {
            ItemMetaKey key = new ItemMetaKey(stack.getItem(), stack.getMetadata());
            List<ItemStack> candidates = buckets.get(key);
            if (candidates == null) {
                candidates = new ArrayList<>();
                buckets.put(key, candidates);
            }
            return candidates;
        }
    }

    private static final class ItemMetaKey {
        private final Item item;
        private final int metadata;

        private ItemMetaKey(Item item, int metadata) {
            this.item = item;
            this.metadata = metadata;
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) {
                return true;
            }
            if (!(other instanceof ItemMetaKey)) {
                return false;
            }
            ItemMetaKey key = (ItemMetaKey) other;
            return item == key.item && metadata == key.metadata;
        }

        @Override
        public int hashCode() {
            return 31 * System.identityHashCode(item) + metadata;
        }
    }
}
