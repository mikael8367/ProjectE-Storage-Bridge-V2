package com.mikael8367.projectestoragebridge.integration;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mikael8367.projectestoragebridge.ModInfo;
import com.mikael8367.projectestoragebridge.ProjectEStorageBridge;
import com.mikael8367.projectestoragebridge.coremod.ProjectEStorageBridgeLoadingPlugin;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.versioning.ArtifactVersion;
import net.minecraftforge.fml.common.versioning.DependencyParser;
import net.minecraftforge.fml.relauncher.Side;
import org.junit.Test;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.fail;

/** Regression tests for the deliberately inert, fail-closed integration state. */
public class FailClosedSafetyTest {

    @Test
    public void transformerIsNotRegistered() {
        assertEquals(0, new ProjectEStorageBridgeLoadingPlugin().getASMTransformerClass().length);
    }

    @Test
    public void allKnowledgeAndConversionHooksAreDisabled() {
        assertFalse(ManualNetworkEmcHooks.CONVERSION_HOOKS_ENABLED);
        assertFalse(VirtualKnowledgeNetworkHooks.VIRTUAL_KNOWLEDGE_HOOKS_ENABLED);
    }

    @Test
    public void preInitDoesNotRegisterKnowledgeEventListener() throws Exception {
        String source = new String(Files.readAllBytes(Paths.get(
            "src/main/java/com/mikael8367/projectestoragebridge/ProjectEStorageBridge.java")),
            StandardCharsets.UTF_8);
        assertFalse(source.contains("MinecraftForge.EVENT_BUS.register"));
        assertFalse(source.contains("new NetworkTransmutationEvents"));
    }

    @Test
    public void forgeDependencyAnnotationParsesAndRequiresBothMods() {
        Mod mod = ProjectEStorageBridge.class.getAnnotation(Mod.class);
        assertNotNull("Forge @Mod annotation must be present", mod);
        DependencyParser.DependencyInfo parsed = new DependencyParser(ModInfo.MOD_ID, Side.CLIENT)
            .parseDependencies(mod.dependencies());
        assertEquals(2, parsed.requirements.size());
        assertEquals(2, parsed.dependencies.size());
        assertContainsLabel(parsed.requirements, "projecte");
        assertContainsLabel(parsed.requirements, "storagenetwork");
    }

    @Test
    public void mcmodInfoIsValidJsonWithoutUnsupportedDependencyObjects() throws Exception {
        try (InputStream stream = getClass().getResourceAsStream("/mcmod.info")) {
            assertNotNull("mcmod.info must be on the test classpath", stream);
            try (InputStreamReader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                JsonArray metadata = new JsonParser().parse(reader).getAsJsonArray();
                assertEquals(1, metadata.size());
                JsonObject modMetadata = metadata.get(0).getAsJsonObject();
                assertEquals("projectestoragebridge", modMetadata.get("modid").getAsString());
                assertFalse(modMetadata.has("dependencies"));
            }
        }
    }

    @Test
    public void buildDoesNotDeclareCoremodManifestAttributes() throws Exception {
        String gradle = new String(Files.readAllBytes(Paths.get("build.gradle")), StandardCharsets.UTF_8);
        assertFalse(gradle.contains("FMLCorePlugin\""));
        assertFalse(gradle.contains("FMLCorePluginContainsFMLMod"));
        assertFalse(gradle.contains("ForceLoadAsMod"));
    }

    private static void assertContainsLabel(Set<ArtifactVersion> versions, String expectedLabel) {
        for (ArtifactVersion version : versions) {
            if (expectedLabel.equals(version.getLabel())) {
                return;
            }
        }
        fail("Missing required Forge dependency " + expectedLabel);
    }
}
