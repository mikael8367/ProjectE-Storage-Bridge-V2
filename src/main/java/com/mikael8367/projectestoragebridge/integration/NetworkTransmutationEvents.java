package com.mikael8367.projectestoragebridge.integration;

import com.mikael8367.projectestoragebridge.ModInfo;
import com.mikael8367.projectestoragebridge.ProjectEStorageBridge;
import com.mikael8367.projectestoragebridge.block.TileGreenStorageCable;
import moze_intel.projecte.api.ProjectEAPI;
import moze_intel.projecte.api.capabilities.IKnowledgeProvider;
import moze_intel.projecte.gameObjs.blocks.TransmutationStone;
import moze_intel.projecte.gameObjs.container.TransmutationContainer;
import moze_intel.projecte.utils.EMCHelper;
import moze_intel.projecte.utils.ItemHelper;
import moze_intel.projecte.utils.NBTWhitelist;
import mrriegel.storagenetwork.api.network.INetworkMaster;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.Container;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraftforge.event.entity.player.PlayerContainerEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.PlayerEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.Side;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class NetworkTransmutationEvents {

    private static final String PERSISTED_KEY = ModInfo.MOD_ID;
    private static final String PERSISTED_ITEMS_KEY = "temporary_network_knowledge";
    private static final int PENDING_OPEN_TIMEOUT_TICKS = 5;

    private final Map<UUID, TransmutationSession> sessions = new HashMap<>();

    @SubscribeEvent
    public void onTransmutationTableRightClick(PlayerInteractEvent.RightClickBlock event) {
        if (event.getWorld().isRemote
            || event.getHand() != EnumHand.MAIN_HAND
            || event.getUseBlock() == net.minecraftforge.fml.common.eventhandler.Event.Result.DENY) {
            return;
        }

        BlockPos tablePos = event.getPos();
        if (!(event.getWorld().getBlockState(tablePos).getBlock() instanceof TransmutationStone)) {
            return;
        }

        EntityPlayer player = event.getEntityPlayer();
        if (!(player instanceof EntityPlayerMP)) {
            return;
        }

        INetworkMaster network = TileGreenStorageCable.findAdjacentNetwork(event.getWorld(), tablePos);
        if (network == null) {
            return;
        }

        IKnowledgeProvider provider = player.getCapability(ProjectEAPI.KNOWLEDGE_CAPABILITY, null);
        if (provider == null) {
            return;
        }

        List<ItemStack> storedStacks;
        try {
            storedStacks = network.getStacks();
        } catch (RuntimeException exception) {
            ProjectEStorageBridge.LOGGER.warn("Não foi possível ler os itens da rede Simple Storage Network.", exception);
            return;
        }

        if (storedStacks == null || storedStacks.isEmpty()) {
            return;
        }

        UUID playerId = player.getUniqueID();

        // A second click must never replace an active session or remove its temporary entries.
        if (sessions.containsKey(playerId)) {
            return;
        }

        // Recover stale temporary knowledge left by an interrupted previous session.
        removePersistedTemporaryKnowledge(player, true);

        List<ItemStack> addedKnowledge = new ArrayList<>();
        List<ItemStack> uniqueCandidates = new ArrayList<>();
        for (ItemStack storedStack : storedStacks) {
            ItemStack transmutable = normalizeForTransmutation(storedStack);
            if (transmutable.isEmpty() || provider.hasKnowledge(transmutable)
                || containsEquivalentStack(uniqueCandidates, transmutable)) {
                continue;
            }
            uniqueCandidates.add(transmutable.copy());
        }

        // Only publish entries after ProjectE confirms they were newly learned.
        try {
            for (ItemStack transmutable : uniqueCandidates) {
                if (provider.addKnowledge(transmutable.copy())) {
                    addedKnowledge.add(transmutable.copy());
                }
            }
        } catch (RuntimeException exception) {
            // Roll back only knowledge granted by this attempt; never touch pre-existing knowledge.
            removeTemporaryKnowledge(player, addedKnowledge, true);
            ProjectEStorageBridge.LOGGER.warn("Falha ao registrar conhecimento temporário da rede.", exception);
            return;
        }

        if (addedKnowledge.isEmpty()) {
            return;
        }

        TransmutationSession session = new TransmutationSession(
            addedKnowledge,
            player.openContainer,
            player.world.getTotalWorldTime()
        );
        sessions.put(playerId, session);

        savePersistedTemporaryKnowledge(player, addedKnowledge);
        provider.sync((EntityPlayerMP) player);
    }

    @SubscribeEvent
    public void onContainerOpen(PlayerContainerEvent.Open event) {
        EntityPlayer player = event.getEntityPlayer();
        if (player.world.isRemote) {
            return;
        }

        TransmutationSession session = sessions.get(player.getUniqueID());
        if (session == null || session.openedContainer != null) {
            return;
        }

        Container opened = event.getContainer();
        if (opened instanceof TransmutationContainer) {
            session.openedContainer = opened;
        } else if (opened != session.previousContainer) {
            finishSession(player, session, true);
        }
    }

    @SubscribeEvent
    public void onContainerClose(PlayerContainerEvent.Close event) {
        EntityPlayer player = event.getEntityPlayer();
        if (player.world.isRemote) {
            return;
        }

        TransmutationSession session = sessions.get(player.getUniqueID());
        if (session != null && session.openedContainer == event.getContainer()) {
            finishSession(player, session, true);
        }
    }

    @SubscribeEvent
    public void onPlayerTick(TickEvent.PlayerTickEvent event) {
        if (event.side != Side.SERVER || event.phase != TickEvent.Phase.END) {
            return;
        }

        EntityPlayer player = event.player;
        TransmutationSession session = sessions.get(player.getUniqueID());
        if (session == null) {
            return;
        }

        if (session.openedContainer == null) {
            if (player.openContainer instanceof TransmutationContainer) {
                session.openedContainer = player.openContainer;
                return;
            }

            long age = player.world.getTotalWorldTime() - session.createdAt;
            if (age > PENDING_OPEN_TIMEOUT_TICKS) {
                finishSession(player, session, true);
            }
            return;
        }

        if (player.openContainer != session.openedContainer) {
            finishSession(player, session, true);
        }
    }

    @SubscribeEvent
    public void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        EntityPlayer player = event.player;
        TransmutationSession session = sessions.remove(player.getUniqueID());
        if (session != null) {
            removeTemporaryKnowledge(player, session.addedKnowledge, false);
        } else {
            removePersistedTemporaryKnowledge(player, false);
        }
    }

    @SubscribeEvent
    public void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        removePersistedTemporaryKnowledge(event.player, true);
    }

    private void finishSession(EntityPlayer player, TransmutationSession session, boolean sync) {
        UUID playerId = player.getUniqueID();
        if (sessions.get(playerId) == session) {
            sessions.remove(playerId);
        }
        removeTemporaryKnowledge(player, session.addedKnowledge, sync);
    }

    private static void removeTemporaryKnowledge(EntityPlayer player, List<ItemStack> stacks, boolean sync) {
        IKnowledgeProvider provider = player.getCapability(ProjectEAPI.KNOWLEDGE_CAPABILITY, null);
        if (provider != null) {
            for (ItemStack stack : stacks) {
                provider.removeKnowledge(stack);
            }

            if (sync && player instanceof EntityPlayerMP) {
                provider.sync((EntityPlayerMP) player);
            }
        }
        clearPersistedTemporaryKnowledge(player);
    }

    private static boolean containsEquivalentStack(List<ItemStack> stacks, ItemStack candidate) {
        for (ItemStack existing : stacks) {
            if (ItemStack.areItemsEqual(existing, candidate)
                && ItemStack.areItemStackTagsEqual(existing, candidate)) {
                return true;
            }
        }
        return false;
    }

    private static ItemStack normalizeForTransmutation(ItemStack source) {
        if (source == null || source.isEmpty()) {
            return ItemStack.EMPTY;
        }

        ItemStack stack = source.copy();
        stack.setCount(1);

        if (ItemHelper.isDamageable(stack)) {
            stack.setItemDamage(0);
        }

        if (stack.hasTagCompound() && !NBTWhitelist.shouldDupeWithNBT(stack)) {
            stack.setTagCompound(null);
        }

        if (!EMCHelper.doesItemHaveEmc(stack) || EMCHelper.getEmcValue(stack) <= 0L) {
            return ItemStack.EMPTY;
        }

        return stack;
    }

    private static void savePersistedTemporaryKnowledge(EntityPlayer player, List<ItemStack> stacks) {
        NBTTagCompound persisted = getPersistedPlayerData(player);
        NBTTagCompound modData = new NBTTagCompound();
        NBTTagList list = new NBTTagList();

        for (ItemStack stack : stacks) {
            list.appendTag(stack.writeToNBT(new NBTTagCompound()));
        }

        modData.setTag(PERSISTED_ITEMS_KEY, list);
        persisted.setTag(PERSISTED_KEY, modData);
    }

    private static void removePersistedTemporaryKnowledge(EntityPlayer player, boolean sync) {
        NBTTagCompound root = player.getEntityData();
        if (!root.hasKey(EntityPlayer.PERSISTED_NBT_TAG)) {
            return;
        }

        NBTTagCompound persisted = root.getCompoundTag(EntityPlayer.PERSISTED_NBT_TAG);
        if (!persisted.hasKey(PERSISTED_KEY)) {
            return;
        }

        NBTTagList list = persisted.getCompoundTag(PERSISTED_KEY)
            .getTagList(PERSISTED_ITEMS_KEY, net.minecraftforge.common.util.Constants.NBT.TAG_COMPOUND);

        List<ItemStack> stacks = new ArrayList<>();
        for (int index = 0; index < list.tagCount(); index++) {
            ItemStack stack = new ItemStack(list.getCompoundTagAt(index));
            if (!stack.isEmpty()) {
                stacks.add(stack);
            }
        }

        removeTemporaryKnowledge(player, stacks, sync);
    }

    private static void clearPersistedTemporaryKnowledge(EntityPlayer player) {
        NBTTagCompound root = player.getEntityData();
        if (!root.hasKey(EntityPlayer.PERSISTED_NBT_TAG)) {
            return;
        }

        NBTTagCompound persisted = root.getCompoundTag(EntityPlayer.PERSISTED_NBT_TAG);
        persisted.removeTag(PERSISTED_KEY);
    }

    private static NBTTagCompound getPersistedPlayerData(EntityPlayer player) {
        NBTTagCompound root = player.getEntityData();
        NBTTagCompound persisted = root.getCompoundTag(EntityPlayer.PERSISTED_NBT_TAG);
        root.setTag(EntityPlayer.PERSISTED_NBT_TAG, persisted);
        return persisted;
    }

    private static final class TransmutationSession {
        private final List<ItemStack> addedKnowledge;
        private final Container previousContainer;
        private final long createdAt;
        private Container openedContainer;

        private TransmutationSession(List<ItemStack> addedKnowledge, Container previousContainer, long createdAt) {
            this.addedKnowledge = addedKnowledge;
            this.previousContainer = previousContainer;
            this.createdAt = createdAt;
        }
    }
}
