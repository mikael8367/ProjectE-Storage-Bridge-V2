package com.mikael8367.projectestoragebridge;

import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.event.FMLPreInitializationEvent;

@Mod(
    modid = ModInfo.MOD_ID,
    name = ModInfo.NAME,
    version = ModInfo.VERSION,
    acceptedMinecraftVersions = ModInfo.MINECRAFT_VERSION
)
public class ProjectEStorageBridge {

    @Mod.Instance(ModInfo.MOD_ID)
    public static ProjectEStorageBridge INSTANCE;

    @Mod.EventHandler
    public void preInit(FMLPreInitializationEvent event) {
        // Registro dos componentes do mod será adicionado nas próximas etapas.
    }

    @Mod.EventHandler
    public void init(FMLInitializationEvent event) {
        // Integração do cabo não faz parte desta base inicial.
    }
}
