package com.mikael8367.projectestoragebridge.block;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.UUID;
import net.minecraft.nbt.NBTTagCompound;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class BridgeCableOwnershipTest {

    private static final UUID PLAYER = UUID.fromString("12345678-1234-5678-9abc-def012345678");
    private static final UUID OTHER = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");

    @Test
    public void placementOwnerRequiresAllServerPlayerTrustConditions() {
        assertEquals(PLAYER, BridgeCableOwnership.ownerForPlacement(true, true, false, true, PLAYER));
        assertNull(BridgeCableOwnership.ownerForPlacement(false, true, false, true, PLAYER));
        assertNull(BridgeCableOwnership.ownerForPlacement(true, false, false, true, PLAYER));
        assertNull(BridgeCableOwnership.ownerForPlacement(true, true, true, true, PLAYER));
        assertNull(BridgeCableOwnership.ownerForPlacement(true, true, false, false, PLAYER));
        assertNull(BridgeCableOwnership.ownerForPlacement(true, true, false, true, null));
    }

    @Test
    public void networkOwnerIsUniqueAndCompleteOrFailsClosed() {
        assertNull(BridgeCableOwnership.uniqueOwner(null));
        assertNull(BridgeCableOwnership.uniqueOwner(Collections.<UUID>emptyList()));
        assertEquals(PLAYER, BridgeCableOwnership.uniqueOwner(Collections.singletonList(PLAYER)));
        assertEquals(PLAYER, BridgeCableOwnership.uniqueOwner(Arrays.asList(PLAYER, PLAYER)));
        assertNull(BridgeCableOwnership.uniqueOwner(Arrays.asList(PLAYER, OTHER)));
        assertNull(BridgeCableOwnership.uniqueOwner(Arrays.asList(PLAYER, null)));
    }

    @Test
    public void ownerUuidPersistsAndMalformedOrLegacyDataStaysUnowned() {
        NBTTagCompound tileNbt = new NBTTagCompound();
        BridgeCableOwnership.writeOwner(tileNbt, "owner_uuid", PLAYER);
        assertEquals(PLAYER, BridgeCableOwnership.readOwner(tileNbt, "owner_uuid"));

        NBTTagCompound legacy = new NBTTagCompound();
        assertNull(BridgeCableOwnership.readOwner(legacy, "owner_uuid"));
        legacy.setString("owner_uuid", "not-a-uuid");
        assertNull(BridgeCableOwnership.readOwner(legacy, "owner_uuid"));

        BridgeCableOwnership.writeOwner(tileNbt, "owner_uuid", null);
        assertFalse(tileNbt.hasKey("owner_uuid"));
        assertNull(BridgeCableOwnership.readOwner(tileNbt, "owner_uuid"));
    }

    @Test
    public void tileEntityRoundTripsOwnerAndLeavesLegacyTileUnowned() {
        NBTTagCompound saved = new NBTTagCompound();
        saved.setString("owner_uuid", PLAYER.toString());
        TileGreenStorageCable cable = new TileGreenStorageCable();
        cable.readFromNBT(saved);
        assertEquals(PLAYER, cable.getOwnerUuid());
        NBTTagCompound roundTrip = cable.writeToNBT(new NBTTagCompound());
        assertEquals(PLAYER, UUID.fromString(roundTrip.getString("owner_uuid")));

        TileGreenStorageCable legacy = new TileGreenStorageCable();
        legacy.readFromNBT(new NBTTagCompound());
        assertNull(legacy.getOwnerUuid());
    }

    @Test
    public void blockPlacementCallbackNeverReadsItemStackNbtAsAuthority() throws Exception {
        String source = new String(Files.readAllBytes(Paths.get(
            "src/main/java/com/mikael8367/projectestoragebridge/block/BlockGreenStorageCable.java")),
            StandardCharsets.UTF_8);
        int callback = source.indexOf("public void onBlockPlacedBy(");
        int nextMethod = source.indexOf("@Override", callback + 1);
        assertTrue(callback >= 0 && nextMethod > callback);
        String body = source.substring(callback, nextMethod);
        assertTrue(body.contains("bindOwnerFromPlacement(placer, world)"));
        assertFalse(body.contains("stack.getTagCompound"));
        assertFalse(body.contains("BlockEntityTag"));
    }
}
