package org.oryxel.viabedrockutility.animation;

import net.easecation.bedrockmotion.animator.AnimationClock;
import net.easecation.bedrockmotion.entity.ClientEntityAnimationRuntime;
import net.easecation.bedrockmotion.model.AnimationEventListener;
import net.easecation.bedrockmotion.model.IBoneModel;
import net.easecation.bedrockmotion.mocha.MoLangEvaluationContext;
import net.easecation.bedrockmotion.pack.PackManager;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import org.oryxel.viabedrockutility.adapter.McBoneModel;
import org.oryxel.viabedrockutility.config.LodConfig;
import org.oryxel.viabedrockutility.renderer.BedrockPlayerParentPose;
import team.unnamed.mocha.runtime.Scope;
import team.unnamed.mocha.runtime.value.Value;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Owns the independent first/third-person Bedrock player-host runtimes for one renderer. */
public final class PlayerAnimationRuntime {
    private final ViewInstance firstPerson;
    private final ViewInstance thirdPerson;
    private final ClassicPlayerProgram program;
    private boolean pendingCommand;
    private final MovementDistance movementDistance = new MovementDistance();
    private McBoneModel cachedModel;
    private McBoneModel.PoseBuffer cachedPose;
    private final PlayerPoseCadence cadence = new PlayerPoseCadence();
    private volatile SampleDebugSnapshot lastSample;

    public PlayerAnimationRuntime(PackManager packs, Map<String, String> animationOverrides) {
        Objects.requireNonNull(packs, "packs");
        final var definition = packs.getEntityDefinitions().getEntities().get("minecraft:player");
        if (definition == null) {
            throw new IllegalArgumentException("PackManager is missing minecraft:player");
        }
        this.program = new ClassicPlayerProgram(definition.entityData(), animationOverrides, packs);
        this.firstPerson = new ViewInstance(program.definition(), animationOverrides, packs);
        this.thirdPerson = new ViewInstance(program.definition(), animationOverrides, packs);
    }

    public static boolean isAvailable(PackManager packs) {
        return packs != null && packs.getEntityDefinitions() != null
                && packs.getEntityDefinitions().getEntities().containsKey("minecraft:player");
    }

    public void sampleFirstPerson(PlayerModel model, PlayerAnimationState state) {
        sampleFirstPerson(model, state, false);
    }

    public void sampleFirstPerson(PlayerModel model, PlayerAnimationState state, boolean classic) {
        firstPerson.classic = classic;
        sample(model, state, firstPerson);
    }

    public void sampleThirdPerson(PlayerModel model, PlayerAnimationState state) {
        sampleThirdPerson(model, state, false);
    }

    public void sampleThirdPerson(PlayerModel model, PlayerAnimationState state, boolean classic) {
        bind(model);
        boolean remote = classic && state.owner().remote() && !PlayerPoseLayers.hasActive(state.playerUuid());
        if (thirdPerson.runtime.lastTick() != state.tick()) {
            boolean nativeBase = remote && program.nativeBase(state);
            if (thirdPerson.nativeBase != nativeBase) cadence.clear();
            thirdPerson.nativeBase = nativeBase;
        }
        // 带副手、自定义工具或其他场景的动作不得绕过标准输入判定。
        boolean allowOwned = remote && thirdPerson.nativeBase
                && ModQueries.enabled(state.playerUuid(), "animation_owned_body");
        boolean eligible = remote && thirdPerson.nativeBase && !pendingCommand && program.canReuse()
                && PlayerPoseCadence.eligible(state, LodConfig.getInstance())
                && !ModQueries.enabled(state.playerUuid(), "animation_full_rate")
                && !ModQueries.enabled(state.playerUuid(), "animation_camera_target");
        if (eligible && cadence.reuse(state) && cachedPose != null) {
            // 跳帧只复用姿态，不积压命令或跳过事件。每个游戏 tick 仍推进一次。
            double distance = movementDistance.update(state);
            if (thirdPerson.runtime.lastTick() != state.tick()) {
                thirdPerson.classic = classic;
                thirdPerson.allowOwned = allowOwned;
                update(state, thirdPerson, distance);
            }
            cachedPose.run();
            return;
        }
        if (!eligible) cadence.clear();
        cachedModel.nativeJoints(thirdPerson.nativeBase);
        if (thirdPerson.nativeBase) {
            retainNativeRotations(model);
        } else {
            resetVanillaHostPose(model);
        }
        sampleThirdPerson(cachedModel, state, classic, allowOwned);
        BedrockPlayerParentPose.update(model);
        if (eligible) {
            if (cachedPose == null) cachedPose = cachedModel.newPoseBuffer();
            cachedPose.capture();
        }
    }

