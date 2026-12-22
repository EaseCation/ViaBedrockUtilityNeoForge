package org.oryxel.viabedrockutility.entity;

import lombok.Getter;
import lombok.Setter;
import net.easecation.bedrockmotion.controller.AnimationController;
import net.easecation.bedrockmotion.controller.AnimationControllerInstance;
import net.easecation.bedrockmotion.model.AnimationEventListener;
import net.easecation.bedrockmotion.model.AnimationParticleEvent;
import net.easecation.bedrockmotion.model.AnimationSoundEvent;
import net.easecation.bedrockmotion.mocha.MoLangEngine;
import net.easecation.bedrockmotion.pack.PackManager;
import net.easecation.bedrockmotion.pack.definitions.EntityDefinitions;
import net.easecation.bedrockmotion.render.RenderControllerEvaluator;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.resources.ResourceLocation;
import org.cube.converter.data.bedrock.BedrockEntityData;
import org.cube.converter.data.bedrock.controller.BedrockRenderController;
import org.cube.converter.model.impl.bedrock.BedrockGeometryModel;
import org.oryxel.viabedrockutility.ViaBedrockUtility;
import org.oryxel.viabedrockutility.enums.bedrock.ActorFlags;
import org.oryxel.viabedrockutility.neoforge.ViaBedrockUtilityNeoForge;
import org.oryxel.viabedrockutility.mappings.BedrockMappings;
import org.oryxel.viabedrockutility.material.data.Material;
import org.oryxel.viabedrockutility.payload.handler.CustomEntityPayloadHandler;
import org.oryxel.viabedrockutility.renderer.CustomEntityRenderer;
import org.oryxel.viabedrockutility.renderer.RenderControllerOverlay;
import org.oryxel.viabedrockutility.renderer.RenderControllerUvAnim;
import org.oryxel.viabedrockutility.renderer.model.CustomEntityModel;
import org.oryxel.viabedrockutility.util.EntityRendererContextUtil;
import org.oryxel.viabedrockutility.util.GeometryUtil;
import team.unnamed.mocha.runtime.IsConstantExpression;
import team.unnamed.mocha.runtime.Scope;
import team.unnamed.mocha.runtime.value.MutableObjectBinding;
import team.unnamed.mocha.runtime.value.Value;

import team.unnamed.mocha.parser.ast.Expression;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ConcurrentHashMap;

import static org.oryxel.viabedrockutility.payload.handler.CustomEntityPayloadHandler.*;

public class CustomEntityTicker implements AnimationEventListener {
    @Getter
    private final Scope entityScope = BASE_SCOPE.copy();

    @Setter
    private Set<ActorFlags> entityFlags = EnumSet.noneOf(ActorFlags.class);

    private final CustomEntityPayloadHandler payloadHandler = ViaBedrockUtility.getInstance().getPayloadHandler();
    private final UUID propertyOwner;
    private final PackManager packManager;
    @Getter
    private final BedrockEntityMotion motion = new BedrockEntityMotion();
    private final org.oryxel.viabedrockutility.pack.definitions.MaterialDefinitions vbuMaterialDefinitions;

    @Getter
    private final EntityDefinitions.EntityDefinition entityDefinition;
    private final Map<String, String> inverseGeometryMap = new HashMap<>();
    private final Map<String, String> inverseTextureMap = new HashMap<>();
    private final Map<String, String> inverseMaterialMap = new HashMap<>();

    // particle_effects alias map from entity definition (short_name → full identifier)
    private final Map<String, String> particleEffects;
    private final Map<String, String> soundEffects;
    private final Set<String> warnedUnsupportedLocators = ConcurrentHashMap.newKeySet();

    private final Set<String> availableModels = new HashSet<>();
    private final List<RenderControllerEvaluator.EvaluatedModel> models = new ArrayList<>();

    @Getter
    private final CustomEntityRenderer<?> renderer;

    private Integer variant, markVariant, skinId;
    private boolean renderQueriesInitialized;
    private boolean warnedNoModels;

    @Setter @Getter
    private Float scale;

