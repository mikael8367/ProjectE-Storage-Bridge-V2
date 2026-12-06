package com.mikael8367.projectestoragebridge.block;

import java.util.EnumSet;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.AxisAlignedBB;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class GreenCableConnectionTest {

    @Test
    public void visualConnectionMatchesSsNAndProjectEEndpointContracts() {
        assertTrue(BlockGreenStorageCable.shouldConnect(true, false, false));
        assertTrue(BlockGreenStorageCable.shouldConnect(false, true, false));
        assertTrue(BlockGreenStorageCable.shouldConnect(false, false, true));
        assertFalse(BlockGreenStorageCable.shouldConnect(false, false, false));
    }

    @Test
    public void isolatedCableBoundsStayAtTheCore() {
        AxisAlignedBB bounds = BlockGreenStorageCable.boundsFor(EnumSet.noneOf(EnumFacing.class));
        assertBounds(bounds, 0.375D, 0.375D, 0.375D, 0.625D, 0.625D, 0.625D);
    }

    @Test
    public void eachConnectionExtendsOnlyItsMatchingArm() {
        for (EnumFacing side : EnumFacing.values()) {
            AxisAlignedBB bounds = BlockGreenStorageCable.boundsFor(EnumSet.of(side));
            double minX = side == EnumFacing.WEST ? 0.0D : 0.375D;
            double minY = side == EnumFacing.DOWN ? 0.0D : 0.375D;
            double minZ = side == EnumFacing.NORTH ? 0.0D : 0.375D;
            double maxX = side == EnumFacing.EAST ? 1.0D : 0.625D;
            double maxY = side == EnumFacing.UP ? 1.0D : 0.625D;
            double maxZ = side == EnumFacing.SOUTH ? 1.0D : 0.625D;
            assertBounds(bounds, minX, minY, minZ, maxX, maxY, maxZ);
        }
    }

    @Test
    public void allSixConnectionsSpanTheFullBlock() {
        AxisAlignedBB bounds = BlockGreenStorageCable.boundsFor(EnumSet.allOf(EnumFacing.class));
        assertBounds(bounds, 0.0D, 0.0D, 0.0D, 1.0D, 1.0D, 1.0D);
    }

    private static void assertBounds(AxisAlignedBB bounds, double minX, double minY, double minZ,
                                     double maxX, double maxY, double maxZ) {
        assertEquals(minX, bounds.minX, 0.0D);
        assertEquals(minY, bounds.minY, 0.0D);
        assertEquals(minZ, bounds.minZ, 0.0D);
        assertEquals(maxX, bounds.maxX, 0.0D);
        assertEquals(maxY, bounds.maxY, 0.0D);
        assertEquals(maxZ, bounds.maxZ, 0.0D);
    }
}
