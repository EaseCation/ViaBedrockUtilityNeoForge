package org.oryxel.viabedrockutility.material;

import com.google.gson.JsonParser;
import com.mojang.blaze3d.pipeline.BlendFunction;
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

    @Test
    void disableDepthWriteAndAdditiveBlendUseCustomDepthTestedPipelines() {
        String json = """
                {"materials": {"version": "1.0.0",
                  "entity_base": {"variants": [{"skinning_color": {"+defines": ["USE_SKINNING"]}}]},
                  "entity_alphablend:entity_base": {"+states": ["Blending"]},
                  "stealegg_mutation_coat:entity_base": {
                    "+states": ["Blending", "DisableDepthWrite"],
                    "+defines": ["USE_EMISSIVE", "USE_UV_ANIM"],
                    "blendSrc": "SourceAlpha",
                    "blendDst": "One"
                  },
                  "stealegg_guide_beam:entity_base": {
                    "+states": ["Blending", "DisableCulling", "DisableDepthWrite"],
                    "+defines": ["USE_EMISSIVE"],
                    "blendSrc": "SourceAlpha",
                    "blendDst": "OneMinusSrcAlpha"
                  },
                  "emissiveadditive:entity_base": {
                    "+states": ["Blending", "DisableCulling", "DisableDepthWrite"],
                    "blendSrc": "One",
                    "blendDst": "One"
                  },
                  "emissiveadditivealpha:emissiveadditive": {
                    "blendSrc": "SourceAlpha"
                  },
                  "xray_additive:emissiveadditive": {
                    "depthFunc": "Always"
                  }
                }}""";
        Map<String, Material> materials = Material.parse(new HashMap<>(),
                JsonParser.parseString(json).getAsJsonObject());

        // Plain entity_alphablend stays on vanilla RenderTypes for shader pack compatibility.
        Material.MaterialInfo plainBlend = materials.get("entity_alphablend").info().getVariants().get("skinning_color");
        assertFalse(NoDepthEntityMaterials.requiresCustomDepthTestedPipeline(plainBlend));

        // stealegg_mutation_coat: depth-tested, no depth write, culled, SourceAlpha/One (LIGHTNING), no ALPHA_CUTOUT.
        Material.MaterialInfo coat = materials.get("stealegg_mutation_coat").info().getVariants().get("skinning_color");
        assertTrue(NoDepthEntityMaterials.requiresCustomDepthTestedPipeline(coat));
        var coatPipeline = NoDepthEntityMaterials.customPipelineFor(coat);
        assertEquals(DepthTestFunction.LEQUAL_DEPTH_TEST, coatPipeline.getDepthTestFunction());
        assertFalse(coatPipeline.isWriteDepth());
        assertTrue(coatPipeline.isCull());
        assertEquals(BlendFunction.LIGHTNING, coatPipeline.getBlendFunction().orElseThrow());
        assertFalse(coatPipeline.getShaderDefines().values().containsKey("ALPHA_CUTOUT"));
        assertTrue(NoDepthEntityMaterials.owns(coatPipeline));

        // stealegg_guide_beam: depth-tested, no depth write, double-sided, standard translucent, no ALPHA_CUTOUT.
        Material.MaterialInfo beam = materials.get("stealegg_guide_beam").info().getVariants().get("skinning_color");
        assertTrue(NoDepthEntityMaterials.requiresCustomDepthTestedPipeline(beam));
        var beamPipeline = NoDepthEntityMaterials.customPipelineFor(beam);
        assertEquals(DepthTestFunction.LEQUAL_DEPTH_TEST, beamPipeline.getDepthTestFunction());
        assertFalse(beamPipeline.isWriteDepth());
        assertFalse(beamPipeline.isCull());
        assertEquals(BlendFunction.TRANSLUCENT, beamPipeline.getBlendFunction().orElseThrow());
        assertFalse(beamPipeline.getShaderDefines().values().containsKey("ALPHA_CUTOUT"));
        assertTrue(NoDepthEntityMaterials.owns(beamPipeline));

        // emissiveadditive (One/One) and derived emissiveadditivealpha (SourceAlpha/One).
        Material.MaterialInfo additive = materials.get("emissiveadditive").info().getVariants().get("skinning_color");
        var additivePipeline = NoDepthEntityMaterials.customPipelineFor(additive);
        assertEquals(BlendFunction.ADDITIVE, additivePipeline.getBlendFunction().orElseThrow());
        assertFalse(additivePipeline.isWriteDepth());
        assertFalse(additivePipeline.isCull());
        assertFalse(additivePipeline.getShaderDefines().values().containsKey("ALPHA_CUTOUT"));

        Material.MaterialInfo additiveAlpha = materials.get("emissiveadditivealpha").info().getVariants().get("skinning_color");
        var additiveAlphaPipeline = NoDepthEntityMaterials.customPipelineFor(additiveAlpha);
        assertEquals(BlendFunction.LIGHTNING, additiveAlphaPipeline.getBlendFunction().orElseThrow());
        assertFalse(additiveAlphaPipeline.isWriteDepth());

        // Additive x-ray preserves both NO_DEPTH_TEST and ADDITIVE blend.
        Material.MaterialInfo xrayAdditive = materials.get("xray_additive").info().getVariants().get("skinning_color");
        assertTrue(xrayAdditive.ignoresDepth());
        var xrayAdditivePipeline = NoDepthEntityMaterials.customPipelineFor(xrayAdditive);
        assertEquals(DepthTestFunction.NO_DEPTH_TEST, xrayAdditivePipeline.getDepthTestFunction());
        assertFalse(xrayAdditivePipeline.isWriteDepth());
        assertEquals(BlendFunction.ADDITIVE, xrayAdditivePipeline.getBlendFunction().orElseThrow());

        // Overlay pipelines also honor DisableDepthWrite and custom blend factors.
        var coatOverlayPipeline = NoDepthEntityMaterials.overlayPipelineFor(coat);
        assertEquals(DepthTestFunction.LEQUAL_DEPTH_TEST, coatOverlayPipeline.getDepthTestFunction());
        assertFalse(coatOverlayPipeline.isWriteDepth());
        assertEquals(BlendFunction.LIGHTNING, coatOverlayPipeline.getBlendFunction().orElseThrow());
        assertFalse(coatOverlayPipeline.getShaderDefines().values().containsKey("ALPHA_CUTOUT"));
        assertTrue(NoDepthEntityMaterials.owns(coatOverlayPipeline));
    }

    @Test
    void alphaCutoutRulePreservesSoftNoDepthWriteBlends() {
        assertFalse(NoDepthEntityMaterials.usesAlphaCutout(NoDepthEntityMaterials.Surface.OPAQUE, Set.of(), true));
        assertTrue(NoDepthEntityMaterials.usesAlphaCutout(NoDepthEntityMaterials.Surface.ALPHA_TEST, Set.of("ALPHA_TEST"), false));
        assertTrue(NoDepthEntityMaterials.usesAlphaCutout(NoDepthEntityMaterials.Surface.BLEND, Set.of(), true));
        assertFalse(NoDepthEntityMaterials.usesAlphaCutout(NoDepthEntityMaterials.Surface.BLEND, Set.of(), false));
        assertTrue(NoDepthEntityMaterials.usesAlphaCutout(NoDepthEntityMaterials.Surface.BLEND, Set.of("ALPHA_TEST"), false));
    }
}