    public void updateRenderQueries(final Integer variant, final Integer markVariant, final Integer skinId) {
        boolean changed = !Objects.equals(this.variant, variant)
                || !Objects.equals(this.markVariant, markVariant)
                || !Objects.equals(this.skinId, skinId);
        this.variant = variant;
        this.markVariant = markVariant;
        this.skinId = skinId;

        if (this.renderQueriesInitialized && changed) {
            this.renderer.requestAnimationRefresh();
        }
        this.renderQueriesInitialized = true;
    }

    // Updated by renderer each frame with entity world position
    @Setter @Getter
    private org.joml.Vector3f entityPosition = null;

    @Getter
    private Scope lastExecutionScope;

    // animation identifier → condition expression (for per-frame blend weight evaluation)
    @Getter
    private final Map<String, String> animationIdToCondition = new HashMap<>();
    @Getter
    private final Map<String, List<Expression>> parsedAnimationConditions = new HashMap<>();

    // Pre-parsed MoLang expressions for initialize and pre_animation scripts
    private final List<List<Expression>> parsedPreAnimationExpressions = new ArrayList<>();

    @Getter
    private final List<AnimationControllerInstance> controllerInstances = new ArrayList<>();

    private boolean hasPlayInitAnimation;
    private final RenderControllerEvaluator.Prepared renderProgram;
    private final Map<String, RenderControllerOverlay> renderOverlays;

    public CustomEntityTicker(final EntityDefinitions.EntityDefinition entityDefinition) {
        this(Objects.requireNonNull(ViaBedrockUtility.getInstance().getPackManager(), "packManager"),
                entityDefinition);
    }

    public CustomEntityTicker(final PackManager packManager,
                              final EntityDefinitions.EntityDefinition entityDefinition) {
        this(packManager, entityDefinition, null);
    }

    public CustomEntityTicker(final PackManager packManager,
                              final EntityDefinitions.EntityDefinition entityDefinition, final UUID propertyOwner) {
        this(packManager, entityDefinition, propertyOwner, Map.of());
    }

    public CustomEntityTicker(final PackManager packManager,
                              final EntityDefinitions.EntityDefinition entityDefinition, final UUID propertyOwner,
                              final Map<String, RenderControllerOverlay> renderOverlays) {
        this.renderOverlays = renderOverlays;
        this.packManager = Objects.requireNonNull(packManager, "packManager");
        this.propertyOwner = propertyOwner;
        this.vbuMaterialDefinitions =
                new org.oryxel.viabedrockutility.pack.definitions.MaterialDefinitions(this.packManager);
        this.entityDefinition = Objects.requireNonNull(entityDefinition, "entityDefinition");
        this.renderProgram = RenderControllerEvaluator.prepare(entityDefinition.entityData(), packManager.getRenderControllerDefinitions());
        final Minecraft client = Minecraft.getInstance();
        final EntityRendererProvider.Context context = EntityRendererContextUtil.build(client);
        this.renderer = new CustomEntityRenderer<>(this, new CopyOnWriteArrayList<>(), context);

        // Load particle_effects alias map from entity definition
        final Map<String, String> pe = entityDefinition.entityData().getParticleEffects();
        this.particleEffects = pe != null ? pe : Map.of();
        final Map<String, String> se = entityDefinition.entityData().getSoundEffects();
        this.soundEffects = se != null ? se : Map.of();

        final MutableObjectBinding variableBinding = new MutableObjectBinding();
        // 原生玩家宿主初始化为 1；该变量的单位不应与物理速度混用。
        variableBinding.set("gliding_speed_value", Value.of(1.0));
        this.entityScope.set("variable", variableBinding);
        this.entityScope.set("v", variableBinding);
        if (this.propertyOwner != null) {
            final MutableObjectBinding queryBinding = new MutableObjectBinding();
            this.bindPropertyQueries(queryBinding);
            queryBinding.block();
            this.entityScope.set("query", queryBinding);
            this.entityScope.set("q", queryBinding);
        }

        // Pre-parse and execute initialize scripts
        try {
            for (String initExpression : this.entityDefinition.entityData().getScripts().initialize()) {
                final List<Expression> parsed = MoLangEngine.parse(initExpression);
                MoLangEngine.eval(this.entityScope, parsed);
            }
        } catch (Throwable e) {
            ViaBedrockUtilityNeoForge.LOGGER.warn("Failed to initialize custom entity variables", e);
        }

        // Pre-parse pre_animation scripts (evaluated every frame in renderer)
        for (String expr : this.entityDefinition.entityData().getScripts().pre_animation()) {
            try {
                this.parsedPreAnimationExpressions.add(MoLangEngine.parse(expr));
            } catch (IOException e) {
                ViaBedrockUtilityNeoForge.LOGGER.warn("Failed to parse pre_animation expression: {}", expr, e);
            }
        }

        final MutableObjectBinding geometryBinding = new MutableObjectBinding();
        for (Map.Entry<String, String> entry : entityDefinition.entityData().getGeometries().entrySet()) {
            geometryBinding.set(entry.getKey(), Value.of(entry.getValue()));
            this.inverseGeometryMap.putIfAbsent(entry.getValue(), entry.getKey());
        }
        geometryBinding.block();
        this.entityScope.set("geometry", geometryBinding);

        final MutableObjectBinding textureBinding = new MutableObjectBinding();
        for (Map.Entry<String, String> entry : entityDefinition.entityData().getTextures().entrySet()) {
            textureBinding.set(entry.getKey(), Value.of(entry.getValue()));
            this.inverseTextureMap.putIfAbsent(entry.getValue(), entry.getKey());
        }
        textureBinding.block();
        this.entityScope.set("texture", textureBinding);

        final MutableObjectBinding materialBinding = new MutableObjectBinding();
        for (Map.Entry<String, String> entry : entityDefinition.entityData().getMaterials().entrySet()) {
            materialBinding.set(entry.getKey(), Value.of(entry.getValue()));
            this.inverseMaterialMap.putIfAbsent(entry.getValue(), entry.getKey());
        }
        materialBinding.block();
        this.entityScope.set("material", materialBinding);

        this.entityScope.readOnly(true);
    }

