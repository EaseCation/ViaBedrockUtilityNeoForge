package org.oryxel.viabedrockutility.renderer;

import lombok.Getter;
import lombok.Setter;
import net.easecation.bedrockmotion.animator.Animator;
import net.easecation.bedrockmotion.controller.AnimationControllerInstance;
import net.easecation.bedrockmotion.mocha.LayeredScope;
import net.easecation.bedrockmotion.mocha.MoLangEngine;
import net.easecation.bedrockmotion.pack.definitions.AnimationDefinitions;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.*;
import net.minecraft.client.renderer.texture.OverlayTexture;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import com.mojang.math.Axis;
import net.minecraft.world.phys.Vec3;
import org.cube.converter.data.bedrock.controller.BedrockRenderController;
import org.joml.Matrix4f;
import org.oryxel.viabedrockutility.adapter.McBoneModel;
import org.oryxel.viabedrockutility.ViaBedrockUtility;
import org.oryxel.viabedrockutility.animation.BedrockFrameTime;
import org.oryxel.viabedrockutility.animation.ModQueries;
import org.oryxel.viabedrockutility.config.LodConfig;
import org.oryxel.viabedrockutility.entity.BedrockEntityMotion;
import org.oryxel.viabedrockutility.entity.CustomEntityTicker;
import org.oryxel.viabedrockutility.entity.CustomEntityHurtTracker;
import org.oryxel.viabedrockutility.entity.CustomSeatOffsetTracker;
import org.oryxel.viabedrockutility.enums.bedrock.ActorFlags;
import org.oryxel.viabedrockutility.neoforge.ViaBedrockUtilityNeoForge;
import org.oryxel.viabedrockutility.material.data.Material;
import org.oryxel.viabedrockutility.mixin.interfaces.IModelPart;
import org.oryxel.viabedrockutility.renderer.model.CustomEntityModel;
import team.unnamed.mocha.parser.ast.Expression;
import org.oryxel.viabedrockutility.material.NoDepthEntityMaterials;
import team.unnamed.mocha.runtime.Scope;
import team.unnamed.mocha.runtime.value.MutableObjectBinding;
import team.unnamed.mocha.runtime.value.Value;

import java.io.IOException;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Getter
public class CustomEntityRenderer<T extends Entity> extends EntityRenderer<T, CustomEntityRenderer.CustomEntityRenderState> {
    private static final Value VAL_TRUE = Value.of(1.0);
    private static final Value VAL_FALSE = Value.of(0.0);
    private final Map<String, Animator> animators = new ConcurrentHashMap<>();
    private final Map<Animator, ExplicitAnimationState> explicitAnimators = new ConcurrentHashMap<>();
    private final Map<CustomEntityModel<?>, McBoneModel> boneModelCache = new IdentityHashMap<>();
    private final Map<Model, FrozenMeshEntry> frozenEntries = new IdentityHashMap<>();
    private final Map<Model, String> frozenFailures = new IdentityHashMap<>();
    private final Map<Model, Boolean> frozenStaticGeometrySafe = new IdentityHashMap<>();
    private final FrozenMeshStateController frozenState = new FrozenMeshStateController();
    // A broken model can throw every frame; preserve the first diagnostic without repeating file I/O.
    private boolean renderFailureReported;
    // Explicit actions must remain visible at distance until their animator finishes.
    private boolean explicitAnimationActive;
    // Metadata changes get one uncached pose refresh before distance freezing resumes.
    private int forcedDynamicAnimationFrames;
    private long queryRebakeNotBeforeNanos;
    private boolean clearFailuresBeforeQueryRebake;
    private boolean hasRetainedAnimatedPose;
    private long poseRevision;
    private int meshBudgetDecisionFrame = Integer.MIN_VALUE;
    private boolean meshRebuildGranted;
    private boolean forceMeshRebuildThisFrame;
    // Resolved once per entity model: each non-wildcard part_visibility rule pre-mapped to its target
    // ModelPart[], plus a snapshot of allParts(). Lets applyPartVisibility iterate arrays every frame
    // instead of doing parsedPV.entrySet() iteration + partsByName.get() (HashMap get/hashCode) and
    // entityModel.allParts() (which builds a fresh List via Stream.collect each call). Same 1:1
    // entity-model ↔ parsed-visibility pairing as boneModelCache, so the model is a safe cache key.
    private final Map<CustomEntityModel<?>, ResolvedPartVisibility> partVisibilityCache = new IdentityHashMap<>();
    private static final ModelPart[] EMPTY_MODEL_PARTS = new ModelPart[0];
    private final LayeredScope reusableFrameScope = new LayeredScope(Scope.create());
    // Reused across frames instead of allocating a new MutableObjectBinding (and its backing
    // CaseInsensitiveStringHashMap, which lowercases + double-puts every key on every set) every frame.
    // Entity flags and nullable ids are updated only when their value changes, so no clear() or full
    // flag-map rewrite is needed. This was the one buildFrameScope allocation left after the
    // earlier GC pass; it drove ~2.6% toLowerCase + a chunk of putVal/hashCode on the render thread.
    private final MutableObjectBinding reusableQueryBinding = new MutableObjectBinding();
    private final CustomEntityTicker.EntityQueryState reusableEntityQueryState =
            new CustomEntityTicker.EntityQueryState();

    // Cached max visible-bounds across models (recomputed only when the model set size changes),
    // avoiding the repeated model-list scan in getVisualBoundingBox. The AABB itself is still
    // allocated per call — MC's AABB is immutable and has no in-place setter, so it cannot be reused.
    private int boundsCacheModelsSize = -1;
    private float cachedMaxHalfWidth = 0.5f;
    private float cachedMaxHeight = 2.0f;
    private float cachedOffsetY = 1.0f;

    private final CustomEntityTicker ticker;
    /** Dedicated immediate buffer source for stencil passes (bypasses Iris FullyBufferedMultiBufferSource batching). */
    private static MultiBufferSource.BufferSource stencilImmediate;

    private static MultiBufferSource.BufferSource getStencilImmediate() {
        MultiBufferSource.BufferSource bs = stencilImmediate;
        if (bs == null) {
            bs = MultiBufferSource.immediate(new com.mojang.blaze3d.vertex.ByteBufferBuilder(65536));
            stencilImmediate = bs;
        }
        return bs;
    }

    private final List<Model> models;

    // Bedrock-style head/body rotation simulation (per-entity)
    private float smoothedHeadYaw;
    private float smoothedHeadPitch;
    private float simulatedBodyYaw;
    private float lastSignificantHeadYaw;  // last head yaw that triggered delay reset
    private long headStableStartMs;         // when head last became "stable"
    private boolean rotationInitialized;

    public CustomEntityRenderer(final CustomEntityTicker ticker, final List<Model> models, EntityRendererProvider.Context context) {
        super(context);
        this.models = models;
        this.ticker = ticker;
        this.ticker.bindPropertyQueries(this.reusableQueryBinding);
    }

    // Use identity hash as initial offset so different entities' LOD frames are evenly distributed
    private int renderFrameCounter = System.identityHashCode(this);

