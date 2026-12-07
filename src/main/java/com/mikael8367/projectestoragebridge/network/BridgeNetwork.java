package com.mikael8367.projectestoragebridge.network;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraftforge.fml.common.network.NetworkRegistry;
import net.minecraftforge.fml.common.network.simpleimpl.SimpleNetworkWrapper;
import net.minecraftforge.fml.relauncher.Side;

/** Small S2C channel for state updates that do not require a full ProjectE sync. */
public final class BridgeNetwork {

    private static final SimpleNetworkWrapper CHANNEL =
        NetworkRegistry.INSTANCE.newSimpleChannel("projecte_bridge");
    private static boolean registered;

    private BridgeNetwork() {
    }

    public static synchronized void register() {
        if (registered) {
            return;
        }
        CHANNEL.registerMessage(EmcSyncMessage.Handler.class, EmcSyncMessage.class, 0, Side.CLIENT);
        registered = true;
    }

    public static void syncPlayerState(EntityPlayerMP player, long emc, ItemStack learnedStack) {
        if (player != null) {
            CHANNEL.sendTo(new EmcSyncMessage(emc, learnedStack, player.getUniqueID()), player);
        }
    }
}
