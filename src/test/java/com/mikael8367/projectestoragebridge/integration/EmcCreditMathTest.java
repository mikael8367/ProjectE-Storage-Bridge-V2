package com.mikael8367.projectestoragebridge.integration;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

public class EmcCreditMathTest {

    @Test
    public void calculatesExactCreditForPartialStack() {
        assertEquals(145L, EmcCreditMath.calculateAfter(25L, 12L, 10));
    }

    @Test
    public void rejectsZeroOrNegativeSellValue() {
        assertIllegalArgument(0L, 1);
        assertIllegalArgument(-1L, 1);
    }

    @Test
    public void rejectsNonPositiveItemCount() {
        assertIllegalArgument(1L, 0);
        assertIllegalArgument(1L, -1);
    }

    @Test
    public void detectsMultiplicationOverflow() {
        try {
            EmcCreditMath.calculateAfter(0L, Long.MAX_VALUE, 2);
            fail("Expected multiplication overflow");
        } catch (ArithmeticException expected) {
            // Expected: the EMC value must never wrap.
        }
    }

    @Test
    public void detectsBalanceOverflow() {
        try {
            EmcCreditMath.calculateAfter(Long.MAX_VALUE - 3L, 2L, 2);
            fail("Expected balance overflow");
        } catch (ArithmeticException expected) {
            // Expected: refuse a credit that cannot fit in a long.
        }
    }

    private static void assertIllegalArgument(long sellValue, int count) {
        try {
            EmcCreditMath.calculateAfter(0L, sellValue, count);
            fail("Expected invalid input to be rejected");
        } catch (IllegalArgumentException expected) {
            // Expected.
        }
    }
}
