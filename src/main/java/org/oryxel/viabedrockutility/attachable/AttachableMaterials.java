package org.oryxel.viabedrockutility.attachable;

import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.client.event.RegisterRenderPipelinesEvent;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Native Bedrock material semantics that cannot be represented by a full-bright light value.
 * This renderer has no knowledge of weapons, action clocks or cosmetic layer priority.
 */
public abstract class AttachableMaterials extends RenderType {
    // Build from the neutral snippet: Iris copies shader mappings along toBuilder(),
    // which would replace this material with its ordinary solid-entity shader.
    private static final RenderPipeline EMISSIVE_ALPHA = RenderPipeline.builder(RenderPipelines.ENTITY_SNIPPET)
            .withSampler("Sampler1")
            .withLocation(ResourceLocation.parse("viabedrockutility:pipeline/entity_emissive_alpha"))
            .withVertexShader(ResourceLocation.parse("viabedrockutility:core/entity_emissive_alpha"))
            .withFragmentShader(ResourceLocation.parse("viabedrockutility:core/entity_emissive_alpha"))
            .withCull(false).build();
    private static final RenderPipeline EMISSIVE_ALPHA_TRANSLUCENT = EMISSIVE_ALPHA.toBuilder()
            .withLocation(ResourceLocation.parse("viabedrockutility:pipeline/entity_emissive_alpha_translucent"))
            .withBlend(BlendFunction.TRANSLUCENT).withDepthWrite(false).build();
    private static final RenderPipeline EMISSIVE_TINT = RenderPipeline.builder(RenderPipelines.ENTITY_SNIPPET)
            .withLocation(ResourceLocation.parse("viabedrockutility:pipeline/entity_emissive_tint"))
            .withVertexShader(ResourceLocation.parse("viabedrockutility:core/entity_emissive_tint"))
            .withFragmentShader(ResourceLocation.parse("viabedrockutility:core/entity_emissive_tint"))
            .withCull(false).build();
    private record Key(ResourceLocation texture, boolean translucent) {}
    private static final Map<Key, RenderType> TYPES = new HashMap<>();
    private static final Map<ResourceLocation, RenderType> TINTED = new HashMap<>();

    private AttachableMaterials() { super("vbu_materials", 0, false, false, () -> {}, () -> {}); }

    public static void registerPipelines(RegisterRenderPipelinesEvent event) {
        event.registerPipeline(EMISSIVE_ALPHA);
        event.registerPipeline(EMISSIVE_ALPHA_TRANSLUCENT);
        event.registerPipeline(EMISSIVE_TINT);
    }

    public static void clear() {
        TYPES.clear();
        TINTED.clear();
        org.oryxel.viabedrockutility.material.NoDepthEntityMaterials.clear();
    }

    public static boolean owns(RenderPipeline pipeline) {
        return pipeline == EMISSIVE_ALPHA || pipeline == EMISSIVE_ALPHA_TRANSLUCENT || pipeline == EMISSIVE_TINT
                || org.oryxel.viabedrockutility.renderer.RigidMeshMaterials.owns(pipeline)
                || org.oryxel.viabedrockutility.material.NoDepthEntityMaterials.owns(pipeline);
    }

    static boolean emissiveAlpha(String material) {
        // 两者都用贴图透明度决定受光多少，entity_emissive 只是不做透明裁剪
        final String name = material.toLowerCase(Locale.ROOT);
        return name.equals("entity_emissive_alpha") || name.equals("entity_emissive");
    }

    public static RenderType emissiveAlpha(ResourceLocation texture, boolean translucent) {
        return TYPES.computeIfAbsent(new Key(texture, translucent), key -> create(
                "vbu_entity_emissive_alpha", 1536, true, translucent,
                translucent ? EMISSIVE_ALPHA_TRANSLUCENT : EMISSIVE_ALPHA,
                CompositeState.builder().setTextureState(new TextureStateShard(texture, false))
                        .setLightmapState(LIGHTMAP).setOverlayState(OVERLAY).createCompositeState(true)));
    }

    /** 发光部分用运行时颜色的 entity_emissive，参数见 {@link AttachableTints.Tint}。 */
    static RenderType emissiveTint(ResourceLocation texture) {
        return TINTED.computeIfAbsent(texture, key -> create(
                "vbu_entity_emissive_tint", 1536, true, false, EMISSIVE_TINT,
                CompositeState.builder().setTextureState(new TextureStateShard(key, false))
                        .setLightmapState(LIGHTMAP).createCompositeState(true)));
    }
}
