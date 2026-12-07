package com.mikael8367.projectestoragebridge.network;

import io.netty.buffer.ByteBuf;
import net.minecraft.item.ItemStack;
import net.minecraftforge.fml.common.network.ByteBufUtils;
import net.minecraftforge.fml.common.network.simpleimpl.IMessage;
import net.minecraftforge.fml.common.network.simpleimpl.IMessageHandler;
import net.minecraftforge.fml.common.network.simpleimpl.MessageContext;
import net.minecraftforge.fml.relauncher.Side;

import java.util.UUID;

/** Sends only the ProjectE fields changed by one successful bridge deposit. */
public final class EmcSyncMessage implements IMessage {

    private UUID playerId;
    private long emc;
    private ItemStack learnedStack = ItemStack.EMPTY;

    public EmcSyncMessage() {
    }

    public EmcSyncMessage(long emc, ItemStack learnedStack, UUID playerId) {
        this.playerId = playerId;
        this.emc = emc;
        this.learnedStack = learnedStack == null || learnedStack.isEmpty()
            ? ItemStack.EMPTY : learnedStack.copy();
    }

    public UUID getPlayerId() {
        return playerId;
    }

    public boolean isForPlayer(UUID candidate) {
        return candidate != null && candidate.equals(playerId);
    }

    public long getEmc() {
        return emc;
    }

    public ItemStack getLearnedStack() {
        return learnedStack == null || learnedStack.isEmpty() ? ItemStack.EMPTY : learnedStack.copy();
    }

    @Override
    public void fromBytes(ByteBuf buffer) {
        playerId = buffer.readBoolean()
            ? new UUID(buffer.readLong(), buffer.readLong())
            : null;
        emc = buffer.readLong();
        learnedStack = buffer.readBoolean() ? ByteBufUtils.readItemStack(buffer) : ItemStack.EMPTY;
    }

    @Override
    public void toBytes(ByteBuf buffer) {
        buffer.writeBoolean(playerId != null);
        if (playerId != null) {
            buffer.writeLong(playerId.getMostSignificantBits());
            buffer.writeLong(playerId.getLeastSignificantBits());
        }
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
            // Keep Minecraft client references out of common networking code.
            if (context != null && context.side == Side.CLIENT) {
                try {
                    Class<?> clientHandler = Class.forName(
                        "com.mikael8367.projectestoragebridge.network.EmcSyncClientHandler",
                        true, EmcSyncMessage.class.getClassLoader()
                    );
                    clientHandler.getMethod("handle", EmcSyncMessage.class).invoke(null, message);
                } catch (ReflectiveOperationException | LinkageError error) {
                    System.err.println("[ProjectE Storage Bridge] Could not dispatch the client EMC sync packet: " + error);
                }
            }
            return null;
        }
    }
}
