package com.mikael8367.projectestoragebridge.integration;

import org.junit.Test;

import java.util.UUID;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class VirtualWithdrawalGuardTest {

    @Test
    public void blocksReentryForSamePlayerButNotAnotherPlayer() {
        UUID player = UUID.randomUUID();
        UUID otherPlayer = UUID.randomUUID();

        assertTrue(VirtualWithdrawalGuard.tryAcquire(player));
        try {
            assertFalse(VirtualWithdrawalGuard.tryAcquire(player));
            assertTrue(VirtualWithdrawalGuard.tryAcquire(otherPlayer));
        } finally {
            VirtualWithdrawalGuard.release(otherPlayer);
            VirtualWithdrawalGuard.release(player);
        }
        assertTrue(VirtualWithdrawalGuard.tryAcquire(player));
        VirtualWithdrawalGuard.release(player);
    }

    @Test
    public void guardIsReleasedInFinallyWhenTransactionThrows() {
        UUID player = UUID.randomUUID();
        assertTrue(VirtualWithdrawalGuard.tryAcquire(player));

        try {
            try {
                assertFalse(VirtualWithdrawalGuard.tryAcquire(player));
                throw new IllegalStateException("simulated transaction failure");
            } finally {
                VirtualWithdrawalGuard.release(player);
            }
        } catch (IllegalStateException expected) {
            assertTrue(expected.getMessage().contains("simulated"));
        }

        assertTrue(VirtualWithdrawalGuard.tryAcquire(player));
        VirtualWithdrawalGuard.release(player);
    }
}
