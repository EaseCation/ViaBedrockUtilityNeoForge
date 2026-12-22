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
import net.neoforged.neoforge.client.stencil.StencilFunction;
import net.neoforged.neoforge.client.stencil.StencilOperation;
import net.neoforged.neoforge.client.stencil.StencilPerFaceTest;
import net.neoforged.neoforge.client.stencil.StencilTest;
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
 *   <li>No depth test ({@code "depthFunc": "Always"} or {@code DisableDepthTest}) or custom {@code depthFunc}</li>
 *   <li>No depth write ({@code DisableDepthWrite})</li>
 *   <li>No color write ({@code DisableColorWrite})</li>
 *   <li>Stencil testing / writing ({@code EnableStencilTest}, {@code StencilWrite}, {@code frontFace}/{@code backFace})</li>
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

    private record CustomKey(Surface surface, boolean cull, DepthTestFunction depthFunc, boolean writeDepth,
                             boolean writeColor, boolean alphaCutout, BlendFunction blend, StencilTest stencil) {}
    private record CustomTypeKey(ResourceLocation texture, CustomKey material) {}

    private record OverlayKey(Surface surface, boolean cull, DepthTestFunction depthFunc, boolean writeDepth,
                              boolean writeColor, boolean alphaCutout, BlendFunction blend, StencilTest stencil) {}
    private record OverlayTypeKey(ResourceLocation texture, OverlayKey material) {}

    private record UnmarkKey(boolean cull, int referenceValue, int readMask, int writeMask) {}
    private record UnmarkTypeKey(ResourceLocation texture, UnmarkKey key) {}

    private static final Map<OverlayKey, RenderPipeline> OVERLAY_PIPELINES = new HashMap<>();
    private static final Map<OverlayTypeKey, RenderType> OVERLAY_TYPES = new HashMap<>();
    private static final Map<CustomKey, RenderPipeline> CUSTOM_PIPELINES = new HashMap<>();
    private static final Map<CustomTypeKey, RenderType> CUSTOM_TYPES = new HashMap<>();
    private static final Map<UnmarkKey, RenderPipeline> UNMARK_PIPELINES = new HashMap<>();
    private static final Map<UnmarkTypeKey, RenderType> UNMARK_TYPES = new HashMap<>();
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
                CustomKey key = new CustomKey(Surface.BLEND, cull, DepthTestFunction.LEQUAL_DEPTH_TEST,
                        false, true, false, blend, null);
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
                                + "_" + depthName(key.depthFunc())
                                + (key.writeDepth() ? "_dw" : "_ndw")
                                + (key.writeColor() ? "_cw" : "_ncw")
                                + (key.alphaCutout() ? "_cutout" : "")
                                + "_" + blendName(key.blend())
                                + stencilSuffix(key.stencil())))
                .withSampler("Sampler1")
                .withCull(key.cull())
                .withDepthTestFunction(key.depthFunc())
                .withDepthWrite(key.writeDepth())
                .withColorWrite(key.writeColor(), key.writeColor());
        if (key.alphaCutout()) builder.withShaderDefine("ALPHA_CUTOUT", 0.1F);
        if (key.blend() != null) builder.withBlend(key.blend());
        if (key.stencil() != null) builder.withStencilTest(key.stencil());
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
        DepthTestFunction depthFunc = resolveDepthTestFunction(material.getDepthFunc(), states);
        boolean writeDepth = depthFunc != DepthTestFunction.NO_DEPTH_TEST && !states.contains("DisableDepthWrite");
        boolean writeColor = !states.contains("DisableColorWrite");
        boolean alphaCutout = usesAlphaCutout(surface, defines, writeDepth);
        BlendFunction blend = surface == Surface.BLEND
                ? resolveBlendFunction(material.getBlendSrc(), material.getBlendDst())
                : null;
        StencilTest stencil = material.toStencilTest().orElse(null);
        return new CustomKey(surface, !states.contains("DisableCulling"), depthFunc, writeDepth, writeColor,
                alphaCutout, blend, stencil);
    }

    /**
     * Returns a VBU-owned stencil unmark RenderType that zeroes out only pixels currently matching
     * the mask material's reference value. Uses {@code NO_DEPTH_TEST} so every stencil pixel written
     * by this entity's mask bone is guaranteed to be cleared even if interior geometry wrote depth.
     */
    public static RenderType getStencilUnmark(ResourceLocation texture, Material.MaterialInfo maskMaterial) {
        StencilTest stencil = maskMaterial.toStencilTest()
                .orElseThrow(() -> new IllegalArgumentException("Mask material has no stencil state"));
        UnmarkKey key = new UnmarkKey(maskMaterial.cullsBackFaces(), stencil.referenceValue(),
                stencil.readMask(), stencil.writeMask());
        RenderPipeline pipeline = UNMARK_PIPELINES.computeIfAbsent(key, NoDepthEntityMaterials::unmarkPipeline);
        return UNMARK_TYPES.computeIfAbsent(new UnmarkTypeKey(texture, key), ignored -> create(
                "vbu_entity_stencil_unmark", 1536, true, false, pipeline,
                CompositeState.builder().setTextureState(new TextureStateShard(texture, false))
                        .setLightmapState(LIGHTMAP).setOverlayState(OVERLAY).createCompositeState(true)));
    }

    public static RenderPipeline stencilUnmarkPipelineFor(Material.MaterialInfo maskMaterial) {
        StencilTest stencil = maskMaterial.toStencilTest()
                .orElseThrow(() -> new IllegalArgumentException("Mask material has no stencil state"));
        UnmarkKey key = new UnmarkKey(maskMaterial.cullsBackFaces(), stencil.referenceValue(),
                stencil.readMask(), stencil.writeMask());
        return UNMARK_PIPELINES.computeIfAbsent(key, NoDepthEntityMaterials::unmarkPipeline);
    }

    private static RenderPipeline unmarkPipeline(UnmarkKey key) {
        StencilPerFaceTest zeroIfEqual = new StencilPerFaceTest(
                StencilOperation.KEEP, StencilOperation.KEEP, StencilOperation.ZERO, StencilFunction.EQUAL);
        StencilTest unmark = new StencilTest(zeroIfEqual, zeroIfEqual,
                key.readMask(), key.writeMask(), key.referenceValue());
        RenderPipeline result = RenderPipeline.builder(RenderPipelines.ENTITY_SNIPPET)
                .withLocation(ResourceLocation.fromNamespaceAndPath("viabedrockutility",
                        "pipeline/entity_stencil_unmark_" + (key.cull() ? "cull" : "nocull")
                                + "_r" + key.referenceValue() + "_rm" + key.readMask() + "_wm" + key.writeMask()))
                .withSampler("Sampler1")
                .withCull(key.cull())
                .withDepthTestFunction(DepthTestFunction.NO_DEPTH_TEST)
                .withDepthWrite(false)
                .withColorWrite(false, false)
                .withStencilTest(unmark)
                .build();
        OWNED_PIPELINES.add(result);
        return result;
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
        DepthTestFunction depthFunc = resolveDepthTestFunction(material.getDepthFunc(), states);
        boolean writeDepth = depthFunc != DepthTestFunction.NO_DEPTH_TEST && !states.contains("DisableDepthWrite");
        boolean writeColor = !states.contains("DisableColorWrite");
        boolean alphaCutout = usesAlphaCutout(surface, defines, writeDepth);
        BlendFunction blend = surface == Surface.BLEND
                ? resolveBlendFunction(material.getBlendSrc(), material.getBlendDst())
                : null;
        StencilTest stencil = material.toStencilTest().orElse(null);
        return new OverlayKey(surface, !states.contains("DisableCulling"), depthFunc, writeDepth, writeColor,
                alphaCutout, blend, stencil);
    }

    private static RenderPipeline overlayPipeline(OverlayKey key) {
        var shader = ResourceLocation.fromNamespaceAndPath("viabedrockutility", "core/entity_overlay");
        var builder = RenderPipeline.builder(RenderPipelines.ENTITY_SNIPPET)
                .withLocation(ResourceLocation.fromNamespaceAndPath("viabedrockutility",
                        "pipeline/entity_overlay_" + key.surface().name().toLowerCase(Locale.ROOT)
                                + (key.cull() ? "_cull" : "_no_cull")
                                + "_" + depthName(key.depthFunc())
                                + (key.writeDepth() ? "_dw" : "_ndw")
                                + (key.writeColor() ? "_cw" : "_ncw")
                                + (key.alphaCutout() ? "_cutout" : "")
                                + "_" + blendName(key.blend())
                                + stencilSuffix(key.stencil())))
                .withVertexShader(shader)
                .withFragmentShader(shader)
                .withSampler("Sampler1")
                .withCull(key.cull())
                .withDepthTestFunction(key.depthFunc())
                .withDepthWrite(key.writeDepth())
                .withColorWrite(key.writeColor(), key.writeColor());
        if (key.alphaCutout()) builder.withShaderDefine("ALPHA_CUTOUT", 0.1F);
        if (key.blend() != null) builder.withBlend(key.blend());
        if (key.stencil() != null) builder.withStencilTest(key.stencil());
        RenderPipeline result = builder.build();
        OWNED_PIPELINES.add(result);
        return result;
    }

    /** True when the Bedrock material asks for no depth test. */
    public static boolean ignoresDepth(String depthFunc, Set<String> states) {
        return "Always".equalsIgnoreCase(depthFunc) || states.contains("DisableDepthTest");
    }

    /** Resolves Bedrock {@code depthFunc} + {@code DisableDepthTest} into a Blaze3D {@link DepthTestFunction}. */
    public static DepthTestFunction resolveDepthTestFunction(String depthFunc, Set<String> states) {
        if (states.contains("DisableDepthTest")) {
            return DepthTestFunction.NO_DEPTH_TEST;
        }
        if (depthFunc == null || depthFunc.isBlank()) {
            return DepthTestFunction.LEQUAL_DEPTH_TEST;
        }
        return switch (depthFunc.trim().toLowerCase(Locale.ROOT)) {
            case "always" -> DepthTestFunction.NO_DEPTH_TEST;
            case "equal" -> DepthTestFunction.EQUAL_DEPTH_TEST;
            case "less" -> DepthTestFunction.LESS_DEPTH_TEST;
            case "greater" -> DepthTestFunction.GREATER_DEPTH_TEST;
            case "lessequal", "lequal" -> DepthTestFunction.LEQUAL_DEPTH_TEST;
            default -> DepthTestFunction.LEQUAL_DEPTH_TEST;
        };
    }

    /** True when {@code depthFunc} asks for a non-default depth comparison other than Always/LessEqual. */
    public static boolean hasCustomDepthFunc(String depthFunc) {
        if (depthFunc == null || depthFunc.isBlank()) {
            return false;
        }
        String normalized = depthFunc.trim().toLowerCase(Locale.ROOT);
        return !normalized.equals("lessequal") && !normalized.equals("lequal") && !normalized.equals("always");
    }

    /**
     * True when a depth-tested material needs a VBU-owned pipeline because vanilla MC entity
     * RenderTypes always write color+depth, cannot use stencil tests, and only support standard translucency.
     */
    public static boolean requiresCustomDepthTestedPipeline(Material.MaterialInfo material) {
        Set<String> states = material.getStates();
        if (states.contains("DisableDepthWrite")
                || states.contains("DisableColorWrite")
                || material.hasStencilState()
                || hasCustomDepthFunc(material.getDepthFunc())) {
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

    private static String depthName(DepthTestFunction depth) {
        return switch (depth) {
            case NO_DEPTH_TEST -> "always";
            case EQUAL_DEPTH_TEST -> "equal";
            case LESS_DEPTH_TEST -> "less";
            case GREATER_DEPTH_TEST -> "greater";
            case LEQUAL_DEPTH_TEST -> "lequal";
        };
    }

    private static String stencilSuffix(StencilTest stencil) {
        if (stencil == null) return "";
        StencilPerFaceTest f = stencil.front();
        StencilPerFaceTest b = stencil.back();
        return "_st_r" + stencil.referenceValue()
                + "_rm" + stencil.readMask()
                + "_wm" + stencil.writeMask()
                + "_f" + f.compare().ordinal() + f.fail().ordinal() + f.depthFail().ordinal() + f.pass().ordinal()
                + "_b" + b.compare().ordinal() + b.fail().ordinal() + b.depthFail().ordinal() + b.pass().ordinal();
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
        UNMARK_TYPES.clear();
    }
}
