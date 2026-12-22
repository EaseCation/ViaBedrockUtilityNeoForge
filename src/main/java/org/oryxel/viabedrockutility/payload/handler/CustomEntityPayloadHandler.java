package org.oryxel.viabedrockutility.payload.handler;

import lombok.Getter;
import lombok.AccessLevel;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import org.oryxel.viabedrockutility.animation.PlayerPoseLayers;
import net.easecation.bedrockmotion.pack.PackManager;
import org.oryxel.viabedrockutility.ViaBedrockUtility;
import org.oryxel.viabedrockutility.entity.CustomEntityTicker;
import org.oryxel.viabedrockutility.enums.bedrock.ActorFlags;
import org.oryxel.viabedrockutility.neoforge.ViaBedrockUtilityNeoForge;
import org.oryxel.viabedrockutility.material.VanillaMaterials;
import org.oryxel.viabedrockutility.material.data.Material;
import net.easecation.bedrockmotion.pack.definitions.EntityDefinitions;
import org.oryxel.viabedrockutility.payload.PayloadHandler;
import org.oryxel.viabedrockutility.payload.BasePayload;
import org.oryxel.viabedrockutility.payload.impl.entity.AnimatePayload;
import org.oryxel.viabedrockutility.payload.impl.entity.DirectEntityPayload;
import org.oryxel.viabedrockutility.payload.impl.entity.EntityPropertiesPayload;
import org.oryxel.viabedrockutility.payload.impl.entity.ModelRequestPayload;
import org.oryxel.viabedrockutility.payload.impl.player.PlayerAnimatePayload;
import org.oryxel.viabedrockutility.renderer.CustomPlayerRenderer;
import team.unnamed.mocha.runtime.Scope;
import team.unnamed.mocha.runtime.value.Function;
import team.unnamed.mocha.runtime.value.MutableObjectBinding;
import team.unnamed.mocha.runtime.value.NumberValue;
import team.unnamed.mocha.runtime.value.Value;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import org.oryxel.viabedrockutility.renderer.RenderControllerOverlay;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.SequencedMap;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.function.LongSupplier;
import net.neoforged.neoforge.client.event.RenderFrameEvent;

@Getter
public class CustomEntityPayloadHandler extends PayloadHandler {
    public static final Scope BASE_SCOPE = net.easecation.bedrockmotion.mocha.MoLangEngine.newScope();
    public static final Material DEFAULT_MATERIAL;
    static final int MAX_OPERATIONS_PER_FRAME = 4;
    static final long FRAME_BUDGET_NANOS = 2_000_000L;
    private static final int MAX_PENDING_ENTITY_UUIDS = 4096;
    // Reserve the first operation for the spawn model; never crowd out the newest reset.
    private static final int MAX_PENDING_ANIMATIONS = 7;
    private static final long ANIMATION_TTL = 1_000_000_000L;
    private static final Set<String> JOINTS = Set.of("head", "body", "leftarm", "rightarm", "leftleg", "rightleg");
    private record Pending(DirectEntityPayload.EntityMessage message, long at) {}
    private final LongSupplier clock;

    public CustomEntityPayloadHandler() { this(System::nanoTime); }
    CustomEntityPayloadHandler(LongSupplier clock) { this.clock = clock; }
    // Without a schema, a missing property must work in both numeric and string expressions.
    private static final Value MISSING_PROPERTY = new Value() {
        @Override public String getAsString() { return ""; }
        @Override public boolean getAsBoolean() { return false; }
    };
    private final ModelRequestQueue<ModelRequestState, String> modelRequests = new ModelRequestQueue<>(2048, 4096, MAX_PENDING_ANIMATIONS + 1);
    @Getter(AccessLevel.NONE)
    private final LinkedHashMap<UUID, List<Pending>> pendingEntityMessages = new LinkedHashMap<>();
    @Getter(AccessLevel.NONE)
    private Long lastPendingEntityOverflowWarning;
    @Getter(AccessLevel.NONE)
    private final SequencedMap<UUID, Map<String, Object>> entityProperties = new LinkedHashMap<>();
    private record DirectPose(PlayerPoseLayers.Lease lease, int expires) {}
    @Getter(AccessLevel.NONE)
    private final Map<UUID, DirectPose> directPoses = new HashMap<>();
    @Getter(AccessLevel.NONE)
    private Map<String, RenderControllerOverlay> renderOverlays = Map.of();
    private long invalidModelRequests;
    private long unknownModelRequests;
    private String lastModelFailure = "";

