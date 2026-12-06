package com.mikael8367.projectestoragebridge.integration;

public final class EmcCreditMath {

    private EmcCreditMath() {
    }

    /**
     * Calculates a ProjectE balance after converting an exact number of items.
     * Throws rather than wrapping on multiplication or addition overflow.
     */
    public static long calculateAfter(long currentEmc, long sellValuePerItem, int itemCount) {
        if (sellValuePerItem <= 0L) {
            throw new IllegalArgumentException("Sell value must be positive.");
        }
        if (itemCount <= 0) {
            throw new IllegalArgumentException("Item count must be positive.");
        }

        long credit = Math.multiplyExact(sellValuePerItem, (long) itemCount);
        return Math.addExact(currentEmc, credit);
    }
}
