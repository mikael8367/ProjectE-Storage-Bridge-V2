package com.mikael8367.projectestoragebridge.integration;

import org.junit.Test;
import java.math.BigInteger;
import static org.junit.Assert.*;

/** Tests arithmetic only; these are not ProjectE/SSN end-to-end transaction tests. */
public class VirtualDebitVerificationTest {
    @Test
    public void acceptsOnlyExactPositiveDebit() {
        BigInteger before = BigInteger.valueOf(4739438);
        assertTrue(VirtualDebitVerification.isExactDebit(before, BigInteger.valueOf(20846), 4718592));
        assertFalse(VirtualDebitVerification.isExactDebit(before, BigInteger.valueOf(20847), 4718592));
        assertFalse(VirtualDebitVerification.isExactDebit(before, before, 0));
        assertFalse(VirtualDebitVerification.isExactDebit(before, before, -1));
    }

    @Test
    public void refundIsTheMeasuredDecreaseOnlyWhenRepresentable() {
        assertEquals(50L, VirtualDebitVerification.refundableDebit(BigInteger.valueOf(100), BigInteger.valueOf(50)));
        assertEquals(0L, VirtualDebitVerification.refundableDebit(BigInteger.valueOf(100), BigInteger.valueOf(100)));
        assertEquals(0L, VirtualDebitVerification.refundableDebit(BigInteger.valueOf(100), BigInteger.valueOf(110)));
        assertEquals(Long.MAX_VALUE, VirtualDebitVerification.refundableDebit(BigInteger.valueOf(Long.MAX_VALUE), BigInteger.ZERO));
        assertEquals(0L, VirtualDebitVerification.refundableDebit(BigInteger.valueOf(Long.MAX_VALUE).add(BigInteger.ONE), BigInteger.ZERO));
    }

    @Test
    public void handlesMissingBalancesWithoutTreatingThemAsVerified() {
        assertFalse(VirtualDebitVerification.isExactDebit(null, BigInteger.ZERO, 1));
        assertFalse(VirtualDebitVerification.isExactDebit(BigInteger.ONE, null, 1));
        assertEquals(0L, VirtualDebitVerification.refundableDebit(null, BigInteger.ZERO));
        assertEquals(0L, VirtualDebitVerification.refundableDebit(BigInteger.ONE, null));
    }
}
