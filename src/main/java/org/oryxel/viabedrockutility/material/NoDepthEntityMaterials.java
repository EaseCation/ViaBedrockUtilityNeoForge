package org.oryxel.viabedrockutility.material;

import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.DepthTestFunction;
import com.mojang.blaze3d.platform.DestFactor;
import com.mojang.blaze3d.platform.SourceFactor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.client.event.RegisterRenderPipelinesEvent;
import org.oryxel.viabedrockutility.material.data.Material;

import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * VBU-owned Bedrock entity render pipelines for material states that vanilla MC entity
 * {@link RenderType} singletons cannot represent:
 * <ul>
 *   <li>No depth test ({@code "depthFunc": "Always"} or {@code DisableDepthTest})</li>
 *   <li>No depth write ({@code DisableDepthWrite})</li>
 *   <li>Custom Bedrock blend factors ({@code blendSrc} / {@code blendDst}, e.g. additive {@code SourceAlpha / One} or {@code One / One})</li>
 *   <li>Per-frame render-controller {@code overlay_color} compositing</li>
 * </ul>
 *
 * <p>Built from the neutral {@link RenderPipelines#ENTITY_SNIPPET} so Iris does not copy a vanilla
 * pipeline's shader mapping onto them, and owned via {@link #owns(RenderPipeline)} so Iris routes
 * output targets cleanly.
 */
public abstract class NoDepthEntityMaterials extends RenderType {
    /** How the surface is composited; mirrors the vanilla choice made for depth-tested materials. */
    public enum Surface { BLEND, ALPHA_TEST, OPAQUE }

    private record Key(Surface surface, boolean cull) {}
    private record TypeKey(ResourceLocation texture, Surface surface, boolean cull) {}

    private record CustomKey(Surface surface, boolean cull, boolean depth, boolean writeDepth,
                             boolean alphaCutout, BlendFunction blend) {}
    private record CustomTypeKey(ResourceLocation texture, CustomKey material) {}

    private record OverlayKey(Surface surface, boolean cull, boolean depth, boolean writeDepth,
                              boolean alphaCutout, BlendFunction blend) {}
    private record OverlayTypeKey(ResourceLocation texture, OverlayKey material) {}

    private static final Map<OverlayKey, RenderPipeline> OVERLAY_PIPELINES = new HashMap<>();
    private static final Map<OverlayTypeKey, RenderType> OVERLAY_TYPES = new HashMap<>();
    private static final Map<CustomKey, RenderPipeline> CUSTOM_PIPELINES = new HashMap<>();
    private static final Map<CustomTypeKey, RenderType> CUSTOM_TYPES = new HashMap<>();
    private static final Map<Key, RenderPipeline> PIPELINES = new HashMap<>();
    private static final Map<TypeKey, RenderType> TYPES = new HashMap<>();
    private static final Set<RenderPipeline> OWNED_PIPELINES = Collections.newSetFromMap(new IdentityHashMap<>());

    static {
        for (Surface surface : Surface.values()) {
            for (boolean cull : new boolean[]{true, false}) {
                PIPELINES.put(new Key(surface, cull), pipeline(surface, cull));
            }
        }
        // Pre-build common depth-tested no-depth-write blend pipelines (mutation coats, beams, additive VFX).
        for (boolean cull : new boolean[]{true, false}) {
            for (BlendFunction blend : new BlendFunction[]{
                    BlendFunction.TRANSLUCENT, BlendFunction.LIGHTNING, BlendFunction.ADDITIVE}) {
                CustomKey key = new CustomKey(Surface.BLEND, cull, true, false, false, blend);
                CUSTOM_PIPELINES.put(key, customPipeline(key));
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
        RenderPipeline result = builder.build();
        OWNED_PIPELINES.add(result);
        return result;
    }

    private static RenderPipeline customPipeline(CustomKey key) {
        var builder = RenderPipeline.builder(RenderPipelines.ENTITY_SNIPPET)
                .withLocation(ResourceLocation.fromNamespaceAndPath("viabedrockutility",
                        "pipeline/entity_custom_" + key.surface().name().toLowerCase(Locale.ROOT)
                                + (key.cull() ? "_cull" : "_no_cull")
                                + (key.depth() ? "_depth" : "_no_depth")
                                + (key.writeDepth() ? "_write" : "_no_write")
                                + (key.alphaCutout() ? "_cutout" : "")
                                + "_" + blendName(key.blend())))
                .withSampler("Sampler1")
                .withCull(key.cull())
                .withDepthTestFunction(key.depth() ? DepthTestFunction.LEQUAL_DEPTH_TEST : DepthTestFunction.NO_DEPTH_TEST)
                .withDepthWrite(key.writeDepth());
        if (key.alphaCutout()) builder.withShaderDefine("ALPHA_CUTOUT", 0.1F);
        if (key.blend() != null) builder.withBlend(key.blend());
        RenderPipeline result = builder.build();
        OWNED_PIPELINES.add(result);
        return result;
    }

    public static RenderType getCustom(ResourceLocation texture, Material.MaterialInfo material) {
        CustomKey key = customKey(material);
        RenderPipeline pipeline = CUSTOM_PIPELINES.computeIfAbsent(key, NoDepthEntityMaterials::customPipeline);
        return CUSTOM_TYPES.computeIfAbsent(new CustomTypeKey(texture, key), ignored -> create(
                "vbu_entity_custom", 1536, true, key.surface() == Surface.BLEND, pipeline,
                CompositeState.builder().setTextureState(new TextureStateShard(texture, false))
                        .setLightmapState(LIGHTMAP).setOverlayState(OVERLAY).createCompositeState(true)));
    }

    public static RenderPipeline customPipelineFor(Material.MaterialInfo material) {
        CustomKey key = customKey(material);
        return CUSTOM_PIPELINES.computeIfAbsent(key, NoDepthEntityMaterials::customPipeline);
    }

    private static CustomKey customKey(Material.MaterialInfo material) {
        Set<String> states = material.getStates();
        Set<String> defines = material.getDefines();
        Surface surface = surface(states, defines);
        boolean depth = !material.ignoresDepth();
        boolean writeDepth = depth && !states.contains("DisableDepthWrite");
        boolean alphaCutout = usesAlphaCutout(surface, defines, writeDepth);
        BlendFunction blend = surface == Surface.BLEND
                ? resolveBlendFunction(material.getBlendSrc(), material.getBlendDst())
                : null;
        return new CustomKey(surface, !states.contains("DisableCulling"), depth, writeDepth, alphaCutout, blend);
    }

    public static RenderType getWithOverlay(ResourceLocation texture, Material.MaterialInfo material) {
        OverlayKey key = overlayKey(material);
        RenderPipeline pipeline = OVERLAY_PIPELINES.computeIfAbsent(key, NoDepthEntityMaterials::overlayPipeline);
        return OVERLAY_TYPES.computeIfAbsent(new OverlayTypeKey(texture, key), ignored -> create(
                "vbu_entity_overlay", 1536, true, key.surface() == Surface.BLEND, pipeline,
                CompositeState.builder().setTextureState(new TextureStateShard(texture, false))
                        .setLightmapState(LIGHTMAP).setOverlayState(OVERLAY).createCompositeState(true)));
    }

    public static RenderPipeline overlayPipelineFor(Material.MaterialInfo material) {
        OverlayKey key = overlayKey(material);
        return OVERLAY_PIPELINES.computeIfAbsent(key, NoDepthEntityMaterials::overlayPipeline);
    }

    private static OverlayKey overlayKey(Material.MaterialInfo material) {
        Set<String> states = material.getStates();
        Set<String> defines = material.getDefines();
        Surface surface = surface(states, defines);
        boolean depth = !material.ignoresDepth();
        boolean writeDepth = depth && !states.contains("DisableDepthWrite");
        boolean alphaCutout = usesAlphaCutout(surface, defines, writeDepth);
        BlendFunction blend = surface == Surface.BLEND
                ? resolveBlendFunction(material.getBlendSrc(), material.getBlendDst())
                : null;
        return new OverlayKey(surface, !states.contains("DisableCulling"), depth, writeDepth, alphaCutout, blend);
    }

    private static RenderPipeline overlayPipeline(OverlayKey key) {
        var shader = ResourceLocation.fromNamespaceAndPath("viabedrockutility", "core/entity_overlay");
        var builder = RenderPipeline.builder(RenderPipelines.ENTITY_SNIPPET)
                .withLocation(ResourceLocation.fromNamespaceAndPath("viabedrockutility",
                        "pipeline/entity_overlay_" + key.surface().name().toLowerCase(Locale.ROOT)
                                + (key.cull() ? "_cull" : "_no_cull")
                                + (key.depth() ? "_depth" : "_no_depth")
                                + (key.writeDepth() ? "_write" : "")
                                + (key.alphaCutout() ? "_cutout" : "")
                                + "_" + blendName(key.blend())))
                .withVertexShader(shader)
                .withFragmentShader(shader)
                .withSampler("Sampler1")
                .withCull(key.cull())
                .withDepthTestFunction(key.depth() ? DepthTestFunction.LEQUAL_DEPTH_TEST : DepthTestFunction.NO_DEPTH_TEST)
                .withDepthWrite(key.writeDepth());
        if (key.alphaCutout()) builder.withShaderDefine("ALPHA_CUTOUT", 0.1F);
        if (key.blend() != null) builder.withBlend(key.blend());
        RenderPipeline result = builder.build();
        OWNED_PIPELINES.add(result);
        return result;
    }

    /** True when the Bedrock material asks for no depth test. */
    public static boolean ignoresDepth(String depthFunc, Set<String> states) {
        return "Always".equalsIgnoreCase(depthFunc) || states.contains("DisableDepthTest");
    }

    /**
     * True when a depth-tested material needs a VBU-owned pipeline because vanilla MC entity
     * RenderTypes always write depth and only support standard alpha translucency.
     */
    public static boolean requiresCustomDepthTestedPipeline(Material.MaterialInfo material) {
        Set<String> states = material.getStates();
        if (states.contains("DisableDepthWrite")) {
            return true;
        }
        return states.contains("Blending")
                && !isStandardTranslucentBlend(material.getBlendSrc(), material.getBlendDst());
    }

    /**
     * Blended surfaces with depth write off must not discard low-alpha fragments unless ALPHA_TEST
     * is explicitly requested, so additive (One/One) glow and soft beam gradients stay smooth.
     */
    public static boolean usesAlphaCutout(Surface surface, Set<String> defines, boolean writeDepth) {
        return switch (surface) {
            case OPAQUE -> false;
            case ALPHA_TEST -> true;
            case BLEND -> writeDepth || defines.contains("ALPHA_TEST");
        };
    }

    public static boolean isStandardTranslucentBlend(String blendSrc, String blendDst) {
        return resolveBlendFunction(blendSrc, blendDst).equals(BlendFunction.TRANSLUCENT);
    }

    public static BlendFunction resolveBlendFunction(String blendSrc, String blendDst) {
        SourceFactor src = parseSourceFactor(blendSrc);
        DestFactor dst = parseDestFactor(blendDst);
        if (src == SourceFactor.SRC_ALPHA && dst == DestFactor.ONE_MINUS_SRC_ALPHA) {
            return BlendFunction.TRANSLUCENT;
        }
        if (src == SourceFactor.SRC_ALPHA && dst == DestFactor.ONE) {
            return BlendFunction.LIGHTNING;
        }
        if (src == SourceFactor.ONE && dst == DestFactor.ONE) {
            return BlendFunction.ADDITIVE;
        }
        return new BlendFunction(src, dst);
    }

    private static SourceFactor parseSourceFactor(String raw) {
        if (raw == null || raw.isBlank()) {
            return SourceFactor.SRC_ALPHA;
        }
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "zero" -> SourceFactor.ZERO;
            case "one" -> SourceFactor.ONE;
            case "sourcecolor", "srccolor" -> SourceFactor.SRC_COLOR;
            case "oneminussrccolor", "oneminussourcecolor" -> SourceFactor.ONE_MINUS_SRC_COLOR;
            case "sourcealpha", "srcalpha" -> SourceFactor.SRC_ALPHA;
            case "oneminussrcalpha", "oneminussourcealpha" -> SourceFactor.ONE_MINUS_SRC_ALPHA;
            case "destcolor", "dstcolor" -> SourceFactor.DST_COLOR;
            case "oneminusdestcolor", "oneminusdstcolor" -> SourceFactor.ONE_MINUS_DST_COLOR;
            case "destalpha", "dstalpha" -> SourceFactor.DST_ALPHA;
            case "oneminusdestalpha", "oneminusdstalpha" -> SourceFactor.ONE_MINUS_DST_ALPHA;
            default -> SourceFactor.SRC_ALPHA;
        };
    }

    private static DestFactor parseDestFactor(String raw) {
        if (raw == null || raw.isBlank()) {
            return DestFactor.ONE_MINUS_SRC_ALPHA;
        }
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "zero" -> DestFactor.ZERO;
            case "one" -> DestFactor.ONE;
            case "sourcecolor", "srccolor" -> DestFactor.SRC_COLOR;
            case "oneminussrccolor", "oneminussourcecolor" -> DestFactor.ONE_MINUS_SRC_COLOR;
            case "sourcealpha", "srcalpha" -> DestFactor.SRC_ALPHA;
            case "oneminussrcalpha", "oneminussourcealpha" -> DestFactor.ONE_MINUS_SRC_ALPHA;
            case "destcolor", "dstcolor" -> DestFactor.DST_COLOR;
            case "oneminusdestcolor", "oneminusdstcolor" -> DestFactor.ONE_MINUS_DST_COLOR;
            case "destalpha", "dstalpha" -> DestFactor.DST_ALPHA;
            case "oneminusdestalpha", "oneminusdstalpha" -> DestFactor.ONE_MINUS_DST_ALPHA;
            default -> DestFactor.ONE_MINUS_SRC_ALPHA;
        };
    }

    private static String blendName(BlendFunction blend) {
        if (blend == null) return "none";
        if (blend.equals(BlendFunction.TRANSLUCENT)) return "translucent";
        if (blend.equals(BlendFunction.LIGHTNING)) return "lightning";
        if (blend.equals(BlendFunction.ADDITIVE)) return "additive";
        return blend.sourceColor().name().toLowerCase(Locale.ROOT) + "_"
                + blend.destColor().name().toLowerCase(Locale.ROOT);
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
        CUSTOM_PIPELINES.values().forEach(event::registerPipeline);
    }

    public static boolean owns(RenderPipeline pipeline) {
        return OWNED_PIPELINES.contains(pipeline);
    }

    public static void clear() {
        TYPES.clear();
        CUSTOM_TYPES.clear();
        OVERLAY_TYPES.clear();
    }
}