    @Override
    public void render(CustomEntityRenderState state, PoseStack matrices, MultiBufferSource vertexConsumers, int light) {
        var ecPerf = net.minecraft.util.profiling.Profiler.get();
        ecPerf.push("ec:viabedrockutility/entity");
        try {
            // Distance-based render culling: completely skip rendering for very distant entities
            // 只绕过本模组的距离裁剪，保留原有视锥判定。
            boolean fullRate = FrozenMeshAnimationPolicy.fullRate(state.modQueries);
            if (!fullRate && LodConfig.getInstance().shouldSkipRender(state.getDistanceFromCamera())) {
                return;
            }

            this.renderFrameCounter++;

            LodConfig config = LodConfig.getInstance();
            if (!config.isFrozenMeshEnabled() && !this.frozenEntries.isEmpty()) {
                this.invalidateFrozenMeshes("cache_disabled");
            }
            boolean queryRebakePending = this.isQueryRebakePending();
            boolean allowFrozenPose = config.isFrozenMeshEnabled()
                    && !this.explicitAnimationActive
                    && this.forcedDynamicAnimationFrames == 0
                    && state.modQueries == null
                    && !queryRebakePending;
            FrozenMeshState currentFrozenState = this.frozenState.update(
                    allowFrozenPose, state.getDistanceFromCamera(),
                    config.getFrozenMeshEnterDistance(), config.getFrozenMeshExitDistance());
            boolean useFrozenPose = currentFrozenState != FrozenMeshState.DYNAMIC;
            boolean initializeFrozenPose = this.frozenState.requiresInitialPose(this.hasRetainedAnimatedPose);

            // Distance-based LOD: skip animation computation for distant entities (configurable)
            // 骨骼和网格必须同步更新，关键实体不消耗普通实体的两项预算。
            boolean forceAnimationUpdate = fullRate || initializeFrozenPose || this.explicitAnimationActive
                    || this.forcedDynamicAnimationFrames > 0;
            this.forceMeshRebuildThisFrame = forceAnimationUpdate;
            boolean shouldAnimate = forceAnimationUpdate || (!useFrozenPose
                    && config.shouldAnimate(state.getDistanceFromCamera(), this.renderFrameCounter));

            // Per-frame animation budget: distance LOD doesn't throttle near entities, so a dense lobby would
            // animate every one of them every frame. Cap the number of full-rate animations per frame; entities
            // that exhaust the budget fall back to a staggered cadence (renderFrameCounter is identityHashCode-
            // seeded, spreading the throttled updates across frames) so they still animate, just less often.
            if (shouldAnimate && !forceAnimationUpdate && !AnimationBudget.tryAcquire()) {
                final int interval = config.getAnimationThrottleInterval();
                shouldAnimate = interval <= 1 || (this.renderFrameCounter % interval == 0);
            }
            // Once every model layer has a reusable pose mesh, animation and mesh expansion become one
            // operation. If this entity misses the rotating rebuild budget, keep both its bones and GPU
            // mesh at the previous revision instead of calculating a pose that cannot be displayed.
            if (shouldAnimate && !forceAnimationUpdate && config.isFrozenMeshEnabled()
                    && this.hasCompleteReusablePoseMesh() && !this.tryAcquireMeshRebuildBudget()) {
                shouldAnimate = false;
                VbuRenderMetrics.recordPoseMeshBudgetDeferral();
            }

            Scope frameScope;
            if (shouldAnimate) {
                ecPerf.push("ec:viabedrockutility/entity/animation");
                try {
                    // Build per-frame scope with all query bindings, execute pre_animation, set up animators
                    frameScope = this.buildFrameScope(state);
                    this.ticker.runPreAnimationTask(frameScope);
                    for (Animator animator : this.animators.values()) {
                        animator.setBaseScope(frameScope);
                    }
                    this.evaluateAnimationConditions(frameScope);

                    // Tick animation controllers (evaluate transitions, update blend weights)
                    for (AnimationControllerInstance ci : this.ticker.getControllerInstances()) {
                        ci.setBaseScope(frameScope);
                        ci.tick(frameScope);
                    }
                } finally {
                    ecPerf.pop();
                }
            } else {
                frameScope = null;
            }

            if (shouldAnimate) {
                this.poseRevision++;
            }

            float s = (this.ticker.getScale() != null) ? this.ticker.getScale() : 1.0F;
            final int lastImmediateIndex = (config.isFrozenMeshEnabled() && this.models.size() > 1)
                    ? lastImmediateLayerIndex(this.models, this.frozenFailures)
                    : -1;
            int modelIndex = 0;
            for (Model model : this.models) {
                final int currentModelIndex = modelIndex++;
                matrices.pushPose();

                this.setupTransforms(state, matrices);
                matrices.scale(-s, -s, s);
                matrices.translate(0.0F, -1.501F, 0.0F);

                if (shouldAnimate) {
                    ecPerf.push("ec:viabedrockutility/entity/pose");
                    try {
                        final McBoneModel boneModel = boneModelCache.computeIfAbsent(model.model(), McBoneModel::new);

                        // Reset all bones to default pose before additive animation blending
                        boneModel.resetAllBones();

                        this.animators.values().forEach(animator -> {
                            try {
                                animator.animate(boneModel);
                            } catch (IOException e) {
                                throw new RuntimeException(e);
                            }
                        });

                        // Apply animation controller animations
                        for (AnimationControllerInstance ci : this.ticker.getControllerInstances()) {
                            ci.animate(boneModel);
                        }

                        // Apply part_visibility
                        if (model.parsedPartVisibility() != null && !model.parsedPartVisibility().isEmpty()) {
                            applyPartVisibility(model.model(), model.parsedPartVisibility(), frameScope);
                        }
                        if (model.uvAnim() != null) {
                            model.uvAnim().update(frameScope);
                        }
                        this.hasRetainedAnimatedPose = true;
                    } finally {
                        ecPerf.pop();
                    }
                }

                try {
                    if (model.boneMaterialRules() != null && !model.boneMaterialRules().isEmpty()) {
                        if (frameScope == null && model.overlay() != null) {
                            frameScope = this.buildFrameScope(state);
                            this.ticker.runPreAnimationTask(frameScope);
                        }
                        int boneVertexColor = model.overlay() == null ? -1 : model.overlay().evaluate(frameScope);
                        renderBoneMaterialPasses(state, model, matrices, vertexConsumers, light, boneVertexColor);
                    } else {
                        Material.MaterialInfo skinningColor = EntityBoneMaterialPlanner.effectiveInfo(model.material);
                        RenderControllerOverlay overlay = model.overlay();
                        int vertexColor = -1;
                        RenderType renderType = null;
                        if (skinningColor != null) {
                            if (overlay == null) {
                                renderType = skinningColor.build().apply(model.texture);
                            } else {
                                if (frameScope == null) {
                                    frameScope = this.buildFrameScope(state);
                                    this.ticker.runPreAnimationTask(frameScope);
                                }
                                vertexColor = overlay.evaluate(frameScope);
                                renderType = NoDepthEntityMaterials.getWithOverlay(model.texture, skinningColor);
                            }
                        }
                        if (renderType != null) {
                            boolean flatLight = (model.controller() != null && model.controller().ignoreLighting())
                                    || skinningColor.getDefines().contains("USE_EMISSIVE") && (overlay != null || !skinningColor.alphaIsLighting());

                            int effectiveLight = light;
                            if (flatLight) {
                                effectiveLight = LightTexture.FULL_BRIGHT;
                            } else if (model.controller() != null && model.controller().lightColorMultiplier() != 1.0F) {
                                effectiveLight = scaleLight(light, model.controller().lightColorMultiplier());
                            }

                            boolean queuedCachedMesh = false;
                            if (config.isFrozenMeshEnabled() && model.uvAnim() == null && overlay == null
                                    && currentModelIndex > lastImmediateIndex) {
                                queuedCachedMesh = this.tryQueuePoseMesh(
                                        state, model, renderType, vertexConsumers, effectiveLight, flatLight,
                                        matrices.last().pose());
                            } else if (currentModelIndex <= lastImmediateIndex) {
                                FrozenMeshEntry stale = this.frozenEntries.remove(model);
                                if (stale != null && stale.isValid()) {
                                    FrozenEntityMeshCache.global().remove(stale, "layer_order");
                                }
                            }
                            if (useFrozenPose) {
                                VbuRenderMetrics.recordFrozenCandidate();
                            }
                            if (!queuedCachedMesh) {
                                boolean stencilPass = skinningColor.hasStencilState();
                                boolean irisShadow = stencilPass
                                        && net.neoforged.fml.ModList.get().isLoaded("iris")
                                        && org.oryxel.viabedrockutility.renderer.iris.RigidMeshIris.shadow();
                                if (!irisShadow) {
                                    try {
                                        MultiBufferSource.BufferSource activeBuffer = stencilPass
                                                ? (vertexConsumers instanceof MultiBufferSource.BufferSource bs ? bs : getStencilImmediate())
                                                : null;
                                        VertexConsumer vertexConsumer = (activeBuffer != null ? activeBuffer : vertexConsumers).getBuffer(renderType);
                                        if (model.uvAnim() != null) {
                                            vertexConsumer = model.uvAnim().wrap(vertexConsumer);
                                        }
                                        VbuCompileScratch.FLAT_NORMAL = flatLight;
                                        model.model.renderToBuffer(
                                                matrices, vertexConsumer, effectiveLight, state.packedOverlay(), vertexColor);
                                        if (activeBuffer != null) {
                                            activeBuffer.endBatch(renderType);
                                        }
                                    } finally {
                                        if (stencilPass) {
                                            org.oryxel.viabedrockutility.material.StencilStateGuard.restoreDefault();
                                        }
                                    }
                                }
                            }
                        }
                    }
                } catch (StackOverflowError soe) {
                    if (!this.renderFailureReported) {
                        this.renderFailureReported = true;
                        ViaBedrockUtilityNeoForge.LOGGER.error(
                                "[VBU] StackOverflow rendering model! key='{}', geometry='{}', texture='{}'",
                                model.key(), model.geometry(), model.texture());
                        dumpModelHierarchy(model.model().root(), "", 0);
                    }
                } catch (Exception e) {
                    if (!this.renderFailureReported) {
                        this.renderFailureReported = true;
                        ViaBedrockUtilityNeoForge.LOGGER.warn(
                                "[Render] Error rendering model key={}, texture={}",
                                model.key(), model.texture(), e);
                    }
                } finally {
                    // Always clear the flat-normal flag after each model so it never leaks into the next one
                    // (which may not be emissive). Render-thread only, so no synchronization needed.
                    VbuCompileScratch.FLAT_NORMAL = false;
                }

                matrices.popPose();
            }
            if (this.frozenState.state() == FrozenMeshState.BAKE_PENDING) {
                this.frozenState.bakingComplete();
            }
            if (this.forcedDynamicAnimationFrames > 0) {
                this.forcedDynamicAnimationFrames--;
            }
            if (this.explicitAnimationActive) {
                boolean freezeAfterCompletedCycle = config.isFrozenMeshEnabled()
                        && state.getDistanceFromCamera() >= config.getFrozenMeshEnterDistance();
                this.updateExplicitAnimationState(freezeAfterCompletedCycle);
            }
            super.render(state, matrices, vertexConsumers, light);
        } finally {
            ecPerf.pop();
        }
    }