    // 标准皮肤的顶点位于模型绝对坐标。关节的旋转来自 PlayerModel.setupAnim，
    // 原版关节原点位移会与基岩父骨骼重复，回到绑定位置后再叠加动作层。
    private static void retainNativeRotations(PlayerModel model) {
        for (ModelPart part : model.allParts()) {
            if (part == model.head || part == model.body || part == model.leftArm || part == model.rightArm
                    || part == model.leftLeg || part == model.rightLeg) {
                float x = part.xRot;
                float y = part.yRot;
                float z = part.zRot;
                part.resetPose();
                part.setRotation(x, y, z);
            } else {
                part.resetPose();
            }
        }
    }

    /** Captures both view runtimes without mutating either runtime or the host model. */
    public DebugSnapshot debugSnapshot() {
        return new DebugSnapshot(firstPerson.debugSnapshot(), thirdPerson.debugSnapshot(), lastSample);
    }

    void sampleFirstPerson(IBoneModel model, PlayerAnimationState state) {
        sample(model, state, firstPerson);
    }

    void sampleThirdPerson(IBoneModel model, PlayerAnimationState state) {
        sampleThirdPerson(model, state, false, false);
    }

    void sampleThirdPerson(IBoneModel model, PlayerAnimationState state, boolean classic, boolean allowOwned) {
        thirdPerson.classic = classic;
        thirdPerson.allowOwned = allowOwned;
        sample(model, state, thirdPerson);
    }

    public void inheritMotion(PlayerAnimationRuntime previous) {
        if (previous != null && previous != this) program.inherit(previous.program);
    }

    public void rememberMotion(String channel, String name, String next, String stop, PlayerAnimationOwner owner) {
        program.remember(channel, name, next, stop, owner);
    }

    public void resumeMotion(PlayerAnimationState state) {
        program.resume(this, state);
    }

    public void playAnimation(String animation, String nextState, String stopExpression,
                              String controller, float blendOutTime) {
        firstPerson.runtime.playAnimation(animation, nextState, stopExpression, controller, blendOutTime);
        thirdPerson.runtime.playAnimation(animation, nextState, stopExpression, controller, blendOutTime);
        program.command(animation, nextState, stopExpression, controller, blendOutTime);
        pendingCommand = true;
        cadence.clear();
    }

    private void sample(PlayerModel model, PlayerAnimationState state, ViewInstance view) {
        Objects.requireNonNull(state, "state");
        bind(model);
        cadence.clear();
        cachedModel.nativeJoints(false);
        resetVanillaHostPose(model);
        sample(cachedModel, state, view);
    }

    private void update(PlayerAnimationState state, ViewInstance view, double distance) {
        if (view.runtime.lastTick() != state.tick()) {
            boolean ownsBody = view == thirdPerson && program.skipRoot(state, view.classic && view.allowOwned);
            if (view == thirdPerson) pendingCommand = false;
            view.query.set("vbu_native_body", Value.of(view.nativeBase || ownsBody));
            view.query.set("vbu_classic", Value.of(view.classic));
        }
        view.update(state, distance);
    }

    private void bind(PlayerModel model) {
        if (cachedModel == null || cachedModel.getModel() != model) {
            cachedModel = new McBoneModel(model);
            cachedPose = null;
            cadence.clear();
        }
    }