    // --- AnimationEventListener implementation ---

    @Override
    public void onTimelineEvent(List<String> expressions) {
        try {
            for (String expression : expressions) {
                MoLangEngine.eval(this.entityScope, expression);
            }
        } catch (Throwable e) {
            ViaBedrockUtilityNeoForge.LOGGER.warn("Failed to initialize custom entity pre-animation variables", e);
        }

        this.update();
    }

    @Override
    public Scope getEntityScope() {
        return this.entityScope;
    }

    @Override
    public void onParticleEvent(AnimationParticleEvent event) {
        final String identifier = this.particleEffects.get(event.effect());
        if (identifier == null) {
            ViaBedrockUtilityNeoForge.LOGGER.debug("[Particle] Unknown particle effect alias: {}", event.effect());
            return;
        }
        if (event.locator() != null && !event.locator().isBlank()) {
            warnUnsupportedLocator(event.locator());
            return;
        }
        // Skip if position not yet initialized (renderer hasn't run)
        if (entityPosition == null) return;
        // Keep entity animation events on VBU's common particle boundary. A future locator-aware
        // pose provider can replace entityPosition without coupling BedrockMotion to BEParticle.
        ViaBedrockUtility.getInstance().spawnParticle(
                org.oryxel.viabedrockutility.particle.BedrockParticleRequest.builder(identifier)
                        .position(entityPosition.x, entityPosition.y, entityPosition.z)
                        .preEffectExpression(event.preEffectExpression())
                        .source("entity-animation:" + entityDefinition.entityData().getIdentifier())
                        .build());
    }

    @Override
    public void onSoundEvent(AnimationSoundEvent event) {
        final String identifier = this.soundEffects.get(event.effect());
        if (identifier == null || entityPosition == null) return;
        if (event.locator() != null && !event.locator().isBlank()) {
            warnUnsupportedLocator(event.locator());
            return;
        }
        ViaBedrockUtility.getInstance().playParticleSound(identifier,
                entityPosition.x, entityPosition.y, entityPosition.z, event.locator(), Map.of());
    }

    private void warnUnsupportedLocator(String locator) {
        if (warnedUnsupportedLocators.add(locator)) {
            ViaBedrockUtilityNeoForge.LOGGER.warn(
                    "[Particle] Entity '{}' locator '{}' has no pose provider; dropping animation event",
                    entityDefinition.entityData().getIdentifier(), locator);
        }
    }

    // --- End AnimationEventListener ---

