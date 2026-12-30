package org.oryxel.viabedrockutility.material.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.Setter;
import lombok.ToString;
import net.minecraft.Util;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.client.stencil.StencilFunction;
import net.neoforged.neoforge.client.stencil.StencilOperation;
import net.neoforged.neoforge.client.stencil.StencilPerFaceTest;
import net.neoforged.neoforge.client.stencil.StencilTest;
import org.oryxel.viabedrockutility.attachable.AttachableMaterials;
import org.oryxel.viabedrockutility.material.NoDepthEntityMaterials;

import java.util.*;
import java.util.function.Function;

import static net.easecation.bedrockmotion.util.JsonUtil.*;

// https://wiki.bedrock.dev/visuals/materials
public record Material(String identifier, String baseIdentifier, MaterialInfo info) {
    public static Map<String, Material> parse(final Map<String, Material> existing, final JsonObject base) {
        final Map<String, Material> map = new HashMap<>();

        if (!base.has("materials")) {
            return map;
        }

        final JsonObject materials = base.getAsJsonObject("materials");
        for (final String elementName : materials.keySet()) {
            final JsonElement element = materials.get(elementName);
            if (elementName.equals("version") || !element.isJsonObject()) {
                continue;
            }

            final JsonObject object = element.getAsJsonObject();
            final String[] split = elementName.split(":");
            if (split.length > 2) {
                continue;
            }

            final String identifier = split[0], baseIdentifier = split.length == 1 ? "" : split[1];

            final MaterialInfo material;
            if (!baseIdentifier.isBlank()) {
                final Material parent = map.getOrDefault(baseIdentifier, existing.get(baseIdentifier));
                if (parent == null) {
                    material = MaterialInfo.emptyMaterial();
                } else {
                    material = parent.info.clone();
                }
            } else {
                material = MaterialInfo.emptyMaterial();
            }

            material.parse(object, false);
            map.put(identifier, new Material(identifier, baseIdentifier, material));
        }

        return map;
    }

    /** Parsed Bedrock per-face stencil test configuration (`frontFace` / `backFace`). */
    public record StencilFace(
            StencilFunction stencilFunc,
            StencilOperation stencilFailOp,
            StencilOperation stencilDepthFailOp,
            StencilOperation stencilPassOp
    ) {
        public static final StencilFace DEFAULT = new StencilFace(
                StencilFunction.ALWAYS,
                StencilOperation.KEEP,
                StencilOperation.KEEP,
                StencilOperation.KEEP
        );

        public static StencilFace parse(final JsonObject obj, final StencilFace base) {
            final StencilFace fallback = base != null ? base : DEFAULT;
            final StencilFunction func = obj.has("stencilFunc")
                    ? parseStencilFunc(obj.get("stencilFunc").getAsString())
                    : fallback.stencilFunc;
            final StencilOperation fail = obj.has("stencilFailOp")
                    ? parseStencilOp(obj.get("stencilFailOp").getAsString())
                    : fallback.stencilFailOp;
            final StencilOperation depthFail = obj.has("stencilDepthFailOp")
                    ? parseStencilOp(obj.get("stencilDepthFailOp").getAsString())
                    : fallback.stencilDepthFailOp;
            final StencilOperation pass = obj.has("stencilPassOp")
                    ? parseStencilOp(obj.get("stencilPassOp").getAsString())
                    : fallback.stencilPassOp;
            return new StencilFace(func, fail, depthFail, pass);
        }

        public StencilPerFaceTest toPerFaceTest() {
            return new StencilPerFaceTest(stencilFailOp, stencilDepthFailOp, stencilPassOp, stencilFunc);
        }
    }

