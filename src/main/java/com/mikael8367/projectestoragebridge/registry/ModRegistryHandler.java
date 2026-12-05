package com.mikael8367.projectestoragebridge.registry;

import com.mikael8367.projectestoragebridge.ModInfo;
import net.minecraft.item.ItemBlock;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

@Mod.EventBusSubscriber(modid = ModInfo.MOD_ID)
public final class ModRegistryHandler {

    private ModRegistryHandler() {
    }

    @SubscribeEvent
    public static void registerBlocks(RegistryEvent.Register<net.minecraft.block.Block> event) {
        ModBlocks.GREEN_STORAGE_CABLE.setRegistryName(ModInfo.MOD_ID, "green_storage_cable");
        event.getRegistry().register(ModBlocks.GREEN_STORAGE_CABLE);
    }

    @SubscribeEvent
    public static void registerItems(RegistryEvent.Register<net.minecraft.item.Item> event) {
        ItemBlock itemBlock = new ItemBlock(ModBlocks.GREEN_STORAGE_CABLE);
        itemBlock.setRegistryName(ModInfo.MOD_ID, "green_storage_cable");
        event.getRegistry().register(itemBlock);
    }
}