    private void updateExplicitAnimationState(boolean freezeAfterCompletedCycle) {
        boolean active = false;
        long nowNanos = System.nanoTime();
        for (Map.Entry<Animator, ExplicitAnimationState> entry : this.explicitAnimators.entrySet()) {
            Animator animator = entry.getKey();
            ExplicitAnimationState animation = entry.getValue();
            if (animation.shouldRelease(nowNanos, freezeAfterCompletedCycle)) {
                this.explicitAnimators.remove(animator, animation);
            } else {
                active = true;
            }
        }
        this.explicitAnimationActive = active;
    }

    /** Wakes this entity for an explicit server-triggered animation. */
    public void requestExplicitAnimation() {
        this.explicitAnimationActive = true;
        this.invalidateFrozenPose("explicit_animation");
    }

    /** Refreshes one pose after a server metadata/query value changed. */
    public void requestAnimationRefresh() {
        this.forcedDynamicAnimationFrames = Math.max(this.forcedDynamicAnimationFrames, 1);
        this.queryRebakeNotBeforeNanos = System.nanoTime()
                + FrozenMeshAnimationPolicy.QUERY_REBAKE_STABLE_NANOS;
        this.clearFailuresBeforeQueryRebake = true;
        this.invalidateFrozenPose("query_changed");
    }

    private boolean isQueryRebakePending() {
        if (this.queryRebakeNotBeforeNanos == 0L) {
            return false;
        }
        if (FrozenMeshAnimationPolicy.queryRebakePending(
                this.queryRebakeNotBeforeNanos, System.nanoTime())) {
            return true;
        }
        this.queryRebakeNotBeforeNanos = 0L;
        if (this.clearFailuresBeforeQueryRebake) {
            this.frozenFailures.clear();
            this.clearFailuresBeforeQueryRebake = false;
        }
        return false;
    }

    /**
     * Returns the index of the last model layer that must be drawn immediately into
     * {@code vertexConsumers} instead of deferred via {@link FrozenMeshDrawQueue}, or {@code -1}
     * if all layers are eligible for deferred frozen rendering. Any layer at or before this index
     * must draw immediately to preserve intra-entity Bedrock render-controller order.
     */
    static int lastImmediateLayerIndex(List<Model> models, Map<Model, String> frozenFailures) {
        for (int i = models.size() - 1; i >= 0; i--) {
            if (requiresImmediateDraw(models.get(i), frozenFailures)) {
                return i;
            }
        }
        return -1;
    }

    private static java.util.Set<net.minecraft.client.model.geom.ModelPart> withCubeGroupParents(
            java.util.List<net.minecraft.client.model.geom.ModelPart> allParts,
            java.util.Set<net.minecraft.client.model.geom.ModelPart> included) {
        java.util.Set<net.minecraft.client.model.geom.ModelPart> keep =
                java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        keep.addAll(included);
        for (net.minecraft.client.model.geom.ModelPart part : allParts) {
            var ext = (org.oryxel.viabedrockutility.mixin.interfaces.IModelPart) (Object) part;
            for (net.minecraft.client.model.geom.ModelPart child : ext.viaBedrockUtility$getChildren().values()) {
                var childExt = (org.oryxel.viabedrockutility.mixin.interfaces.IModelPart) (Object) child;
                if (childExt.viaBedrockUtility$isCubeGroup() && included.contains(child)) {
                    keep.add(part);
                    break;
                }
            }
        }
        return keep;
    }

