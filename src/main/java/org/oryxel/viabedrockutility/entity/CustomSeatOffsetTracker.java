package org.oryxel.viabedrockutility.entity;

import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 存储每个挂载乘客的自定义局部座位偏移（相对载体脚底坐标系）与锁朝向配置。
 * 供 {@code EntityMixin#positionRider} 与 {@code CustomEntityRenderer} 在客户端预测渲染帧内 0 延迟读取。
 */
public final class CustomSeatOffsetTracker {

    public record SeatOffset(
            float offsetX,
            float offsetY,
            float offsetZ,
            boolean lockRotation,
            float rotationOffsetDegrees
    ) {
        public SeatOffset {
            if (!Float.isFinite(offsetX) || !Float.isFinite(offsetY) || !Float.isFinite(offsetZ)
                    || !Float.isFinite(rotationOffsetDegrees)) {
                throw new IllegalArgumentException("SeatOffset components must be finite");
            }
        }
    }

    private final Map<UUID, SeatOffset> offsets = new ConcurrentHashMap<>();

    public void set(UUID passengerUuid, SeatOffset seatOffset) {
        if (passengerUuid == null || seatOffset == null) {
            return;
        }
        this.offsets.put(passengerUuid, seatOffset);
    }

    public void clear(UUID passengerUuid) {
        if (passengerUuid == null) {
            return;
        }
        this.offsets.remove(passengerUuid);
    }

    public void clearAll() {
        this.offsets.clear();
    }

    @Nullable
    public SeatOffset get(UUID passengerUuid) {
        if (passengerUuid == null) {
            return null;
        }
        return this.offsets.get(passengerUuid);
    }

    public int size() {
        return this.offsets.size();
    }

    /**
     * 将相对载体脚底的 Bedrock 局部偏移按载体体朝向（bodyYaw）变换到世界坐标。
     * 与 Bedrock 客户端 / EggDisplay 保持一致：
     * {@code (x * cos(yaw) - z * sin(yaw), y, x * sin(yaw) + z * cos(yaw))}。
     */
    public static Vec3 computeWorldPosition(double vehicleX, double vehicleY, double vehicleZ,
                                            float vehicleBodyYawDegrees, SeatOffset seat) {
        final double rad = Math.toRadians(vehicleBodyYawDegrees);
        final double sin = Math.sin(rad);
        final double cos = Math.cos(rad);
        return new Vec3(
                vehicleX + seat.offsetX() * cos - seat.offsetZ() * sin,
                vehicleY + seat.offsetY(),
                vehicleZ + seat.offsetX() * sin + seat.offsetZ() * cos
        );
    }

    public static float resolveLockedYaw(float vehicleYawDegrees, SeatOffset seat) {
        return vehicleYawDegrees + seat.rotationOffsetDegrees();
    }

    /**
     * 将锁定偏航直接写入 LivingEntityRenderState，避免原版 LivingEntityRenderer.solveBodyRot
     * 对骑乘玩家/生物执行 ±85° 限制并覆盖服务端要求的固定朝向。
     */
    public static void applyLockedYawToLivingRenderState(LivingEntityRenderState state,
                                                         float vehicleYawDegrees,
                                                         SeatOffset seat) {
        if (state == null || seat == null || !seat.lockRotation()) {
            return;
        }
        state.bodyRot = resolveLockedYaw(vehicleYawDegrees, seat);
        state.yRot = 0.0F;
    }
}
