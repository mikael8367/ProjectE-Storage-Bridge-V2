package com.mikael8367.projectestoragebridge.integration;

import com.mikael8367.projectestoragebridge.ProjectEStorageBridge;
import com.mikael8367.projectestoragebridge.block.TileGreenStorageCable;
import com.mikael8367.projectestoragebridge.network.BridgeNetwork;
import moze_intel.projecte.api.ProjectEAPI;
import moze_intel.projecte.api.capabilities.IKnowledgeProvider;
import moze_intel.projecte.api.proxy.IEMCProxy;
import moze_intel.projecte.utils.PlayerHelper;
import mrriegel.storagenetwork.block.master.TileMaster;
import net.minecraft.entity.player.EntityPlayer;
import mrriegel.storagenetwork.data.ItemStackMatcher;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.util.math.MathHelper;
import java.util.UUID;

public final class ManualNetworkEmcHooks {

    // Enabled only for explicit player cursor/shift-click deposits into bridge-cable SSN networks.
    static final boolean CONVERSION_HOOKS_ENABLED = true;

    private ManualNetworkEmcHooks() {
    }

    /**
     * Called by the SSN player-inventory shift-click path. Its container API
     * declares EntityPlayer, but the server supplies EntityPlayerMP.
     */
    public static int insertManualStack(TileMaster master, ItemStack stack,
                                         boolean simulate, EntityPlayer player) {
        if (player instanceof EntityPlayerMP) {
            return insertManualStack(master, stack, simulate, (EntityPlayerMP) player);
        }
        if (master == null || stack == null || stack.isEmpty()) {
            return master == null || stack == null ? 0 : stack.getCount();
        }
        if (simulate) {
            if (canConvertDirectly(master, stack)) {
                return 0;
            }
            try {
                int remainder = master.insertStack(stack.copy(), true);
                return isValidRemainder(remainder, stack.getCount()) ? remainder : stack.getCount();
            } catch (RuntimeException error) {
                logWarn("SSN simulation failed for a manual insertion; refusing the simulated insert.", error);
                return stack.getCount();
            }
        }
        // The client-side container can execute locally too. Do not mutate client
        // inventories; the authoritative server call receives EntityPlayerMP.
        if (player == null || player.world == null || player.world.isRemote) {
            return stack.getCount();
        }
        return insertNormally(master, stack, new ItemStackMatcher(stack.copy(), true, false, true));
    }

    /**
     * Called only from the SSN terminal's server-side InsertMessage handler.
     * Returns the same leftover count as TileMaster.insertStack.
     */
    public static int insertManualStack(TileMaster master, ItemStack stack,
                                         boolean simulate, EntityPlayerMP player) {
        if (master == null || stack == null || stack.isEmpty()) {
            return master == null || stack == null ? 0 : stack.getCount();
        }

        final int submittedCount = stack.getCount();
        final ItemStack template = stack.copy();
        template.setCount(1);
        final ItemStackMatcher matcher = new ItemStackMatcher(template, true, false, true);

        if (simulate) {
            if (canConvertDirectly(master, template)) {
                // Tell SSN that the complete stack is accepted. The real server
                // call performs the EMC transaction without requiring a free slot.
                return 0;
            }
            try {
                int remainder = master.insertStack(stack.copy(), true);
                return isValidRemainder(remainder, submittedCount) ? remainder : submittedCount;
            } catch (RuntimeException error) {
                logWarn("SSN simulation failed for a manual insertion; refusing the simulated insert.", error);
                return submittedCount;
            }
        }

        if (player == null || player.world == null || player.world.isRemote) {
            return submittedCount;
        }
        if (!CONVERSION_HOOKS_ENABLED
            || !TileGreenStorageCable.networkContainsBridgeCable(master)
            || !VirtualKnowledgeNetworkHooks.isSafeVirtualTemplate(template)) {
            return insertNormally(master, stack, matcher);
        }

        final IKnowledgeProvider provider;
        final IEMCProxy emcProxy;
        try {
            provider = player.getCapability(ProjectEAPI.KNOWLEDGE_CAPABILITY, null);
            emcProxy = ProjectEAPI.getEMCProxy();
        } catch (RuntimeException apiError) {
            logWarn("Could not access the ProjectE manual-insertion API; using normal SSN storage.", apiError);
            return insertNormally(master, stack, matcher);
        }

        if (provider == null || emcProxy == null) {
            return insertNormally(master, stack, matcher);
        }
        // Manual EMC credit must use the same pinned, audited ProjectE provider
        // as virtual withdrawals. Unknown capability implementations can run
        // arbitrary callbacks or mutate EMC outside the checks below; keep those
        // deposits as ordinary physical SSN inserts instead.
        if (!VirtualKnowledgeNetworkHooks.isTrustedProjectEDefaultProvider(provider)) {
            logWarn("Manual EMC conversion rejected for a non-default ProjectE provider; using physical SSN storage.");
            return insertNormally(master, stack, matcher);
        }

        final long unitSellValue;
        try {
            unitSellValue = emcProxy.getSellValue(template);
        } catch (RuntimeException error) {
            logWarn("Could not calculate ProjectE EMC for a manual SSN insertion.", error);
            return insertNormally(master, stack, matcher);
        }

        if (!shouldConvertDirectly(true, unitSellValue)) {
            return insertNormally(master, stack, matcher);
        }

        // A bridge-cable deposit is a conversion transaction, not a physical
        // storage insertion. It must work even when every SSN inventory is full.
        UUID playerId = player.getUniqueID();
        if (!VirtualWithdrawalGuard.tryAcquire(playerId)) {
            logWarn("Rejected a re-entrant SSN-to-EMC conversion for player " + player.getName()
                + "; the submitted item stack was retained.");
            return submittedCount;
        }
        try {
            return convertDirectlyToEmc(player, provider, template, unitSellValue, submittedCount);
        } finally {
            VirtualWithdrawalGuard.release(playerId);
        }
    }