    private void renderBoneMaterialPasses(CustomEntityRenderState state, Model model,
                                          PoseStack matrices, MultiBufferSource vertexConsumers,
                                          int light, int vertexColor) {
        List<EntityBoneMaterialPlanner.PlannedBonePass> passes =
                EntityBoneMaterialPlanner.planPasses(model.boneMaterialRules(), model.model().root());
        if (passes.isEmpty()) {
            return;
        }
        boolean anyStencil = passes.stream().anyMatch(EntityBoneMaterialPlanner.PlannedBonePass::hasStencil);
        boolean irisShadow = anyStencil
                && net.neoforged.fml.ModList.get().isLoaded("iris")
                && org.oryxel.viabedrockutility.renderer.iris.RigidMeshIris.shadow();
        List<EntityBoneMaterialPlanner.PlannedBonePass> stencilWriters = anyStencil && !irisShadow
                ? passes.stream().filter(EntityBoneMaterialPlanner.PlannedBonePass::writesStencil).toList()
                : List.of();
        List<net.minecraft.client.model.geom.ModelPart> allParts = model.model().allParts();
        boolean[] savedSkip = new boolean[allParts.size()];
        for (int i = 0; i < allParts.size(); i++) {
            savedSkip[i] = allParts.get(i).skipDraw;
        }
        try {
            for (EntityBoneMaterialPlanner.PlannedBonePass pass : passes) {
                if (irisShadow && pass.hasStencil()) {
                    continue;
                }
                Material.MaterialInfo info = EntityBoneMaterialPlanner.effectiveInfo(pass.material());
                if (info == null) {
                    continue;
                }
                RenderType passType = model.overlay() == null
                        ? info.build().apply(model.texture())
                        : NoDepthEntityMaterials.getWithOverlay(model.texture(), info);
                if (passType == null) {
                    continue;
                }
                boolean flatLight = (model.controller() != null && model.controller().ignoreLighting())
                        || info.getDefines().contains("USE_EMISSIVE") && (model.overlay() != null || !info.alphaIsLighting());
                int effectiveLight = flatLight ? LightTexture.FULL_BRIGHT
                        : (model.controller() != null && model.controller().lightColorMultiplier() != 1.0F
                        ? scaleLight(light, model.controller().lightColorMultiplier()) : light);

                java.util.Set<net.minecraft.client.model.geom.ModelPart> keepDraw =
                        withCubeGroupParents(allParts, pass.includedParts());
                for (int i = 0; i < allParts.size(); i++) {
                    var part = allParts.get(i);
                    part.skipDraw = savedSkip[i] || !keepDraw.contains(part);
                }
                MultiBufferSource.BufferSource stencilBuffer = anyStencil
                        ? (vertexConsumers instanceof MultiBufferSource.BufferSource bs ? bs : getStencilImmediate())
                        : null;
                VertexConsumer consumer = (stencilBuffer != null ? stencilBuffer : vertexConsumers).getBuffer(passType);
                if (model.uvAnim() != null) {
                    consumer = model.uvAnim().wrap(consumer);
                }
                VbuCompileScratch.FLAT_NORMAL = flatLight;
                model.model().renderToBuffer(matrices, consumer, effectiveLight, state.packedOverlay(), vertexColor);
                if (stencilBuffer != null) {
                    stencilBuffer.endBatch(passType);
                }
            }
            if (!stencilWriters.isEmpty()) {
                MultiBufferSource.BufferSource unmarkBuffer =
                        vertexConsumers instanceof MultiBufferSource.BufferSource bs ? bs : getStencilImmediate();
                for (EntityBoneMaterialPlanner.PlannedBonePass writer : stencilWriters) {
                    Material.MaterialInfo info = EntityBoneMaterialPlanner.effectiveInfo(writer.material());
                    if (info == null) {
                        continue;
                    }
                    RenderType unmarkType = NoDepthEntityMaterials.getStencilUnmark(model.texture(), info);
                    java.util.Set<net.minecraft.client.model.geom.ModelPart> keepWriter =
                            withCubeGroupParents(allParts, writer.includedParts());
                    for (int i = 0; i < allParts.size(); i++) {
                        var part = allParts.get(i);
                        part.skipDraw = savedSkip[i] || !keepWriter.contains(part);
                    }
                    VertexConsumer consumer = unmarkBuffer.getBuffer(unmarkType);
                    VbuCompileScratch.FLAT_NORMAL = false;
                    model.model().renderToBuffer(matrices, consumer, LightTexture.FULL_BRIGHT,
                            state.packedOverlay(), -1);
                    unmarkBuffer.endBatch(unmarkType);
                }
            }
        } finally {
            VbuCompileScratch.FLAT_NORMAL = false;
            for (int i = 0; i < allParts.size(); i++) {
                allParts.get(i).skipDraw = savedSkip[i];
            }
            if (anyStencil) {
                org.oryxel.viabedrockutility.material.StencilStateGuard.restoreDefault();
            }
        }
    }

    static boolean requiresImmediateDraw(Model model, Map<Model, String> frozenFailures) {
        if (model.uvAnim() != null || model.overlay() != null) {
            return true;
        }
        if (frozenFailures != null && frozenFailures.containsKey(model)) {
            return true;
        }
        if (model.boneMaterialRules() != null && !model.boneMaterialRules().isEmpty()) {
            for (EntityBoneMaterialPlanner.BoneMaterialRule rule : model.boneMaterialRules()) {
                Material.MaterialInfo info = EntityBoneMaterialPlanner.effectiveInfo(rule.material());
                if (info != null && (info.ignoresDepth()
                        || info.getStates().contains("Blending")
                        || NoDepthEntityMaterials.requiresCustomDepthTestedPipeline(info))) {
                    return true;
                }
            }
        }
        if (model.material() == null || model.material().info() == null) {
            return false;
        }
        Material.MaterialInfo skinningColor = EntityBoneMaterialPlanner.effectiveInfo(model.material());
        if (skinningColor == null) {
            return false;
        }
        return skinningColor.ignoresDepth()
                || skinningColor.getStates().contains("Blending")
                || NoDepthEntityMaterials.requiresCustomDepthTestedPipeline(skinningColor);
    }

    boolean tryQueuePoseMesh(CustomEntityRenderState state, Model model, RenderType renderType, MultiBufferSource vertexConsumers,
                                     int effectiveLight, boolean flatLight, Matrix4f rootPose) {
        // 受击只切换本帧 overlay；必须在读取、烘焙或失效任何姿态网格之前退出。
        if (!state.canUsePoseMesh(true)) {
            return false;
        }
        FrozenMeshEntry entry = this.frozenEntries.get(model);
        if (!FrozenMeshEligibility.isRenderContextEligible(
                        renderType, model.texture(), vertexConsumers)
                || !this.frozenStaticGeometrySafe.computeIfAbsent(
                        model, ignored -> !FrozenMeshEligibility.hasDynamicUv(model.model()))) {
            if (entry != null && entry.isValid()) {
                FrozenEntityMeshCache.global().remove(entry, "eligibility");
                this.frozenEntries.remove(model);
            }
            this.frozenFailures.put(model, "eligibility");
            VbuRenderMetrics.recordFrozenFallback("eligibility", 1);
            return false;
        }
        String priorFailure = this.frozenFailures.get(model);
        if (priorFailure != null) {
            VbuRenderMetrics.recordFrozenFallback(priorFailure, 1);
            return entry != null && FrozenEntityMeshCache.global().touch(entry)
                    && FrozenMeshDrawQueue.enqueue(
                            entry, rootPose, model.model(), effectiveLight, flatLight);
        }

        if (entry != null && entry.isFailed()) {
            this.frozenEntries.remove(model);
            this.frozenFailures.put(model, "draw_error");
            return false;
        }
        if (entry != null && !entry.isValid()) {
            this.frozenEntries.remove(model);
            entry = null;
            this.frozenState.requestBake();
        }

        boolean stalePose = entry == null
                || entry.poseRevision() != this.poseRevision
                || entry.packedLight() != effectiveLight
                || entry.renderType() != renderType;
        if (stalePose && this.tryAcquireMeshRebuildBudget()) {
            FrozenMeshEntry previous = entry;
            entry = this.bakeFrozenMesh(model, renderType, effectiveLight, flatLight);
            if (entry != null) {
                this.frozenEntries.put(model, entry);
            } else {
                entry = previous;
                if (previous != null && previous.isValid()) {
                    // A transient upload failure must not strand an otherwise drawable entity on an
                    // old pose forever. Retain the old mesh now and retry on a later budget window.
                    this.frozenFailures.remove(model);
                }
            }
            if (previous != null && entry != previous && previous.isValid()) {
                FrozenEntityMeshCache.global().remove(previous,
                        previous.packedLight() != effectiveLight ? "light"
                                : previous.renderType() != renderType ? "material" : "pose_changed");
            }
        }

        if (entry == null || !FrozenEntityMeshCache.global().touch(entry)) {
            this.frozenEntries.remove(model);
            return false;
        }
        if (!stalePose || entry.poseRevision() != this.poseRevision) {
            VbuRenderMetrics.recordFrozenCacheHit();
        }
        if (entry.poseRevision() != this.poseRevision) {
            VbuRenderMetrics.recordPoseMeshStaleDraw();
        }

        if (!FrozenMeshDrawQueue.enqueue(
                entry, rootPose, model.model(), effectiveLight, flatLight)) {
            VbuRenderMetrics.recordFrozenFallback("draw_error", 1);
            return false;
        }
        return true;
    }

