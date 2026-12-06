package com.mikael8367.projectestoragebridge.integration;

/** Pure integer calculations shared by virtual-stock display and withdrawal. */
final class VirtualKnowledgeStackMath {

    private VirtualKnowledgeStackMath() {
    }

    static int affordableCount(long availableEmc, long unitEmc) {
        if (availableEmc <= 0L || unitEmc <= 0L) {
            return 0;
        }
        return (int) Math.min((long) Integer.MAX_VALUE, availableEmc / unitEmc);
    }

    static int topUpCount(int requestedCount, int physicalCount, long availableEmc, long unitEmc) {
        if (requestedCount <= 0 || physicalCount < 0 || availableEmc <= 0L || unitEmc <= 0L) {
            return 0;
        }
        long remaining = Math.max(0L, (long) requestedCount - physicalCount);
        return (int) Math.min(remaining, availableEmc / unitEmc);
    }

    /**
     * Mirrors SSN's right-click rule (half the available amount, capped at half
     * a stack), but includes both physical stock and affordable virtual stock.
     * Values are clamped so malformed/overflowed counts never create a negative
     * or oversized request.
     */
    static int rightClickCount(int maxStackSize, int physicalAvailable, int virtualAvailable) {
        long physical = Math.max(0L, (long) physicalAvailable);
        long virtual = Math.max(0L, (long) virtualAvailable);
        long halfStackLimit = Math.max(0L, (long) maxStackSize) / 2L;
        long halfAvailable = (physical + virtual) / 2L;
        return (int) Math.max(1L, Math.min(halfStackLimit, halfAvailable));
    }

    static int saturatedAdd(int currentCount, int addedCount) {
        if (currentCount < 0 || addedCount < 0) {
            throw new IllegalArgumentException("Item counts cannot be negative");
        }
        return (int) Math.min((long) Integer.MAX_VALUE, (long) currentCount + addedCount);
    }
}
