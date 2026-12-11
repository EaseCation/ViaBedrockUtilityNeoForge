package org.oryxel.viabedrockutility.material;

import com.google.gson.JsonParser;
import com.mojang.blaze3d.platform.DepthTestFunction;
import org.junit.jupiter.api.Test;
import org.oryxel.viabedrockutility.material.data.Material;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.zip.ZipFile;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class NoDepthEntityMaterialsTest {
    private static final String PACK = """
            {"materials": {"version": "1.0.0",
              "base_blend": {"+states": ["Blending", "DisableCulling"],
                             "variants": [{"skinning_color": {"+defines": ["USE_SKINNING"]}}]},
              "xray:base_blend": {"depthFunc": "Always"},
              "xray_state:base_blend": {"+states": ["DisableDepthTest"]},
              "plain:base_blend": {"depthFunc": "LessEqual"}
            }}""";

    private static Map<String, Material> parse() {
        return Material.parse(new HashMap<>(), JsonParser.parseString(PACK).getAsJsonObject());
    }

    @Test
    void depthFuncAlwaysAndDisableDepthTestIgnoreDepth() {
        Map<String, Material> materials = parse();
        assertTrue(materials.get("xray").info().ignoresDepth());
        assertTrue(materials.get("xray_state").info().ignoresDepth());
        assertFalse(materials.get("plain").info().ignoresDepth());
        assertFalse(materials.get("base_blend").info().ignoresDepth());
    }

    @Test
    void variantsInheritTheParentDepthMode() {
        // The renderer draws through the skinning_color variant, so it must carry the depth mode.
        Material xray = parse().get("xray");
        assertTrue(xray.info().getVariants().get("skinning_color").ignoresDepth());
    }

    @Test
    void surfaceFollowsTheSameSplitAsDepthTestedMaterials() {
        assertEquals(NoDepthEntityMaterials.Surface.BLEND,
                NoDepthEntityMaterials.surface(Set.of("Blending"), Set.of("ALPHA_TEST")));
        assertEquals(NoDepthEntityMaterials.Surface.ALPHA_TEST,
                NoDepthEntityMaterials.surface(Set.of(), Set.of("ALPHA_TEST")));
        assertEquals(NoDepthEntityMaterials.Surface.OPAQUE,
                NoDepthEntityMaterials.surface(Set.of(), Set.of()));
    }

    @Test
    void pipelinesSkipDepthTestAndDepthWrite() {
        for (NoDepthEntityMaterials.Surface surface : NoDepthEntityMaterials.Surface.values()) {
            for (boolean cull : new boolean[]{true, false}) {
                var pipeline = NoDepthEntityMaterials.pipelineFor(surface, cull);
                assertEquals(DepthTestFunction.NO_DEPTH_TEST, pipeline.getDepthTestFunction());
                assertFalse(pipeline.isWriteDepth());
                assertEquals(cull, pipeline.isCull());
                assertEquals(surface == NoDepthEntityMaterials.Surface.BLEND, pipeline.getBlendFunction().isPresent());
                assertTrue(NoDepthEntityMaterials.owns(pipeline));
            }
        }
        assertEquals(6, NoDepthEntityMaterials.pipelines().size());
    }

    @Test
    void deployedHubXrayMaterialsResolveToNoDepthPipelines() throws Exception {
        // easecation:block_highlight (ec_gaming) draws with this ec_hub material.
        Path hub = Path.of(System.getProperty("vbu.workspaceRoot"),
                "ec-deploy-assets", "resource-packs", "CodeFunCore", "ec_hub.zip");
        assumeTrue(Files.isRegularFile(hub), "deploy assets not checked out");
        String json;
        try (ZipFile zip = new ZipFile(hub.toFile())) {
            json = new String(zip.getInputStream(zip.getEntry("materials/entity.material")).readAllBytes());
        }
        if (VanillaMaterials.NAME_TO_MATERIAL.isEmpty()) VanillaMaterials.init();
        Map<String, Material> materials = Material.parse(VanillaMaterials.NAME_TO_MATERIAL,
                JsonParser.parseString(json).getAsJsonObject());
        for (String name : new String[]{"entity_alphablendemissive_noculling_always_depth"}) {
            Material.MaterialInfo variant = materials.get(name).info().getVariants().get("skinning_color");
            assertNotNull(variant, name);
            assertTrue(variant.ignoresDepth(), name);
            assertEquals(NoDepthEntityMaterials.Surface.BLEND,
                    NoDepthEntityMaterials.surface(variant.getStates(), variant.getDefines()), name);
        }
        assertFalse(materials.get("entity_no_fancy").info().getVariants().get("skinning_color").ignoresDepth());
    }
}