    static {
        BASE_SCOPE.readOnly(true);

        DEFAULT_MATERIAL = VanillaMaterials.getMaterial("entity");
    }

    public void handleDirectEntityMessage(DirectEntityPayload.EntityMessage message, boolean entityPresent) {
        UUID uuid = message.uuid();
        if (message instanceof DirectEntityPayload.Animate a && (a.animation().isBlank() || a.animation().length() > 1024
                || a.animation().chars().anyMatch(Character::isISOControl))) return;
        if (!entityPresent) {
            var held = pendingEntityMessages.computeIfAbsent(uuid, ignored -> new ArrayList<>());
            if (message instanceof DirectEntityPayload.Animate) {
                int count = 0;
                for (int i = held.size()-1; i >= 0; i--) {
                    if (held.get(i).message() instanceof DirectEntityPayload.Animate && ++count >= MAX_PENDING_ANIMATIONS)
                        held.remove(i);
                }
            }
            held.add(new Pending(message, clock.getAsLong()));
            if (pendingEntityMessages.size() > MAX_PENDING_ENTITY_UUIDS) {
                var oldest = pendingEntityMessages.pollFirstEntry();
                long now = System.nanoTime();
                if (lastPendingEntityOverflowWarning == null || now - lastPendingEntityOverflowWarning >= 5_000_000_000L) {
                    lastPendingEntityOverflowWarning = now;
                    ViaBedrockUtilityNeoForge.LOGGER.warn("[Entity] Pending direct entity limit ({}) reached, dropping messages for UUID {}",
                            MAX_PENDING_ENTITY_UUIDS, oldest.getKey());
                }
            }
            return;
        }

        switch (message) {
            case DirectEntityPayload.Model model -> {
                stopPose(uuid);
                if (model.identifier().isEmpty()) {
                    modelRequests.forget(uuid);
                    CustomEntityTicker ticker = cachedCustomEntities.remove(uuid);
                    if (ticker != null) ticker.getRenderer().invalidateFrozenMeshes("model_cleared");
                } else {
                    handle(new ModelRequestPayload(model.identifier(), Set.of(), model.variant(),
                            model.markVariant(), model.skinId(), model.scale(), uuid));
                }
            }
            case DirectEntityPayload.Properties properties -> applyEntityProperties(uuid, properties.values());
            case DirectEntityPayload.Animate animate -> {
                var client = Minecraft.getInstance();
                var level = client == null ? null : client.level;
                var actor = level == null ? null : level.getEntity(uuid);
                if (actor != null && actor.getId() != animate.javaId()) return;
                if (actor instanceof AbstractClientPlayer player
                        && !modelRequests.contains(uuid) && !cachedPlayerRenderers.containsKey(uuid)) {
                    playPose(player, animate.animation());
                } else handle(new AnimatePayload(uuid, animate.animation()));
            }
        }
    }

    /** Paper actors without a Bedrock skin keep their native model, equipment and skin. */
    private void playPose(AbstractClientPlayer player, String name) {
        if (packManager == null || name.length() > 1024) return;
        var clip = packManager.getAnimationDefinitions().getAnimations().get(name);
        if (clip == null) return;
        float seconds = clip.animation().getAnimationLength();
        if (!(seconds > 0 && seconds <= 60) || Boolean.TRUE.equals(clip.animation().getLoop().getValue())) return;
        var bones = clip.compiled().boneAnimations().keySet();
        if (bones.isEmpty() || !JOINTS.containsAll(bones)) return;
        var owners = new HashMap<String, String>();
        for (String bone : clip.compiled().boneAnimations().keySet()) owners.put(bone, "1");
        var host = ViaBedrockUtility.getInstance();
        try {
            var layer = new PlayerPoseLayers.Layer(name, "1", List.of(), owners);
            var program = PlayerPoseLayers.prepareVanilla(host.getConnectionEpoch(), host.getPackGeneration().generation(), layer);
            var previous = directPoses.get(player.getUUID());
            var lease = program.replace(player, previous == null ? null : previous.lease());
            directPoses.put(player.getUUID(), new DirectPose(lease,
                    player.tickCount + (int)Math.ceil(seconds * 20)));
        } catch (IllegalArgumentException | IllegalStateException invalid) {
            ViaBedrockUtilityNeoForge.LOGGER.warn("Cannot bind player pose {}: {}", name, invalid.getMessage());
        }
    }