    private boolean tryAcquireMeshRebuildBudget() {
        if (this.forceMeshRebuildThisFrame) {
            return true;
        }
        if (this.meshBudgetDecisionFrame != this.renderFrameCounter) {
            this.meshBudgetDecisionFrame = this.renderFrameCounter;
            this.meshRebuildGranted = PoseMeshRebuildBudget.tryAcquire();
        }
        return this.meshRebuildGranted;
    }

    private boolean hasCompleteReusablePoseMesh() {
        if (this.models.isEmpty() || this.frozenEntries.size() < this.models.size()) {
            return false;
        }
        for (Model model : this.models) {
            FrozenMeshEntry entry = this.frozenEntries.get(model);
            if (entry == null || !entry.isValid() || entry.isFailed()) {
                return false;
            }
        }
        return true;
    }

    private FrozenMeshEntry bakeFrozenMesh(Model model, RenderType renderType,
                                           int effectiveLight, boolean flatLight) {
        var ecPerf = net.minecraft.util.profiling.Profiler.get();
        ecPerf.push("ec:viabedrockutility/frozen/bake");
        try {
            try (ByteBufferBuilder allocation = new ByteBufferBuilder(renderType.bufferSize())) {
                BufferBuilder builder = new BufferBuilder(allocation, renderType.mode(), renderType.format());
                PoseStack identityPose = new PoseStack();
                VbuCompileScratch.FLAT_NORMAL = flatLight;
                model.model().renderToBuffer(
                        identityPose, builder, effectiveLight, OverlayTexture.pack(0, 10));
                try (MeshData mesh = builder.build()) {
                    if (mesh == null || mesh.drawState().vertexCount() < 128) {
                        this.frozenFailures.put(model, "too_small");
                        VbuRenderMetrics.recordFrozenFallback("too_small", 1);
                        return null;
                    }
                    FrozenMeshBackend.Handle handle = FrozenMeshDrawQueue.upload(
                            model.key() + "/" + model.geometry(), mesh.vertexBuffer());
                    FrozenMeshEntry entry = new FrozenMeshEntry(
                            handle, renderType, mesh.drawState().vertexCount(),
                            mesh.drawState().indexCount(), mesh.drawState().mode(), effectiveLight,
                            this.poseRevision);
                    if (!FrozenEntityMeshCache.global().add(entry)) {
                        this.frozenFailures.put(model, "cache_full");
                        VbuRenderMetrics.recordFrozenFallback("cache_full", 1);
                        return null;
                    }
                    VbuRenderMetrics.recordFrozenUpload(entry.sizeBytes());
                    return entry;
                }
            } catch (Throwable error) {
                this.frozenFailures.put(model, "upload_error");
                VbuRenderMetrics.recordFrozenFallback("upload_error", 1);
                ViaBedrockUtilityNeoForge.LOGGER.debug(
                        "[FrozenMesh] Failed to bake model key={}, geometry={}",
                        model.key(), model.geometry(), error);
                return null;
            } finally {
                VbuCompileScratch.FLAT_NORMAL = false;
            }
        } finally {
            ecPerf.pop();
        }
    }

    public void invalidateFrozenMeshes(String reason) {
        this.removeFrozenEntries(reason);
        this.frozenFailures.clear();
        this.frozenStaticGeometrySafe.clear();
        if ("model_change".equals(reason)) {
            this.hasRetainedAnimatedPose = false;
        }
        this.frozenState.reset();
    }

    private void invalidateFrozenPose(String reason) {
        // Preserve the previous GPU mesh as a safe visual fallback until the rebuild budget grants
        // this entity a slot. The next animated pose receives another revision as normal.
        this.poseRevision++;
        this.frozenState.reset();
    }

    private void removeFrozenEntries(String reason) {
        for (FrozenMeshEntry entry : this.frozenEntries.values()) {
            if (entry.isValid()) {
                FrozenEntityMeshCache.global().remove(entry, reason);
            }
        }
        this.frozenEntries.clear();
    }

    // Bedrock render controller "light_color_multiplier": a scalar applied to the light color
    // reaching the entity (>1 brightens beyond ambient, <1 darkens; default 1.0). Java has no RGB
    // light color - lighting arrives as a packed lightmap coord (block in low 16 bits, sky in high
    // 16, each a level<<4 in 0..240). Approximate by scaling both coord components by the multiplier
    // and clamping to the legal 0..240 (0xF0) range, then repacking. Independent of LightTexture
    // unpack helpers to avoid level-vs-coord ambiguity.
    private static int scaleLight(final int packedLight, final float multiplier) {
        final int block = packedLight & 0xFFFF;
        final int sky = (packedLight >> 16) & 0xFFFF;
        final int scaledBlock = Mth.clamp(Math.round(block * multiplier), 0, 0xF0);
        final int scaledSky = Mth.clamp(Math.round(sky * multiplier), 0, 0xF0);
        return (scaledSky << 16) | scaledBlock;
    }

    @Override
    protected boolean affectedByCulling(T entity) {
        for (Model model : this.models) {
            var material = model.material().info();
            var skinningColor = material.getVariants().get("skinning_color");
            if (material.ignoresDepth() || (skinningColor != null && skinningColor.ignoresDepth())) {
                return false;
            }
        }
        return super.affectedByCulling(entity);
    }

    @Override
    public boolean shouldRender(T entity, Frustum frustum, double x, double y, double z) {
        if (!frustum.isVisible(getVisualBoundingBox(entity))) return false;
        double d = 64.0F * Entity.getViewScale();
        return entity.distanceToSqr(x, y, z) <= d * d;
    }

    /**
     * Constructs a bounding box from geometry visible_bounds (width/height/offset) and entity scale,
     * rather than the entity's collision box which may be much smaller than the rendered model.
     */
    private net.minecraft.world.phys.AABB getVisualBoundingBox(T entity) {
        float scale = (this.ticker.getScale() != null) ? this.ticker.getScale() : 1.0f;

        // Cache the max visible bounds across models; recompute only when the model set changes.
        if (this.boundsCacheModelsSize != this.models.size()) {
            this.boundsCacheModelsSize = this.models.size();
            float maxHalfWidth = 0.5f;
            float maxHeight = 2.0f;
            float offsetY = 1.0f;
            for (Model model : this.models) {
                var vb = model.visibleBounds();
                if (vb != null) {
                    maxHalfWidth = Math.max(maxHalfWidth, vb.width() / 2.0f);
                    maxHeight = Math.max(maxHeight, vb.height());
                    offsetY = vb.offsetY();
                }
            }
            this.cachedMaxHalfWidth = maxHalfWidth;
            this.cachedMaxHeight = maxHeight;
            this.cachedOffsetY = offsetY;
        }

        float maxHalfWidth = this.cachedMaxHalfWidth * scale;
        float maxHeight = this.cachedMaxHeight * scale;
        float offsetY = this.cachedOffsetY * scale;

        double ex = entity.getX();
        double ey = entity.getY();
        double ez = entity.getZ();
        double cy = ey + offsetY; // center Y of the visible bounds
        return new net.minecraft.world.phys.AABB(
                ex - maxHalfWidth, cy - maxHeight / 2.0, ez - maxHalfWidth,
                ex + maxHalfWidth, cy + maxHeight / 2.0, ez + maxHalfWidth
        );
    }

