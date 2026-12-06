package com.mikael8367.projectestoragebridge.integration;

import java.math.BigInteger;

/** Pure accounting checks; they do not make ProjectE and SSN transactional. */
final class VirtualDebitVerification {
    private VirtualDebitVerification() {
    }

    static boolean isExactDebit(BigInteger before, BigInteger after, long cost) {
        if (before == null || after == null || cost <= 0L) {
            return false;
        }
        return before.subtract(BigInteger.valueOf(cost)).equals(after);
    }

    /** Return a measurable debit that can be passed to ProjectE's long-valued refund API. */
    static long refundableDebit(BigInteger before, BigInteger after) {
        if (before == null || after == null) {
            return 0L;
        }
        BigInteger removed = before.subtract(after);
        return removed.signum() > 0 && removed.compareTo(BigInteger.valueOf(Long.MAX_VALUE)) <= 0
            ? removed.longValue() : 0L;
    }
}