    private static boolean canConvertDirectly(TileMaster master, ItemStack template) {
        if (!CONVERSION_HOOKS_ENABLED || master == null || template == null || template.isEmpty()
            || !VirtualKnowledgeNetworkHooks.isSafeVirtualTemplate(template)
            || !TileGreenStorageCable.networkContainsBridgeCable(master)) {
            return false;
        }
        try {
            ItemStack singleItem = template.copy();
            singleItem.setCount(1);
            IEMCProxy proxy = ProjectEAPI.getEMCProxy();
            return proxy != null && shouldConvertDirectly(true, proxy.getSellValue(singleItem));
        } catch (RuntimeException error) {
            logWarn("Could not preflight direct EMC conversion during SSN simulation.", error);
            return false;
        }
    }

    static boolean shouldConvertDirectly(boolean bridgeNetwork, long unitSellValue) {
        return bridgeNetwork && unitSellValue > 0L;
    }

    private static int convertDirectlyToEmc(EntityPlayerMP player, IKnowledgeProvider provider,
                                            ItemStack template, long unitSellValue, int submittedCount) {
        final long balanceBefore;
        try {
            balanceBefore = provider.getEmc();
            // Reject overflow before changing ProjectE knowledge or the cursor stack.
            EmcCreditMath.calculateAfter(balanceBefore, unitSellValue, submittedCount);
        } catch (RuntimeException error) {
            logWarn("Could not safely calculate the EMC credit for a direct SSN conversion.", error);
            return submittedCount;
        }

        boolean learnedHere = false;
        boolean knowledgeWasPresent = true;
        try {
            knowledgeWasPresent = provider.hasKnowledge(template);
            if (!knowledgeWasPresent) {
                learnedHere = provider.addKnowledge(template.copy());
                if (!learnedHere && !provider.hasKnowledge(template)) {
                    logWarn("ProjectE refused to learn the deposited item; the cursor stack was retained.");
                    return submittedCount;
                }
            }
        } catch (RuntimeException knowledgeError) {
            // addKnowledge can throw after changing ProjectE's provider. Check and
            // roll back that partial mutation before allowing the item to remain.
            boolean knowledgeWasRolledBack = knowledgeWasPresent
                || rollbackKnowledge(provider, template);
            logError("ProjectE could not save transmutation knowledge for a direct SSN conversion.",
                knowledgeError);
            if (knowledgeWasRolledBack) {
                return submittedCount;
            }
            logError("New ProjectE knowledge could not be rolled back; consuming the item to avoid free knowledge.",
                knowledgeError);
            return 0;
        }

        int promotionState = NetworkTransmutationEvents.promoteTemporaryKnowledge(player, template);
        if (promotionState < 0) {
            boolean knowledgeWasRolledBack = !learnedHere || rollbackKnowledge(provider, template);
            if (knowledgeWasRolledBack) {
                logWarn("Could not promote temporary knowledge; the cursor stack was retained.");
                return submittedCount;
            }
            logError("Temporary knowledge promotion failed and new knowledge could not be rolled back; "
                + "consuming the item to avoid free permanent knowledge.", null);
            return 0;
        }

        final long balanceAtCredit;
        final long emcAfter;
        try {
            // Re-read immediately before commit so synchronous ProjectE changes
            // are not overwritten by a stale balance snapshot.
            balanceAtCredit = provider.getEmc();
            emcAfter = EmcCreditMath.calculateAfter(balanceAtCredit, unitSellValue, submittedCount);
        } catch (RuntimeException error) {
            boolean knowledgeRecovered = recoverKnowledgeAfterFailedCredit(
                player, provider, template, learnedHere, promotionState
            );
            logError("Could not calculate the final EMC balance for a direct SSN conversion.", error);
            if (knowledgeRecovered) {
                return submittedCount;
            }
            logError("Knowledge ownership could not be recovered; consuming the item to avoid free knowledge.", error);
            return 0;
        }

        boolean credited;
        try {
            provider.setEmc(emcAfter);
            try {
                long observedBalance = provider.getEmc();
                credited = observedBalance == emcAfter;
                if (!credited && observedBalance != balanceAtCredit) {
                    credited = true;
                    logError("ProjectE EMC changed to an unexpected value after direct credit; "
                        + "the item remains consumed to avoid duplication.", null);
                }
            } catch (RuntimeException readError) {
                credited = true;
                logError("ProjectE accepted the EMC setter but verification failed; "
                    + "the item remains consumed to avoid duplicate credit.", readError);
            }
        } catch (RuntimeException setError) {
            try {
                long observedBalance = provider.getEmc();
                if (observedBalance == emcAfter) {
                    credited = true;
                } else if (observedBalance == balanceAtCredit) {
                    credited = false;
                } else {
                    credited = true;
                    logError("ProjectE EMC changed unexpectedly after a failed setter; "
                        + "the item remains consumed to avoid duplication.", setError);
                }
            } catch (RuntimeException readError) {
                credited = true;
                logError("ProjectE EMC commit state is unknown; the item remains consumed to prevent duplication.",
                    readError);
            }
            if (!credited) {
                logError("ProjectE rejected the direct EMC credit.", setError);
            }
        }

        if (!credited) {
            boolean knowledgeRecovered = recoverKnowledgeAfterFailedCredit(
                player, provider, template, learnedHere, promotionState
            );
            if (knowledgeRecovered) {
                return submittedCount;
            }
            logError("ProjectE rejected EMC and knowledge ownership could not be recovered; "
                + "consuming the item to avoid free knowledge.", null);
            return 0;
        }

        try {
            PlayerHelper.updateScore(
                player, PlayerHelper.SCOREBOARD_EMC, MathHelper.floor(emcAfter)
            );
        } catch (RuntimeException scoreError) {
            logWarn("ProjectE EMC was credited, but its scoreboard value could not be updated.", scoreError);
        }

        try {
            // Send only the changed EMC value and, when this transaction taught a
            // new item, that one knowledge entry. Re-serializing the player's entire
            // transmutation capability on every deposit caused avoidable delays.
            ItemStack learnedStack = learnedHere || !knowledgeWasPresent ? template : ItemStack.EMPTY;
            BridgeNetwork.syncPlayerState(player, emcAfter, learnedStack);
        } catch (RuntimeException syncError) {
            logError("EMC was credited on the server, but the compact ProjectE state sync failed.",
                syncError);
        }

        if (ProjectEStorageBridge.LOGGER != null) {
            ProjectEStorageBridge.LOGGER.info(
                "Direct SSN-to-EMC conversion completed: {} x {} at {} EMC each ({} EMC total).",
                submittedCount, template, unitSellValue, emcAfter - balanceAtCredit
            );
        }
        return 0;
    }

