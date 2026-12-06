package com.mikael8367.projectestoragebridge.registry;

import com.mikael8367.projectestoragebridge.ModInfo;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.item.Item;
import net.minecraftforge.client.event.ModelRegistryEvent;
import net.minecraftforge.client.model.ModelLoader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.relauncher.Side;

@Mod.EventBusSubscriber(modid = ModInfo.MOD_ID, value = Side.CLIENT)
public final class ClientModelRegistryHandler {

    private ClientModelRegistryHandler() {
    }

    @SubscribeEvent
    public static void registerModels(ModelRegistryEvent event) {
        Item cableItem = Item.getItemFromBlock(ModBlocks.GREEN_STORAGE_CABLE);
        ModelLoader.setCustomModelResourceLocation(
            cableItem,
            0,
            new ModelResourceLocation(ModInfo.MOD_ID + ":green_storage_cable_inventory", "inventory")
        );
    }
}
