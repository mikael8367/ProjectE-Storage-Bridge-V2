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
        final ItemStack submittedTemplate = stack.copy();
        submittedTemplate.setCount(1);

        if (simulate || player == null || player.world == null || player.world.isRemote) {
            return master.insertStack(stack, simulate);
        }

        final IKnowledgeProvider provider =
            player.getCapability(ProjectEAPI.KNOWLEDGE_CAPABILITY, null);
        final IEMCProxy emcProxy = ProjectEAPI.getEMCProxy();

        if (provider == null || emcProxy == null) {
            return master.insertStack(stack, false);
        }

        final long unitSellValue;
        final long emcBefore;
        try {
            unitSellValue = emcProxy.getSellValue(submittedTemplate);
            emcBefore = provider.getEmc();
        } catch (RuntimeException error) {
            logWarn("Could not calculate ProjectE EMC for a manual SSN insertion.", error);
            return master.insertStack(stack, false);
        }

        // Items without a positive ProjectE sell value are stored normally.
        if (unitSellValue <= 0L) {
            return master.insertStack(stack, false);
        }

        final int remaining = master.insertStack(stack, false);
        final int inserted = submittedCount - remaining;

        if (inserted <= 0 || inserted > submittedCount) {
            return remaining;
        }

        final long emcToCredit;
        final long emcAfter;
        try {
            emcToCredit = Math.multiplyExact(unitSellValue, (long) inserted);
            emcAfter = Math.addExact(emcBefore, emcToCredit);
        } catch (ArithmeticException overflow) {
            logWarn(
                "Manual SSN insertion was stored, but EMC conversion was skipped because "
                    + "the ProjectE balance would overflow a long.",
                overflow
            );
            return remaining;
        }

        ItemStackMatcher exactMatcher =
            new ItemStackMatcher(submittedTemplate, true, false, true);

        final ItemStack simulatedExtraction;
        try {
            simulatedExtraction = master.request(exactMatcher, inserted, true);
        } catch (RuntimeException error) {
            logWarn("Could not validate the SSN extraction; no EMC was credited.", error);
            return remaining;
        }

        if (!isExactExtraction(simulatedExtraction, submittedTemplate, inserted)) {
            return remaining;
        }

        final ItemStack extracted;
        try {
            extracted = master.request(exactMatcher, inserted, false);
        } catch (RuntimeException error) {
            // A third-party storage implementation may throw during extraction.
            // Do not credit EMC when the actual extracted amount cannot be confirmed.
            logError(
                "SSN extraction threw after a successful simulation; no EMC was credited. "
                    + "Review the connected storage implementation.",
                error
            );
            return remaining;
        }

        if (!isExactExtraction(extracted, submittedTemplate, inserted)) {
            if (extracted != null && !extracted.isEmpty()) {
                restoreExtracted(master, player, extracted);
            }
            logWarn(
                "SSN extracted a different amount or stack than requested; EMC conversion "
                    + "was cancelled."
            );
            return remaining;
        }

        // Permanently learn the converted item in ProjectE's transmutation table.
        // This makes the deposited item stay available as knowledge even though the
        // physical stack has been consumed to create EMC.
        boolean learnedHere = false;
        boolean knowledgeWasPresent = true;
        try {
            knowledgeWasPresent = provider.hasKnowledge(submittedTemplate);
            if (!knowledgeWasPresent) {
                learnedHere = provider.addKnowledge(submittedTemplate.copy());
                if (!learnedHere && !provider.hasKnowledge(submittedTemplate)) {
                    logWarn("ProjectE refused to learn the deposited item; restoring the extracted items.");
                    restoreExtracted(master, player, extracted);
                    return remaining;
                }
            }
        } catch (RuntimeException knowledgeError) {
            // addKnowledge may mutate the provider and then throw from a synchronous
            // PlayerKnowledgeChangeEvent listener. Remove that partial mutation too.
            if (!knowledgeWasPresent) {
                rollbackKnowledge(provider, submittedTemplate, player);
            }
            logError("ProjectE could not save transmutation knowledge; restoring the extracted items.", knowledgeError);
            restoreExtracted(master, player, extracted);
            return remaining;
        }

        boolean credited;
        try {
            provider.setEmc(emcAfter);
            credited = provider.getEmc() == emcAfter;
        } catch (RuntimeException error) {
            // Some capability implementations may throw after committing the new value.
            credited = safeReadEmc(provider, emcAfter);
            if (!credited) {
                logError("ProjectE rejected the EMC credit; restoring the extracted items.", error);
            }
        }

        if (!credited) {
            if (learnedHere) {
                rollbackKnowledge(provider, submittedTemplate, player);
            }
            restoreExtracted(master, player, extracted);
            return remaining;
        }

        // The server-side balance has already been committed. A sync failure must not
        // restore the items, or that would duplicate value on the next synchronization.
        try {
            provider.sync(player);
        } catch (RuntimeException syncError) {
            logError(
                "EMC was credited on the server, but ProjectE could not sync the player's "
                    + "client balance.",
                syncError
            );
        }

        return remaining;
    }

    private static boolean isExactExtraction(ItemStack extracted, ItemStack template, int amount) {
        return extracted != null
            && !extracted.isEmpty()
            && extracted.getCount() == amount
            && extracted.getItem() == template.getItem()
            && extracted.getItemDamage() == template.getItemDamage()
            && ItemStack.areItemStackTagsEqual(extracted, template);
    }

    private static void rollbackKnowledge(IKnowledgeProvider provider, ItemStack stack,
                                          EntityPlayerMP player) {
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

    private static void restoreExtracted(TileMaster master, EntityPlayerMP player,
                                         ItemStack extracted) {
        if (extracted == null || extracted.isEmpty()) {
            return;
        }

        ItemStack snapshot = extracted.copy();
        try {
            int remaining = master.insertStack(snapshot.copy(), false);
            if (remaining > 0) {
                ItemStack overflow = extracted.copy();
                overflow.setCount(Math.min(remaining, extracted.getCount()));
                returnToPlayer(player, overflow);
            }
        } catch (RuntimeException error) {
            // Do not also hand the stack to the player here: the storage could have
            // accepted part of it before the third-party implementation threw.
            logError(
                "Could not fully roll back an SSN extraction. The connected storage "
                    + "implementation threw while restoring the stack.",
                error
            );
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