    /**
     * Executes pre_animation scripts once per frame with the given scope containing query bindings.
     * Variable writes persist via the shared MutableObjectBinding on entityScope.
     */
    public void runPreAnimationTask(final Scope frameScope) {
        try {
            for (List<Expression> parsed : this.parsedPreAnimationExpressions) {
                MoLangEngine.eval(frameScope, parsed);
            }
        } catch (Throwable e) {
            ViaBedrockUtilityNeoForge.LOGGER.warn("Failed to evaluate pre-animation scripts", e);
        }
    }

    /**
     * Populates entity-level MoLang query bindings (variant, mark_variant, skin_id, entity flags).
     * Shared between update() (render controller evaluation) and renderer's buildFrameScope().
     */
    public void populateEntityQueries(final MutableObjectBinding queryBinding) {
        this.bindPropertyQueries(queryBinding);
        populateEntityQueries(queryBinding, this.variant, this.markVariant, this.skinId,
                this.entityFlags(), BedrockMappings.getBedrockEntityFlagMoLangQueries());
    }

    public void bindPropertyQueries(final MutableObjectBinding queryBinding) {
        if (this.propertyOwner != null) {
            this.payloadHandler.bindPropertyQueries(queryBinding, () -> this.propertyOwner);
        }
    }

    public void populateEntityQueries(final MutableObjectBinding queryBinding, final EntityQueryState previous) {
        populateEntityQueries(queryBinding, previous, this.variant, this.markVariant, this.skinId,
                this.entityFlags(), BedrockMappings.getBedrockEntityFlagMoLangQueries());
    }

    static void populateEntityQueries(final MutableObjectBinding queryBinding,
                                      final Integer variant, final Integer markVariant, final Integer skinId,
                                      final Set<ActorFlags> entityFlags,
                                      final Map<ActorFlags, String> flagQueries) {
        if (variant != null) {
            queryBinding.set("variant", Value.of(variant));
        }
        if (markVariant != null) {
            queryBinding.set("mark_variant", Value.of(markVariant));
        }
        if (skinId != null) {
            queryBinding.set("skin_id", Value.of(skinId));
        }
        for (Map.Entry<ActorFlags, String> entry : flagQueries.entrySet()) {
            if (entityFlags.contains(entry.getKey())) {
                queryBinding.set(entry.getValue(), Value.of(true));
            }
        }
        if (entityFlags.contains(ActorFlags.ONFIRE)) {
            queryBinding.set("is_onfire", Value.of(true));
        }
    }

    static void populateEntityQueries(final MutableObjectBinding queryBinding,
                                      final EntityQueryState previous,
                                      final Integer variant, final Integer markVariant, final Integer skinId,
                                      final Set<ActorFlags> entityFlags,
                                      final Map<ActorFlags, String> flagQueries) {
        if (!Objects.equals(previous.variant, variant)) {
            queryBinding.set("variant", variant != null ? Value.of(variant) : Value.nil());
            previous.variant = variant;
        }
        if (!Objects.equals(previous.markVariant, markVariant)) {
            queryBinding.set("mark_variant", markVariant != null ? Value.of(markVariant) : Value.nil());
            previous.markVariant = markVariant;
        }
        if (!Objects.equals(previous.skinId, skinId)) {
            queryBinding.set("skin_id", skinId != null ? Value.of(skinId) : Value.nil());
            previous.skinId = skinId;
        }

        for (ActorFlags flag : entityFlags) {
            if (!previous.flags.contains(flag)) {
                final String query = flagQueries.get(flag);
                if (query != null) {
                    queryBinding.set(query, Value.of(true));
                }
            }
        }
        for (ActorFlags flag : previous.flags) {
            if (!entityFlags.contains(flag)) {
                final String query = flagQueries.get(flag);
                if (query != null) {
                    queryBinding.set(query, Value.of(false));
                }
            }
        }

        final boolean onFire = entityFlags.contains(ActorFlags.ONFIRE);
        final boolean wasOnFire = previous.flags.contains(ActorFlags.ONFIRE);
        if (onFire != wasOnFire) {
            queryBinding.set("is_onfire", Value.of(onFire));
        }

        previous.flags.clear();
        previous.flags.addAll(entityFlags);
    }