    public static StencilFunction parseStencilFunc(final String raw) {
        if (raw == null || raw.isBlank()) {
            return StencilFunction.ALWAYS;
        }
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "never" -> StencilFunction.NEVER;
            case "always" -> StencilFunction.ALWAYS;
            case "less" -> StencilFunction.LESS;
            case "lessequal", "lequal" -> StencilFunction.LEQUAL;
            case "equal" -> StencilFunction.EQUAL;
            case "greaterequal", "gequal" -> StencilFunction.GEQUAL;
            case "greater" -> StencilFunction.GREATER;
            case "notequal" -> StencilFunction.NOTEQUAL;
            default -> StencilFunction.ALWAYS;
        };
    }

    public static StencilOperation parseStencilOp(final String raw) {
        if (raw == null || raw.isBlank()) {
            return StencilOperation.KEEP;
        }
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "keep" -> StencilOperation.KEEP;
            case "zero" -> StencilOperation.ZERO;
            case "replace" -> StencilOperation.REPLACE;
            case "incr", "increment", "incrclamp", "incrementclamp" -> StencilOperation.INCR;
            case "decr", "decrement", "decrclamp", "decrementclamp" -> StencilOperation.DECR;
            case "invert" -> StencilOperation.INVERT;
            case "incrwrap", "incrementwrap" -> StencilOperation.INCR_WRAP;
            case "decrwrap", "decrementwrap" -> StencilOperation.DECR_WRAP;
            default -> StencilOperation.KEEP;
        };
    }

    private static Integer parseMaskOrRef(final JsonElement element) {
        if (element == null || !element.isJsonPrimitive()) {
            return null;
        }
        try {
            if (element.getAsJsonPrimitive().isNumber()) {
                return element.getAsInt() & 0xFF;
            }
            if (element.getAsJsonPrimitive().isString()) {
                return Integer.decode(element.getAsString().trim()) & 0xFF;
            }
        } catch (NumberFormatException ignored) {
            return null;
        }
        return null;
    }

    @RequiredArgsConstructor
    @ToString
    @Getter
    @Setter
    public static class MaterialInfo {
        protected final Set<String> states, defines;
        protected final Set<String> vertexFields;
        protected String vertexShader = "", fragmentShader = "";
        protected String blendSrc = "", blendDst = "", depthFunc = "";
        protected Integer stencilRef;
        protected Integer stencilReadMask;
        protected Integer stencilWriteMask;
        protected StencilFace frontFace;
        protected StencilFace backFace;

        protected final Map<String, Variant> variants = new HashMap<>();

        protected Function<ResourceLocation, RenderType> function;

        public void parse(final JsonObject object, boolean ignoreVariants) {
            final Set<String> extraStates = arrayToStringSet(object.getAsJsonArray("+states"));
            final Set<String> extraDefines = arrayToStringSet(object.getAsJsonArray("+defines"));
            final Set<String> removeStates = arrayToStringSet(object.getAsJsonArray("-states"));
            final Set<String> removeDefines = arrayToStringSet(object.getAsJsonArray("-defines"));

            this.states.addAll(extraStates);
            this.defines.addAll(extraDefines);
            this.states.removeAll(removeStates);
            this.defines.removeAll(removeDefines);

            if (object.has("vertexShader")) {
                this.vertexShader = object.get("vertexShader").getAsString();
            }

            if (object.has("fragmentShader")) {
                this.fragmentShader = object.get("fragmentShader").getAsString();
            }

            if (object.has("vertexFields")) {
                this.vertexFields.clear();
                this.vertexFields.addAll(vertexFields(object.getAsJsonArray("vertexFields")));
            }

            if (object.has("blendSrc")) {
                this.blendSrc = object.get("blendSrc").getAsString();
            }

            if (object.has("blendDst")) {
                this.blendDst = object.get("blendDst").getAsString();
            }

            if (object.has("depthFunc")) {
                this.depthFunc = object.get("depthFunc").getAsString();
            }

            final boolean hasStencilRef = object.has("stencilRef");
            if (hasStencilRef) {
                this.stencilRef = parseMaskOrRef(object.get("stencilRef"));
            }

            final boolean hasStencilReadMask = object.has("stencilReadMask");
            if (hasStencilReadMask) {
                this.stencilReadMask = parseMaskOrRef(object.get("stencilReadMask"));
            }

            final boolean hasStencilWriteMask = object.has("stencilWriteMask");
            if (hasStencilWriteMask) {
                this.stencilWriteMask = parseMaskOrRef(object.get("stencilWriteMask"));
            }

            final boolean hasFrontFace = object.has("frontFace") && object.get("frontFace").isJsonObject();
            if (hasFrontFace) {
                this.frontFace = StencilFace.parse(object.getAsJsonObject("frontFace"), this.frontFace);
            }

            final boolean hasBackFace = object.has("backFace") && object.get("backFace").isJsonObject();
            if (hasBackFace) {
                this.backFace = StencilFace.parse(object.getAsJsonObject("backFace"), this.backFace);
            }

            this.function = null;

            if (ignoreVariants) {
                return;
            }

            if (object.has("variants") && object.get("variants").isJsonArray()) {
                final JsonArray jsonVariants = object.getAsJsonArray("variants");
                for (JsonElement variantElement : jsonVariants) {
                    if (!variantElement.isJsonObject()) {
                        continue;
                    }

                    final JsonObject variantObject = variantElement.getAsJsonObject();
                    for (final String variantName : variantObject.keySet()) {
                        if (!variantObject.get(variantName).isJsonObject()) {
                            continue;
                        }

                        final Variant baseVariant = this.variants.getOrDefault(variantName, MaterialInfo.emptyVariant()).clone();
                        this.variants.put(variantName, baseVariant);

                        baseVariant.parse(variantObject.getAsJsonObject(variantName), true);
                    }
                }
            }

            this.variants.forEach((k, v) -> {
                v.states.addAll(extraStates);
                v.defines.addAll(extraDefines);
                v.states.removeAll(removeStates);
                v.defines.removeAll(removeDefines);

                v.vertexFields.addAll(vertexFields);

                v.fragmentShader = fragmentShader;
                v.vertexShader = vertexShader;

                v.blendSrc = blendSrc;
                v.blendDst = blendDst;

                v.depthFunc = depthFunc;

                if (hasStencilRef) {
                    v.stencilRef = this.stencilRef;
                }
                if (hasStencilReadMask) {
                    v.stencilReadMask = this.stencilReadMask;
                }
                if (hasStencilWriteMask) {
                    v.stencilWriteMask = this.stencilWriteMask;
                }
                if (hasFrontFace) {
                    v.frontFace = this.frontFace;
                }
                if (hasBackFace) {
                    v.backFace = this.backFace;
                }
                v.function = null;
            });
        }

        /** Bedrock {@code "depthFunc": "Always"} or the {@code DisableDepthTest} state. */
        public boolean ignoresDepth() {
            return NoDepthEntityMaterials.ignoresDepth(this.depthFunc, this.states);
        }

        /** True when the Bedrock material disables color (and alpha) output, e.g. stencil mask quads. */
        public boolean disablesColorWrite() {
            return this.states.contains("DisableColorWrite");
        }

        /** True when the Bedrock material disables depth buffer writes. */
        public boolean disablesDepthWrite() {
            return this.states.contains("DisableDepthWrite");
        }

        /** True when back-face culling is enabled (Bedrock default unless {@code DisableCulling} is set). */
        public boolean cullsBackFaces() {
            return !this.states.contains("DisableCulling");
        }

        /** True when any Bedrock stencil state or test parameter is configured on this material. */
        public boolean hasStencilState() {
            return this.states.contains("EnableStencilTest")
                    || this.states.contains("StencilWrite")
                    || this.stencilRef != null
                    || this.stencilReadMask != null
                    || this.stencilWriteMask != null
                    || this.frontFace != null
                    || this.backFace != null;
        }

        /** Effective stencil write mask (`0x00`..`0xFF`), respecting explicit value and {@code StencilWrite}. */
        public int effectiveStencilWriteMask() {
            if (this.stencilWriteMask != null) {
                return this.stencilWriteMask & 0xFF;
            }
            return this.states.contains("StencilWrite") ? 0xFF : 0x00;
        }

        /** True when this material may modify the stencil buffer (non-zero write mask and non-KEEP op). */
        public boolean writesStencil() {
            if (!hasStencilState() || effectiveStencilWriteMask() == 0) {
                return false;
            }
            final StencilFace front = this.frontFace != null ? this.frontFace : StencilFace.DEFAULT;
            final StencilFace back = this.backFace != null ? this.backFace : front;
            return modifiesStencil(front) || (!cullsBackFaces() && modifiesStencil(back));
        }

        private static boolean modifiesStencil(final StencilFace face) {
            return face.stencilFailOp() != StencilOperation.KEEP
                    || face.stencilDepthFailOp() != StencilOperation.KEEP
                    || face.stencilPassOp() != StencilOperation.KEEP;
        }

        /** Converts parsed Bedrock stencil fields into NeoForge Blaze3D {@link StencilTest}. */
        public Optional<StencilTest> toStencilTest() {
            if (!hasStencilState()) {
                return Optional.empty();
            }
            final StencilFace front = this.frontFace != null ? this.frontFace : StencilFace.DEFAULT;
            final StencilFace back = this.backFace != null ? this.backFace : front;
            final int readMask = this.stencilReadMask != null ? (this.stencilReadMask & 0xFF) : 0xFF;
            final int writeMask = effectiveStencilWriteMask();
            final int ref = this.stencilRef != null ? (this.stencilRef & 0xFF) : StencilTest.DEFAULT_REFERENCE_VALUE;
            return Optional.of(new StencilTest(front.toPerFaceTest(), back.toPerFaceTest(), readMask, writeMask, ref));
        }

        /**
         * 贴图透明度表示受环境光影响的比例，不是不透明度（{@code entity_emissive} 及其派生材质）。
         * skinning_color 变体自带 Blending，直接按透明度混合会把整个模型画成半透明。
         * 带 ALPHA_TEST 的 entity_emissive_alpha 仍走原来的全亮混合路径。
         */
        public boolean alphaIsLighting() {
            return this.defines.contains("USE_EMISSIVE") && !this.defines.contains("USE_ONLY_EMISSIVE")
                    && !this.defines.contains("ALPHA_TEST") && !this.ignoresDepth()
                    && !NoDepthEntityMaterials.requiresCustomDepthTestedPipeline(this);
        }

        public Function<ResourceLocation, RenderType> build() {
            return Objects.requireNonNullElseGet(this.function, () -> this.function = Util.memoize(texture -> {
                final boolean noCull = this.states.contains("DisableCulling");
                if (this.hasStencilState() || this.disablesColorWrite()) {
                    return NoDepthEntityMaterials.getCustom(texture, this);
                }
                if (this.ignoresDepth()) {
                    final NoDepthEntityMaterials.Surface surface = NoDepthEntityMaterials.surface(this.states, this.defines);
                    if (surface == NoDepthEntityMaterials.Surface.BLEND
                            && !NoDepthEntityMaterials.isStandardTranslucentBlend(this.blendSrc, this.blendDst)) {
                        return NoDepthEntityMaterials.getCustom(texture, this);
                    }
                    return NoDepthEntityMaterials.get(texture, surface, !noCull);
                }
                if (NoDepthEntityMaterials.requiresCustomDepthTestedPipeline(this)) {
                    return NoDepthEntityMaterials.getCustom(texture, this);
                }
                if (this.alphaIsLighting()) {
                    return AttachableMaterials.emissiveAlpha(texture, false);
                }
                if (this.states.contains("Blending")) {
                    return noCull ? RenderType.entityTranslucent(texture)
                                  : RenderType.itemEntityTranslucentCull(texture);
                } else if (this.defines.contains("ALPHA_TEST")) {
                    return noCull ? RenderType.entityCutoutNoCull(texture)
                                  : RenderType.entityCutout(texture);
                } else {
                    return RenderType.entitySolid(texture);
                }
            }));
        }

        public static MaterialInfo emptyMaterial() {
            return new MaterialInfo(new HashSet<>(), new HashSet<>(), new HashSet<>());
        }

        public static Variant emptyVariant() {
            return new Variant(new HashSet<>(), new HashSet<>(), new HashSet<>());
        }

        protected void copyFieldsTo(final MaterialInfo target) {
            target.setBlendDst(blendDst);
            target.setBlendSrc(blendSrc);
            target.setDepthFunc(depthFunc);
            target.setVertexShader(vertexShader);
            target.setFragmentShader(fragmentShader);
            target.setStencilRef(stencilRef);
            target.setStencilReadMask(stencilReadMask);
            target.setStencilWriteMask(stencilWriteMask);
            target.setFrontFace(frontFace);
            target.setBackFace(backFace);
        }

        public static class Variant extends MaterialInfo {
            public Variant(Set<String> states, Set<String> defines, Set<String> vertexFields) {
                super(states, defines, vertexFields);
            }

            @Override
            public Variant clone() {
                final Variant info = new Variant(new HashSet<>(states), new HashSet<>(defines), new HashSet<>(vertexFields));
                copyFieldsTo(info);
                return info;
            }
        }

        @Override
        public MaterialInfo clone() {
            final MaterialInfo info = new MaterialInfo(new HashSet<>(states), new HashSet<>(defines), new HashSet<>(vertexFields));
            copyFieldsTo(info);
            variants.forEach((k, v) -> info.variants.put(k, v.clone()));
            return info;
        }
    }
}
