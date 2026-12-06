package com.mikael8367.projectestoragebridge.integration;

import org.junit.Test;

import java.util.UUID;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ManualConversionGuardTest {

    @Test
    public void preventsReentrantConversionForSamePlayer() {
        ManualConversionGuard guard = new ManualConversionGuard();
        UUID player = UUID.randomUUID();

        assertTrue(guard.tryAcquire(player));
        assertFalse(guard.tryAcquire(player));

        guard.release(player);
        assertTrue(guard.tryAcquire(player));
    }

    @Test
    public void doesNotBlockAnotherPlayerOrSequentialDeposits() {
        ManualConversionGuard guard = new ManualConversionGuard();
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();

        assertTrue(guard.tryAcquire(first));
        assertTrue(guard.tryAcquire(second));
        guard.release(first);
        assertTrue(guard.tryAcquire(first));
        guard.release(first);
        guard.release(second);
    }

    @Test
    public void rejectsNullPlayerIds() {
        ManualConversionGuard guard = new ManualConversionGuard();
        assertFalse(guard.tryAcquire(null));
    }
}
