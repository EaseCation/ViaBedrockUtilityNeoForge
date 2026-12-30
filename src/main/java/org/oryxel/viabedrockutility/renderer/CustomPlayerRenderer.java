package org.oryxel.viabedrockutility.renderer;

import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.layers.PlayerItemInHandLayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.renderer.entity.state.PlayerRenderState;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import org.oryxel.viabedrockutility.item.BedrockItemIdentity;
import com.mojang.blaze3d.vertex.PoseStack;
import org.joml.Matrix4f;
import net.easecation.bedrockmotion.pack.PackManager;
import org.oryxel.viabedrockutility.animation.PlayerAnimationOwner;
import org.oryxel.viabedrockutility.animation.PlayerPoseLayers;
import org.oryxel.viabedrockutility.animation.PlayerAnimationRuntime;
import org.oryxel.viabedrockutility.animation.PlayerAnimationRuntimeSlot;
import org.oryxel.viabedrockutility.animation.PlayerAnimationState;
import org.oryxel.viabedrockutility.mixin.interfaces.ICustomPlayerRendererHolder;
import org.oryxel.viabedrockutility.attachable.AttachableItemSnapshot;
import org.oryxel.viabedrockutility.attachable.AttachableOwnerSnapshot;
import org.oryxel.viabedrockutility.ViaBedrockUtility;
import org.oryxel.viabedrockutility.entity.BedrockEntityMotion;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.Map;
import java.lang.ref.WeakReference;

public class CustomPlayerRenderer extends PlayerRenderer {
    private final ResourceLocation texture;
    private final PlayerModel completeModel;
    private boolean classicSlim;
    private PlayerModel directClassic;
    private Runnable requestBatch;
    private PlayerModel classicModel;
    private ResourceLocation classicTexture;
    private boolean classicBinary;
    private boolean classic;
    private final List<AnimatedSkinOverlay> overlays = new ArrayList<>();
    private final Map<Integer, AnimatedSkinOverlay> indexedOverlays = new java.util.HashMap<>();
    private volatile BedrockPlayerWorldPose thirdPersonPose;
    private final PlayerAnimationRuntimeSlot<PlayerAnimationRuntime> playerAnimationRuntime =
            new PlayerAnimationRuntimeSlot<>();
    private PackManager playerAnimationPacks;
    private Map<String, String> playerAnimationOverrides = Map.of();
    private WeakReference<AbstractClientPlayer> motionOwner = new WeakReference<>(null);
    private WeakReference<Level> motionLevel = new WeakReference<>(null);
    private BedrockEntityMotion motion = new BedrockEntityMotion();

    public BedrockEntityMotion motionState(AbstractClientPlayer player) {
        if (motionOwner.get() != player || motionLevel.get() != player.level()) {
            motionOwner = new WeakReference<>(player);
            motionLevel = new WeakReference<>(player.level());
            motion = new BedrockEntityMotion();
        }
        motion.initialize(player.tickCount, player.getX(), player.getY(), player.getZ(), player.yBodyRot);
        return motion;
    }

    public CustomPlayerRenderer(final EntityRendererProvider.Context ctx, final PlayerModel model, final boolean slim, ResourceLocation texture) {
        super(ctx, slim);

        if (model != null) {
            this.model = model;
        }

        this.texture = texture;
        this.classicTexture = texture;
        this.completeModel = this.model;
        this.classicSlim = slim;
        this.layers.removeIf(layer -> layer instanceof PlayerItemInHandLayer<?, ?>);
        this.addLayer(new BedrockPlayerPoseCaptureLayer(this));
        this.addLayer(new BedrockPlayerItemInHandLayer(this));
        this.addLayer(new AnimatedOverlayFeatureRenderer(this));
    }

    /** 两个外观共享同一玩家的动画状态、物品快照和图集，不能跨玩家复用可变模型。 */
    public void setClassicModel(PlayerModel standard) {
        this.classicModel = standard;
        this.directClassic = standard;
        BedrockPlayerModelMetadata metadata = BedrockPlayerModelMetadata.get(standard);
        if (metadata != null) classicSlim = metadata.slim();
    }

    public void installClassicAtlas(PlayerModel model, ResourceLocation location, boolean binary) {
        classicBinary = binary;
        classicModel = model;
        classicTexture = location;
        if (classic) this.model = model;
    }

    public void setClassicBatchRequest(Runnable request) {
        requestBatch = request;
    }

    public void releaseClassicAtlas() {
        classicModel = directClassic;
        classicTexture = texture;
        classicBinary = false;
        if (classic) this.model = classicModel;
    }

    public boolean slim() {
        return classicSlim;
    }

    public boolean usesClassicModel(UUID player) {
        return classicModel != null && ClassicPlayers.active() && !PlayerPoseLayers.hasActive(player);
    }

    public boolean isClassic() {
        return classic;
    }

