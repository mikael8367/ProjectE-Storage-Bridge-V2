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
        Minecraft.getMinecraft().addScheduledTask(() -> {
            EntityPlayer player = Minecraft.getMinecraft().player;
            if (player == null) return;
            IKnowledgeProvider provider = player.getCapability(ProjectEAPI.KNOWLEDGE_CAPABILITY, null);
            if (provider == null) return;
            ItemStack learned = message.getLearnedStack();
            if (!learned.isEmpty()) {
                try {
                    provider.addKnowledge(learned);
                } catch (RuntimeException error) {
                    System.err.println("[ProjectE Storage Bridge] Could not apply a compact ProjectE knowledge update: " + error);
                }
            }
            provider.setEmc(message.getEmc());
        });
    }
}