    @Override
    public void extractRenderState(T entity, CustomEntityRenderState state, float tickDelta) {
        super.extractRenderState(entity, state, tickDelta);
        state.setCustomRenderer(this);
        state.modQueries = ModQueries.binding(entity.getUUID());
        final CustomEntityHurtTracker hurtTracker = ViaBedrockUtility.getInstance().getPayloadHandler()
                .getCustomEntityHurtTracker();
        state.extractHealthState(entity.getUUID(), entity.isAlive(), hurtTracker,
                hurtTracker.currentTick(entity.level()));
        // Update entity position for particle spawning
        this.ticker.setEntityPosition(new org.joml.Vector3f((float) entity.getX(), (float) entity.getY(), (float) entity.getZ()));
        final CustomSeatOffsetTracker.SeatOffset seatOffset = ViaBedrockUtility.getInstance().getPayloadHandler()
                .getCustomSeatOffsetTracker().get(entity.getUUID());
        final Entity vehicle = entity.getVehicle();
        if (seatOffset != null && seatOffset.lockRotation() && vehicle != null) {
            // Locked passenger follows carrier body yaw directly with zero 500ms simulatedBodyYaw delay.
            final float vehicleYaw = (vehicle instanceof LivingEntity living)
                    ? Mth.rotLerp(tickDelta, living.yBodyRotO, living.yBodyRot)
                    : vehicle.getYRot(tickDelta);
            final float lockedYaw = CustomSeatOffsetTracker.resolveLockedYaw(vehicleYaw, seatOffset);
            this.smoothedHeadYaw = lockedYaw;
            this.smoothedHeadPitch = 0.0F;
            this.simulatedBodyYaw = lockedYaw;
            this.lastSignificantHeadYaw = lockedYaw;
            this.headStableStartMs = System.currentTimeMillis();
            this.rotationInitialized = true;
            state.yaw = lockedYaw;
            state.bodyYaw = lockedYaw;
            state.bodyPitch = 0.0F;
        } else {
            float serverYaw = entity.getYRot(tickDelta);
            float serverPitch = entity.getXRot(tickDelta);
            // Initialize on first frame
            if (!this.rotationInitialized) {
                this.smoothedHeadYaw = serverYaw;
                this.smoothedHeadPitch = serverPitch;
                this.simulatedBodyYaw = serverYaw;
                this.lastSignificantHeadYaw = serverYaw;
                this.headStableStartMs = System.currentTimeMillis();
                this.rotationInitialized = true;
            }

            // --- Head smoothing: fast interpolation towards server values ---
            this.smoothedHeadYaw += Mth.wrapDegrees(serverYaw - this.smoothedHeadYaw) * 0.5F;
            this.smoothedHeadPitch += (serverPitch - this.smoothedHeadPitch) * 0.5F;

            // --- Body delay mechanism (based on vanilla BodyControl) ---
            // Max allowed head-body angle (vanilla: getMaxHeadRotation() = 75 for most mobs)
            float maxHeadRot = 50.0F;
            long now = System.currentTimeMillis();

            if (Math.abs(Mth.wrapDegrees(this.smoothedHeadYaw - this.lastSignificantHeadYaw)) > 15.0F) {
                // Head moved significantly: restart delay, clamp body within range
                this.lastSignificantHeadYaw = this.smoothedHeadYaw;
                this.headStableStartMs = now;
                this.simulatedBodyYaw = Mth.rotateIfNecessary(this.simulatedBodyYaw, this.smoothedHeadYaw, maxHeadRot);
            } else {
                long elapsedMs = now - this.headStableStartMs;
                if (elapsedMs > 500) {
                    // After 0.5s delay: gradually reduce allowed body-head angle over 0.5s
                    float progress = Mth.clamp((elapsedMs - 500) / 500.0F, 0.0F, 1.0F);
                    float maxAngle = maxHeadRot * (1.0F - progress);
                    this.simulatedBodyYaw = Mth.rotateIfNecessary(this.simulatedBodyYaw, this.smoothedHeadYaw, maxAngle);
                }
            }

            state.yaw = this.smoothedHeadYaw;
            state.bodyYaw = this.simulatedBodyYaw;
            state.bodyPitch = this.smoothedHeadPitch;
        }

        // target_x_rotation = head pitch (body pitch ≈ 0 for standing entities)
        // target_y_rotation = head yaw - body yaw (from body delay mechanism)
        state.setTargetXRotation(state.bodyPitch);
        state.setTargetYRotation(Mth.wrapDegrees(state.yaw - state.bodyYaw));

        // Per-frame entity state for MoLang queries
        state.setEntityOnGround(entity.onGround());
        state.setEntityLifeTime(entity.tickCount / 20.0f);
        state.setFrameAlpha(tickDelta);

        // 运动状态只由客户端 tick 推进；多次绘制、LOD 和视锥剔除均不改变动画运动量。
        final BedrockEntityMotion motion = this.ticker.getMotion();
        motion.initialize(entity.tickCount, entity.getX(), entity.getY(), entity.getZ(), entity.getYRot());
        state.distanceTraveled = motion.modifiedDistanceMoved(tickDelta);
        state.setModifiedMoveSpeed(motion.modifiedMoveSpeed(tickDelta,
                this.ticker.entityFlags().contains(ActorFlags.BABY)));
        state.setGroundSpeed(motion.groundSpeed());
        state.setVerticalSpeed(motion.verticalSpeed());

        // position_delta 读取实体运动向量；它不是相邻渲染帧的位置差，也不乘每秒 tick 数。
        final Vec3 movement = entity.getDeltaMovement();
        state.setPositionDeltaX(movement.x);
        state.setPositionDeltaY(movement.y);
        state.setPositionDeltaZ(movement.z);

        // Calculate rotation_to_camera for billboard effect
        final var camera = Minecraft.getInstance().gameRenderer.getMainCamera();
        final Vec3 cameraPos = camera.getPosition();
        final Vec3 camEntityPos = entity.getPosition(tickDelta);
        final double cdx = cameraPos.x - camEntityPos.x;
        final double cdy = cameraPos.y - camEntityPos.y;
        final double cdz = cameraPos.z - camEntityPos.z;
        final double cameraHorizontalDist = Math.sqrt(cdx * cdx + cdz * cdz);
        state.setRotationToCameraX(-(float) Math.toDegrees(Math.atan2(cdy, cameraHorizontalDist)));
        state.setRotationToCameraY(yawToCamera(cdx, cdz));

        state.setDistanceFromCamera(Math.sqrt(cdx * cdx + cdy * cdy + cdz * cdz));
    }

    /**
     * 基岩版 query.rotation_to_camera(1)：从实体看向相机的世界 yaw（南 0、西 90），不扣除实体自身的朝向。
     * 资源动画会自己写死与出生 yaw 对应的补偿角，在这里再叠加 bodyYaw 只有 yaw 为 180 时才碰巧正确。
     */
    static float yawToCamera(double dx, double dz) {
        return (float) Math.toDegrees(Math.atan2(-dx, dz));
    }

    private void setupTransforms(CustomEntityRenderState state, PoseStack matrices) {
        matrices.mulPose(Axis.YP.rotationDegrees(180 - state.bodyYaw));
    }

