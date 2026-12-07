package com.mikael8367.projectestoragebridge.integration;

import org.junit.Test;
import java.math.BigInteger;
import static org.junit.Assert.*;

/** Pure aggregate checks; source-debit outcomes are exercised in VirtualEmcDebitIsolatedTest. */
public class VirtualDebitVerificationTest {
    @Test
    public void acceptsOnlyExactDebit() {
        BigInteger before = BigInteger.valueOf(4739438);
        assertTrue(VirtualDebitVerification.isExactDebit(before, BigInteger.valueOf(20846), 4718592));
        assertFalse(VirtualDebitVerification.isExactDebit(before, BigInteger.valueOf(20847), 4718592));
        assertFalse(VirtualDebitVerification.isExactDebit(before, before, 0));
        assertFalse(VirtualDebitVerification.isExactDebit(before, before, -1));
    }

    @Test
    public void missingBalancesAreNeverVerified() {
        assertFalse(VirtualDebitVerification.isExactDebit(null, BigInteger.ZERO, 1));
        assertFalse(VirtualDebitVerification.isExactDebit(BigInteger.ONE, null, 1));
    }
}
