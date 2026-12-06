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

    static int saturatedAdd(int currentCount, int addedCount) {
        if (currentCount < 0 || addedCount < 0) {
            throw new IllegalArgumentException("Item counts cannot be negative");
        }
        return (int) Math.min((long) Integer.MAX_VALUE, (long) currentCount + addedCount);
    }
}