    private static boolean recoverKnowledgeAfterFailedCredit(EntityPlayerMP player,
                                                               IKnowledgeProvider provider,
                                                               ItemStack template,
                                                               boolean learnedHere,
                                                               int promotionState) {
        return recoverKnowledgeAfterFailedCredit(
            learnedHere, promotionState,
            () -> rollbackKnowledge(provider, template),
            () -> NetworkTransmutationEvents.restoreTemporaryKnowledge(player, template)
        );
    }

    static boolean recoverKnowledgeAfterFailedCredit(boolean learnedHere, int promotionState,
                                                     java.util.function.BooleanSupplier rollback,
                                                     java.util.function.BooleanSupplier restoreTemporary) {
        if (learnedHere) {
            // The entry did not exist before this deposit. Even if a stale temporary
            // claim was promoted, restore the original absence, not the stale claim.
            // Keeping that claim could later delete knowledge the player relearns.
            return rollback.getAsBoolean();
        }
        if (promotionState > 0) {
            // Existing temporary knowledge was promoted: restore its ownership.
            return restoreTemporary.getAsBoolean();
        }
        // Existing permanent knowledge was not changed by this conversion.
        return true;
    }

    /**
     * Performs an ordinary SSN insert for items without a positive EMC value or
     * when ProjectE is unavailable. The stock snapshot prevents unmeasurable
     * inserts from being attempted if a third-party inventory throws.
     */
    private static int insertNormally(TileMaster master, ItemStack stack, ItemStackMatcher matcher) {
        if (master == null || stack == null || stack.isEmpty()) {
            return stack == null ? 0 : stack.getCount();
        }

        final int submitted = stack.getCount();
        int stockBefore = -1;
        try {
            stockBefore = getExactStoredCount(master, matcher, stack);
        } catch (RuntimeException countError) {
            // A diagnostic stock snapshot must never block SSN's ordinary insertion
            // path. When the SSN API returns normally, its remainder is authoritative.
            // The snapshot is needed only for exception recovery below.
            logWarn(
                "Could not snapshot SSN stock before a normal insertion; trying the native SSN insert without conversion.",
                countError
            );
        }

        int reportedRemaining = -1;
        try {
            reportedRemaining = master.insertStack(stack.copy(), false);
            if (isValidRemainder(reportedRemaining, submitted)) {
                // The SSN API returns the authoritative remainder. Prefer it on a
                // successful call rather than attributing a simultaneous machine
                // insertion of the same item to this player's cursor.
                return reportedRemaining;
            }
            logWarn("SSN returned an invalid remainder during normal insertion.");
        } catch (RuntimeException insertError) {
            logWarn("SSN normal insertion threw; measuring the accepted amount when possible.", insertError);
        }

        if (stockBefore < 0) {
            // No baseline exists, so an exception after a possibly partial SSN insert
            // cannot be reconciled safely. Keep the cursor stack rather than guessing.
            logError(
                "SSN normal insertion outcome is uncertain and no pre-insert stock snapshot exists; "
                    + "the cursor stack was retained to avoid silently consuming it.",
                null
            );
            return submitted;
        }

        final int stockAfter;
        try {
            stockAfter = getExactStoredCount(master, matcher, stack);
        } catch (RuntimeException countError) {
            logError(
                "Could not verify SSN stock after normal insertion; the original cursor stack is retained.",
                countError
            );
            return submitted;
        }

        long accepted = (long) stockAfter - stockBefore;
        if (accepted >= 0L && accepted <= submitted) {
            return submitted - (int) accepted;
        }

        logError(
            "SSN normal insertion stock delta was outside the submitted stack range; "
                + "the original cursor stack was retained.",
            null
        );
        return submitted;
    }

