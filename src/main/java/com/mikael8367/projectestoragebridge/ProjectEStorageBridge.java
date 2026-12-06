package com.mikael8367.projectestoragebridge;

import com.mikael8367.projectestoragebridge.block.TileGreenStorageCable;
import com.mikael8367.projectestoragebridge.integration.NetworkTransmutationEvents;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.event.FMLPreInitializationEvent;
import net.minecraftforge.fml.common.registry.GameRegistry;
import org.apache.logging.log4j.Logger;

@Mod(
    modid = ModInfo.MOD_ID,
    name = ModInfo.NAME,
    version = ModInfo.VERSION,
    acceptedMinecraftVersions = ModInfo.MINECRAFT_VERSION,
    dependencies = "required-after:projecte@[1.12.2-PE1.4.1,1.12.2-PE1.4.1];required-after:storagenetwork@[1.12.2-2.0.1,1.12.2-2.0.1]"
)
public class ProjectEStorageBridge {

    @Mod.Instance(ModInfo.MOD_ID)
    public static ProjectEStorageBridge INSTANCE;

    public static Logger LOGGER;

    @Mod.EventHandler
    public void preInit(FMLPreInitializationEvent event) {
        LOGGER = event.getModLog();

        GameRegistry.registerTileEntity(
            TileGreenStorageCable.class,
            new ResourceLocation(ModInfo.MOD_ID, "green_storage_cable")
        );

        MinecraftForge.EVENT_BUS.register(new NetworkTransmutationEvents());
    }

    @Mod.EventHandler
    public void init(FMLInitializationEvent event) {
        // O cabo não abre GUI. A interface usada é somente a Mesa nativa do ProjectE.
    }
}
