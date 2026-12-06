package com.mikael8367.projectestoragebridge.network;

import io.netty.buffer.ByteBuf;
import moze_intel.projecte.api.ProjectEAPI;
import moze_intel.projecte.api.capabilities.IKnowledgeProvider;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraftforge.fml.common.network.ByteBufUtils;
import net.minecraftforge.fml.common.network.simpleimpl.IMessage;
import net.minecraftforge.fml.common.network.simpleimpl.IMessageHandler;
import net.minecraftforge.fml.common.network.simpleimpl.MessageContext;

/** Sends only the ProjectE fields changed by one successful bridge deposit. */
public final class EmcSyncMessage implements IMessage {

    private long emc;
    private ItemStack learnedStack = ItemStack.EMPTY;

    public EmcSyncMessage() {
    }

    public EmcSyncMessage(long emc, ItemStack learnedStack) {
        this.emc = emc;
        this.learnedStack = learnedStack == null || learnedStack.isEmpty()
            ? ItemStack.EMPTY : learnedStack.copy();
    }

    public long getEmc() {
        return emc;
    }

    public ItemStack getLearnedStack() {
        return learnedStack == null || learnedStack.isEmpty() ? ItemStack.EMPTY : learnedStack.copy();
    }

    @Override
    public void fromBytes(ByteBuf buffer) {
        emc = buffer.readLong();
        learnedStack = buffer.readBoolean() ? ByteBufUtils.readItemStack(buffer) : ItemStack.EMPTY;
    }

    @Override
    public void toBytes(ByteBuf buffer) {
        buffer.writeLong(emc);
        boolean hasLearnedStack = learnedStack != null && !learnedStack.isEmpty();
        buffer.writeBoolean(hasLearnedStack);
        if (hasLearnedStack) {
            ByteBufUtils.writeItemStack(buffer, learnedStack);
        }
    }

    public static final class Handler implements IMessageHandler<EmcSyncMessage, IMessage> {

        @Override
        public IMessage onMessage(final EmcSyncMessage message, MessageContext context) {
            Minecraft.getMinecraft().addScheduledTask(() -> {
                EntityPlayer player = Minecraft.getMinecraft().player;
                if (player == null) {
                    return;
                }

                IKnowledgeProvider provider =
                    player.getCapability(ProjectEAPI.KNOWLEDGE_CAPABILITY, null);
                if (provider == null) {
                    return;
                }

                ItemStack learned = message.getLearnedStack();
                if (!learned.isEmpty()) {
                    try {
                        provider.addKnowledge(learned);
                    } catch (RuntimeException error) {
                        System.err.println("[ProjectE Storage Bridge] Could not apply a compact ProjectE knowledge update: " + error);
                    }
                }
                provider.setEmc(message.emc);
            });
            return null;
        }
    }
}
