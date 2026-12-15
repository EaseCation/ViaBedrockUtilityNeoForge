package org.oryxel.viabedrockutility.renderer;

import net.easecation.bedrockmotion.pack.content.Content;
import org.cube.converter.data.bedrock.controller.BedrockRenderController;
import org.junit.jupiter.api.Test;
import org.oryxel.viabedrockutility.material.data.Material;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CustomEntityLayerOrderTest {
    @Test
    void opaqueBodyBeforeMutationCoatMustDrawImmediately() {
        CustomEntityRenderer.Model body = model("body", opaqueMaterial(), null, null);
        CustomEntityRenderer.Model coat = model("coat", coatMaterial(), null, null);

        assertEquals(-1, CustomEntityRenderer.lastImmediateLayerIndex(List.of(body), Map.of()));
        assertEquals(1, CustomEntityRenderer.lastImmediateLayerIndex(List.of(body, coat), Map.of()));
        assertFalse(CustomEntityRenderer.requiresImmediateDraw(body, Map.of()));
        assertTrue(CustomEntityRenderer.requiresImmediateDraw(coat, Map.of()));
    }

    @Test
    void emissiveLayerBetweenOverlayBodyAndMutationCoatMustDrawImmediately() {
        RenderControllerOverlay overlay = loadSampleOverlay();
        RenderControllerUvAnim uvAnim = RenderControllerUvAnim.create(new BedrockRenderController(
                "controller.render.test_coat", Map.of(), "Geometry.coat",
                List.of("Texture.coat"), List.of(), List.of(), List.of(), Map.of(), Map.of(),
                true, 1.0F, new BedrockRenderController.UvAnim("0.1", "0.1", "1.0", "1.0")));

        CustomEntityRenderer.Model body = model("body", opaqueMaterial(), null, overlay);
        CustomEntityRenderer.Model emissive = model("emissive", opaqueMaterial(), null, null);
        CustomEntityRenderer.Model coat = model("coat", coatMaterial(), uvAnim, null);

        // Mutated entity: [body(overlay), emissive(opaque), coat(blending+uvAnim)] -> last immediate is 2,
        // so emissive at index 1 cannot be deferred past coat at index 2.
        assertEquals(2, CustomEntityRenderer.lastImmediateLayerIndex(List.of(body, emissive, coat), Map.of()));

        // Unmutated entity: [body(overlay), emissive(opaque)] -> last immediate is 0,
        // so emissive at index 1 can still use FrozenMeshDrawQueue after body at index 0.
        assertEquals(0, CustomEntityRenderer.lastImmediateLayerIndex(List.of(body, emissive), Map.of()));
    }

    @Test
    void frozenFailureOnLaterLayerPreventsDeferringEarlierLayer() {
        CustomEntityRenderer.Model body = model("body", opaqueMaterial(), null, null);
        CustomEntityRenderer.Model detail = model("detail", opaqueMaterial(), null, null);

        assertEquals(-1, CustomEntityRenderer.lastImmediateLayerIndex(List.of(body, detail), Map.of()));
        assertEquals(1, CustomEntityRenderer.lastImmediateLayerIndex(
                List.of(body, detail), Map.of(detail, "too_small")));
    }

    private static Material.MaterialInfo opaqueMaterial() {
        Material.MaterialInfo info = Material.MaterialInfo.emptyMaterial();
        Material.MaterialInfo.Variant variant = Material.MaterialInfo.emptyVariant();
        variant.getDefines().add("ALPHA_TEST");
        variant.getStates().add("DisableCulling");
        info.getVariants().put("skinning_color", variant);
        return info;
    }

    private static Material.MaterialInfo coatMaterial() {
        Material.MaterialInfo info = Material.MaterialInfo.emptyMaterial();
        Material.MaterialInfo.Variant variant = Material.MaterialInfo.emptyVariant();
        variant.getStates().add("Blending");
        variant.getStates().add("DisableDepthWrite");
        variant.setBlendSrc("SourceAlpha");
        variant.setBlendDst("One");
        info.getVariants().put("skinning_color", variant);
        return info;
    }

    private static RenderControllerOverlay loadSampleOverlay() {
        Content pack = new Content();
        pack.put("render_controllers/test.json", """
                {"format_version":"1.10.0","render_controllers":{
                  "controller.render.test_body":{
                    "overlay_color":{"r":"0.8","g":"0.9","b":"1.0","a":"0.34"}
                  }
                }}
                """.getBytes(StandardCharsets.UTF_8));
        return RenderControllerOverlay.load(List.of(pack)).get("controller.render.test_body");
    }

    private static CustomEntityRenderer.Model model(String key, Material.MaterialInfo info,
                                                    RenderControllerUvAnim uvAnim,
                                                    RenderControllerOverlay overlay) {
        return new CustomEntityRenderer.Model(
                key, null, null, null, new Material(key, "", info), null, null, null, uvAnim, overlay);
    }
}