    private static int estimateRemainderAfterUncertainInsert(TileMaster master,
                                                               ItemStackMatcher matcher,
                                                               ItemStack template,
                                                               int stockBefore,
                                                               int submittedCount) {
        try {
            int stockAfter = getExactStoredCount(master, matcher, template);
            long accepted = (long) stockAfter - stockBefore;
            if (accepted >= 0L && accepted <= submittedCount) {
                return submittedCount - (int) accepted;
            }
            logError(
                "The SSN stock delta was outside the submitted stack range; "
                    + "the original cursor stack was retained.",
                null
            );
        } catch (RuntimeException countError) {
            logError(
                "Could not determine how many items SSN accepted after an insertion error; "
                    + "the original cursor stack was retained.",
                countError
            );
        }
        return submittedCount;
    }

    private static int getExactStoredCount(TileMaster master, ItemStackMatcher matcher,
                                           ItemStack template) {
        // getStacks() reports all visible network contents. request()/extractStack()
        // may intentionally reject a storage direction even though its items remain
        // visible in the SSN terminal, which made stock checks report false zeroes.
        java.util.List<ItemStack> storedStacks = master.getStacks();
        if (storedStacks == null || storedStacks.isEmpty()) {
            return 0;
        }

        int total = 0;
        for (ItemStack stored : storedStacks) {
            if (stored == null || stored.isEmpty() || !matcher.match(stored)
                || !VirtualKnowledgeNetworkHooks.sameExactPhysicalVariant(stored, template)) {
                continue;
            }
            total = Math.addExact(total, stored.getCount());
        }
        return total;
    }

    /** A TileMaster remainder must stay within the submitted stack's count. */
    static boolean isValidRemainder(int remainder, int submittedCount) {
        return submittedCount >= 0 && remainder >= 0 && remainder <= submittedCount;
    }

