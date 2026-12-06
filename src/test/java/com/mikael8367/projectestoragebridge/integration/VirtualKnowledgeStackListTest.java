package com.mikael8367.projectestoragebridge.integration;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class VirtualKnowledgeStackListTest {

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
}
