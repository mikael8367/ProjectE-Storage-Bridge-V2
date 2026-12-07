package com.mikael8367.projectestoragebridge.integration;

import com.mikael8367.projectestoragebridge.coremod.ProjectEStorageBridgeLoadingPlugin;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Regression tests for the selectively enabled virtual-stock integration. */
public class FailClosedSafetyTest {

    @Test
    public void transformerIsRegisteredForVirtualStock() {
        assertEquals(
            "com.mikael8367.projectestoragebridge.coremod.InsertMessageTransformer",
            new ProjectEStorageBridgeLoadingPlugin().getASMTransformerClass()[0]
        );
    }

    @Test
    public void virtualStockAndGuardedManualConversionAreEnabled() {
        assertTrue(VirtualKnowledgeNetworkHooks.VIRTUAL_KNOWLEDGE_HOOKS_ENABLED);
        assertTrue(ManualNetworkEmcHooks.CONVERSION_HOOKS_ENABLED);
    }

    @Test
    public void virtualStockIsScopedToBridgeCableNetworks() throws Exception {
        String source = new String(Files.readAllBytes(Paths.get(
            "src/main/java/com/mikael8367/projectestoragebridge/integration/VirtualKnowledgeNetworkHooks.java")),
            StandardCharsets.UTF_8);
        assertTrue(source.contains("TileGreenStorageCable.networkContainsBridgeCable(master)"));
        assertTrue(source.contains("VirtualEmcDebit.execute(debitPlan, totalCost)"));
        assertFalse(source.contains("transmutation.removeEmc(totalCost)"));
    }

    @Test
    public void buildDeclaresForgeCoremodManifestAttributes() throws Exception {
        String gradle = new String(Files.readAllBytes(Paths.get("build.gradle")), StandardCharsets.UTF_8);
        assertTrue(gradle.contains("FMLCorePlugin"));
        assertTrue(gradle.contains("FMLCorePluginContainsFMLMod"));
        assertTrue(gradle.contains("ForceLoadAsMod"));
    }

    @Test
    public void manualConversionHookIsEnabledInSource() throws Exception {
        String source = new String(Files.readAllBytes(Paths.get(
            "src/main/java/com/mikael8367/projectestoragebridge/integration/ManualNetworkEmcHooks.java")),
            StandardCharsets.UTF_8);
        assertTrue(source.contains("CONVERSION_HOOKS_ENABLED = true"));
    }

    @Test
    public void manualConversionRejectsUntrustedProjectEProvidersBeforeCredit() throws Exception {
        String source = new String(Files.readAllBytes(Paths.get(
            "src/main/java/com/mikael8367/projectestoragebridge/integration/ManualNetworkEmcHooks.java")),
            StandardCharsets.UTF_8);
        int guard = source.indexOf("!VirtualKnowledgeNetworkHooks.isTrustedProjectEDefaultProvider(provider)");
        int conversion = source.indexOf("return convertDirectlyToEmc(", guard);
        assertTrue("manual conversion must verify the pinned ProjectE provider", guard >= 0);
        assertTrue("provider verification must happen before EMC conversion", conversion > guard);
    }

    @Test
    public void virtualTemplateSafetyRejectsExternalEmcCallbacks() throws Exception {
        String source = new String(Files.readAllBytes(Paths.get(
            "src/main/java/com/mikael8367/projectestoragebridge/integration/VirtualKnowledgeNetworkHooks.java")),
            StandardCharsets.UTF_8);
        assertTrue(source.contains("stack.getItem() instanceof IItemEmc"));
    }

    @Test
    public void transmutationKnowledgeEventsAreRegistered() throws Exception {
        String source = new String(Files.readAllBytes(Paths.get(
            "src/main/java/com/mikael8367/projectestoragebridge/ProjectEStorageBridge.java")),
            StandardCharsets.UTF_8);
        assertTrue(source.contains("new NetworkTransmutationEvents()"));
        assertTrue(source.contains("MinecraftForge.EVENT_BUS.register(transmutationEvents)"));
    }
}
