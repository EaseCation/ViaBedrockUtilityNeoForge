package org.oryxel.viabedrockutility.entity;

import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CustomSeatOffsetMathUtilityTest {

    @Test
    void rotatesFootRelativeLocalOffsetByVehicleBodyYawMatchingBedrockConvention() {
        final CustomSeatOffsetTracker.SeatOffset seat = new CustomSeatOffsetTracker.SeatOffset(0.5F, 2.05F, 1.25F, true, 30.0F);

        // yaw = 0 deg: (x + 0.5, y + 2.05, z + 1.25)
        final Vec3 yaw0 = CustomSeatOffsetTracker.computeWorldPosition(10.0, 64.0, -4.0, 0.0F, seat);
        assertEquals(10.5, yaw0.x, 1e-5);
        assertEquals(66.05, yaw0.y, 1e-5);
        assertEquals(-2.75, yaw0.z, 1e-5);

        // yaw = 90 deg: cos=0, sin=1 -> (x - 1.25, y + 2.05, z + 0.5)
        final Vec3 yaw90 = CustomSeatOffsetTracker.computeWorldPosition(10.0, 64.0, -4.0, 90.0F, seat);
        assertEquals(8.75, yaw90.x, 1e-5);
        assertEquals(66.05, yaw90.y, 1e-5);
        assertEquals(-3.5, yaw90.z, 1e-5);

        // yaw = 180 deg: cos=-1, sin=0 -> (x - 0.5, y + 2.05, z - 1.25)
        final Vec3 yaw180 = CustomSeatOffsetTracker.computeWorldPosition(10.0, 64.0, -4.0, 180.0F, seat);
        assertEquals(9.5, yaw180.x, 1e-5);
        assertEquals(66.05, yaw180.y, 1e-5);
        assertEquals(-5.25, yaw180.z, 1e-5);

        // Locked yaw adds rotationOffsetDegrees directly without body-turn lag.
        assertEquals(120.0F, CustomSeatOffsetTracker.resolveLockedYaw(90.0F, seat), 1e-5F);
    }

    @Test
    void pureOverheadEggOffsetStaysDirectlyAboveVehicleFeetAtEveryYaw() {
        final CustomSeatOffsetTracker.SeatOffset overhead = new CustomSeatOffsetTracker.SeatOffset(0.0F, 2.10F, 0.0F, true, 0.0F);
        for (float yaw : new float[]{0F, 45F, 90F, 180F, -135F}) {
            final Vec3 pos = CustomSeatOffsetTracker.computeWorldPosition(12.5, 65.0, -4.5, yaw, overhead);
            assertEquals(12.5, pos.x, 1e-6);
            assertEquals(67.10, pos.y, 1e-5);
            assertEquals(-4.5, pos.z, 1e-6);
            assertEquals(yaw, CustomSeatOffsetTracker.resolveLockedYaw(yaw, overhead), 1e-6F);
        }
    }

    @Test
    void lockedLivingRenderStateOverridesSolvedBodyYawAndZeroesRelativeHeadYaw() {
        final LivingEntityRenderState state = new LivingEntityRenderState();
        // Simulate LivingEntityRenderer.solveBodyRot clamping a 90° locked passenger to body=22°, headDelta=68°.
        state.bodyRot = 22.0F;
        state.yRot = 68.0F;

        final CustomSeatOffsetTracker.SeatOffset locked = new CustomSeatOffsetTracker.SeatOffset(
                0.0F, 2.10F, 0.0F, true, 90.0F);
        CustomSeatOffsetTracker.applyLockedYawToLivingRenderState(state, 0.0F, locked);
        assertEquals(90.0F, state.bodyRot, 1e-4F);
        assertEquals(0.0F, state.yRot, 1e-4F);

        // Unlocked seat must leave vanilla render state untouched.
        state.bodyRot = 22.0F;
        state.yRot = 68.0F;
        final CustomSeatOffsetTracker.SeatOffset unlocked = new CustomSeatOffsetTracker.SeatOffset(
                0.0F, 2.10F, 0.0F, false, 90.0F);
        CustomSeatOffsetTracker.applyLockedYawToLivingRenderState(state, 0.0F, unlocked);
        assertEquals(22.0F, state.bodyRot, 1e-4F);
        assertEquals(68.0F, state.yRot, 1e-4F);
    }
}
