package com.mikael8367.projectestoragebridge.integration;

import java.math.BigInteger;

/** Aggregate post-check only; this does not make ProjectE and SSN transactional. */
final class VirtualDebitVerification {
    private VirtualDebitVerification() {
    }

    static boolean isExactDebit(BigInteger before, BigInteger after, long cost) {
        if (before == null || after == null || cost <= 0L) {
            return false;
        }
        return before.subtract(BigInteger.valueOf(cost)).equals(after);
    }
}
