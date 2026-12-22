package org.oryxel.viabedrockutility.material;

import com.google.gson.JsonParser;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.DepthTestFunction;
import net.neoforged.neoforge.client.stencil.StencilFunction;
import net.neoforged.neoforge.client.stencil.StencilOperation;
import net.neoforged.neoforge.client.stencil.StencilTest;
import org.junit.jupiter.api.Test;
import org.oryxel.viabedrockutility.material.data.Material;
import org.oryxel.viabedrockutility.renderer.EntityBoneMaterialPlanner;
import org.oryxel.viabedrockutility.renderer.EntityBoneMaterialPlanner.BoneMaterialRule;
import org.oryxel.viabedrockutility.renderer.EntityBoneMaterialPlanner.BoneNode;
import org.oryxel.viabedrockutility.renderer.EntityBoneMaterialPlanner.PlannedNamePass;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class StencilMaterialPipelineTest {
    private static final String RIFT_PACK = """
            {
              "materials": {
                "version": "1.0.0",
                "entity": {
                  "+defines": ["USE_OVERLAY"],
                  "variants": [{"skinning_color": {"+defines": ["USE_SKINNING"]}}]
                },
                "ec_rift_mask:entity": {
                  "+states": ["EnableStencilTest", "StencilWrite", "DisableColorWrite", "DisableDepthWrite"],
                  "stencilRef": 1,
                  "stencilReadMask": 255,
                  "stencilWriteMask": "0xff",
                  "frontFace": {
                    "stencilFunc": "Always",
                    "stencilFailOp": "Keep",
                    "stencilDepthFailOp": "Keep",
                    "stencilPassOp": "Replace"
                  },
                  "backFace": {
                    "stencilFunc": "Never",
                    "stencilFailOp": "Keep",
                    "stencilDepthFailOp": "Keep",
                    "stencilPassOp": "Keep"
                  }
                },
                "ec_rift_interior:entity": {
                  "+states": ["EnableStencilTest"],
                  "stencilRef": 1,
                  "stencilReadMask": 255,
                  "stencilWriteMask": 0,
                  "frontFace": {
                    "stencilFunc": "Equal",
                    "stencilFailOp": "Keep",
                    "stencilDepthFailOp": "Keep",
                    "stencilPassOp": "Keep"
                  }
                },
                "ec_rift_double_sided:entity": {
                  "+states": ["DisableCulling", "EnableStencilTest"],
                  "depthFunc": "Greater",
                  "stencilRef": 2,
                  "frontFace": {
                    "stencilFunc": "NotEqual",
                    "stencilFailOp": "Zero",
                    "stencilDepthFailOp": "Incr",
                    "stencilPassOp": "Decr"
                  },
                  "backFace": {
                    "stencilFunc": "Less",
                    "stencilFailOp": "Invert",
                    "stencilDepthFailOp": "IncrWrap",
                    "stencilPassOp": "DecrWrap"
                  }
                },
                "standalone_mask": {
                  "+states": ["EnableStencilTest", "StencilWrite", "DisableColorWrite", "DisableDepthWrite"],
                  "stencilRef": 3,
                  "frontFace": {
                    "stencilFunc": "Always",
                    "stencilPassOp": "Replace"
                  }
                }
              }
            }
            """;

    private static Map<String, Material> parsePack() {
        return Material.parse(new HashMap<>(), JsonParser.parseString(RIFT_PACK).getAsJsonObject());
    }

    @Test
    void parsesRiftMaskAndInteriorStencilFieldsAndInheritsIntoSkinningVariant() {
        Map<String, Material> materials = parsePack();

        Material.MaterialInfo mask = materials.get("ec_rift_mask").info().getVariants().get("skinning_color");
        assertNotNull(mask);
        assertTrue(mask.hasStencilState());
        assertTrue(mask.writesStencil());
        assertTrue(mask.disablesColorWrite());
        assertTrue(mask.disablesDepthWrite());
        assertTrue(mask.cullsBackFaces(), "Back-face culling must default to true when DisableCulling is absent");

        StencilTest maskTest = mask.toStencilTest().orElseThrow();
        assertEquals(1, maskTest.referenceValue());
        assertEquals(0xFF, maskTest.readMask());
        assertEquals(0xFF, maskTest.writeMask());
        assertEquals(StencilFunction.ALWAYS, maskTest.front().compare());
        assertEquals(StencilOperation.KEEP, maskTest.front().fail());
        assertEquals(StencilOperation.KEEP, maskTest.front().depthFail());
        assertEquals(StencilOperation.REPLACE, maskTest.front().pass());
        assertEquals(StencilFunction.NEVER, maskTest.back().compare());
        assertEquals(StencilOperation.KEEP, maskTest.back().pass());

        Material.MaterialInfo interior = materials.get("ec_rift_interior").info().getVariants().get("skinning_color");
        assertNotNull(interior);
        assertTrue(interior.hasStencilState());
        assertFalse(interior.writesStencil(), "Interior read-only stencil material must not write stencil");
        assertFalse(interior.disablesColorWrite());
        assertFalse(interior.disablesDepthWrite());
        assertTrue(interior.cullsBackFaces());

        StencilTest interiorTest = interior.toStencilTest().orElseThrow();
        assertEquals(1, interiorTest.referenceValue());
        assertEquals(0xFF, interiorTest.readMask());
        assertEquals(0x00, interiorTest.writeMask());
        assertEquals(StencilFunction.EQUAL, interiorTest.front().compare());
        assertEquals(StencilFunction.EQUAL, interiorTest.back().compare(), "Missing backFace defaults to frontFace");
    }

    @Test
    void parsesAllStencilFuncsAndOpsAndStandaloneMaterialWithoutSkinningVariant() {
        Map<String, Material> materials = parsePack();
        Material.MaterialInfo dbl = materials.get("ec_rift_double_sided").info().getVariants().get("skinning_color");
        assertFalse(dbl.cullsBackFaces());
        StencilTest st = dbl.toStencilTest().orElseThrow();
        assertEquals(2, st.referenceValue());
        assertEquals(StencilFunction.NOTEQUAL, st.front().compare());
        assertEquals(StencilOperation.ZERO, st.front().fail());
        assertEquals(StencilOperation.INCR, st.front().depthFail());
        assertEquals(StencilOperation.DECR, st.front().pass());
        assertEquals(StencilFunction.LESS, st.back().compare());
        assertEquals(StencilOperation.INVERT, st.back().fail());
        assertEquals(StencilOperation.INCR_WRAP, st.back().depthFail());
        assertEquals(StencilOperation.DECR_WRAP, st.back().pass());

        assertEquals(StencilFunction.LESS, Material.parseStencilFunc("Less"));
        assertEquals(StencilFunction.LEQUAL, Material.parseStencilFunc("LessEqual"));
        assertEquals(StencilFunction.GEQUAL, Material.parseStencilFunc("GreaterEqual"));
        assertEquals(StencilFunction.GREATER, Material.parseStencilFunc("Greater"));
        assertEquals(StencilFunction.ALWAYS, Material.parseStencilFunc("Always"));
        assertEquals(StencilFunction.EQUAL, Material.parseStencilFunc("Equal"));
        assertEquals(StencilFunction.NOTEQUAL, Material.parseStencilFunc("NotEqual"));
        assertEquals(StencilFunction.NEVER, Material.parseStencilFunc("Never"));

        Material standalone = materials.get("standalone_mask");
        Material.MaterialInfo effective = EntityBoneMaterialPlanner.effectiveInfo(standalone);
        assertNotNull(effective);
        assertTrue(effective.writesStencil());
        assertEquals(3, effective.toStencilTest().orElseThrow().referenceValue());
    }

    @Test
    void maskInteriorAndUnmarkPipelinesEnforceExactDepthColorStencilSemantics() {
        Map<String, Material> materials = parsePack();
        Material.MaterialInfo mask = EntityBoneMaterialPlanner.effectiveInfo(materials.get("ec_rift_mask"));
        Material.MaterialInfo interior = EntityBoneMaterialPlanner.effectiveInfo(materials.get("ec_rift_interior"));
        Material.MaterialInfo greater = EntityBoneMaterialPlanner.effectiveInfo(materials.get("ec_rift_double_sided"));

        assertTrue(NoDepthEntityMaterials.requiresCustomDepthTestedPipeline(mask));
        assertTrue(NoDepthEntityMaterials.requiresCustomDepthTestedPipeline(interior));
        assertTrue(NoDepthEntityMaterials.requiresCustomDepthTestedPipeline(greater));

        RenderPipeline maskPipeline = NoDepthEntityMaterials.customPipelineFor(mask);
        assertTrue(NoDepthEntityMaterials.owns(maskPipeline));
        assertTrue(maskPipeline.isCull());
        assertEquals(DepthTestFunction.LEQUAL_DEPTH_TEST, maskPipeline.getDepthTestFunction());
        assertFalse(maskPipeline.isWriteDepth(), "Mask must not write depth so interior geometry draws behind the frame");
        assertFalse(maskPipeline.isWriteColor(), "Mask must disable color writes");
        assertFalse(maskPipeline.isWriteAlpha(), "Mask must disable alpha writes");
        assertEquals(StencilFunction.ALWAYS, maskPipeline.getStencilTest().orElseThrow().front().compare());
        assertEquals(StencilOperation.REPLACE, maskPipeline.getStencilTest().orElseThrow().front().pass());

        RenderPipeline interiorPipeline = NoDepthEntityMaterials.customPipelineFor(interior);
        assertTrue(NoDepthEntityMaterials.owns(interiorPipeline));
        assertTrue(interiorPipeline.isCull());
        assertEquals(DepthTestFunction.LEQUAL_DEPTH_TEST, interiorPipeline.getDepthTestFunction());
        assertTrue(interiorPipeline.isWriteDepth(), "Interior must write depth for true 3D pillar/stairs occlusion");
        assertTrue(interiorPipeline.isWriteColor());
        assertEquals(StencilFunction.EQUAL, interiorPipeline.getStencilTest().orElseThrow().front().compare());
        assertEquals(0x00, interiorPipeline.getStencilTest().orElseThrow().writeMask());

        RenderPipeline unmarkPipeline = NoDepthEntityMaterials.stencilUnmarkPipelineFor(mask);
        assertTrue(NoDepthEntityMaterials.owns(unmarkPipeline));
        assertEquals(DepthTestFunction.NO_DEPTH_TEST, unmarkPipeline.getDepthTestFunction());
        assertFalse(unmarkPipeline.isWriteDepth());
        assertFalse(unmarkPipeline.isWriteColor());
        assertEquals(StencilFunction.EQUAL, unmarkPipeline.getStencilTest().orElseThrow().front().compare());
        assertEquals(StencilOperation.ZERO, unmarkPipeline.getStencilTest().orElseThrow().front().pass());
        assertEquals(1, unmarkPipeline.getStencilTest().orElseThrow().referenceValue());

        RenderPipeline greaterPipeline = NoDepthEntityMaterials.customPipelineFor(greater);
        assertEquals(DepthTestFunction.GREATER_DEPTH_TEST, greaterPipeline.getDepthTestFunction());
        assertFalse(greaterPipeline.isCull());
    }

    @Test
    void restoreStateAlwaysReenablesColorDepthAndFullStencilWriteMask() {
        var s = StencilStateGuard.DEFAULT_STATE;
        assertFalse(s.stencilTestEnabled());
        assertEquals(0xFF, s.stencilWriteMask(), "Full 0xFF write mask is required so frame glClear resets stencil");
        assertEquals(StencilFunction.ALWAYS, s.stencilFunc());
        assertEquals(0, s.stencilRef());
        assertEquals(0xFF, s.stencilReadMask());
        assertEquals(StencilOperation.KEEP, s.failOp());
        assertEquals(StencilOperation.KEEP, s.depthFailOp());
        assertEquals(StencilOperation.KEEP, s.passOp());
        assertTrue(s.writeColor());
        assertTrue(s.writeAlpha());
        assertTrue(s.writeDepth());
    }

    @Test
    void boneMaterialPlannerOrdersMaskBeforeInteriorAndInheritsChildBonesAndFiltersShadow() {
        Map<String, Material> materials = parsePack();
        List<BoneMaterialRule> rules = List.of(
                new BoneMaterialRule("*", materials.get("entity")),
                new BoneMaterialRule("window_mask", materials.get("ec_rift_mask")),
                new BoneMaterialRule("interior_diorama", materials.get("ec_rift_interior"))
        );

        BoneNode root = new BoneNode("root", List.of(
                new BoneNode("arch_frame"),
                new BoneNode("window_mask"),
                new BoneNode("interior_diorama", List.of(
                        new BoneNode("pillar_left"),
                        new BoneNode("stairs"),
                        new BoneNode("altar_crystal")
                ))
        ));

        List<PlannedNamePass> mainPasses = EntityBoneMaterialPlanner.planNamePasses(rules, root, false);
        assertEquals(3, mainPasses.size());
        assertEquals("entity", mainPasses.get(0).materialId());
        assertEquals(List.of("root", "arch_frame"), mainPasses.get(0).boneNames());
        assertFalse(mainPasses.get(0).hasStencil());

        assertEquals("ec_rift_mask", mainPasses.get(1).materialId());
        assertEquals(List.of("window_mask"), mainPasses.get(1).boneNames());
        assertTrue(mainPasses.get(1).hasStencil());
        assertTrue(mainPasses.get(1).writesStencil());

        assertEquals("ec_rift_interior", mainPasses.get(2).materialId());
        assertEquals(List.of("interior_diorama", "pillar_left", "stairs", "altar_crystal"),
                mainPasses.get(2).boneNames());
        assertTrue(mainPasses.get(2).hasStencil());
        assertFalse(mainPasses.get(2).writesStencil());

        List<PlannedNamePass> shadowPasses = EntityBoneMaterialPlanner.planNamePasses(rules, root, true);
        assertEquals(1, shadowPasses.size());
        assertEquals("entity", shadowPasses.get(0).materialId());
        assertTrue(EntityBoneMaterialPlanner.hasStencilOrMaskRule(rules));
    }
}
