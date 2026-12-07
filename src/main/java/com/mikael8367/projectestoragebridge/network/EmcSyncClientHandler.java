package com.mikael8367.projectestoragebridge.network;

import moze_intel.projecte.api.ProjectEAPI;
import moze_intel.projecte.api.capabilities.IKnowledgeProvider;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;

/** Client-only executor for the server-authoritative compact EMC sync packet. */
@SideOnly(Side.CLIENT)
public final class EmcSyncClientHandler {
    private EmcSyncClientHandler() {
    }

    public static void handle(final EmcSyncMessage message) {
        if (message == null || message.getPlayerId() == null) {
            return;
        }
        try {
            final Minecraft minecraft = Minecraft.getMinecraft();
            minecraft.addScheduledTask(() -> applyOnClientThread(minecraft, message));
        } catch (RuntimeException | LinkageError error) {
            logFailure("Could not schedule the compact ProjectE state update.", error);
        }
    }

    private static void applyOnClientThread(Minecraft minecraft, EmcSyncMessage message) {
        try {
            EntityPlayer player = minecraft.player;
            // A queued packet from an earlier connection must not overwrite the
            // capability of a different player after logout or world switching.
            if (player == null || !message.isForPlayer(player.getUniqueID())) {
                return;
            }

            IKnowledgeProvider provider =
                player.getCapability(ProjectEAPI.KNOWLEDGE_CAPABILITY, null);
            if (provider == null) {
                logFailure("The active player has no ProjectE knowledge capability; EMC sync was skipped.", null);
                return;
            }

            ItemStack learned = message.getLearnedStack();
            if (!learned.isEmpty()) {
                try {
                    provider.addKnowledge(learned);
                } catch (RuntimeException error) {
                    // Knowledge is idempotent, and the authoritative EMC update can
                    // still be applied even if a third-party listener rejects learning.
                    logFailure("Could not apply the compact ProjectE knowledge update.", error);
                }
            }

            try {
                provider.setEmc(message.getEmc());
            } catch (RuntimeException error) {
                logFailure("Could not apply the authoritative ProjectE EMC update.", error);
            }
        } catch (RuntimeException | LinkageError error) {
            // A malformed capability or mod incompatibility must not crash the client
            // from inside a deferred network task.
            logFailure("The compact ProjectE state update failed on the client thread.", error);
        }
    }

    private static void logFailure(String message, Throwable error) {
        if (error == null) {
            System.err.println("[ProjectE Storage Bridge] " + message);
        } else {
            System.err.println("[ProjectE Storage Bridge] " + message + " " + error);
        }
    }
}
