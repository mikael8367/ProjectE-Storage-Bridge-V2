package com.mikael8367.projectestoragebridge.integration;

import com.mikael8367.projectestoragebridge.ProjectEStorageBridge;
import moze_intel.projecte.api.ProjectEAPI;
import moze_intel.projecte.api.capabilities.IKnowledgeProvider;
import moze_intel.projecte.api.proxy.IEMCProxy;
import mrriegel.storagenetwork.block.master.TileMaster;
import mrriegel.storagenetwork.data.ItemStackMatcher;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;

public final class ManualNetworkEmcHooks {

    private ManualNetworkEmcHooks() {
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

        if (simulate || player == null || player.world == null || player.world.isRemote) {
            return master.insertStack(stack.copy(), simulate);
        }

        final IKnowledgeProvider provider =
            player.getCapability(ProjectEAPI.KNOWLEDGE_CAPABILITY, null);
        final IEMCProxy emcProxy = ProjectEAPI.getEMCProxy();

        if (provider == null || emcProxy == null) {
            return master.insertStack(stack.copy(), false);
        }

        final long unitSellValue;
        try {
            unitSellValue = emcProxy.getSellValue(template);
        } catch (RuntimeException error) {
            logWarn("Could not calculate ProjectE EMC for a manual SSN insertion.", error);
            return master.insertStack(stack.copy(), false);
        }

        if (unitSellValue <= 0L) {
            return master.insertStack(stack.copy(), false);
        }

        final int stockBefore;
        final int simulatedRemaining;
        final long balanceBefore;
        try {
            stockBefore = getExactStoredCount(master, matcher);
            simulatedRemaining = master.insertStack(stack.copy(), true);
            balanceBefore = provider.getEmc();
        } catch (RuntimeException error) {
            logWarn("Could not safely simulate a manual SSN insertion; using normal storage.", error);
            return master.insertStack(stack.copy(), false);
        }

        if (simulatedRemaining < 0 || simulatedRemaining > submittedCount) {
            logWarn("SSN returned an invalid simulated remainder; refusing EMC conversion.");
            return submittedCount;
        }

        final int simulatedInserted = submittedCount - simulatedRemaining;
        if (simulatedInserted <= 0) {
            return master.insertStack(stack.copy(), false);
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
        final int remaining = master.insertStack(stack.copy(), false);
        if (remaining < 0 || remaining > submittedCount) {
            logWarn("SSN returned an invalid insertion remainder; refusing EMC conversion.");
            return remaining;
        }

        final int inserted = submittedCount - remaining;
        if (inserted <= 0) {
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
            reconcileStoredCount(master, player, matcher, template, expectedStockAfterInsert);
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

        final int stockAfterExtraction;
        try {
            stockAfterExtraction = getExactStoredCount(master, matcher);
        } catch (RuntimeException error) {
            logError("Could not verify SSN stock after extraction; restoring the inserted amount.", error);
            reconcileStoredCount(master, player, matcher, template, expectedStockAfterInsert);
            return remaining;
        }

        if (!isExactExtraction(extracted, template, inserted)
            || stockAfterExtraction != stockBefore) {
            logWarn(
                "SSN did not remove exactly the newly inserted stack; EMC conversion was cancelled."
            );
            reconcileStoredCount(master, player, matcher, template, expectedStockAfterInsert);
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
                    reconcileStoredCount(master, player, matcher, template, expectedStockAfterInsert);
                    return remaining;
                }
            }
        } catch (RuntimeException knowledgeError) {
            if (!knowledgeWasPresent) {
                rollbackKnowledge(provider, template);
            }
            logError("ProjectE could not save transmutation knowledge; restoring the SSN stock.", knowledgeError);
            reconcileStoredCount(master, player, matcher, template, expectedStockAfterInsert);
            return remaining;
        }

        // A temporary entry must stop belonging to the open-table cleanup ledger
        // before the EMC credit becomes irreversible.
        int promotionState = NetworkTransmutationEvents.promoteTemporaryKnowledge(player, template);
        if (promotionState < 0) {
            if (learnedHere) {
                rollbackKnowledge(provider, template);
            }
            logError("Could not transfer temporary knowledge ownership; restoring the SSN stock.", null);
            reconcileStoredCount(master, player, matcher, template, expectedStockAfterInsert);
            return remaining;
        }

        final long emcAfter;
        try {
            // Read the balance again after extraction and knowledge events. This avoids
            // overwriting EMC changed by another synchronous handler.
            emcAfter = EmcCreditMath.calculateAfter(provider.getEmc(), unitSellValue, inserted);
        } catch (RuntimeException error) {
            if (learnedHere) {
                rollbackKnowledge(provider, template);
            }
            if (promotionState > 0) {
                NetworkTransmutationEvents.restoreTemporaryKnowledge(player, template);
            }
            reconcileStoredCount(master, player, matcher, template, expectedStockAfterInsert);
            logError("Could not calculate the final ProjectE EMC balance; conversion was rolled back.", error);
            return remaining;
        }

        boolean credited;
        try {
            provider.setEmc(emcAfter);
            credited = provider.getEmc() == emcAfter;
        } catch (RuntimeException error) {
            credited = safeReadEmc(provider, emcAfter);
            if (!credited) {
                logError("ProjectE rejected the EMC credit; restoring the SSN stock.", error);
            }
        }

        if (!credited) {
            if (learnedHere) {
                rollbackKnowledge(provider, template);
            }
            if (promotionState > 0) {
                NetworkTransmutationEvents.restoreTemporaryKnowledge(player, template);
            }
            reconcileStoredCount(master, player, matcher, template, expectedStockAfterInsert);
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

    private static int getExactStoredCount(TileMaster master, ItemStackMatcher matcher) {
        ItemStack stored = master.request(matcher, Integer.MAX_VALUE, true);
        return stored == null || stored.isEmpty() ? 0 : stored.getCount();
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

    private static boolean isExactExtraction(ItemStack extracted, ItemStack template, int amount) {
        return extracted != null
            && !extracted.isEmpty()
            && extracted.getCount() == amount
            && extracted.getItem() == template.getItem()
            && extracted.getItemDamage() == template.getItemDamage()
            && ItemStack.areItemStackTagsEqual(extracted, template);
    }

    private static void rollbackKnowledge(IKnowledgeProvider provider, ItemStack stack) {
        try {
            if (provider.hasKnowledge(stack) && !provider.removeKnowledge(stack)
                && provider.hasKnowledge(stack)) {
                logWarn("Could not roll back newly learned transmutation knowledge for " + stack + ".");
            }
        } catch (RuntimeException error) {
            logError("Failed to roll back transmutation knowledge after an EMC credit failure.", error);
        }
    }

    private static boolean safeReadEmc(IKnowledgeProvider provider, long expected) {
        try {
            return provider.getEmc() == expected;
        } catch (RuntimeException ignored) {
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
