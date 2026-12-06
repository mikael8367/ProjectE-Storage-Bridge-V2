package com.mikael8367.projectestoragebridge.block;

import mrriegel.storagenetwork.api.capability.IConnectable;
import mrriegel.storagenetwork.api.data.DimPos;
import mrriegel.storagenetwork.api.network.INetworkMaster;
import mrriegel.storagenetwork.block.TileConnectable;
import mrriegel.storagenetwork.block.master.TileMaster;
import mrriegel.storagenetwork.capabilities.StorageNetworkCapabilities;
import net.minecraft.block.Block;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ITickable;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraftforge.common.util.FakePlayer;
import java.util.ArrayList;
import java.util.UUID;
import java.util.Set;

public class TileGreenStorageCable extends TileConnectable implements ITickable {

    private static final String OWNER_NBT_KEY = "owner_uuid";

    private int refreshTimer;
    private UUID ownerUuid;

    /** Called only by the block placement callback; item NBT is never trusted. */
    void bindOwnerFromPlacement(EntityLivingBase placer, World placementWorld) {
        // Clear any BlockEntityTag injected into the new tile before evaluating the placer.
        ownerUuid = null;
        boolean serverWorld = placementWorld != null && !placementWorld.isRemote;
        boolean serverPlayer = placer instanceof EntityPlayerMP;
        boolean fakePlayer = placer instanceof FakePlayer;
        boolean sameWorld = placementWorld != null && placer != null && placer.world == placementWorld;
        UUID playerId = placer == null ? null : placer.getUniqueID();
        ownerUuid = BridgeCableOwnership.ownerForPlacement(
            serverWorld, serverPlayer, fakePlayer, sameWorld, playerId
        );
        markDirty();
    }

    /** Null for legacy/unowned cables. */
    public UUID getOwnerUuid() {
        return ownerUuid;
    }

    @Override
    public NBTTagCompound writeToNBT(NBTTagCompound compound) {
        super.writeToNBT(compound);
        BridgeCableOwnership.writeOwner(compound, OWNER_NBT_KEY, ownerUuid);
        return compound;
    }

    @Override
    public void readFromNBT(NBTTagCompound compound) {
        super.readFromNBT(compound);
        ownerUuid = BridgeCableOwnership.readOwner(compound, OWNER_NBT_KEY);
    }

    @Override
    public void update() {
        if (world == null || world.isRemote || isInvalid()) {
            return;
        }

        refreshTimer++;
        if (refreshTimer < 10) {
            return;
        }
        refreshTimer = 0;

        if (getNetworkMaster() == null) {
            refreshAdjacentNetworks(world, pos);
        }
    }

    public INetworkMaster getNetworkMaster() {
        DimPos masterPos = getMaster();
        if (masterPos == null || !masterPos.isLoaded()) {
            return null;
        }

        TileMaster master = masterPos.getTileEntity(TileMaster.class);
        if (master == null) {
            return null;
        }

        Set<DimPos> activeConnectables = master.getConnectablePositions();
        if (activeConnectables == null || !activeConnectables.contains(getDimPos())) {
            return null;
        }

        return master;
    }

    public static INetworkMaster findAdjacentNetwork(World world, BlockPos tablePos) {
        if (world == null || world.isRemote || tablePos == null) {
            return null;
        }

        for (EnumFacing side : EnumFacing.values()) {
            BlockPos cablePos = tablePos.offset(side);
            if (!world.isBlockLoaded(cablePos)) {
                continue;
            }

            TileEntity tile = world.getTileEntity(cablePos);
            if (tile instanceof TileGreenStorageCable) {
                INetworkMaster master = ((TileGreenStorageCable) tile).getNetworkMaster();
                if (master != null) {
                    return master;
                }
            }
        }

        return null;
    }

    /**
     * True only when this exact SSN master network contains a bridge cable.
     * This prevents the coremod hooks from exposing a player's virtual EMC stock
     * in unrelated Simple Storage Network terminals elsewhere in the world.
     */
    public static boolean networkContainsBridgeCable(TileMaster master) {
        try {
            if (master == null || master.getWorld() == null || master.getWorld().isRemote) {
                return false;
            }

            Set<DimPos> positions = master.getConnectablePositions();
            if (positions == null || positions.isEmpty()) {
                return false;
            }

            for (DimPos position : positions) {
                if (position == null || !position.isLoaded()) {
                    continue;
                }

                TileEntity connected = position.getTileEntity(TileEntity.class);
                if (connected instanceof TileGreenStorageCable) {
                    return true;
                }
            }
        } catch (RuntimeException error) {
            System.err.println("[ProjectE Storage Bridge] Could not verify whether the SSN network contains a bridge cable: " + error);
        }
        return false;
    }

    /**
     * Candidate owner among the positions SSN reports, not proof of ownership of
     * the entire network: SSN may omit unloaded or uncached positions. Do not use
     * this result to authorize conversion unless network completeness is proven.
     * Ambiguity, unloaded listed members or errors return null. Manual EMC conversion
     * credits the player who performs the insertion and does not use this candidate owner.
     */
    public static UUID getUniqueNetworkBridgeOwner(TileMaster master) {
        try {
            if (master == null || master.getWorld() == null || master.getWorld().isRemote) {
                return null;
            }
            Set<DimPos> positions = master.getConnectablePositions();
            if (positions == null || positions.isEmpty()) {
                return null;
            }
            boolean foundCable = false;
            java.util.List<UUID> owners = new ArrayList<>();
            for (DimPos position : positions) {
                if (position == null || !position.isLoaded()) {
                    return null;
                }
                TileEntity connected = position.getTileEntity(TileEntity.class);
                if (connected == null) {
                    return null;
                }
                if (connected instanceof TileGreenStorageCable) {
                    foundCable = true;
                    owners.add(((TileGreenStorageCable) connected).getOwnerUuid());
                }
            }
            return foundCable ? BridgeCableOwnership.uniqueOwner(owners) : null;
        } catch (RuntimeException error) {
            System.err.println("[ProjectE Storage Bridge] Could not resolve SSN bridge cable ownership: " + error);
            return null;
        }
    }

    public static void refreshAdjacentNetworks(World world, BlockPos cablePos) {
        if (world == null || world.isRemote || cablePos == null) {
            return;
        }

        for (EnumFacing side : EnumFacing.values()) {
            BlockPos neighborPos = cablePos.offset(side);
            if (!world.isBlockLoaded(neighborPos)) {
                continue;
            }

            TileEntity neighbor = world.getTileEntity(neighborPos);
            if (neighbor instanceof TileMaster) {
                // The master tile is the network root and does not expose the
                // CONNECTABLE capability. Refresh it directly when our cable is
                // placed beside or removed beside the root block.
                ((TileMaster) neighbor).refreshNetwork();
                continue;
            }

            if (neighbor == null || !neighbor.hasCapability(
                StorageNetworkCapabilities.CONNECTABLE_CAPABILITY,
                side.getOpposite()
            )) {
                continue;
            }

            IConnectable connectable = neighbor.getCapability(
                StorageNetworkCapabilities.CONNECTABLE_CAPABILITY,
                side.getOpposite()
            );
            if (connectable == null) {
                continue;
            }

            DimPos masterPos = connectable.getMasterPos();
            if (masterPos == null || !masterPos.isLoaded()) {
                continue;
            }

            TileMaster master = masterPos.getTileEntity(TileMaster.class);
            if (master != null) {
                // A newly placed cable is not in the cached connectable set until
                // this refresh runs. Requiring membership here deadlocks discovery
                // for stale or incomplete networks.
                master.refreshNetwork();
            }
        }
    }
}