    /**
     * Builds a per-frame scope with complete query bindings (entity-level + per-frame).
     * Uses LayeredScope on top of entityScope to avoid expensive deep copy.
     */
    private Scope buildFrameScope(CustomEntityRenderState state) {
        reusableFrameScope.reset(this.ticker.getEntityScope());

        // Reuse the instance field instead of allocating a fresh MutableObjectBinding (with its backing
        // CaseInsensitiveStringHashMap) every frame. Entity-level keys are updated incrementally.
        final MutableObjectBinding queryBinding = this.reusableQueryBinding;

        // Entity-level queries (variant, flags) from ticker
        this.ticker.populateEntityQueries(queryBinding, this.reusableEntityQueryState);

        // Per-frame movement and state queries
        queryBinding.set("modified_distance_moved", Value.of(state.getDistanceTraveled()));
        queryBinding.set("modified_move_speed", Value.of(state.getModifiedMoveSpeed()));
        queryBinding.set("frame_alpha", Value.of(state.getFrameAlpha()));
        queryBinding.set("delta_time", Value.of(BedrockFrameTime.INSTANCE.deltaSeconds()));
        queryBinding.set("is_on_ground", state.isEntityOnGround() ? VAL_TRUE : VAL_FALSE);
        queryBinding.set("is_alive", state.isEntityAlive() ? VAL_TRUE : VAL_FALSE);
        queryBinding.set("life_time", Value.of(state.getEntityLifeTime()));
        queryBinding.set("ground_speed", Value.of(state.getGroundSpeed()));
        queryBinding.set("vertical_speed", Value.of(state.getVerticalSpeed()));
        queryBinding.set("distance_from_camera", Value.of(state.getDistanceFromCamera()));

        // Rotation queries
        queryBinding.set("body_y_rotation", Value.of(state.getBodyYaw()));
        queryBinding.set("body_x_rotation", Value.of(state.getBodyPitch()));
        queryBinding.set("target_x_rotation", Value.of(state.getTargetXRotation()));
        queryBinding.set("target_y_rotation", Value.of(state.getTargetYRotation()));
        queryBinding.set("head_x_rotation", Value.of(state.getTargetXRotation()));
        queryBinding.set("head_y_rotation", Value.of(state.getTargetYRotation()));

        queryBinding.set("mod", state.modQueries);

        // Function-type queries
        queryBinding.setFunction("position_delta", (double arg) -> {
            int axis = (int) arg;
            if (axis == 0) return state.getPositionDeltaX();
            if (axis == 1) return state.getPositionDeltaY();
            if (axis == 2) return state.getPositionDeltaZ();
            return 0.0;
        });
        queryBinding.setFunction("rotation_to_camera", (double arg) -> {
            if ((int) arg == 0) return (double) state.getRotationToCameraX();
            if ((int) arg == 1) return (double) state.getRotationToCameraY();
            return 0.0;
        });

        reusableFrameScope.set("query", queryBinding);
        reusableFrameScope.set("q", queryBinding);

        return reusableFrameScope;
    }

    /**
     * Evaluates animation blend weight conditions using pre-parsed expressions.
     */
    private void evaluateAnimationConditions(final Scope frameScope) {
        this.animators.forEach((animId, animator) -> {
            // A server-triggered action is authoritative and must not inherit a similarly named
            // entity-definition condition that can leave its blend weight at zero forever.
            if (this.explicitAnimationActive && this.explicitAnimators.containsKey(animator)) {
                animator.setBlendWeight(1.0f);
                return;
            }
            final List<Expression> parsedCondition = this.ticker.getParsedAnimationConditions().get(animId);
            if (parsedCondition != null) {
                try {
                    float weight = (float) MoLangEngine.eval(frameScope, parsedCondition).getAsNumber();
                    animator.setBlendWeight(weight);
                } catch (Throwable e) {
                    animator.setBlendWeight(0);
                }
            } else {
                animator.setBlendWeight(1.0f);
            }
        });
    }

    @Override
    public CustomEntityRenderState createRenderState() {
        return new CustomEntityRenderState();
    }

    /**
     * @param parsedPartVisibility Pre-parsed part visibility map. Values are Boolean (for "true"/"false" literals)
     *                             or {@code List<Expression>} (for MoLang expressions). Null if no visibility rules.
     * @param uvAnim               Render controller uv_anim state owned by this model instance, or null.
     */
    public record Model(String key, String geometry, CustomEntityModel<CustomEntityRenderState> model, ResourceLocation texture, Material material, BedrockRenderController controller,
                        net.easecation.bedrockmotion.pack.definitions.VisibleBounds visibleBounds,
                        Map<String, Object> parsedPartVisibility, RenderControllerUvAnim uvAnim, RenderControllerOverlay overlay,
                        List<EntityBoneMaterialPlanner.BoneMaterialRule> boneMaterialRules) {
        public Model(String key, String geometry, CustomEntityModel<CustomEntityRenderState> model, ResourceLocation texture,
                     Material material, BedrockRenderController controller,
                     net.easecation.bedrockmotion.pack.definitions.VisibleBounds visibleBounds,
                     Map<String, Object> parsedPartVisibility, RenderControllerUvAnim uvAnim, RenderControllerOverlay overlay) {
            this(key, geometry, model, texture, material, controller, visibleBounds,
                    parsedPartVisibility, uvAnim, overlay, List.of());
        }
    }

    @Getter
    public static class CustomEntityRenderState extends EntityRenderState {
        @Setter private boolean hasRedOverlay;
        /** query.mod.* written for this entity by another mod, or null. */
        private MutableObjectBinding modQueries;

        void extractHealthState(UUID uuid, boolean hostAlive, CustomEntityHurtTracker tracker, long currentTick) {
            final boolean dead = tracker.isDead(uuid);
            this.hasRedOverlay = dead || tracker.isHurt(uuid, currentTick);
            // Interaction 宿主在移除前始终存活，死亡事实来自服务端的实体事件。
            this.entityAlive = hostAlive && !dead;
        }

        int packedOverlay() {
            return hasRedOverlay
                    ? OverlayTexture.pack(OverlayTexture.NO_WHITE_U, OverlayTexture.v(true))
                    : OverlayTexture.NO_OVERLAY;
        }

        boolean canUsePoseMesh(boolean enabled) {
            return enabled && !hasRedOverlay;
        }

        private float yaw, bodyYaw, bodyPitch;
        private float distanceTraveled;
        @Setter
        private CustomEntityRenderer<?> customRenderer;
        @Setter
        private float rotationToCameraX;
        @Setter
        private float rotationToCameraY;
        @Setter
        private float targetXRotation;
        @Setter
        private float targetYRotation;
        // Per-frame entity state for MoLang queries
        @Setter private boolean entityOnGround;
        @Setter private boolean entityAlive;
        @Setter private float entityLifeTime;
        @Setter private double positionDeltaX;
        @Setter private double positionDeltaY;
        @Setter private double positionDeltaZ;
        @Setter private float groundSpeed;
        @Setter private float modifiedMoveSpeed;
        @Setter private float frameAlpha;
        @Setter private float verticalSpeed;
        @Setter private double distanceFromCamera;
    }

    /**
     * @param parsedPV Pre-parsed part visibility map. Values are Boolean or {@code List<Expression>}.
     */
    @SuppressWarnings("unchecked")
    private void applyPartVisibility(CustomEntityModel<?> entityModel, Map<String, Object> parsedPV, Scope scope) {
        // Resolve the rule → ModelPart[] mapping once per model (cached), then iterate arrays per frame
        // — no parsedPV.entrySet() iteration, no partsByName.get() (HashMap get + String hashCode), and
        // no per-frame entityModel.allParts() (which builds a fresh List via Stream.collect each call).
        final ResolvedPartVisibility rv = partVisibilityCache.computeIfAbsent(entityModel, m -> resolvePartVisibility(m, parsedPV));

        final boolean defaultVisible = rv.defaultRule != null ? evalParsedVisibility(rv.defaultRule, scope) : true;

        // Set default visibility for all parts (snapshot array — no per-frame Stream/List allocation)
        final ModelPart[] all = rv.allParts;
        for (int i = 0; i < all.length; i++) {
            all[i].visible = defaultVisible;
        }

        // Override specific bones via pre-resolved target arrays.
        boolean anyHidden = !defaultVisible;
        final Object[] rules = rv.rules;
        final ModelPart[][] targets = rv.targets;
        for (int i = 0; i < rules.length; i++) {
            final boolean vis = evalParsedVisibility(rules[i], scope);
            if (!vis) anyHidden = true;
            final ModelPart[] t = targets[i];
            for (int j = 0; j < t.length; j++) {
                t[j].visible = vis;
            }
        }

        // Post-pass: only needed when some parts are hidden.
        if (anyHidden) {
            ensureAncestorsVisible(entityModel.root());
        }
    }

