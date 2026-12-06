package com.mikael8367.projectestoragebridge.block;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.renderer.block.model.ModelRotation;
import net.minecraft.util.EnumFacing;
import org.junit.Test;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class GreenCableModelResourceTest {
    private static final Path ASSETS = Paths.get("src/main/resources/assets/projectestoragebridge");

    @Test
    public void multipartReferencesExistingModelsAndTexturesAndCorrectFacing() throws IOException {
        JsonObject blockstate = readJson("blockstates/green_storage_cable.json");
        JsonArray multipart = blockstate.getAsJsonArray("multipart");
        assertEquals("one core plus six optional arms", 7, multipart.size());
        assertFalse("core must always render", multipart.get(0).getAsJsonObject().has("when"));

        Map<String, String> expectedRotation = new HashMap<String, String>();
        expectedRotation.put("down", "x=270");
        expectedRotation.put("up", "x=90");
        expectedRotation.put("north", "y=180");
        expectedRotation.put("south", "");
        expectedRotation.put("west", "y=90");
        expectedRotation.put("east", "y=270");

        java.util.Set<String> seenFacings = new java.util.HashSet<String>();
        for (int i = 1; i < multipart.size(); i++) {
            JsonObject part = multipart.get(i).getAsJsonObject();
            JsonObject when = part.getAsJsonObject("when");
            assertEquals("each arm must test exactly one side", 1, when.entrySet().size());
            Map.Entry<String, JsonElement> condition = when.entrySet().iterator().next();
            String facing = condition.getKey();
            assertTrue("unexpected facing " + facing, expectedRotation.containsKey(facing));
            assertTrue("duplicate multipart condition for " + facing, seenFacings.add(facing));
            assertEquals("multipart conditions must use string true", "true", condition.getValue().getAsString());

            JsonObject apply = part.getAsJsonObject("apply");
            assertFalse("arm rotation must use at most one axis", apply.has("x") && apply.has("y"));
            String modelId = apply.get("model").getAsString();
            assertEquals("all optional arms must share the arm model",
                "projectestoragebridge:green_storage_cable_arm", modelId);
            String rotation = apply.has("x") ? "x=" + apply.get("x").getAsInt()
                : apply.has("y") ? "y=" + apply.get("y").getAsInt() : "";
            assertEquals("arm direction mismatch for " + facing, expectedRotation.get(facing), rotation);
            int x = apply.has("x") ? apply.get("x").getAsInt() : 0;
            int y = apply.has("y") ? apply.get("y").getAsInt() : 0;
            EnumFacing vanillaRotatedFacing = ModelRotation.getModelRotation(x, y).rotate(EnumFacing.SOUTH);
            assertEquals("vanilla ModelRotation must turn the south-facing arm toward " + facing,
                EnumFacing.valueOf(facing.toUpperCase(java.util.Locale.ROOT)), vanillaRotatedFacing);
            assertModelAndTexturesExist(modelId);
        }
        assertEquals("multipart must cover all six directions", expectedRotation.keySet(), seenFacings);
        assertModelAndTexturesExist(multipart.get(0).getAsJsonObject().getAsJsonObject("apply")
            .get("model").getAsString());
    }

    @Test
    public void itemUsesSeparateNonMultipartInventoryModel() throws IOException {
        JsonObject item = readJson("models/item/green_storage_cable_inventory.json");
        assertEquals("projectestoragebridge:block/green_storage_cable", item.get("parent").getAsString());
        String registrySource = new String(Files.readAllBytes(Paths.get(
            "src/main/java/com/mikael8367/projectestoragebridge/registry/ClientModelRegistryHandler.java")),
            StandardCharsets.UTF_8);
        assertTrue("item registration must not point at the multipart blockstate",
            registrySource.contains("green_storage_cable_inventory"));
    }

    private static void assertModelAndTexturesExist(String modelId) throws IOException {
        String[] modelLocation = modelId.split(":", 2);
        assertEquals("model id must specify a namespace", 2, modelLocation.length);
        assertFalse("blockstate model id must omit Forge's implicit block/ prefix",
            modelLocation[1].startsWith("block/"));
        Path modelPath = Paths.get("src/main/resources/assets", modelLocation[0], "models", "block",
            modelLocation[1] + ".json");
        assertTrue("missing model " + modelPath, Files.isRegularFile(modelPath));

        JsonObject model = readJson(modelPath);
        JsonObject textures = model.getAsJsonObject("textures");
        assertTrue("model has no texture bindings: " + modelPath, textures != null && !textures.entrySet().isEmpty());
        for (Map.Entry<String, JsonElement> entry : textures.entrySet()) {
            String textureId = entry.getValue().getAsString();
            if (textureId.startsWith("#")) {
                continue;
            }
            String[] textureLocation = textureId.split(":", 2);
            assertEquals("texture id must specify a namespace", 2, textureLocation.length);
            Path texturePath = Paths.get("src/main/resources/assets", textureLocation[0], "textures",
                textureLocation[1] + ".png");
            assertTrue("missing texture " + texturePath, Files.isRegularFile(texturePath));
        }
    }

    private static JsonObject readJson(String relativePath) throws IOException {
        return readJson(ASSETS.resolve(relativePath));
    }

    private static JsonObject readJson(Path path) throws IOException {
        try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            return new JsonParser().parse(reader).getAsJsonObject();
        }
    }
}
