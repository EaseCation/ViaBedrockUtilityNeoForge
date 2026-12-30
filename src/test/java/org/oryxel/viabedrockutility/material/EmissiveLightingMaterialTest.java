package org.oryxel.viabedrockutility.material;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.oryxel.viabedrockutility.material.data.Material;
import org.oryxel.viabedrockutility.renderer.EntityBoneMaterialPlanner;

import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 用随包的原版材质表核对：实体实际使用的 skinning_color 变体里，哪些材质的透明度表示受光比例。 */
class EmissiveLightingMaterialTest {

    private static Map<String, Material> vanilla() throws Exception {
        try (Reader reader = new InputStreamReader(Objects.requireNonNull(EmissiveLightingMaterialTest.class
                .getResourceAsStream("/assets/viabedrockutility/vanilla_packs/entity.material")), StandardCharsets.UTF_8)) {
            return Material.parse(new HashMap<>(), JsonParser.parseReader(reader).getAsJsonObject());
        }
    }

    private static boolean lighting(Map<String, Material> materials, String name) {
        return Objects.requireNonNull(EntityBoneMaterialPlanner.effectiveInfo(materials.get(name)), name).alphaIsLighting();
    }

    @Test
    void emissiveAlphaIsLightingEvenThoughTheVariantBlends() throws Exception {
        Map<String, Material> materials = vanilla();
        assertTrue(EntityBoneMaterialPlanner.effectiveInfo(materials.get("entity_emissive")).getStates().contains("Blending"));
        for (String name : new String[]{"entity_emissive", "glow_squid", "blaze_body"}) {
            assertTrue(lighting(materials, name), name);
        }
    }

    @Test
    void otherMaterialsKeepTheirBlending() throws Exception {
        Map<String, Material> materials = vanilla();
        for (String name : new String[]{"entity", "entity_alphatest", "entity_alphablend", "entity_emissive_alpha", "enderman_invisible"}) {
            assertEquals(false, lighting(materials, name), name);
        }
    }

    @Test
    void depthAndBlendOverridesStayOnTheirOwnPipelines() throws Exception {
        Map<String, Material> derived = Material.parse(vanilla(), JsonParser.parseString("""
                {"materials": {"version": "1.0.0",
                  "xray:entity_emissive": {"depthFunc": "Always"},
                  "glow:entity_emissive": {"blendSrc": "One", "blendDst": "One"}}}""").getAsJsonObject());
        assertEquals(false, lighting(derived, "xray"));
        assertEquals(false, lighting(derived, "glow"));
    }
}
