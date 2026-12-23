package org.oryxel.viabedrockutility.attachable;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.neoforged.neoforge.client.event.RenderHandEvent;
import org.oryxel.viabedrockutility.ViaBedrockUtility;
import org.oryxel.viabedrockutility.neoforge.ViaBedrockUtilityNeoForge;
import org.oryxel.viabedrockutility.renderer.BedrockPlayerModelMetadata;
import org.oryxel.viabedrockutility.renderer.CustomPlayerRenderer;
import org.oryxel.viabedrockutility.animation.PlayerAnimationState;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public final class FirstPersonAttachableRenderer {
    private static final ThreadLocal<Boolean> RENDERING = ThreadLocal.withInitial(() -> false);
    private static final Set<String> DIAGNOSED = ConcurrentHashMap.newKeySet();

    private FirstPersonAttachableRenderer() {
    }

    public static void onRenderHand(RenderHandEvent event) {
        var attributionProfiler = net.minecraft.util.profiling.Profiler.get();
        attributionProfiler.push("ec:viabedrockutility/attachable/first_person");
        try {
        if (RENDERING.get()) {
            return;
        }
        final LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) {
            return;
        }
        final AttachableQueryContext.LogicalHand logicalHand = event.getHand() == InteractionHand.MAIN_HAND
                ? AttachableQueryContext.LogicalHand.MAIN_HAND
                : AttachableQueryContext.LogicalHand.OFF_HAND;
        final var renderedStack = FirstPersonViewSpace.renderItem(player, logicalHand, event.getItemStack());
        final var renderer = ViaBedrockUtility.getInstance().getPayloadHandler()
                .getCachedPlayerRenderers().get(player.getUUID());
        final AttachableItemSnapshot item = ViaBedrockUtility.getInstance()
                .getAttachableRuntimeManager().snapshotIfCandidate(renderedStack);
        if (!(renderer instanceof CustomPlayerRenderer customRenderer)) {
            if (!item.isEmpty() && DIAGNOSED.add("renderer:" + item.itemIdentifier())) {
                ViaBedrockUtilityNeoForge.LOGGER.debug(
                        "[Attachable] First-person event for {}, item={}, itemClass={}, customRenderer={}",
                        player.getUUID(), item.itemIdentifier(), event.getItemStack().getItem().getClass().getName(),
                        renderer == null ? "missing" : renderer.getClass().getName());
            }
            return;
        }

        final PlayerAnimationState animationState = PlayerAnimationState.firstPerson(
                player, event.getPartialTick(), event.getSwingProgress(), event.getEquipProgress());
        final HumanoidArm arm = logicalHand == AttachableQueryContext.LogicalHand.MAIN_HAND
                ? animationState.mainArm() : animationState.mainArm().getOpposite();
        final AttachableOwnerSnapshot owner = new AttachableOwnerSnapshot(
                player.getUUID(), "minecraft:player", animationState.attackTime(),
                animationState.targetXRotation(), animationState.targetYRotation());
        final boolean playerPoseAvailable = customRenderer.sampleFirstPerson(animationState);
        if (!playerPoseAvailable && !FirstPersonViewSpace.canRenderWithoutPlayerPose(player.getUUID(), item, logicalHand)) {
            return;
        }

        if (!item.isEmpty() && DIAGNOSED.add("entry:" + item.itemIdentifier())) {
            ViaBedrockUtilityNeoForge.LOGGER.debug(
                    "[Attachable] First-person event reached runtime manager: owner={}, item={}, itemClass={}, metadata={}",
                    player.getUUID(), item.itemIdentifier(), event.getItemStack().getItem().getClass().getName(),
                    BedrockPlayerModelMetadata.get(customRenderer.getPlayerModel()) != null);
        }

        RENDERING.set(true);
        final long frameToken = ((long) player.tickCount << 32)
                ^ Float.floatToIntBits(event.getPartialTick());
        FirstPersonRenderTrace.begin(player.getUUID(), frameToken);
        event.getPoseStack().pushPose();
        try {
            FirstPersonRenderTrace.record("event", arm, event.getPoseStack());
            if (!FirstPersonViewSpace.apply(player.getUUID(), item, logicalHand, event.getPoseStack(), playerPoseAvailable)) {
                event.setCanceled(true);
                return;
            }
            FirstPersonRenderTrace.record("camera", arm, event.getPoseStack());
            final AttachableRenderResult result = ViaBedrockUtility.getInstance().getAttachableRuntimeManager().renderFirstPerson(
                    owner, item, logicalHand, arm,
                    customRenderer.getPlayerModel(), event.getPoseStack(), event.getMultiBufferSource(),
                    event.getPackedLight(), event.getPartialTick(),
                    () -> {
                        if (!player.isInvisible()) {
                            renderArm(event, customRenderer, arm);
                        }
                    });
            if (result == AttachableRenderResult.NOT_APPLICABLE) {
                // Bedrock's empty-hand first-person arm is a separate camera-space pose. It must not
                // inherit either Java's ItemInHandRenderer transform or the third-person zombie pose.
                // Only the main-hand empty event renders an arm in vanilla; preserving that rule avoids
                // introducing a second empty off-hand arm. Attachable items retain priority above.
                if (logicalHand == AttachableQueryContext.LogicalHand.MAIN_HAND
                        && renderedStack.isEmpty() && !player.isInvisible()
                        && renderBedrockArm(event, customRenderer, arm)) {
                    event.setCanceled(true);
                }
                return;
            }
            event.setCanceled(true);
            try {
                FirstPersonSkinLayers.render(owner, item, logicalHand, arm, customRenderer.getPlayerModel(),
                        customRenderer.getPlayerTexture(), event.getPoseStack(), event.getMultiBufferSource(),
                        event.getPackedLight(), event.getPartialTick());
            } catch (java.io.IOException | RuntimeException failure) {
                AttachableDebugLog.warnOnce("owned-skin:" + item.itemIdentifier(),
                        "[Attachable] Owned first-person skin layer failed", failure);
            }
        } finally {
            FirstPersonViewSpace.end();
            event.getPoseStack().popPose();
            FirstPersonRenderTrace.end();
            RENDERING.set(false);
        }

        } finally { attributionProfiler.pop(); }
    }

    private static void renderArm(RenderHandEvent event, CustomPlayerRenderer renderer,
                                  HumanoidArm arm) {
        if (!renderBedrockArm(event, renderer, arm)
                && DIAGNOSED.add("arm-missing:" + arm)) {
            ViaBedrockUtilityNeoForge.LOGGER.warn(
                    "[Attachable] Missing VBU {} arm metadata; suppressing the incomplete Bedrock host arm",
                    arm.name().toLowerCase(java.util.Locale.ROOT));
        }
    }

    private static boolean renderBedrockArm(RenderHandEvent event, CustomPlayerRenderer renderer,
                                            HumanoidArm arm) {
        final BedrockPlayerModelMetadata metadata = BedrockPlayerModelMetadata.get(renderer.getPlayerModel());
        if (metadata != null && FirstPersonBedrockArmRenderer.render(
                new AttachableHostContext(metadata), arm, renderer.getPlayerTexture(),
                event.getPoseStack(), event.getMultiBufferSource(), event.getPackedLight())) {
            return true;
        }
        return false;
    }

}
