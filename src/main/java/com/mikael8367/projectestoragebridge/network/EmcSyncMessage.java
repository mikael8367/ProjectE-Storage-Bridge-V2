package com.mikael8367.projectestoragebridge.network;

import io.netty.buffer.ByteBuf;
import moze_intel.projecte.api.ProjectEAPI;
import moze_intel.projecte.api.capabilities.IKnowledgeProvider;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraftforge.fml.common.network.simpleimpl.IMessage;
import net.minecraftforge.fml.common.network.simpleimpl.IMessageHandler;
import net.minecraftforge.fml.common.network.simpleimpl.MessageContext;

/** Updates only the client's ProjectE EMC balance; knowledge remains unchanged. */
public final class EmcSyncMessage implements IMessage {

    private long emc;

    public EmcSyncMessage() {
    }

    public EmcSyncMessage(long emc) {
        this.emc = emc;
    }

    public long getEmc() {
        return emc;
    }

    @Override
    public void fromBytes(ByteBuf buffer) {
        emc = buffer.readLong();
    }

    @Override
    public void toBytes(ByteBuf buffer) {
        buffer.writeLong(emc);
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
                if (provider != null) {
                    provider.setEmc(message.emc);
                }
            });
            return null;
        }
    }
}
