package com.mikael8367.projectestoragebridge.integration;

import com.mikael8367.projectestoragebridge.ModInfo;
import com.mikael8367.projectestoragebridge.ProjectEStorageBridge;
import com.mikael8367.projectestoragebridge.block.TileGreenStorageCable;
import moze_intel.projecte.api.ProjectEAPI;
import moze_intel.projecte.api.capabilities.IKnowledgeProvider;
import moze_intel.projecte.api.item.IItemEmc;
import moze_intel.projecte.api.event.PlayerKnowledgeChangeEvent;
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
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class NetworkTransmutationEvents {

    private static final String PERSISTED_KEY = ModInfo.MOD_ID;
    private static final String PERSISTED_ITEMS_KEY = "temporary_network_knowledge";
    private static final int PENDING_OPEN_TIMEOUT_TICKS = 5;
    private static final int CLEANUP_RETRY_INTERVAL_TICKS = 100;

    private static NetworkTransmutationEvents activeInstance;

    private final Map<UUID, TransmutationSession> sessions = new HashMap<>();
    private final Map<UUID, Long> cleanupRetryAt = new HashMap<>();

    public NetworkTransmutationEvents() {
        activeInstance = this;
    }

    /**
     * Transfers a temporary entry out of the open-table cleanup ledger after a
     * successful manual SSN-to-EMC conversion.
     *
     * @return 1 when a temporary entry was promoted, 0 when none existed,
     *         or -1 if the ownership ledger could not be updated.
     */
    public static int promoteTemporaryKnowledge(EntityPlayer player, ItemStack stack) {
        if (activeInstance == null) {
            return 0;
        }
        try {
            return activeInstance.promoteTemporaryKnowledgeInternal(player, stack);
        } catch (RuntimeException error) {
            ProjectEStorageBridge.LOGGER.error(
                "Could not promote temporary ProjectE knowledge for player {}.",
                player == null ? "unknown" : player.getUniqueID(), error
            );
            return -1;
        }
    }

    /** Restores temporary ownership when a conversion fails after promotion. */
    public static boolean restoreTemporaryKnowledge(EntityPlayer player, ItemStack stack) {
        if (player == null || stack == null || stack.isEmpty()) {
            return false;
        }
        if (activeInstance == null) {
            return false;
        }
        try {
            return activeInstance.restoreTemporaryKnowledgeInternal(player, stack);
        } catch (RuntimeException error) {
            if (ProjectEStorageBridge.LOGGER != null) {
                ProjectEStorageBridge.LOGGER.error(
                    "Could not restore temporary ProjectE knowledge ownership for player {}.",
                    player.getUniqueID(), error
                );
            } else {
                System.err.println("[ProjectE Storage Bridge] Could not restore temporary knowledge ownership: " + error);
            }
            return false;
        }
    }

    private int promoteTemporaryKnowledgeInternal(EntityPlayer player, ItemStack stack) {
        if (player == null || stack == null || stack.isEmpty()) {
            return 0;
        }

        TransmutationSession session = sessions.get(player.getUniqueID());
        if (session != null) {
            boolean removed = removeEquivalentKnowledge(session.addedKnowledge, stack);
            if (removed) {
                try {
                    savePersistedTemporaryKnowledge(player, session.addedKnowledge);
                } catch (RuntimeException saveError) {
                    // Restore in-memory ownership if persistence failed. The caller
                    // treats promotion as failed and must not leave this entry outside
                    // the session cleanup ledger.
                    if (!containsEquivalentKnowledge(session.addedKnowledge, stack)) {
                        session.addedKnowledge.add(stack.copy());
                    }
                    throw saveError;
                }
                return 1;
            }
            return 0;
        }

        List<ItemStack> persistedStacks = readPersistedTemporaryKnowledge(player);
        boolean removed = removeEquivalentKnowledge(persistedStacks, stack);
        if (removed) {
            savePersistedTemporaryKnowledge(player, persistedStacks);
            return 1;
        }
        return 0;
    }

    private boolean restoreTemporaryKnowledgeInternal(EntityPlayer player, ItemStack stack) {
        TransmutationSession session = sessions.get(player.getUniqueID());
        if (session != null) {
            if (!containsEquivalentKnowledge(session.addedKnowledge, stack)) {
                session.addedKnowledge.add(stack.copy());
            }
            savePersistedTemporaryKnowledge(player, session.addedKnowledge);
            return containsEquivalentKnowledge(session.addedKnowledge, stack);
        }

        List<ItemStack> persistedStacks = readPersistedTemporaryKnowledge(player);
        if (!containsEquivalentKnowledge(persistedStacks, stack)) {
            persistedStacks.add(stack.copy());
        }
        savePersistedTemporaryKnowledge(player, persistedStacks);
        return containsEquivalentKnowledge(readPersistedTemporaryKnowledge(player), stack);
    }

    private static boolean removeEquivalentKnowledge(List<ItemStack> stacks, ItemStack candidate) {
        boolean removed = false;
        Iterator<ItemStack> iterator = stacks.iterator();
        while (iterator.hasNext()) {
            if (ItemHelper.basicAreStacksEqual(iterator.next(), candidate)) {
                iterator.remove();
                removed = true;
            }
        }
        return removed;
    }

    private static List<ItemStack> readPersistedTemporaryKnowledge(EntityPlayer player) {
        List<ItemStack> stacks = new ArrayList<>();
        NBTTagCompound root = player.getEntityData();
        if (!root.hasKey(EntityPlayer.PERSISTED_NBT_TAG)) {
            return stacks;
        }

        NBTTagCompound persisted = root.getCompoundTag(EntityPlayer.PERSISTED_NBT_TAG);
        if (!persisted.hasKey(PERSISTED_KEY)) {
            return stacks;
        }

        NBTTagList list = persisted.getCompoundTag(PERSISTED_KEY)
            .getTagList(PERSISTED_ITEMS_KEY, net.minecraftforge.common.util.Constants.NBT.TAG_COMPOUND);
        for (int index = 0; index < list.tagCount(); index++) {
            ItemStack stored = new ItemStack(list.getCompoundTagAt(index));
            if (!stored.isEmpty()) {
                stacks.add(stored);
            }
        }
        return stacks;
    }

    @SubscribeEvent
    public void onTransmutationTableRightClick(PlayerInteractEvent.RightClickBlock event) {
        if (event.getWorld().isRemote
            || event.isCanceled()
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

        UUID playerId = player.getUniqueID();
        // A player may only own one temporary knowledge transaction at a time.
        if (sessions.containsKey(playerId)) {
            return;
        }

        final INetworkMaster network;
        final IKnowledgeProvider provider;
        try {
            network = TileGreenStorageCable.findAdjacentNetwork(event.getWorld(), tablePos);
            if (network == null) {
                return;
            }
            provider = player.getCapability(ProjectEAPI.KNOWLEDGE_CAPABILITY, null);
            if (provider == null || !isSafeTemporaryKnowledgeProvider(provider)
                || provider.hasFullKnowledge()) {
                return;
            }
        } catch (RuntimeException preflightError) {
            ProjectEStorageBridge.LOGGER.warn(
                "Não foi possível preparar a sessão de transmutação da rede; nenhuma alteração foi feita.",
                preflightError
            );
            return;
        }

        // A previous transaction may still have temporary entries that could not
        // be removed (for example, a provider/listener failure). Never replace
        // that recovery ledger with this session's empty ledger: it is the only
        // durable ownership record for those entries. Retry cleanup and refuse
        // to start a new transaction until the old ledger is gone.
        try {
            if (hasPersistedTemporaryKnowledge(player)) {
                removePersistedTemporaryKnowledge(player, true);
                if (hasPersistedTemporaryKnowledge(player)) {
                    scheduleCleanupRetry(player.getUniqueID(), player.world.getTotalWorldTime());
                    return;
                }
            }
        } catch (RuntimeException cleanupError) {
            ProjectEStorageBridge.LOGGER.error(
                "Could not resolve the previous temporary knowledge ledger before opening a new session for {}.",
                player.getUniqueID(), cleanupError
            );
            scheduleCleanupRetry(player.getUniqueID(), player.world.getTotalWorldTime());
            return;
        }

        // Resolve and validate every candidate before creating a session or changing
        // ProjectE knowledge. Third-party item/EMC hooks may throw for custom stacks.
        // A failed preflight aborts the whole preparation without partial learning.
        List<ItemStack> uniqueCandidates = new ArrayList<>();
        try {
            List<ItemStack> storedStacks = network.getStacks();
            if (storedStacks == null || storedStacks.isEmpty()) {
                return;
            }

            // ProjectE identifies knowledge by item + metadata, not by NBT.
            // Deduplicate using the same identity rule to avoid redundant mutations/events.
            for (ItemStack storedStack : storedStacks) {
                ItemStack transmutable = normalizeForTransmutation(storedStack);
                if (transmutable.isEmpty() || provider.hasKnowledge(transmutable)
                    || containsEquivalentKnowledge(uniqueCandidates, transmutable)) {
                    continue;
                }
                uniqueCandidates.add(transmutable.copy());
            }
        } catch (RuntimeException preflightError) {
            ProjectEStorageBridge.LOGGER.warn(
                "Não foi possível validar os itens da rede para a Mesa de Transmutação; nenhuma alteração foi feita.",
                preflightError
            );
            return;
        }

        if (uniqueCandidates.isEmpty()) {
            return;
        }

        TransmutationSession session = new TransmutationSession(
            new ArrayList<ItemStack>(),
            player,
            player.openContainer,
            player.world.getTotalWorldTime()
        );
        sessions.put(playerId, session);

        // Persist an empty ownership ledger before the first knowledge mutation.
        // The ledger is updated synchronously from ProjectE's knowledge-change event.
        try {
            savePersistedTemporaryKnowledge(player, session.addedKnowledge);

            long emcBefore = provider.getEmc();
            List<ItemStack> inputLocksBefore = copyInputLocks(provider);

            for (ItemStack transmutable : uniqueCandidates) {
                session.pendingKnowledge = transmutable.copy();

                // Claim ownership in persistent NBT before calling ProjectE. The
                // PlayerKnowledgeChangeEvent is synchronous and another mod listener
                // may throw after ProjectE mutates its knowledge list.
                session.addedKnowledge.add(transmutable.copy());
                savePersistedTemporaryKnowledge(player, session.addedKnowledge);

                try {
                    boolean learned = provider.addKnowledge(transmutable.copy());
                    if (!learned) {
                        // No new entry was created by this call; it was already known
                        // or the provider refused the change. Do not claim ownership.
                        removeEquivalentKnowledge(session.addedKnowledge, transmutable);
                        savePersistedTemporaryKnowledge(player, session.addedKnowledge);
                    }
                } catch (RuntimeException addError) {
                    // If the listener failed before the mutation, release the prewritten
                    // ownership claim. If the provider read itself fails, keep the claim
                    // so the recovery tick retries instead of leaking temporary knowledge.
                    try {
                        if (!provider.hasKnowledge(transmutable)) {
                            removeEquivalentKnowledge(session.addedKnowledge, transmutable);
                            savePersistedTemporaryKnowledge(player, session.addedKnowledge);
                        }
                    } catch (RuntimeException ledgerError) {
                        ProjectEStorageBridge.LOGGER.error(
                            "Could not determine knowledge ownership after an addKnowledge listener failed; "
                                + "the recovery ledger was retained.",
                            ledgerError
                        );
                    }
                    throw addError;
                } finally {
                    session.pendingKnowledge = ItemStack.EMPTY;
                }
            }

            // Knowledge registration must never alter EMC or the ProjectE input/Klein-star slots.
            if (provider.getEmc() != emcBefore || !inputLocksMatch(provider, inputLocksBefore)) {
                ProjectEStorageBridge.LOGGER.error(
                    "EMC safety invariant failed while registering temporary network knowledge for player {}. "
                        + "The bridge does not modify EMC; temporary knowledge will be rolled back.",
                    playerId
                );
                finishSession(player, session, true);
                return;
            }

            if (session.addedKnowledge.isEmpty()) {
                sessions.remove(playerId);
                clearPersistedTemporaryKnowledge(player);
                return;
            }

            provider.sync((EntityPlayerMP) player);
        } catch (RuntimeException exception) {
            session.pendingKnowledge = ItemStack.EMPTY;
            finishSession(player, session, true);
            ProjectEStorageBridge.LOGGER.error("Falha ao abrir a sessão segura de transmutação da rede.", exception);
        }
    }

    @SubscribeEvent
    public void onProjectEKnowledgeChanged(PlayerKnowledgeChangeEvent event) {
        TransmutationSession session = sessions.get(event.getPlayerUUID());
        if (session == null || session.pendingKnowledge.isEmpty()) {
            return;
        }

        // ProjectE fires this event synchronously after addKnowledge changes the provider.
        // Recording here closes the crash window between the capability mutation and NBT save.
        recordTemporaryKnowledge(session.player, session, session.pendingKnowledge);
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
        UUID playerId = player.getUniqueID();
        TransmutationSession session = sessions.get(playerId);

        if (session != null && session.player != player) {
            // 1.12.2 can replace the EntityPlayer instance during death/respawn or
            // dimension travel. Detect the replacement by UUID on the next server
            // tick, merge both recovery ledgers, then clean the new ProjectE capability.
            try {
                List<ItemStack> recoveryLedger = readPersistedTemporaryKnowledge(player);
                for (ItemStack stack : session.addedKnowledge) {
                    if (stack != null && !stack.isEmpty()
                        && !containsEquivalentKnowledge(recoveryLedger, stack)) {
                        recoveryLedger.add(stack.copy());
                    }
                }

                savePersistedTemporaryKnowledge(player, recoveryLedger);
                sessions.remove(playerId);
                cleanupRetryAt.remove(playerId);
                removeTemporaryKnowledge(player, recoveryLedger, true);
            } catch (RuntimeException transferError) {
                ProjectEStorageBridge.LOGGER.error(
                    "Could not transfer temporary knowledge ownership to replacement player entity {}.",
                    playerId, transferError
                );
                scheduleCleanupRetry(playerId, player.world.getTotalWorldTime());
            }
            return;
        }

        if (session == null) {
            final boolean hasLedger;
            try {
                hasLedger = hasPersistedTemporaryKnowledge(player);
            } catch (RuntimeException ledgerError) {
                ProjectEStorageBridge.LOGGER.error(
                    "Could not read the temporary knowledge recovery ledger for {}.",
                    playerId, ledgerError
                );
                scheduleCleanupRetry(playerId, player.world.getTotalWorldTime());
                return;
            }

            if (!hasLedger) {
                cleanupRetryAt.remove(playerId);
                return;
            }

            long now = player.world.getTotalWorldTime();
            Long retryAt = cleanupRetryAt.get(playerId);
            if (retryAt == null || now >= retryAt) {
                scheduleCleanupRetry(playerId, now);
                try {
                    IKnowledgeProvider provider =
                        player.getCapability(ProjectEAPI.KNOWLEDGE_CAPABILITY, null);
                    if (provider == null || !isSafeTemporaryKnowledgeProvider(provider)
                        || provider.hasFullKnowledge()) {
                        // Keep the ledger and retry later. Never call cleanup methods
                        // on a custom provider whose behavior has not been audited.
                        return;
                    }

                    removePersistedTemporaryKnowledge(player, true);
                    if (!hasPersistedTemporaryKnowledge(player)) {
                        cleanupRetryAt.remove(playerId);
                    }
                } catch (RuntimeException cleanupError) {
                    ProjectEStorageBridge.LOGGER.error(
                        "Temporary knowledge cleanup failed for {}; the ledger will be retried.",
                        playerId, cleanupError
                    );
                }
            }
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
        cleanupRetryAt.remove(player.getUniqueID());
        TransmutationSession session = sessions.remove(player.getUniqueID());
        if (session != null) {
            removeTemporaryKnowledge(player, session.addedKnowledge, false);
        } else {
            removePersistedTemporaryKnowledge(player, false);
        }
    }

    // PlayerEvent.Clone is not part of the pinned Forge 14.23.5.2860 API.
    // The session and persisted recovery ledger remain owned by player UUID; the
    // next server player tick handles the replacement player entity and cleans it.
    
    @SubscribeEvent
    public void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        EntityPlayer player = event.player;
        UUID playerId = player.getUniqueID();
        cleanupRetryAt.remove(playerId);

        // A stale in-memory session can survive an abnormal integrated-server stop
        // in the same client JVM. Merge it into the persisted ledger before cleanup.
        TransmutationSession staleSession = sessions.get(playerId);
        if (staleSession != null) {
            try {
                List<ItemStack> recoveryLedger = readPersistedTemporaryKnowledge(player);
                for (ItemStack stack : staleSession.addedKnowledge) {
                    if (stack != null && !stack.isEmpty()
                        && !containsEquivalentKnowledge(recoveryLedger, stack)) {
                        recoveryLedger.add(stack.copy());
                    }
                }
                // Persist the merged ledger before releasing the in-memory session.
                savePersistedTemporaryKnowledge(player, recoveryLedger);
                if (sessions.get(playerId) == staleSession) {
                    sessions.remove(playerId);
                }
            } catch (RuntimeException ledgerError) {
                ProjectEStorageBridge.LOGGER.error(
                    "Could not merge a stale temporary knowledge session for player {}.",
                    playerId, ledgerError
                );
                scheduleCleanupRetry(playerId, player.world.getTotalWorldTime());
                return;
            }
        }

        try {
            removePersistedTemporaryKnowledge(player, true);
        } catch (RuntimeException cleanupError) {
            ProjectEStorageBridge.LOGGER.error(
                "Could not clean temporary ProjectE knowledge on login for player {}; retry scheduled.",
                playerId, cleanupError
            );
            scheduleCleanupRetry(playerId, player.world.getTotalWorldTime());
        }
    }

    private void scheduleCleanupRetry(UUID playerId, long now) {
        cleanupRetryAt.put(playerId, now + CLEANUP_RETRY_INTERVAL_TICKS);
    }

    private void finishSession(EntityPlayer player, TransmutationSession session, boolean sync) {
        UUID playerId = player.getUniqueID();
        if (sessions.get(playerId) == session) {
            sessions.remove(playerId);
        }
        removeTemporaryKnowledge(player, session.addedKnowledge, sync);
    }

    private static void removeTemporaryKnowledge(EntityPlayer player, List<ItemStack> stacks, boolean sync) {
        final IKnowledgeProvider provider;
        try {
            provider = player.getCapability(ProjectEAPI.KNOWLEDGE_CAPABILITY, null);
        } catch (RuntimeException exception) {
            ProjectEStorageBridge.LOGGER.error(
                "Falha ao obter o capability de conhecimento durante a limpeza temporária do jogador {}.",
                player.getUniqueID(), exception
            );
            // Keep the persisted ledger intact; callers may retry after the
            // capability has been restored or the player entity is replaced.
            return;
        }
        if (provider == null) {
            return; // Keep the recovery ledger until the capability is available.
        }
        if (!isSafeTemporaryKnowledgeProvider(provider)) {
            ProjectEStorageBridge.LOGGER.error(
                "Temporary knowledge cleanup refused an unaudited ProjectE provider for player {}; "
                    + "the recovery ledger was retained.",
                player.getUniqueID()
            );
            return;
        }

        // Persist each successful removal separately. Otherwise one failed removal
        // leaves already-cleaned entries in the journal, and a later retry can erase
        // knowledge that the player acquired permanently in the meantime.
        TemporaryKnowledgeCleanup.process(stacks, stack -> {
            if (stack == null || stack.isEmpty()) {
                return true;
            }
            try {
                if (!provider.hasKnowledge(stack)) {
                    return true;
                }
                if (provider.hasFullKnowledge()) {
                    return false;
                }
                provider.removeKnowledge(stack);
                if (!provider.hasKnowledge(stack)) {
                    return true;
                }
                ProjectEStorageBridge.LOGGER.error(
                    "Não foi possível remover conhecimento temporário {} do jogador {}.",
                    stack, player.getUniqueID()
                );
            } catch (RuntimeException exception) {
                ProjectEStorageBridge.LOGGER.error(
                    "Falha ao verificar ou remover conhecimento temporário {} do jogador {}.",
                    stack, player.getUniqueID(), exception
                );
            }
            return false;
        }, remaining -> {
            if (remaining.isEmpty()) {
                clearPersistedTemporaryKnowledge(player);
            } else {
                savePersistedTemporaryKnowledge(player, remaining);
            }
        });

        if (stacks.isEmpty()) {
            clearPersistedTemporaryKnowledge(player);
        }
        if (sync && player instanceof EntityPlayerMP) {
            try {
                provider.sync((EntityPlayerMP) player);
            } catch (RuntimeException exception) {
                ProjectEStorageBridge.LOGGER.error(
                    "Falha ao sincronizar a limpeza de conhecimento temporário para {}.",
                    player.getUniqueID(), exception
                );
            }
        }
    }

    private static boolean containsEquivalentKnowledge(List<ItemStack> stacks, ItemStack candidate) {
        for (ItemStack existing : stacks) {
            if (ItemHelper.basicAreStacksEqual(existing, candidate)) {
                return true;
            }
        }
        return false;
    }

    private static void recordTemporaryKnowledge(EntityPlayer player, TransmutationSession session, ItemStack stack) {
        if (player == null || stack == null || stack.isEmpty()) {
            return;
        }

        IKnowledgeProvider provider = player.getCapability(ProjectEAPI.KNOWLEDGE_CAPABILITY, null);
        if (provider == null || !isSafeTemporaryKnowledgeProvider(provider)
            || !provider.hasKnowledge(stack)
            || containsEquivalentKnowledge(session.addedKnowledge, stack)) {
            return;
        }

        session.addedKnowledge.add(stack.copy());
        savePersistedTemporaryKnowledge(player, session.addedKnowledge);
    }

    private static List<ItemStack> copyInputLocks(IKnowledgeProvider provider) {
        List<ItemStack> result = new ArrayList<>();
        if (provider == null || provider.getInputAndLocks() == null) {
            return result;
        }

        for (int slot = 0; slot < provider.getInputAndLocks().getSlots(); slot++) {
            ItemStack stack = provider.getInputAndLocks().getStackInSlot(slot);
            result.add(stack.isEmpty() ? ItemStack.EMPTY : stack.copy());
        }
        return result;
    }

    private static boolean inputLocksMatch(IKnowledgeProvider provider, List<ItemStack> expected) {
        if (provider == null || provider.getInputAndLocks() == null
            || provider.getInputAndLocks().getSlots() != expected.size()) {
            return false;
        }

        for (int slot = 0; slot < expected.size(); slot++) {
            ItemStack current = provider.getInputAndLocks().getStackInSlot(slot);
            ItemStack before = expected.get(slot);
            if (!ItemStack.areItemStacksEqual(current, before)) {
                return false;
            }
        }
        return true;
    }

    /** Only the audited ProjectE default provider is permitted to own a temporary session. */
    static boolean isSafeTemporaryKnowledgeProvider(IKnowledgeProvider provider) {
        return VirtualKnowledgeNetworkHooks.isTrustedProjectEDefaultProvider(provider);
    }

    /**
     * ProjectE 1.12.2 EMCHelper.getEmcValue invokes IItemEmc.getStoredEmc when a
     * StoredEMC tag is absent. Those callbacks are third-party code and must not
     * run while importing temporary SSN knowledge.
     */
    static boolean isSafeTransmutationKnowledgeCandidate(ItemStack source) {
        return source != null && !source.isEmpty() && !(source.getItem() instanceof IItemEmc);
    }

    private static ItemStack normalizeForTransmutation(ItemStack source) {
        if (!isSafeTransmutationKnowledgeCandidate(source)) {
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

    private static boolean hasPersistedTemporaryKnowledge(EntityPlayer player) {
        NBTTagCompound root = player.getEntityData();
        if (!root.hasKey(EntityPlayer.PERSISTED_NBT_TAG)) {
            return false;
        }
        NBTTagCompound persisted = root.getCompoundTag(EntityPlayer.PERSISTED_NBT_TAG);
        if (!persisted.hasKey(PERSISTED_KEY)) {
            return false;
        }
        NBTTagList list = persisted.getCompoundTag(PERSISTED_KEY)
            .getTagList(PERSISTED_ITEMS_KEY, net.minecraftforge.common.util.Constants.NBT.TAG_COMPOUND);
        return list.tagCount() > 0;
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
        private final EntityPlayer player;
        private final Container previousContainer;
        private final long createdAt;
        private ItemStack pendingKnowledge = ItemStack.EMPTY;
        private Container openedContainer;

        private TransmutationSession(List<ItemStack> addedKnowledge, EntityPlayer player,
                                     Container previousContainer, long createdAt) {
            this.addedKnowledge = addedKnowledge;
            this.player = player;
            this.previousContainer = previousContainer;
            this.createdAt = createdAt;
        }
    }
}
