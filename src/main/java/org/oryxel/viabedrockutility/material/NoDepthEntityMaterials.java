package org.oryxel.viabedrockutility.material;

import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.DepthTestFunction;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.client.event.RegisterRenderPipelinesEvent;
import org.oryxel.viabedrockutility.material.data.Material;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Bedrock entity materials that ignore the depth buffer ({@code "depthFunc": "Always"} or the
 * {@code DisableDepthTest} state): drawn through terrain and other entities, without writing depth.
 *
 * <p>Same pixel semantics as the vanilla entity pipelines that {@code Material.MaterialInfo#build}
 * otherwise picks (entity shader, ALPHA_CUTOUT 0.1 for blended/alpha-tested surfaces); only the
 * depth test, depth write and cull state differ. Built from the neutral entity snippet so Iris does
 * not copy a vanilla pipeline's shader mapping onto it.
 */
public abstract class NoDepthEntityMaterials extends RenderType {
    /** How the surface is composited; mirrors the vanilla choice made for depth-tested materials. */
    public enum Surface { BLEND, ALPHA_TEST, OPAQUE }

    private record Key(Surface surface, boolean cull) {}
    private record TypeKey(ResourceLocation texture, Surface surface, boolean cull) {}

    private record OverlayKey(Surface surface, boolean cull, boolean depth, boolean writeDepth) {}
    private record OverlayTypeKey(ResourceLocation texture, OverlayKey material) {}

    private static final Map<OverlayKey, RenderPipeline> OVERLAY_PIPELINES = new HashMap<>();
    private static final Map<OverlayTypeKey, RenderType> OVERLAY_TYPES = new HashMap<>();
    private static final Map<Key, RenderPipeline> PIPELINES = new HashMap<>();
    private static final Map<TypeKey, RenderType> TYPES = new HashMap<>();

    static {
        for (Surface surface : Surface.values()) {
            for (boolean cull : new boolean[]{true, false}) {
                PIPELINES.put(new Key(surface, cull), pipeline(surface, cull));
            }
        }
    }

    private NoDepthEntityMaterials() { super("vbu_no_depth", 0, false, false, () -> {}, () -> {}); }

    private static RenderPipeline pipeline(Surface surface, boolean cull) {
        var builder = RenderPipeline.builder(RenderPipelines.ENTITY_SNIPPET)
                .withLocation(ResourceLocation.fromNamespaceAndPath("viabedrockutility",
                        "pipeline/entity_no_depth_" + surface.name().toLowerCase(Locale.ROOT) + (cull ? "" : "_no_cull")))
                .withSampler("Sampler1")
                .withCull(cull)
                .withDepthTestFunction(DepthTestFunction.NO_DEPTH_TEST)
                .withDepthWrite(false);
        if (surface != Surface.OPAQUE) builder.withShaderDefine("ALPHA_CUTOUT", 0.1F);
        if (surface == Surface.BLEND) builder.withBlend(BlendFunction.TRANSLUCENT);
        return builder.build();
    }

    public static RenderType getWithOverlay(ResourceLocation texture, Material.MaterialInfo material) {
        Set<String> states = material.getStates();
        boolean depth = !material.ignoresDepth();
        OverlayKey key = new OverlayKey(surface(states, material.getDefines()), !states.contains("DisableCulling"),
                depth, depth && !states.contains("DisableDepthWrite"));
        RenderPipeline pipeline = OVERLAY_PIPELINES.computeIfAbsent(key, NoDepthEntityMaterials::overlayPipeline);
        return OVERLAY_TYPES.computeIfAbsent(new OverlayTypeKey(texture, key), ignored -> create(
                "vbu_entity_overlay", 1536, true, key.surface() == Surface.BLEND, pipeline,
                CompositeState.builder().setTextureState(new TextureStateShard(texture, false))
                        .setLightmapState(LIGHTMAP).setOverlayState(OVERLAY).createCompositeState(true)));
    }

    private static RenderPipeline overlayPipeline(OverlayKey key) {
        var shader = ResourceLocation.fromNamespaceAndPath("viabedrockutility", "core/entity_overlay");
        var builder = RenderPipeline.builder(RenderPipelines.ENTITY_SNIPPET)
                .withLocation(ResourceLocation.fromNamespaceAndPath("viabedrockutility",
                        "pipeline/entity_overlay_" + key.surface().name().toLowerCase(Locale.ROOT)
                                + (key.cull() ? "_cull" : "_no_cull")
                                + (key.depth() ? "_depth" : "_no_depth")
                                + (key.writeDepth() ? "_write" : "")))
                .withVertexShader(shader)
                .withFragmentShader(shader)
                .withSampler("Sampler1")
                .withCull(key.cull())
                .withDepthTestFunction(key.depth() ? DepthTestFunction.LEQUAL_DEPTH_TEST : DepthTestFunction.NO_DEPTH_TEST)
                .withDepthWrite(key.writeDepth());
        if (key.surface() != Surface.OPAQUE) builder.withShaderDefine("ALPHA_CUTOUT", 0.1F);
        if (key.surface() == Surface.BLEND) builder.withBlend(BlendFunction.TRANSLUCENT);
        return builder.build();
    }

    /** True when the Bedrock material asks for no depth test. */
    public static boolean ignoresDepth(String depthFunc, Set<String> states) {
        return "Always".equalsIgnoreCase(depthFunc) || states.contains("DisableDepthTest");
    }

    public static Surface surface(Set<String> states, Set<String> defines) {
        if (states.contains("Blending")) return Surface.BLEND;
        return defines.contains("ALPHA_TEST") ? Surface.ALPHA_TEST : Surface.OPAQUE;
    }

    public static RenderPipeline pipelineFor(Surface surface, boolean cull) {
        return PIPELINES.get(new Key(surface, cull));
    }

    public static RenderType get(ResourceLocation texture, Surface surface, boolean cull) {
        return TYPES.computeIfAbsent(new TypeKey(texture, surface, cull), key -> create(
                "vbu_entity_no_depth", 1536, true, surface == Surface.BLEND, pipelineFor(surface, cull),
                CompositeState.builder().setTextureState(new TextureStateShard(texture, false))
                        .setLightmapState(LIGHTMAP).setOverlayState(OVERLAY).createCompositeState(true)));
    }

    public static List<RenderPipeline> pipelines() { return List.copyOf(PIPELINES.values()); }

    public static void registerPipelines(RegisterRenderPipelinesEvent event) {
        PIPELINES.values().forEach(event::registerPipeline);
    }

    public static boolean owns(RenderPipeline pipeline) {
        return PIPELINES.containsValue(pipeline) || OVERLAY_PIPELINES.containsValue(pipeline);
    }

    public static void clear() {
        TYPES.clear();
        OVERLAY_TYPES.clear();
    }
}
