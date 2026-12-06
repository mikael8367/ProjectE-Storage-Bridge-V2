package com.mikael8367.projectestoragebridge.integration;

import net.minecraft.item.ItemStack;
import net.minecraftforge.items.ItemHandlerHelper;

/** Resolves a client request only to a matching stack from ProjectE's learned list. */
final class VirtualTemplateMatcher {

    private VirtualTemplateMatcher() {
    }

    /**
     * Returns a normalized, one-item copy of the canonical learned stack matching
     * the request, or EMPTY if no exact item/metadata/NBT/capability-compatible
     * template exists. The request is never used as the item template.
     */
    static ItemStack findExactMatch(ItemStack requested, Iterable<ItemStack> learnedStacks) {
        if (requested == null || requested.isEmpty() || learnedStacks == null) {
            return ItemStack.EMPTY;
        }

        for (ItemStack learned : learnedStacks) {
            if (learned == null || learned.isEmpty()) {
                continue;
            }

            // ProjectE's normalization is only copy() + setCount(1). Do it here
            // directly: its helper is SRG-linked and cannot run in deobfuscated tests.
            ItemStack canonical = learned.copy();
            if (canonical.isEmpty()) {
                continue;
            }
            canonical.setCount(1);

            if (ItemStack.areItemsEqual(canonical, requested)
                && ItemStack.areItemStackTagsEqual(canonical, requested)
                && ItemHandlerHelper.canItemStacksStack(canonical, requested)) {
                return canonical;
            }
        }
        return ItemStack.EMPTY;
    }
}