    public static final class EntityQueryState {
        private Integer variant;
        private Integer markVariant;
        private Integer skinId;
        private final EnumSet<ActorFlags> flags = EnumSet.noneOf(ActorFlags.class);
    }

    public void update() {
        final Scope executionScope = this.entityScope.copy();
        this.lastExecutionScope = executionScope;
        final MutableObjectBinding queryBinding = new MutableObjectBinding();
        this.populateEntityQueries(queryBinding);

        queryBinding.block();
        executionScope.set("query", queryBinding);
        executionScope.set("q", queryBinding);

        if (!evaluateRenderControllerChange(executionScope)) {
            ViaBedrockUtilityNeoForge.LOGGER.debug("[Entity] update(): no render controller change, models={}", this.renderer.getModels().size());
            this.renderer.getAnimators().values().forEach(animator -> animator.setBaseScope(executionScope.copy()));
            return;
        }

        this.renderer.invalidateFrozenMeshes("model_change");

        final ModelReconciliation reconciliation = reconcileModelKeys(this.availableModels, this.models);
        ViaBedrockUtilityNeoForge.LOGGER.debug(
                "[Entity] update(): render controller changed, evaluatedModels={}, retainedModels={}, addedModels={}, removedModels={}",
                this.models.size(), reconciliation.retainedKeys().size(), reconciliation.addedKeys().size(), reconciliation.removedKeys().size());
        final Set<String> reusableModelKeys = reconciliation.retainedKeys();
        this.availableModels.clear();
        for (RenderControllerEvaluator.EvaluatedModel model : this.models) {
            final ResourceLocation texture = ResourceLocation.parse(model.textureValue().toLowerCase(Locale.ROOT));

            BedrockGeometryModel geometry = this.packManager.getModelDefinitions().getEntityModels().get(model.geometryValue());
            if (geometry == null) {
                ViaBedrockUtilityNeoForge.LOGGER.warn("[Entity] update(): geometry '{}' not found in packManager", model.geometryValue());
                continue;
            }

            if (reusableModelKeys.contains(model.key())) {
                this.availableModels.add(model.key());
                continue;
            }

            final CustomEntityModel<CustomEntityRenderer.CustomEntityRenderState> cModel = (CustomEntityModel<CustomEntityRenderer.CustomEntityRenderState>) GeometryUtil.buildModel(geometry, false, false, model.geometryValue());

            var visibleBounds = this.packManager.getModelDefinitions().getVisibleBoundsMap()
                    .getOrDefault(model.geometryValue(), net.easecation.bedrockmotion.pack.definitions.VisibleBounds.DEFAULT);
            // Pre-parse part visibility expressions to avoid per-frame re-parsing
            Map<String, Object> parsedPV = null;
            if (model.controller() != null && !model.controller().partVisibility().isEmpty()) {
                parsedPV = new HashMap<>();
                for (Map.Entry<String, String> pvEntry : model.controller().partVisibility().entrySet()) {
                    if ("true".equals(pvEntry.getValue())) {
                        parsedPV.put(pvEntry.getKey(), Boolean.TRUE);
                    } else if ("false".equals(pvEntry.getValue())) {
                        parsedPV.put(pvEntry.getKey(), Boolean.FALSE);
                    } else {
                        try {
                            final List<Expression> ast = MoLangEngine.parse(pvEntry.getValue());
                            boolean constant = true;
                            for (Expression expr : ast) {
                                if (!IsConstantExpression.test(expr)) {
                                    constant = false;
                                    break;
                                }
                            }
                            if (constant) {
                                // Pure constant expression (no query.*/variable/function call) — evaluate
                                // once at parse time instead of running mocha every frame per entity.
                                parsedPV.put(pvEntry.getKey(), MoLangEngine.eval(Scope.create(), ast).getAsBoolean());
                            } else {
                                parsedPV.put(pvEntry.getKey(), ast);
                            }
                        } catch (IOException e) {
                            ViaBedrockUtilityNeoForge.LOGGER.warn("[Entity] Failed to parse part visibility expression: {}", pvEntry.getValue(), e);
                            parsedPV.put(pvEntry.getKey(), Boolean.TRUE);
                        }
                    }
                }
            }
            var controller = model.controller();
            var overlay = controller == null ? null : this.renderOverlays.get(controller.identifier());
            this.renderer.getModels().add(new CustomEntityRenderer.Model(model.key(), model.geometryValue(),
                    cModel, texture, evalMaterial(executionScope, controller), controller, visibleBounds,
                    parsedPV, RenderControllerUvAnim.create(controller), overlay,
                    evalBoneMaterialRules(executionScope, controller)));
            this.availableModels.add(model.key());
        }
        this.renderer.getModels().removeIf(model -> !this.availableModels.contains(model.key()));
        ViaBedrockUtilityNeoForge.LOGGER.debug("[Entity] update(): final renderer models={}", this.renderer.getModels().size());

        if (!this.hasPlayInitAnimation) {
            this.entityDefinition.entityData().getScripts().animates().forEach(animate -> {
                // Register ALL animations unconditionally; condition is evaluated per-frame as blend weight
                try {
                    final String animId = this.entityDefinition.entityData().getAnimations().get(animate.name());

                    // Check if this is an animation controller reference
                    if (animId != null && animId.startsWith("controller.animation.")) {
                        final AnimationController controller = this.packManager.getAnimationControllerDefinitions()
                                .getControllers().get(animId);
                        if (controller != null) {
                            final AnimationControllerInstance instance = new AnimationControllerInstance(
                                    controller,
                                    this.entityDefinition.entityData().getAnimations(),
                                    this.packManager.getAnimationDefinitions(),
                                    this.packManager.getAnimationControllerDefinitions(),
                                    this);
                            this.controllerInstances.add(instance);
                            ViaBedrockUtilityNeoForge.LOGGER.debug("[Animation] Registered controller '{}' ({})", animate.name(), animId);
                        } else {
                            ViaBedrockUtilityNeoForge.LOGGER.debug("[Animation] Controller '{}' ({}) not found in definitions", animate.name(), animId);
                        }
                        return; // forEach return = continue
                    }

                    final var animData = this.packManager.getAnimationDefinitions().getAnimations().get(animId);
                    if (animData != null) {
                        this.renderer.play(animData);
                        final String animIdentifier = animData.animation().getIdentifier();
                        this.animationIdToCondition.put(animIdentifier, animate.expression());
                        // Pre-parse condition expression for per-frame evaluation
                        if (animate.expression() != null && !animate.expression().isBlank()) {
                            try {
                                this.parsedAnimationConditions.put(animIdentifier, MoLangEngine.parse(animate.expression()));
                            } catch (IOException ignored) {}
                        }
                        ViaBedrockUtilityNeoForge.LOGGER.debug("[Animation] Registered '{}' ({}), condition='{}'", animate.name(), animId, animate.expression());
                    }
                } catch (Throwable e) {
                    ViaBedrockUtilityNeoForge.LOGGER.warn("Failed to register animation: {}", animate.name(), e);
                }
            });
            this.hasPlayInitAnimation = true;
        }

        this.renderer.getAnimators().values().forEach(animator -> animator.setBaseScope(executionScope.copy()));
    }

