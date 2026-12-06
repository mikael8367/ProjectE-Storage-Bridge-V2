package com.mikael8367.projectestoragebridge.integration;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ManualNetworkEmcHooksTest {

    @Test
    public void acceptsOnlyRemaindersWithinSubmittedCount() {
        assertTrue(ManualNetworkEmcHooks.isValidRemainder(0, 64));
        assertTrue(ManualNetworkEmcHooks.isValidRemainder(32, 64));
        assertTrue(ManualNetworkEmcHooks.isValidRemainder(64, 64));
        assertFalse(ManualNetworkEmcHooks.isValidRemainder(-1, 64));
        assertFalse(ManualNetworkEmcHooks.isValidRemainder(65, 64));
    }

    @Test
    public void rejectsNegativeSubmittedCount() {
        assertFalse(ManualNetworkEmcHooks.isValidRemainder(0, -1));
    }
}
