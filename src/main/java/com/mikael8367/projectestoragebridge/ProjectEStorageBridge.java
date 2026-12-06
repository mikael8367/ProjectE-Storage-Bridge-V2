package com.mikael8367.projectestoragebridge;

import com.mikael8367.projectestoragebridge.block.TileGreenStorageCable;
import com.mikael8367.projectestoragebridge.integration.NetworkTransmutationEvents;
import com.mikael8367.projectestoragebridge.network.BridgeNetwork;
import com.mikael8367.projectestoragebridge.registry.ModBlocks;
import moze_intel.projecte.api.ProjectEAPI;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.event.FMLPreInitializationEvent;
import net.minecraftforge.fml.common.event.FMLServerStartingEvent;
import net.minecraftforge.fml.common.registry.GameRegistry;
import com.mikael8367.projectestoragebridge.command.SafeModeDiagnosticCommand;
import org.apache.logging.log4j.Logger;

@Mod(
    modid = ModInfo.MOD_ID,
    name = ModInfo.NAME,
    version = ModInfo.VERSION,
    acceptedMinecraftVersions = ModInfo.MINECRAFT_VERSION,
    dependencies = "required-after:projecte@[1.12.2-PE1.4.1];required-after:storagenetwork@[2.0.1]"
)
public class ProjectEStorageBridge {

    private static final int GREEN_STORAGE_CABLE_EMC = 1168;

    @Mod.Instance(ModInfo.MOD_ID)
    public static ProjectEStorageBridge INSTANCE;

    public static Logger LOGGER;
    private NetworkTransmutationEvents transmutationEvents;

    @Mod.EventHandler
    public void preInit(FMLPreInitializationEvent event) {
        LOGGER = event.getModLog();
        BridgeNetwork.register();

        GameRegistry.registerTileEntity(
            TileGreenStorageCable.class,
            new ResourceLocation(ModInfo.MOD_ID, "green_storage_cable")
        );

        // Register the temporary knowledge lifecycle used by the native ProjectE table.
        // Manual SSN deposits promote newly learned entries so table-close cleanup
        // cannot erase knowledge that was paid for with EMC conversion.
        transmutationEvents = new NetworkTransmutationEvents();
        MinecraftForge.EVENT_BUS.register(transmutationEvents);
    }

    @Mod.EventHandler
    public void serverStarting(FMLServerStartingEvent event) {
        event.registerServerCommand(new SafeModeDiagnosticCommand());
    }

    @Mod.EventHandler
    public void init(FMLInitializationEvent event) {
        // O cabo não abre GUI. A interface usada é somente a Mesa nativa do ProjectE.
        // EMC = 4 iron ingots (4 * 256) + 2 redstone (2 * 64) + 1 green dye (16).
        Item cableItem = Item.getItemFromBlock(ModBlocks.GREEN_STORAGE_CABLE);
        if (cableItem == Items.AIR) {
            LOGGER.error("Não foi possível registrar o EMC do cabo: ItemBlock não encontrado.");
            return;
        }

        if (ProjectEAPI.getEMCProxy() == null) {
            LOGGER.error("Não foi possível registrar o EMC do cabo: API do ProjectE indisponível.");
            return;
        }

        ProjectEAPI.getEMCProxy().registerCustomEMC(new ItemStack(cableItem), GREEN_STORAGE_CABLE_EMC);
        LOGGER.info("EMC do cabo verde registrado: {}.", GREEN_STORAGE_CABLE_EMC);
    }
}