    private boolean evaluateRenderControllerChange(final Scope executionScope) {
        final List<RenderControllerEvaluator.EvaluatedModel> newModels = RenderControllerEvaluator.evaluate(
                this.renderProgram,
                executionScope,
                this.inverseGeometryMap,
                this.inverseTextureMap
        );

        if (!newModels.isEmpty() && !this.models.equals(newModels)) {
            this.models.clear();
            this.models.addAll(newModels);
            return true;
        } else {
            if (newModels.isEmpty() && this.models.isEmpty() && !this.warnedNoModels) {
                // Otherwise the entity silently renders nothing with no diagnostic at all.
                this.warnedNoModels = true;
                ViaBedrockUtilityNeoForge.LOGGER.warn(
                        "[Entity] Render controller evaluated no models for '{}'; the entity will not render",
                        this.entityDefinition.identifier());
            }
            return false;
        }
    }

    static ModelReconciliation reconcileModelKeys(
            final Set<String> availableModelKeys,
            final Collection<RenderControllerEvaluator.EvaluatedModel> evaluatedModels) {
        final Set<String> evaluatedModelKeys = new HashSet<>();
        for (RenderControllerEvaluator.EvaluatedModel model : evaluatedModels) {
            evaluatedModelKeys.add(model.key());
        }

        final Set<String> retainedKeys = new HashSet<>(availableModelKeys);
        retainedKeys.retainAll(evaluatedModelKeys);

        final Set<String> addedKeys = new HashSet<>(evaluatedModelKeys);
        addedKeys.removeAll(availableModelKeys);

        final Set<String> removedKeys = new HashSet<>(availableModelKeys);
        removedKeys.removeAll(evaluatedModelKeys);

        return new ModelReconciliation(Set.copyOf(retainedKeys), Set.copyOf(addedKeys), Set.copyOf(removedKeys));
    }