    /**
     * Restores the normal post-insertion stock after a failed conversion.
     * Any amount that cannot be returned to the network is returned to the player.
     */
    private static void reconcileStoredCount(TileMaster master, EntityPlayerMP player,
                                             ItemStackMatcher matcher, ItemStack template,
                                             int targetCount) {
        try {
            int currentCount = getExactStoredCount(master, matcher, template);
            if (currentCount >= targetCount) {
                return;
            }

            int missing = targetCount - currentCount;
            ItemStack recovery = template.copy();
            recovery.setCount(missing);
            int leftover = master.insertStack(recovery.copy(), false);

            if (leftover > 0) {
                ItemStack overflow = recovery.copy();
                overflow.setCount(Math.min(leftover, missing));
                returnToPlayer(player, overflow);
                logWarn("Some items could not be restored to SSN and were returned to the player.");
            }
        } catch (RuntimeException recoveryError) {
            logError(
                "Could not reconcile the network stock after a failed EMC conversion. "
                    + "Check the connected storage implementation.",
                recoveryError
            );
        }
    }

    private static void restoreUnexpectedExtraction(TileMaster master, EntityPlayerMP player,
                                                      ItemStack extracted) {
        try {
            // Preflight the exact stack before attempting compensation. If SSN says
            // it cannot accept any part, return the known extracted stack to its owner.
            final int simulatedLeftover;
            try {
                simulatedLeftover = master.insertStack(extracted.copy(), true);
            } catch (RuntimeException simulationError) {
                // Simulation must not mutate storage. The exact extracted stack is
                // known to have left SSN, so return it to the player if preflight fails.
                logError("SSN restoration simulation failed; returning the exact extracted stack to the player.", simulationError);
                returnToPlayer(player, extracted.copy());
                return;
            }
            if (!isValidRemainder(simulatedLeftover, extracted.getCount())) {
                logError("SSN returned an invalid simulated remainder while restoring an extracted stack; returning it to the player.", null);
                returnToPlayer(player, extracted.copy());
                return;
            }
            if (simulatedLeftover == extracted.getCount()) {
                returnToPlayer(player, extracted.copy());
                return;
            }

            int leftover = master.insertStack(extracted.copy(), false);
            if (leftover < 0 || leftover > extracted.getCount()) {
                logError("SSN returned an invalid remainder while restoring an unexpected extracted stack.", null);
                return;
            }
            if (leftover > 0) {
                ItemStack overflow = extracted.copy();
                overflow.setCount(leftover);
                returnToPlayer(player, overflow);
            }
        } catch (RuntimeException restoreError) {
            // The storage may have accepted part of the stack before throwing. Do not
            // also give the full stack to the player, which could duplicate items.
            logError(
                "Could not restore an unexpected SSN extraction; the storage may have partially accepted it.",
                restoreError
            );
        }
    }

    static boolean isExactExtraction(ItemStack extracted, ItemStack template, int amount) {
        return extracted != null
            && !extracted.isEmpty()
            && extracted.getCount() == amount
            && extracted.getItem() == template.getItem()
            && extracted.getItemDamage() == template.getItemDamage()
            && ItemStack.areItemStackTagsEqual(extracted, template);
    }

    private static boolean rollbackKnowledge(IKnowledgeProvider provider, ItemStack stack) {
        try {
            if (!provider.hasKnowledge(stack)) {
                return true;
            }

            provider.removeKnowledge(stack);
            if (!provider.hasKnowledge(stack)) {
                return true;
            }

            logWarn("Could not roll back newly learned transmutation knowledge for " + stack + ".");
            return false;
        } catch (RuntimeException error) {
            logError("Failed to roll back transmutation knowledge after an EMC credit failure.", error);
            return false;
        }
    }

    private static void returnToPlayer(EntityPlayerMP player, ItemStack stack) {
        if (player == null || stack == null || stack.isEmpty()) {
            return;
        }

        ItemStack remainder = stack.copy();
        player.inventory.addItemStackToInventory(remainder);
        if (!remainder.isEmpty()) {
            player.dropItem(remainder, false);
        }
    }

    private static void logWarn(String message) {
        if (ProjectEStorageBridge.LOGGER != null) {
            ProjectEStorageBridge.LOGGER.warn(message);
        } else {
            System.err.println("[ProjectE Storage Bridge] " + message);
        }
    }

    private static void logWarn(String message, Throwable error) {
        if (ProjectEStorageBridge.LOGGER != null) {
            ProjectEStorageBridge.LOGGER.warn(message, error);
        } else {
            System.err.println("[ProjectE Storage Bridge] " + message + " " + error);
        }
    }

    private static void logError(String message, Throwable error) {
        if (ProjectEStorageBridge.LOGGER != null) {
            ProjectEStorageBridge.LOGGER.error(message, error);
        } else {
            System.err.println("[ProjectE Storage Bridge] " + message + " " + error);
        }
    }
}
