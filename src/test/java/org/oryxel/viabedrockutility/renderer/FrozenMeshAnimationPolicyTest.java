package org.oryxel.viabedrockutility.renderer;

import org.junit.jupiter.api.Test;
import team.unnamed.mocha.runtime.value.MutableObjectBinding;
import team.unnamed.mocha.runtime.value.NumberValue;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FrozenMeshAnimationPolicyTest {
    @Test
    void cameraTargetIsIndependentOfStageRole() {
        MutableObjectBinding slot = new MutableObjectBinding();
        slot.set("animation_camera_target", NumberValue.of(1.0));
        assertTrue(FrozenMeshAnimationPolicy.fullRate(slot));
        slot.set("animation_camera_target", null);
        assertFalse(FrozenMeshAnimationPolicy.fullRate(slot));
    }

    @Test
    void fullRateFollowsTheCurrentRoleOnly() {
        MutableObjectBinding first = new MutableObjectBinding();
        MutableObjectBinding second = new MutableObjectBinding();
        first.set("dj_active", NumberValue.of(1.0));
        assertFalse(FrozenMeshAnimationPolicy.fullRate(null));
        assertFalse(FrozenMeshAnimationPolicy.fullRate(first));
        first.set("animation_full_rate", NumberValue.of(1.0));
        assertTrue(FrozenMeshAnimationPolicy.fullRate(first));
        assertFalse(FrozenMeshAnimationPolicy.fullRate(second));
        first.set("animation_full_rate", null);
        second.set("animation_full_rate", NumberValue.of(1.0));
        assertFalse(FrozenMeshAnimationPolicy.fullRate(first));
        assertTrue(FrozenMeshAnimationPolicy.fullRate(second));
        second.set("animation_full_rate", NumberValue.of(0.0));
        assertFalse(FrozenMeshAnimationPolicy.fullRate(second));
    }

    @Test
    void zeroDurationAnimationReleasesAfterOneRenderedFrame() {
        assertFalse(FrozenMeshAnimationPolicy.shouldReleaseExplicit(
                false, true, 0, false, false, true));
        assertTrue(FrozenMeshAnimationPolicy.shouldReleaseExplicit(
                false, true, 1, false, false, true));
    }

    @Test
    void loopingAnimationFinishesOneCycleOnlyAtFrozenDistance() {
        assertFalse(FrozenMeshAnimationPolicy.shouldReleaseExplicit(
                true, false, 1, true, false, false));
        assertTrue(FrozenMeshAnimationPolicy.shouldReleaseExplicit(
                true, false, 1, true, false, true));
    }

    @Test
    void timeoutCannotLeaveAFarAnimationPermanentlyDynamic() {
        assertTrue(FrozenMeshAnimationPolicy.shouldReleaseExplicit(
                false, false, 1, false, true, false));
        assertTrue(FrozenMeshAnimationPolicy.shouldReleaseExplicit(
                true, false, 1, false, true, true));
        assertFalse(FrozenMeshAnimationPolicy.shouldReleaseExplicit(
                true, false, 1, false, true, false));
    }

    @Test
    void queryRebakeWaitsForTheStabilityDeadline() {
        long deadline = 1_000L;
        assertTrue(FrozenMeshAnimationPolicy.queryRebakePending(deadline, 999L));
        assertFalse(FrozenMeshAnimationPolicy.queryRebakePending(deadline, 1_000L));
        assertFalse(FrozenMeshAnimationPolicy.queryRebakePending(0L, 999L));
    }
}