    record ModelReconciliation(Set<String> retainedKeys, Set<String> addedKeys, Set<String> removedKeys) {
    }

    private Material evalMaterial(final Scope executionScope, BedrockRenderController controller) {
        if (controller == null || controller.materialsMap().isEmpty()) {
            return DEFAULT_MATERIAL;
        }

        // I know it is more complex than just this but this is the case most of the time, and also I don't have the energy.
        if (!controller.materialsMap().containsKey("*")) {
            return DEFAULT_MATERIAL;
        }

        final Scope renderControllerMaterialScope = executionScope.copy();
        try {
            renderControllerMaterialScope.set("array", this.getArrayBinding(executionScope, controller.materials()));
        } catch (IOException e) {
            throw new RuntimeException(e);
        }

        try {
            final String materialMapName = MoLangEngine.eval(renderControllerMaterialScope, controller.materialsMap().get("*")).getAsString();
            final String materialName = this.entityDefinition.entityData().getMaterials().get(this.inverseMaterialMap.get(materialMapName));

            if (materialName == null) {
                return DEFAULT_MATERIAL;
            }

            return this.vbuMaterialDefinitions.getMaterial(materialName);
        } catch (IOException ignored) {}

        return DEFAULT_MATERIAL;
    }

    private List<org.oryxel.viabedrockutility.renderer.EntityBoneMaterialPlanner.BoneMaterialRule> evalBoneMaterialRules(
            final Scope executionScope, BedrockRenderController controller) {
        if (controller == null || controller.materialsMap().isEmpty()) {
            return List.of();
        }
        final boolean singleWildcard = controller.materialsMap().size() == 1
                && controller.materialsMap().containsKey("*");
        if (singleWildcard) {
            return List.of();
        }
        final Scope materialScope = executionScope.copy();
        try {
            materialScope.set("array", this.getArrayBinding(executionScope, controller.materials()));
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        final List<org.oryxel.viabedrockutility.renderer.EntityBoneMaterialPlanner.BoneMaterialRule> rules =
                new ArrayList<>(controller.materialsMap().size());
        for (Map.Entry<String, String> entry : controller.materialsMap().entrySet()) {
            Material resolved = DEFAULT_MATERIAL;
            try {
                final String materialMapName = MoLangEngine.eval(materialScope, entry.getValue()).getAsString();
                final String materialName = this.entityDefinition.entityData().getMaterials()
                        .get(this.inverseMaterialMap.get(materialMapName));
                if (materialName != null) {
                    resolved = this.vbuMaterialDefinitions.getMaterial(materialName);
                }
            } catch (IOException ignored) {}
            rules.add(new org.oryxel.viabedrockutility.renderer.EntityBoneMaterialPlanner.BoneMaterialRule(
                    entry.getKey(), resolved));
        }
        return List.copyOf(rules);
    }

    private MutableObjectBinding getArrayBinding(final Scope executionScope, final List<BedrockRenderController.Array> arrays) throws IOException {
        final MutableObjectBinding arrayBinding = new MutableObjectBinding();
        for (BedrockRenderController.Array array : arrays) {
            if (array.name().toLowerCase(Locale.ROOT).startsWith("array.")) {
                final String[] resolvedExpressions = new String[array.values().size()];
                for (int i = 0; i < array.values().size(); i++) {
                    resolvedExpressions[i] = MoLangEngine.eval(executionScope, array.values().get(i)).getAsString();
                }
                arrayBinding.set(array.name().substring(6), Value.of(resolvedExpressions));
            }
        }
        arrayBinding.block();
        return arrayBinding;
    }

    public Set<ActorFlags> entityFlags() {
        return this.entityFlags;
    }
}