    private void stopPose(UUID id) {
        var pose = directPoses.remove(id);
        if (pose != null) pose.lease().close();
    }

    private void clearPoses() {
        directPoses.values().forEach(pose -> pose.lease().close());
        directPoses.clear();
    }

    @Override public void tickAnimationOverlays() {
        super.tickAnimationOverlays();
        if (directPoses.isEmpty()) return;
        var level = Minecraft.getInstance().level;
        directPoses.entrySet().removeIf(entry -> {
            var pose = entry.getValue();
            var entity = level == null ? null : level.getEntity(entry.getKey());
            if (entity != null && pose.lease().isCurrent() && entity.tickCount < pose.expires()) return false;
            pose.lease().close();
            return true;
        });
    }

    public void onClientEntityAdded(UUID uuid) {
        var messages = pendingEntityMessages.remove(uuid);
        if (messages != null) {
            long now = clock.getAsLong();
            for (var pending : messages) {
                if (pending.message() instanceof DirectEntityPayload.Animate && now - pending.at() >= ANIMATION_TTL) continue;
                handleDirectEntityMessage(pending.message(), true);
            }
        }
    }

    public void bindPropertyQueries(MutableObjectBinding query, Supplier<UUID> owner) {
        query.set("property", (Function<Object>) (execution, arguments) -> {
            UUID uuid = owner.get();
            if (uuid == null || arguments.length() == 0) return NumberValue.zero();
            Object value = entityProperties.getOrDefault(uuid, Map.of()).get(arguments.next().eval().getAsString());
            return value == null ? MISSING_PROPERTY : Value.of(value);
        });
        query.set("has_property", (Function<Object>) (execution, arguments) -> {
            UUID uuid = owner.get();
            return Value.of(uuid != null && arguments.length() != 0
                    && entityProperties.getOrDefault(uuid, Map.of()).containsKey(arguments.next().eval().getAsString()));
        });
    }

    @Override
    public void handle(BasePayload payload) {
        // Model snapshots must be bounded even while the resource pack is unavailable.
        if (payload instanceof ModelRequestPayload model) {
            handle(model);
        } else if (payload instanceof AnimatePayload animation && modelRequests.contains(animation.getEntityUuid())) {
            handle(animation);
        } else {
            super.handle(payload);
        }
    }

    @Override
    public void handle(EntityPropertiesPayload payload) {
        if (payload.getEntityUuid() == null || payload.getValues() == null || payload.getValues().isEmpty()) {
            return;
        }
        applyEntityProperties(payload.getEntityUuid(), payload.getValues());
    }

    private void applyEntityProperties(UUID uuid, Map<String, Object> incoming) {
        if (incoming.isEmpty()) return;
        Map<String, Object> values = entityProperties.computeIfAbsent(uuid, ignored -> new HashMap<>());
        if (entityProperties.size() > MAX_PENDING_ENTITY_UUIDS) {
            entityProperties.pollFirstEntry();
        }
        boolean changed = false;
        for (Map.Entry<String, Object> entry : incoming.entrySet()) {
            changed |= !Objects.equals(values.put(entry.getKey(), entry.getValue()), entry.getValue());
        }
        CustomEntityTicker ticker = cachedCustomEntities.get(uuid);
        if (changed && ticker != null) {
            ticker.getRenderer().requestAnimationRefresh();
            ticker.update();
        }
    }

    @Override
    public void handle(ModelRequestPayload payload) {
        var attributionProfiler = net.minecraft.util.profiling.Profiler.get();
        attributionProfiler.push("ec:viabedrockutility/model/request");
        try {
        if (payload.getUuid() == null || payload.getIdentifier() == null || payload.getIdentifier().length() > 1024) {
            invalidModelRequests++;
            return;
        }
        modelRequests.model(payload.getUuid(), ModelRequestState.from(payload));

        } finally { attributionProfiler.pop(); }
    }

