package com.mikael8367.projectestoragebridge.block;

import java.util.EnumSet;
import java.util.Set;
import moze_intel.projecte.gameObjs.blocks.TransmutationStone;
import mrriegel.storagenetwork.block.master.TileMaster;
import mrriegel.storagenetwork.capabilities.StorageNetworkCapabilities;
import net.minecraft.block.Block;
import net.minecraft.block.ITileEntityProvider;
import net.minecraft.block.SoundType;
import net.minecraft.block.material.Material;
import net.minecraft.block.properties.PropertyBool;
import net.minecraft.block.state.BlockStateContainer;
import net.minecraft.block.state.IBlockState;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.ChunkCache;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;

public class BlockGreenStorageCable extends Block implements ITileEntityProvider {

    public static final PropertyBool DOWN = PropertyBool.create("down");
    public static final PropertyBool UP = PropertyBool.create("up");
    public static final PropertyBool NORTH = PropertyBool.create("north");
    public static final PropertyBool SOUTH = PropertyBool.create("south");
    public static final PropertyBool WEST = PropertyBool.create("west");
    public static final PropertyBool EAST = PropertyBool.create("east");

    private static final EnumFacing[] FACINGS = EnumFacing.values();

    public BlockGreenStorageCable() {
        super(Material.IRON);
        setHardness(1.5F);
        setResistance(6.0F);
        setSoundType(SoundType.METAL);
        setCreativeTab(CreativeTabs.REDSTONE);
        setUnlocalizedName("green_storage_cable");
        setDefaultState(blockState.getBaseState()
            .withProperty(DOWN, false).withProperty(UP, false)
            .withProperty(NORTH, false).withProperty(SOUTH, false)
            .withProperty(WEST, false).withProperty(EAST, false));
    }

    @Override
    protected BlockStateContainer createBlockState() {
        return new BlockStateContainer(this, DOWN, UP, NORTH, SOUTH, WEST, EAST);
    }

    @Override
    public IBlockState getActualState(IBlockState state, IBlockAccess world, BlockPos pos) {
        Set<EnumFacing> connected = getConnectedSides(world, pos);
        return state.withProperty(DOWN, connected.contains(EnumFacing.DOWN))
            .withProperty(UP, connected.contains(EnumFacing.UP))
            .withProperty(NORTH, connected.contains(EnumFacing.NORTH))
            .withProperty(SOUTH, connected.contains(EnumFacing.SOUTH))
            .withProperty(WEST, connected.contains(EnumFacing.WEST))
            .withProperty(EAST, connected.contains(EnumFacing.EAST));
    }

    private Set<EnumFacing> getConnectedSides(IBlockAccess world, BlockPos pos) {
        Set<EnumFacing> connected = EnumSet.noneOf(EnumFacing.class);
        for (EnumFacing side : FACINGS) {
            BlockPos neighborPos = pos.offset(side);
            TileEntity neighborTile = getTileEntityForState(world, neighborPos);
            boolean connectable = neighborTile != null && neighborTile.hasCapability(
                StorageNetworkCapabilities.CONNECTABLE_CAPABILITY, side.getOpposite());
            boolean networkRoot = neighborTile instanceof TileMaster;
            boolean transmutationStone = world.getBlockState(neighborPos).getBlock() instanceof TransmutationStone;
            if (shouldConnect(connectable, networkRoot, transmutationStone)) {
                connected.add(side);
            }
        }
        return connected;
    }

    /**
     * Actual-state and bounds queries can run while a ChunkCache is being read
     * on a render worker. Use the non-creating lookup there so a missing tile
     * entity cannot mutate the chunk's tile map during iteration.
     */
    static TileEntity getTileEntityForState(IBlockAccess world, BlockPos pos) {
        if (world instanceof ChunkCache) {
            return ((ChunkCache) world).getTileEntity(pos, Chunk.EnumCreateEntityType.CHECK);
        }
        return world.getTileEntity(pos);
    }

    static boolean shouldConnect(boolean hasConnectableCapability, boolean isNetworkRoot,
                                 boolean isTransmutationStone) {
        // Mirrors Storage Network 1.12 BlockCable's visual contract: its root
        // block is special-cased, while ordinary network members expose
        // CONNECTABLE_CAPABILITY. ProjectE's TransmutationStone is a plain Block,
        // so it needs its own visual case (it has no TileEntity/capability).
        return hasConnectableCapability || isNetworkRoot || isTransmutationStone;
    }

    static AxisAlignedBB boundsFor(Set<EnumFacing> connected) {
        double minX = 0.375D, minY = 0.375D, minZ = 0.375D;
        double maxX = 0.625D, maxY = 0.625D, maxZ = 0.625D;
        if (connected.contains(EnumFacing.WEST)) minX = 0.0D;
        if (connected.contains(EnumFacing.EAST)) maxX = 1.0D;
        if (connected.contains(EnumFacing.DOWN)) minY = 0.0D;
        if (connected.contains(EnumFacing.UP)) maxY = 1.0D;
        if (connected.contains(EnumFacing.NORTH)) minZ = 0.0D;
        if (connected.contains(EnumFacing.SOUTH)) maxZ = 1.0D;
        return new AxisAlignedBB(minX, minY, minZ, maxX, maxY, maxZ);
    }

    @Override
    public boolean hasTileEntity(IBlockState state) {
        return true;
    }

    @Override
    public TileEntity createNewTileEntity(World world, int metadata) {
        return new TileGreenStorageCable();
    }

    @Override
    public AxisAlignedBB getBoundingBox(IBlockState state, IBlockAccess world, BlockPos pos) {
        return boundsFor(getConnectedSides(world, pos));
    }

    @Override
    public boolean isOpaqueCube(IBlockState state) {
        return false;
    }

    @Override
    public boolean isFullCube(IBlockState state) {
        return false;
    }

    /**
     * The item stack is intentionally ignored: only a real server-side player
     * from this placement callback may become the persistent cable owner.
     */
    @Override
    public void onBlockPlacedBy(World world, BlockPos pos, IBlockState state,
                                EntityLivingBase placer, ItemStack stack) {
        super.onBlockPlacedBy(world, pos, state, placer, stack);
        TileEntity tile = world.getTileEntity(pos);
        if (tile instanceof TileGreenStorageCable) {
            ((TileGreenStorageCable) tile).bindOwnerFromPlacement(placer, world);
        }
    }

    @Override
    public void onBlockAdded(World world, BlockPos pos, IBlockState state) {
        super.onBlockAdded(world, pos, state);
        world.markBlockRangeForRenderUpdate(pos, pos);
        TileGreenStorageCable.refreshAdjacentNetworks(world, pos);
    }

    @Override
    public void neighborChanged(IBlockState state, World world, BlockPos pos, Block neighborBlock, BlockPos fromPos) {
        super.neighborChanged(state, world, pos, neighborBlock, fromPos);
        world.markBlockRangeForRenderUpdate(pos, pos);
        TileGreenStorageCable.refreshAdjacentNetworks(world, pos);
    }

    @Override
    public void breakBlock(World world, BlockPos pos, IBlockState state) {
        TileGreenStorageCable.refreshAdjacentNetworks(world, pos);
        super.breakBlock(world, pos, state);
    }

    @Override
    public int getMetaFromState(IBlockState state) {
        return 0;
    }

    @Override
    public IBlockState getStateFromMeta(int meta) {
        return getDefaultState();
    }
}
