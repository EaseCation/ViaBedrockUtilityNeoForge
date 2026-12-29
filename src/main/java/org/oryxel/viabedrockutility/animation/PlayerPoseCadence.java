package org.oryxel.viabedrockutility.animation;

import org.oryxel.viabedrockutility.config.LodConfig;
import org.oryxel.viabedrockutility.renderer.AnimationBudget;

import java.util.function.BooleanSupplier;

/**
 * 单个远端玩家的显示帧调度。控制器按原始游戏时钟推进，只有骨骼写入可以复用。
 * 距离与总预算合并为同一个间隔，避免多个取模相乘以及阴影通道重复扣减预算。
 */
final class PlayerPoseCadence {
    private static final float CLOSEUP = 6.0F;
    private static final float CUT_DISTANCE = 4.0F;
    private long seen = Long.MIN_VALUE;
    private long sampled = Long.MIN_VALUE;
    private PlayerAnimationState previous;
    private int interval;

    void clear() {
        previous = null;
        seen = Long.MIN_VALUE;
        sampled = Long.MIN_VALUE;
        interval = 0;
    }

    boolean reuse(PlayerAnimationState state, long frame, LodConfig config, BooleanSupplier acquire) {
        if (previous != null && frame == seen && state.tick() == previous.tick()
                && state.partialTick() == previous.partialTick() && !changed(previous, state)) return true;
        int tier = config.animationInterval(state.distanceFromCamera());
        int throttle = acquire.getAsBoolean() ? 1 : config.getAnimationThrottleInterval();
        int period = Math.max(tier, throttle);
        boolean fresh = previous == null || frame < seen || frame > seen + 1 || interval != tier
                || state.tick() < previous.tick() || state.tick() > previous.tick() + 1
                || changed(previous, state);
        previous = state;
        seen = frame;
        interval = tier;
        int phase = state.playerUuid().hashCode();
        if (!fresh && period > 1 && (frame + phase) % period != 0 && frame - sampled < period) {
            return true;
        }
        sampled = frame;
        return false;
    }

    static boolean eligible(PlayerAnimationState state, LodConfig config) {
        return config.getPreset() != LodConfig.Preset.HIGH_QUALITY
                && state.distanceFromCamera() > CLOSEUP && ClassicPlayerProgram.ordinary(state);
    }

    boolean reuse(PlayerAnimationState state) {
        return reuse(state, BedrockFrameTime.INSTANCE.frame(), LodConfig.getInstance(), AnimationBudget::tryAcquire);
    }

    private static boolean changed(PlayerAnimationState from, PlayerAnimationState to) {
        return !from.owner().hasSameInstances(to.owner()) || !from.playerUuid().equals(to.playerUuid())
                || from.mainArm() != to.mainArm() || from.usedHand() != to.usedHand() || from.slim() != to.slim()
                || !from.mainHandIdentifier().equals(to.mainHandIdentifier())
                || !from.offHandIdentifier().equals(to.offHandIdentifier())
                || from.animationFrame() != to.animationFrame() || from.onGround() != to.onGround()
                || from.attackTime() == 0 && to.attackTime() > 0
                || Math.abs(from.distanceFromCamera() - to.distanceFromCamera()) > CUT_DISTANCE
                || Math.abs(from.relativeHeadYaw() - to.relativeHeadYaw()) > 40.0F
                || Math.abs(from.pitch() - to.pitch()) > 35.0F;
    }
}
