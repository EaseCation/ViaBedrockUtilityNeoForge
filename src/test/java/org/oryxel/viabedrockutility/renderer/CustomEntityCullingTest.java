package org.oryxel.viabedrockutility.renderer;

import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.world.entity.Entity;
import org.junit.jupiter.api.Test;
import org.oryxel.viabedrockutility.entity.CustomEntityTicker;
import org.oryxel.viabedrockutility.material.data.Material;

import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

class CustomEntityCullingTest {
    @Test
    void aNoDepthMaterialInTheCurrentModelsDisablesCulling() {
        var models = new ArrayList<CustomEntityRenderer.Model>();
        var renderer = new CustomEntityRenderer<Entity>(mock(CustomEntityTicker.class), models,
                mock(EntityRendererProvider.Context.class));
        var ordinary = Material.MaterialInfo.emptyMaterial();
        models.add(modelWith(ordinary));
        assertTrue(renderer.affectedByCulling(null));

        var noDepth = Material.MaterialInfo.emptyMaterial();
        var skinningColor = Material.MaterialInfo.emptyVariant();
        skinningColor.setDepthFunc("Always");
        noDepth.getVariants().put("skinning_color", skinningColor);
        models.add(modelWith(noDepth));
        assertFalse(renderer.affectedByCulling(null));

        models.removeLast();
        assertTrue(renderer.affectedByCulling(null));
    }

    private static CustomEntityRenderer.Model modelWith(Material.MaterialInfo info) {
        var material = new Material("test", "", info);
        return new CustomEntityRenderer.Model("test", null, null, null, material, null, null, null, null, null);
    }
}