    @Override
    public void onPackManagerChanged(PackManager manager) {
        clearPoses();
        var attributionProfiler = net.minecraft.util.profiling.Profiler.get();
        attributionProfiler.push("ec:viabedrockutility/model/resource_rebuild");
        try {
        boolean replacingGeneration = this.packManager != null;
        if (replacingGeneration) {
            pendingEntityMessages.values().forEach(list -> list.removeIf(e -> e.message() instanceof DirectEntityPayload.Animate));
            pendingEntityMessages.values().removeIf(List::isEmpty);
        }
        super.onPackManagerChanged(manager);
        this.renderOverlays = manager == null ? Map.of() : RenderControllerOverlay.load(manager.getPacks());
        this.cachedCustomEntities.values().forEach(ticker ->
                ticker.getRenderer().invalidateFrozenMeshes("pack_generation_changed"));
        this.cachedCustomEntities.clear();
        if (replacingGeneration) modelRequests.rebuild();

        } finally { attributionProfiler.pop(); }
    }

    @Override
    public void clearCustomEntityModels() {
        clearPoses();
        pendingEntityMessages.clear();
        entityProperties.clear();
        modelRequests.clear();
        super.clearCustomEntityModels();
    }

    @Override
    public void removeCustomEntity(UUID uuid) {
        stopPose(uuid);
        pendingEntityMessages.remove(uuid);
        entityProperties.remove(uuid);
        modelRequests.forget(uuid);
        super.removeCustomEntity(uuid);
    }

    @Override
    public void handle(AnimatePayload payload) {
        // Keep commands behind their model snapshot; they must not overtake deferred construction.
        if (modelRequests.contains(payload.getEntityUuid())) {
            if (payload.getAnimationName() != null && payload.getAnimationName().length() <= 1024) {
                modelRequests.animation(payload.getEntityUuid(), payload.getAnimationName());
            } else {
                invalidModelRequests++;
            }
            return;
        }

        if (deferPlayerAnimation(payload.getEntityUuid(), 2L * payload.getAnimationName().length(), () -> handle(payload))) return;
        if (this.packManager == null) return;
        // 旧协议没有控制器参数，使用默认运行时控制器及动画结束条件。
        final var renderer = this.cachedPlayerRenderers.get(payload.getEntityUuid());
        if (renderer instanceof CustomPlayerRenderer customPlayerRenderer) {
            playPlayerAnimation(customPlayerRenderer, payload.getEntityUuid(), payload.getAnimationName(), "default",
                    "query.any_animation_finished", "__runtime_controller", 0.0F);
            return;
        }

        ViaBedrockUtilityNeoForge.LOGGER.debug("[Entity] ANIMATE: no custom-entity/player renderer for uuid={} (animation '{}')", payload.getEntityUuid(), payload.getAnimationName());
    }

    public void beforeModelFrame(RenderFrameEvent.Pre event) {
        drainModelRequests();
    }

    void drainModelRequests() {
        if (packManager == null) return;
        var profiler = net.minecraft.util.profiling.Profiler.get();
        profiler.push("ec:viabedrockutility/model/pump");
        try {
            modelRequests.drain(MAX_OPERATIONS_PER_FRAME, FRAME_BUDGET_NANOS, System::nanoTime,
                    this::applyModelRequest, this::playCustomAnimation,
                    (id, error) -> lastModelFailure = error.getClass().getSimpleName());
        } finally { profiler.pop(); }
    }

    boolean applyModelRequest(UUID id, ModelRequestState state) {
        final EntityDefinitions.EntityDefinition definition = packManager.getEntityDefinitions().getEntities().get(state.identifier());
        if (definition == null) { unknownModelRequests++; return false; }
        var profiler = net.minecraft.util.profiling.Profiler.get();
        profiler.push("ec:viabedrockutility/model/apply");
        try {
            CustomEntityTicker previous = cachedCustomEntities.get(id);
            CustomEntityTicker ticker = previous;
            if (ticker == null || !ticker.getEntityDefinition().identifier().equals(state.identifier())) {
                ticker = createTicker(packManager, definition, id);
            }
            state.apply(ticker);
            if (ticker != previous) {
                if (previous != null) previous.getRenderer().invalidateFrozenMeshes("entity_definition_changed");
                cachedCustomEntities.put(id, ticker);
            }
            return true;
        } finally { profiler.pop(); }
    }

