package com.mikael8367.projectestoragebridge.integration;

import com.mikael8367.projectestoragebridge.ProjectEStorageBridge;
import com.mikael8367.projectestoragebridge.block.TileGreenStorageCable;
import moze_intel.projecte.api.ProjectEAPI;
import moze_intel.projecte.api.capabilities.IKnowledgeProvider;
import moze_intel.projecte.api.proxy.IEMCProxy;
import mrriegel.storagenetwork.block.master.TileMaster;
import net.minecraft.entity.player.EntityPlayer;
import mrriegel.storagenetwork.data.ItemStackMatcher;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;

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
            try {
                int remainder = master.insertStack(stack.copy(), true);
                return isValidRemainder(remainder, submittedCount) ? remainder : submittedCount;
            } catch (RuntimeException error) {
                logWarn("SSN simulation failed for a manual insertion; refusing the simulated insert.", error);
                return submittedCount;
            }
        }
        // EMC is player-owned, so a missing or client-side player must never mutate
        // the authoritative network through this conversion hook.
        if (player == null || player.world == null || player.world.isRemote) {
            return submittedCount;
        }
        if (!CONVERSION_HOOKS_ENABLED) {
            return insertNormally(master, stack, matcher);
        }

        // Manual deposits convert only in the SSN network physically connected to
        // this mod's green bridge cable. Other SSN networks keep vanilla storage.
        if (!TileGreenStorageCable.networkContainsBridgeCable(master)) {
            return insertNormally(master, stack, matcher);
        }

        final IKnowledgeProvider provider;
        final IEMCProxy emcProxy;
        try {
            provider = player.getCapability(ProjectEAPI.KNOWLEDGE_CAPABILITY, null);
            emcProxy = ProjectEAPI.getEMCProxy();
        } catch (RuntimeException apiError) {
            // Capability/proxy lookup is third-party API code too. A lookup failure
            // must not crash SSN's packet/container handler; store normally without
            // attempting a ProjectE transaction.
            logWarn("Could not access the ProjectE manual-insertion API; using normal SSN storage.", apiError);
            return insertNormally(master, stack, matcher);
        }

        if (provider == null || emcProxy == null) {
            return insertNormally(master, stack, matcher);
        }

        final long unitSellValue;
        try {
            unitSellValue = emcProxy.getSellValue(template);
        } catch (RuntimeException error) {
            logWarn("Could not calculate ProjectE EMC for a manual SSN insertion.", error);
            return insertNormally(master, stack, matcher);
        }

        if (unitSellValue <= 0L) {
            return insertNormally(master, stack, matcher);
        }

        final int stockBefore;
        final int simulatedRemaining;
        final long balanceBefore;
        try {
            stockBefore = getExactStoredCount(master, matcher);
            simulatedRemaining = master.insertStack(stack.copy(), true);
            balanceBefore = provider.getEmc();
        } catch (RuntimeException error) {
            logWarn("Could not safely simulate a manual SSN insertion; using guarded normal storage.", error);
            return insertNormally(master, stack, matcher);
        }

        if (!isValidRemainder(simulatedRemaining, submittedCount)) {
            logWarn("SSN returned an invalid simulated remainder; refusing EMC conversion.");
            return submittedCount;
        }

        final int simulatedInserted = submittedCount - simulatedRemaining;
        if (simulatedInserted <= 0) {
            return submittedCount;
        }

        if ((long) stockBefore + simulatedInserted > Integer.MAX_VALUE) {
            logWarn("The matching SSN stock exceeds the safe counting range; insertion was refused.");
            return submittedCount;
        }

        try {
            EmcCreditMath.calculateAfter(balanceBefore, unitSellValue, simulatedInserted);
        } catch (ArithmeticException overflow) {
            logWarn("EMC balance would overflow; the item was not inserted into the network.", overflow);
            return submittedCount;
        }

        // Pass a copy so third-party storage implementations cannot mutate the original
        // cursor stack before SSN builds the client response.
        final int remaining;
        try {
            remaining = master.insertStack(stack.copy(), false);
        } catch (RuntimeException insertionError) {
            // A third-party inventory may throw after accepting part of a stack.
            // Measure the actual stock delta so the cursor does not keep items that
            // were already inserted. This failed conversion never grants EMC.
            logError("SSN insertion threw; resolving the accepted amount without EMC credit.", insertionError);
            return estimateRemainderAfterUncertainInsert(
                master, matcher, stockBefore, submittedCount
            );
        }

        if (!isValidRemainder(remaining, submittedCount)) {
            logWarn("SSN returned an invalid insertion remainder; resolving stock delta without EMC credit.");
            return estimateRemainderAfterUncertainInsert(
                master, matcher, stockBefore, submittedCount
            );
        }

        final int inserted = submittedCount - remaining;
        if (inserted <= 0) {
            return remaining;
        }

        if ((long) stockBefore + inserted > Integer.MAX_VALUE) {
            logWarn(
                "Actual matching SSN stock exceeded the safe counting range; "
                    + "the item was stored normally without EMC conversion."
            );
            return remaining;
        }

        final int expectedStockAfterInsert = stockBefore + inserted;
        final int stockAfterInsert;
        try {
            stockAfterInsert = getExactStoredCount(master, matcher);
        } catch (RuntimeException error) {
            logWarn("Could not verify the inserted SSN stock; no EMC was credited.", error);
            return remaining;
        }

        if (stockAfterInsert != expectedStockAfterInsert) {
            logWarn(
                "SSN's reported insertion count did not match the physical stock change; "
                    + "conversion was cancelled."
            );
            // The normal SSN insert succeeded, but the aggregate stock changed while
            // callbacks ran. Do not refill by aggregate count: that could duplicate
            // items another network user already extracted. Keep the accepted items
            // as ordinary physical SSN stock and cancel EMC conversion.
            return remaining;
        }

        final ItemStack simulatedExtraction;
        try {
            simulatedExtraction = master.request(matcher, inserted, true);
        } catch (RuntimeException error) {
            logWarn("Could not validate the SSN extraction; no EMC was credited.", error);
            return remaining;
        }

        if (!isExactExtraction(simulatedExtraction, template, inserted)) {
            return remaining;
        }

        final ItemStack extracted;
        try {
            extracted = master.request(matcher, inserted, false);
        } catch (RuntimeException error) {
            logError(
                "SSN extraction threw after a successful simulation. Reconciling the network stock; "
                    + "no EMC was credited.",
                error
            );
            reconcileStoredCount(master, player, matcher, template, expectedStockAfterInsert);
            return remaining;
        }

        if (!isExactExtraction(extracted, template, inserted)) {
            if (extracted != null && !extracted.isEmpty()) {
                restoreUnexpectedExtraction(master, player, extracted);
            }
            logWarn(
                "SSN returned a different stack or amount than requested; "
                    + "restoring the unexpected extraction and cancelling EMC. "
                    + "The restore routine already returns any unaccepted remainder to the player, "
                    + "so a second stock reconciliation here would duplicate that remainder."
            );
            // Do not reconcile to expectedStockAfterInsert after restoreUnexpectedExtraction:
            // that method has already either reinserted the extracted stack or returned its
            // leftover to the player. Refilling the same deficit would duplicate those items.
            return remaining;
        }

        final int stockAfterExtraction;
        try {
            stockAfterExtraction = getExactStoredCount(master, matcher);
        } catch (RuntimeException error) {
            logError("Could not verify SSN stock after extraction; restoring the exact extracted stack.", error);
            restoreUnexpectedExtraction(master, player, extracted);
            return remaining;
        }

        if (stockAfterExtraction != stockBefore) {
            logWarn(
                "SSN stock changed unexpectedly after extraction; restoring only the exact stack returned by SSN."
            );
            restoreUnexpectedExtraction(master, player, extracted);
            return remaining;
        }

        boolean learnedHere = false;
        boolean knowledgeWasPresent = true;
        try {
            knowledgeWasPresent = provider.hasKnowledge(template);
            if (!knowledgeWasPresent) {
                learnedHere = provider.addKnowledge(template.copy());
                if (!learnedHere && !provider.hasKnowledge(template)) {
                    logWarn("ProjectE refused to learn the deposited item; restoring the SSN stock.");
                    restoreUnexpectedExtraction(master, player, extracted);
                    return remaining;
                }
            }
        } catch (RuntimeException knowledgeError) {
            boolean knowledgeWasRolledBack = knowledgeWasPresent
                || rollbackKnowledge(provider, template);
            logError(
                "ProjectE could not save transmutation knowledge; "
                    + (knowledgeWasRolledBack
                        ? "restoring the SSN stock."
                        : "the learned entry could not be removed, so the item remains consumed."),
                knowledgeError
            );
            if (knowledgeWasRolledBack) {
                restoreUnexpectedExtraction(master, player, extracted);
            }
            return remaining;
        }

        // A temporary entry must stop belonging to the open-table cleanup ledger
        // before the EMC credit becomes irreversible.
        int promotionState = NetworkTransmutationEvents.promoteTemporaryKnowledge(player, template);
        if (promotionState < 0) {
            boolean knowledgeWasRolledBack = !learnedHere || rollbackKnowledge(provider, template);
            logError(
                "Could not transfer temporary knowledge ownership; "
                    + (knowledgeWasRolledBack
                        ? "restoring the SSN stock."
                        : "the learned entry could not be removed, so the item remains consumed."),
                null
            );
            if (knowledgeWasRolledBack) {
                restoreUnexpectedExtraction(master, player, extracted);
            }
            return remaining;
        }

        final long balanceAtCredit;
        final long emcAfter;
        try {
            // Read the balance again after extraction and knowledge events. This avoids
            // overwriting EMC changed by another synchronous handler.
            balanceAtCredit = provider.getEmc();
            emcAfter = EmcCreditMath.calculateAfter(balanceAtCredit, unitSellValue, inserted);
        } catch (RuntimeException error) {
            boolean knowledgeWasRolledBack = !learnedHere || rollbackKnowledge(provider, template);
            boolean temporaryOwnershipRestored = promotionState <= 0
                || NetworkTransmutationEvents.restoreTemporaryKnowledge(player, template);
            if (knowledgeWasRolledBack || (promotionState > 0 && temporaryOwnershipRestored)) {
                restoreUnexpectedExtraction(master, player, extracted);
            } else {
                logError(
                    "The new knowledge could not be rolled back and its temporary cleanup ownership "
                        + "could not be restored; the extracted item remains consumed to avoid free knowledge.",
                    error
                );
            }
            logError("Could not calculate the final ProjectE EMC balance; conversion was rolled back.", error);
            return remaining;
        }

        boolean credited;
        try {
            provider.setEmc(emcAfter);
            try {
                long observedBalance = provider.getEmc();
                credited = observedBalance == emcAfter;

                if (!credited && observedBalance != balanceAtCredit) {
                    // The balance changed but does not equal our target. The setter or
                    // another synchronous handler may have partially committed. Treat
                    // this as committed rather than restoring the item and risking EMC
                    // duplication.
                    credited = true;
                    logError(
                        "ProjectE EMC balance changed to an unexpected value after credit; "
                            + "the item will not be restored to avoid duplication.",
                        null
                    );
                }
            } catch (RuntimeException readError) {
                // ProjectE's setter returned normally. If its follow-up read fails, the
                // commit state is uncertain; do not restore the item and duplicate EMC.
                credited = true;
                logError(
                    "ProjectE accepted the EMC setter but balance verification failed; "
                        + "keeping the item consumed to avoid a duplicate credit.",
                    readError
                );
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
                    logError(
                        "ProjectE EMC setter threw after an unexpected balance change; "
                            + "keeping the item consumed to avoid duplication.",
                        setError
                    );
                }
            } catch (RuntimeException readError) {
                // Neither setter outcome nor balance can be confirmed. Prefer the
                // no-duplication side: do not return an item that may already be paid.
                credited = true;
                logError(
                    "ProjectE EMC commit state is unknown after an exception; "
                        + "the item remains consumed to prevent duplicate EMC.",
                    readError
                );
            }
            if (!credited) {
                logError("ProjectE rejected the EMC credit; restoring the SSN stock.", setError);
            }
        }

        if (!credited) {
            boolean knowledgeWasRolledBack = !learnedHere || rollbackKnowledge(provider, template);
            boolean temporaryOwnershipRestored = promotionState <= 0
                || NetworkTransmutationEvents.restoreTemporaryKnowledge(player, template);
            if (knowledgeWasRolledBack || (promotionState > 0 && temporaryOwnershipRestored)) {
                restoreUnexpectedExtraction(master, player, extracted);
            } else {
                logError(
                    "ProjectE rejected the EMC credit, and knowledge rollback plus temporary ownership "
                        + "recovery both failed; the item remains consumed to avoid free knowledge.",
                    null
                );
            }
            return remaining;
        }

        // Once server EMC is committed, a sync failure must not restore the item.
        try {
            provider.sync(player);
        } catch (RuntimeException syncError) {
            logError(
                "EMC was credited on the server, but ProjectE could not sync the player's client balance.",
                syncError
            );
        }

        return remaining;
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
            stockBefore = getExactStoredCount(master, matcher);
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
            stockAfter = getExactStoredCount(master, matcher);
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
                                                               int stockBefore,
                                                               int submittedCount) {
        try {
            int stockAfter = getExactStoredCount(master, matcher);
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

    private static int getExactStoredCount(TileMaster master, ItemStackMatcher matcher) {
        // getStacks() reports all visible network contents. request()/extractStack()
        // may intentionally reject a storage direction even though its items remain
        // visible in the SSN terminal, which made stock checks report false zeroes.
        java.util.List<ItemStack> storedStacks = master.getStacks();
        if (storedStacks == null || storedStacks.isEmpty()) {
            return 0;
        }

        int total = 0;
        for (ItemStack stored : storedStacks) {
            if (stored == null || stored.isEmpty() || !matcher.match(stored)) {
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
            int currentCount = getExactStoredCount(master, matcher);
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