    /**
     * Builds a {@link ResolvedPartVisibility} for a model: snapshots {@code allParts()} into an array
     * (avoiding the per-frame Stream.collect allocation) and pre-resolves each non-wildcard rule's bone
     * name to its {@code ModelPart[]} via {@code getPartsByName()}. Called once per model, cached in
     * {@link #partVisibilityCache}.
     */
    private static ResolvedPartVisibility resolvePartVisibility(final CustomEntityModel<?> entityModel, final Map<String, Object> parsedPV) {
        final ModelPart[] allParts = entityModel.allParts().toArray(EMPTY_MODEL_PARTS);
        final Object defaultRule = parsedPV.get("*");

        // Count non-wildcard rules (the map may or may not contain a "*" entry).
        int count = parsedPV.size();
        if (defaultRule != null && parsedPV.containsKey("*")) {
            count--;
        }
        final Object[] rules = new Object[count];
        final ModelPart[][] targets = new ModelPart[count][];

        final Map<String, List<ModelPart>> partsByName = entityModel.getPartsByName();
        int i = 0;
        for (Map.Entry<String, Object> entry : parsedPV.entrySet()) {
            if ("*".equals(entry.getKey())) continue;
            rules[i] = entry.getValue();
            final List<ModelPart> matching = partsByName.get(entry.getKey());
            targets[i] = (matching != null && !matching.isEmpty()) ? matching.toArray(EMPTY_MODEL_PARTS) : EMPTY_MODEL_PARTS;
            i++;
        }
        return new ResolvedPartVisibility(allParts, defaultRule, rules, targets);
    }

    /**
     * Per-model resolved part_visibility rules. Built once, reused every frame to avoid HashMap lookups
     * and per-frame List allocation in {@link #applyPartVisibility}.
     */
    private static final class ResolvedPartVisibility {
        final ModelPart[] allParts;     // snapshot of entityModel.allParts()
        final Object defaultRule;       // "*" rule value, or null if no wildcard rule
        final Object[] rules;           // non-wildcard rule values (Boolean or List<Expression>)
        final ModelPart[][] targets;    // targets[i] = parts matching rules[i], pre-resolved

        ResolvedPartVisibility(ModelPart[] allParts, Object defaultRule, Object[] rules, ModelPart[][] targets) {
            this.allParts = allParts;
            this.defaultRule = defaultRule;
            this.rules = rules;
            this.targets = targets;
        }
    }

    /**
     * Bottom-up recursive pass: if any descendant has visible=true,
     * this part must also be visible=true to allow rendering traversal
     * to reach the visible descendant.
     */
    private boolean ensureAncestorsVisible(ModelPart part) {
        return ensureAncestorsVisibleImpl(part, 0);
    }

    private boolean ensureAncestorsVisibleImpl(ModelPart part, int depth) {
        if (depth > 200) {
            if (!this.renderFailureReported) {
                this.renderFailureReported = true;
                ViaBedrockUtilityNeoForge.LOGGER.error(
                        "[VBU] ensureAncestorsVisible depth > 200 - likely cycle! bone='{}'",
                        ((IModelPart) ((Object) part)).viaBedrockUtility$getName());
            }
            return false;
        }
        boolean anyChildVisible = false;
        for (ModelPart child : ((IModelPart) ((Object) part)).viaBedrockUtility$getChildren().values()) {
            if (ensureAncestorsVisibleImpl(child, depth + 1)) {
                anyChildVisible = true;
            }
        }
        if (anyChildVisible) {
            part.visible = true;
        }
        return part.visible;
    }

    /**
     * Dumps ModelPart tree hierarchy to log for debugging cyclic references.
     * Uses IdentityHashSet to detect and report cycles.
     */
    private void dumpModelHierarchy(ModelPart part, String indent, int depth) {
        if (depth > 20) {
            ViaBedrockUtilityNeoForge.LOGGER.error("{}... (truncated at depth 20)", indent);
            return;
        }
        String name = ((IModelPart) ((Object) part)).viaBedrockUtility$getName();
        boolean isVBU = ((IModelPart) ((Object) part)).viaBedrockUtility$isVBUModel();
        Map<String, ModelPart> children = ((IModelPart) ((Object) part)).viaBedrockUtility$getChildren();
        ViaBedrockUtilityNeoForge.LOGGER.error("{}bone='{}' isVBU={} children={} identity={}",
                indent, name, isVBU, children.size(), System.identityHashCode(part));
        for (Map.Entry<String, ModelPart> entry : children.entrySet()) {
            dumpModelHierarchy(entry.getValue(), indent + "  ", depth + 1);
        }
    }

    /**
     * Evaluates a pre-parsed visibility value. Boolean for literal "true"/"false",
     * or {@code List<Expression>} for MoLang expressions (avoids per-frame re-parsing).
     */
    @SuppressWarnings("unchecked")
    private boolean evalParsedVisibility(Object parsedValue, Scope scope) {
        if (parsedValue instanceof Boolean b) return b;
        try {
            return MoLangEngine.eval(scope, (List<Expression>) parsedValue).getAsBoolean();
        } catch (Throwable e) {
            return true;
        }
    }

    public void reset() {
        this.animators.values().forEach(Animator::stop);
        this.animators.clear();
        this.explicitAnimators.clear();
        this.explicitAnimationActive = false;
        this.forcedDynamicAnimationFrames = 0;
        this.queryRebakeNotBeforeNanos = 0L;
        this.clearFailuresBeforeQueryRebake = false;
        this.hasRetainedAnimatedPose = false;
        this.invalidateFrozenMeshes("animation_reset");
    }

    public void play(final AnimationDefinitions.AnimationData data) {
        if (data == null) {
            return;
        }

        Animator animator = new Animator(this.ticker, data);
        Animator replaced = this.animators.put(data.animation().getIdentifier(), animator);
        if (replaced != null) {
            this.explicitAnimators.remove(replaced);
        }
    }

    public void playExplicit(final AnimationDefinitions.AnimationData data) {
        if (data == null) {
            return;
        }

        Animator animator = new Animator(this.ticker, data);
        Animator replaced = this.animators.put(data.animation().getIdentifier(), animator);
        if (replaced != null) {
            this.explicitAnimators.remove(replaced);
        }
        boolean looping = Boolean.TRUE.equals(data.animation().getLoop().getValue());
        this.explicitAnimators.put(animator, new ExplicitAnimationState(
                animator, looping, data.compiled().lengthInSeconds(), System.nanoTime()));
        this.requestExplicitAnimation();
    }

    private static final class ExplicitAnimationState {
        private final Animator animator;
        private final boolean looping;
        private final boolean zeroDuration;
        private final long timeoutAtNanos;
        private int renderedFrames;

        private ExplicitAnimationState(Animator animator, boolean looping, float durationSeconds, long nowNanos) {
            this.animator = animator;
            this.looping = looping;
            this.zeroDuration = durationSeconds <= 0.0F;
            this.timeoutAtNanos = nowNanos + FrozenMeshAnimationPolicy.explicitTimeoutNanos(durationSeconds);
        }

        private boolean shouldRelease(long nowNanos, boolean freezeAfterCompletedCycle) {
            this.renderedFrames++;
            return FrozenMeshAnimationPolicy.shouldReleaseExplicit(
                    this.looping, this.zeroDuration, this.renderedFrames,
                    this.animator.isDonePlaying(), nowNanos >= this.timeoutAtNanos,
                    freezeAfterCompletedCycle);
        }
    }
}
