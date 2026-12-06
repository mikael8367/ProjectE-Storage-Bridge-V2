package com.mikael8367.projectestoragebridge;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class CableEmcValueTest {

    @Test
    public void cableEmcMatchesProjecteRecipeCostObservedInRuntimeLog() {
        assertEquals(1160, ProjectEStorageBridge.GREEN_STORAGE_CABLE_EMC);
    }
}