    @Override
    public PlayerRenderState createRenderState() {
        PlayerRenderState state = super.createRenderState();
        ((ICustomPlayerRendererHolder) state).viaBedrockUtility$setCustomPlayerRenderer(this);
        return state;
    }

    private void selectAppearance(UUID player) {
        classic = usesClassicModel(player);
        this.model = classic ? classicModel : completeModel;
    }

    @Override
    public void extractRenderState(AbstractClientPlayer player, PlayerRenderState state, float partialTick) {
        var attributionProfiler = net.minecraft.util.profiling.Profiler.get();
        attributionProfiler.push("ec:viabedrockutility/player/extract");
        try {
        selectAppearance(player.getUUID());
        if (classic && classicModel == directClassic && requestBatch != null
                && player != Minecraft.getInstance().player && ClassicPlayers.allows(null, "")) {
            requestBatch.run();
        }
        super.extractRenderState(player, state, partialTick);
        final var attachables = ViaBedrockUtility.getInstance().getAttachableRuntimeManager();
        ((ICustomPlayerRendererHolder) state).viaBedrockUtility$setHandSnapshots(
                attachables.snapshotIfCandidate(player.getMainHandItem()),
                attachables.snapshotIfCandidate(player.getOffhandItem()));
        ((ICustomPlayerRendererHolder) state).viaBedrockUtility$setHandItemIdentifiers(
                itemIdentifier(player.getMainHandItem()), itemIdentifier(player.getOffhandItem()));
        ((ICustomPlayerRendererHolder) state).viaBedrockUtility$setOwnerSnapshot(
                new AttachableOwnerSnapshot(player.getUUID(), "minecraft:player",
                        player.getAttackAnim(partialTick), state.xRot,
                        state.yRot));
        } finally { attributionProfiler.pop(); }
    }

    private static ResourceLocation itemIdentifier(net.minecraft.world.item.ItemStack stack) {
        return BedrockItemIdentity.resolve(stack);
    }

    @Override
    public ResourceLocation getTextureLocation(PlayerRenderState PlayerRenderState) {
        return classic ? classicTexture : texture;
    }

    @Override
    protected RenderType getRenderType(PlayerRenderState state, boolean visible, boolean translucent, boolean glowing) {
        // 全不透明或全透明像素不需要逐面排序。光影、隐身、半透明玩家和轮廓保持原版分支。
        if (classic && classicBinary && visible && !translucent && !glowing && !state.isInvisible
                && !((ICustomPlayerRendererHolder) state).viaBedrockUtility$isCustomSpectator()
                && !RigidMeshMaterials.shaderPack()) {
            return RenderType.entityCutoutNoCull(classicTexture);
        }
        return super.getRenderType(state, visible, translucent, glowing);
    }

    @Override
    protected void setupRotations(PlayerRenderState state, PoseStack poseStack,
                                  float bodyRot, float scale) {
        if (this.playerAnimationPacks == null || state.swimAmount <= 0.0F || state.isFallFlying) {
            super.setupRotations(state, poseStack, bodyRot, scale);
            return;
        }
        final float swimAmount = state.swimAmount;
        state.swimAmount = 0.0F;
        try {
            super.setupRotations(state, poseStack, bodyRot, scale);
        } finally {
            state.swimAmount = swimAmount;
        }
    }

    public ResourceLocation getPlayerTexture() {
        return classic ? classicTexture : texture;
    }

    public PlayerModel getPlayerModel() {
        return this.model;
    }