    private void sample(IBoneModel model, PlayerAnimationState state, ViewInstance view) {
        Objects.requireNonNull(state, "state");
        // 第一人称基础动画的采样目标是镜头空间的展示模型，不是查询枢轴的实体骨架。
        // 两个视角各自持有独立输入，只有第三人称从渲染模型绑定枢轴。显式姿态层自行绑定。
        if (view == thirdPerson) {
            view.bindModel(model instanceof McBoneModel nativeModel
                    && nativeModel.getModel() instanceof PlayerModel playerModel ? playerModel : null);
        }
        update(state, view, movementDistance.update(state));
        try {
            view.runtime.sample(model, state.partialTick(), view.scope, MoLangEvaluationContext.EMPTY);
        } catch (IOException exception) {
            throw new IllegalStateException("Unable to sample Bedrock player animation", exception);
        }
        lastSample = new SampleDebugSnapshot(state.view(), state.tick(), state.partialTick(),
                System.identityHashCode(model));
    }

    /**
     * The Bedrock player runtime owns the complete host pose for both views. A first-person sample
     * can follow a third-person setupAnim call on the same PlayerModel, so restoring only rotations
     * leaves vanilla crouch/swim/attack translations (and scales) in the direct arm render path.
     * Model.resetPose() restores every ModelPart to its baked pose; the Bedrock adapter then resets
     * its own rotation/offset/scale state before sampling the authoritative player controller.
     */
    static void resetVanillaHostPose(PlayerModel model) {
        model.resetPose();
    }

    private static final class ViewInstance extends PlayerAnimationInputs {
        private final ClientEntityAnimationRuntime runtime;
        private boolean classic;
        private boolean allowOwned;
        private boolean nativeBase;

        private ViewInstance(org.cube.converter.data.bedrock.BedrockEntityData entity,
                             Map<String, String> animationOverrides, PackManager packs) {
            this.runtime = new ClientEntityAnimationRuntime(entity, animationOverrides, packs,
                    new AnimationClock.Client(), new AnimationEventListener() {
                        @Override public void onTimelineEvent(List<String> expressions) {}
                        @Override public Scope getEntityScope() { return scope; }
                    });
        }

        @Override void update(PlayerAnimationState next, double distanceMoved) {
            if (nativeBase) {
                updateNative(next);
            } else {
                super.update(next, distanceMoved);
            }
            query.set("mod", ModQueries.binding(next.playerUuid()));
            // 初始化脚本可能覆盖宿主变量；其后同一轮 update 已绑定，不必在每个整数 tick 重写。
            boolean initializing = runtime.lastTick() == Long.MIN_VALUE;
            runtime.tick(next.tick(), next.partialTick(), scope, MoLangEvaluationContext.EMPTY,
                    initializing ? ignored -> bindVariables(next) : ignored -> {});
        }

        private ViewDebugSnapshot debugSnapshot() {
            return new ViewDebugSnapshot(state, runtime.debugSnapshot(),
                    query.debugSnapshot(), variables.debugSnapshot());
        }
    }

    static final class MovementDistance {
        private long tick = Long.MIN_VALUE;
        private float partialTick;
        private double x;
        private double z;
        private double distance;

        double update(PlayerAnimationState state) {
            if (tick == Long.MIN_VALUE) {
                tick = state.tick();
                partialTick = state.partialTick();
                x = state.positionX();
                z = state.positionZ();
            } else if (state.tick() > tick
                    || state.tick() == tick && state.partialTick() > partialTick) {
                if (state.onGround() && !state.crouching()) {
                    distance += Math.hypot(state.positionX() - x, state.positionZ() - z);
                }
                tick = state.tick();
                partialTick = state.partialTick();
                x = state.positionX();
                z = state.positionZ();
            }
            return distance;
        }
    }

    public record DebugSnapshot(ViewDebugSnapshot firstPerson, ViewDebugSnapshot thirdPerson,
                                SampleDebugSnapshot lastSample) {
    }

    public record SampleDebugSnapshot(PlayerAnimationState.View view, long tick,
                                      float partialTick, int boneModelIdentity) {
    }

    public record ViewDebugSnapshot(PlayerAnimationState state,
                                    ClientEntityAnimationRuntime.DebugSnapshot runtime,
                                    Map<String, String> queries,
                                    Map<String, String> variables) {
    }
}