    CustomEntityTicker createTicker(PackManager manager, EntityDefinitions.EntityDefinition definition, UUID uuid) {
        return new CustomEntityTicker(manager, definition, uuid, this.renderOverlays);
    }

    void playCustomAnimation(UUID id, String animation) {
        CustomEntityTicker ticker = cachedCustomEntities.get(id);
        if (ticker == null || packManager == null) return;
        var data = packManager.getAnimationDefinitions().getAnimations().get(animation);
        if (data != null) ticker.getRenderer().playExplicit(data);
    }

    @Override
    public void markCustomEntityHurt(UUID uuid, long currentTick) {
        if (modelRequests.contains(uuid)) getCustomEntityHurtTracker().markHurt(uuid, currentTick);
        else super.markCustomEntityHurt(uuid, currentTick);
    }

    @Override
    public void markCustomEntityDead(UUID uuid) {
        if (modelRequests.contains(uuid)) getCustomEntityHurtTracker().markDead(uuid);
        else super.markCustomEntityDead(uuid);
    }

    public Map<String, Object> modelRequestSnapshot() {
        Map<String, Object> result = new LinkedHashMap<>(modelRequests.snapshot());
        result.put("cachedModels", cachedCustomEntities.size());
        result.put("invalidRequests", invalidModelRequests);
        result.put("unknownModels", unknownModelRequests);
        result.put("lastFailure", lastModelFailure);
        result.put("maxOperationsPerFrame", MAX_OPERATIONS_PER_FRAME);
        result.put("softFrameBudgetNanos", FRAME_BUDGET_NANOS);
        return result;
    }

    @Override
    public void handle(PlayerAnimatePayload payload) {
        long bytes = 2L * (payload.getAnimation().length() + payload.getNextState().length()
                + payload.getStopExpression().length() + payload.getController().length());
        if (deferPlayerAnimation(payload.getPlayerUuid(), bytes, () -> handle(payload))) return;
        final var renderer = this.cachedPlayerRenderers.get(payload.getPlayerUuid());
        if (renderer instanceof CustomPlayerRenderer customPlayerRenderer) {
            playPlayerAnimation(customPlayerRenderer, payload.getPlayerUuid(), payload.getAnimation(), payload.getNextState(),
                    payload.getStopExpression(), payload.getController(), payload.getBlendOutTime());
        } else {
            ViaBedrockUtilityNeoForge.LOGGER.debug(
                    "[Entity] PLAYER_ANIMATE: no player renderer for uuid={} (animation '{}')",
                    payload.getPlayerUuid(), payload.getAnimation());
        }
    }

    private void playPlayerAnimation(CustomPlayerRenderer renderer, UUID playerUuid, String animation,
                                     String nextState, String stopExpression, String controller,
                                     float blendOutTime) {
        try {
            renderer.playAnimation(animation, nextState, stopExpression, controller, blendOutTime);
        } catch (IllegalArgumentException exception) {
            // 校验在入队之前完成；无效指令保留原状态并报告资源或表达式错误。
            ViaBedrockUtilityNeoForge.LOGGER.warn(
                    "[Entity] Invalid player animation '{}' for uuid={} (controller '{}')",
                    animation, playerUuid, controller, exception);
        }
    }

    record ModelRequestState(String identifier, Set<ActorFlags> flags, Integer variant,
                                     Integer markVariant, Integer skinId, Float scale) {
        static ModelRequestState from(ModelRequestPayload payload) {
            final Set<ActorFlags> source = payload.getEntityData().flags();
            final Set<ActorFlags> flags = source == null || source.isEmpty()
                    ? Set.of() : Collections.unmodifiableSet(EnumSet.copyOf(source));
            return new ModelRequestState(payload.getIdentifier(), flags,
                    payload.getEntityData().variant(), payload.getEntityData().mark_variant(),
                    payload.getEntityData().skinId(), payload.getEntityData().scale());
        }

        void apply(CustomEntityTicker ticker) {
            ticker.setEntityFlags(flags);
            ticker.updateRenderQueries(variant, markVariant, skinId);
            ticker.setScale(scale);
            ticker.update();
        }
    }
}