    void captureThirdPersonPose(PlayerRenderState state, PoseStack poseStack) {
        var attributionProfiler = net.minecraft.util.profiling.Profiler.get();
        attributionProfiler.push("ec:viabedrockutility/player/world_pose");
        try {
        final Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null) return;
        final AttachableOwnerSnapshot owner = ((ICustomPlayerRendererHolder) state)
                .viaBedrockUtility$getOwnerSnapshot();
        final long tick = minecraft.level.getGameTime();
        if (owner.uuid() == null || !ViaBedrockUtility.getInstance().getPlayerPoseDemand()
                .isRequested(owner.uuid(), tick)) {
            this.thirdPersonPose = null;
            return;
        }
        final BedrockPlayerModelMetadata metadata = BedrockPlayerModelMetadata.get(this.model);
        if (metadata == null) {
            this.thirdPersonPose = null;
            return;
        }

        // Entity rendering is camera-relative. Restoring the camera translation turns the exact
        // renderer-entry PoseStack (including scale, swimming/sleeping and mod transforms) into world space.
        final var cameraPosition = minecraft.gameRenderer.getMainCamera().getPosition();
        final Matrix4f worldPresentation = new Matrix4f()
                .translation((float) cameraPosition.x, (float) cameraPosition.y, (float) cameraPosition.z)
                .mul(poseStack.last().pose());
        this.thirdPersonPose = BedrockPlayerWorldPose.capture(
                owner.uuid(), tick, worldPresentation, metadata);

        } finally { attributionProfiler.pop(); }
    }

    public BedrockPlayerWorldPose thirdPersonPose(UUID ownerUuid, long currentTick) {
        final BedrockPlayerWorldPose pose = this.thirdPersonPose;
        return pose != null && pose.isFresh(ownerUuid, currentTick) ? pose : null;
    }

    public List<AnimatedSkinOverlay> getOverlays() {
        return classic ? List.of() : Collections.unmodifiableList(overlays);
    }

    public void setOverlay(int index, AnimatedSkinOverlay overlay) {
        var previous = indexedOverlays.put(index, overlay);
        if (previous != null) overlays.remove(previous);
        overlays.add(overlay);
    }

    public void addOverlay(AnimatedSkinOverlay overlay) {
        this.overlays.add(overlay);
    }

    public void tickOverlays() {
        for (AnimatedSkinOverlay overlay : overlays) {
            overlay.tick();
        }
    }

    public void playAnimation(String animation, String nextState, String stopExpression,
                              String controller, float blendOutTime) {
        playAnimationFor(motionOwner.get(), animation, nextState, stopExpression, controller, blendOutTime);
    }

    public void playAnimationFor(AbstractClientPlayer player, String animation, String nextState,
                                 String stopExpression, String controller, float blendOutTime) {
        if (playerAnimationPacks == null) return;
        // 角色可能仍处于镜头外。使用数据包对应的实例绑定，避免指令落在重生前的宿主上。
        PlayerAnimationOwner owner = player == null ? null : new PlayerAnimationOwner(player, player.level());
        PlayerAnimationRuntime runtime = owner == null ? playerAnimationRuntime.current() : bindAnimationRuntime(owner);
        if (runtime == null) return;
        runtime.playAnimation(animation, nextState, stopExpression, controller, blendOutTime);
        if (owner != null && ClassicPlayers.allows(controller, "")) {
            runtime.rememberMotion(controller, animation, nextState, stopExpression, owner);
        }
    }

    private PlayerAnimationRuntime bindAnimationRuntime(PlayerAnimationOwner owner) {
        return playerAnimationRuntime.bind(owner,
                () -> new PlayerAnimationRuntime(playerAnimationPacks, playerAnimationOverrides));
    }

    public void inheritMotion(CustomPlayerRenderer previous) {
        PlayerAnimationRuntime runtime = playerAnimationRuntime.current();
        if (runtime != null) runtime.inheritMotion(previous.playerAnimationRuntime.current());
    }

    public boolean setPlayerAnimationRuntime(PackManager packs, Map<String, String> animationOverrides) {
        final Map<String, String> nextOverrides = Map.copyOf(animationOverrides);
        if (!PlayerAnimationRuntime.isAvailable(packs)) {
            clearPlayerAnimationRuntime();
            return false;
        }
        final PlayerAnimationRuntime nextRuntime;
        try {
            nextRuntime = new PlayerAnimationRuntime(packs, nextOverrides);
        } catch (RuntimeException exception) {
            clearPlayerAnimationRuntime();
            org.oryxel.viabedrockutility.neoforge.ViaBedrockUtilityNeoForge.LOGGER.warn(
                    "[PlayerAnimation] Unable to install the current resource-pack runtime; using vanilla poses",
                    exception);
            return false;
        }
        this.playerAnimationPacks = packs;
        this.playerAnimationOverrides = nextOverrides;
        nextRuntime.inheritMotion(playerAnimationRuntime.current());
        this.playerAnimationRuntime.replace(nextRuntime);
        return true;
    }

    public void clearPlayerAnimationRuntime() {
        this.playerAnimationPacks = null;
        this.playerAnimationOverrides = Map.of();
        this.playerAnimationRuntime.clear();
    }

    public PlayerAnimationRuntime playerAnimationRuntime(PlayerAnimationState state) {
        if (playerAnimationPacks == null || state == null) {
            return null;
        }
        PlayerAnimationRuntime runtime = bindAnimationRuntime(state.owner());
        runtime.resumeMotion(state);
        return runtime;
    }

    public boolean sampleFirstPerson(PlayerAnimationState state) {
        // 第一人称没有必经第三人称的提取阶段。
        selectAppearance(state.playerUuid());
        PlayerPoseLayers.begin(this.model);
        final PlayerAnimationRuntime runtime = playerAnimationRuntime(state);
        if (runtime != null) runtime.sampleFirstPerson(this.model, state, classic);
        boolean layer = PlayerPoseLayers.sample(this.model, state);
        return runtime != null || layer;
    }

    public PlayerAnimationRuntime.DebugSnapshot playerAnimationDebugSnapshot() {
        final PlayerAnimationRuntime runtime = this.playerAnimationRuntime.current();
        return runtime == null ? null : runtime.debugSnapshot();
    }
}
