package org.oryxel.viabedrockutility.payload.impl.entity;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.oryxel.viabedrockutility.payload.BasePayload;

import java.util.UUID;

/** 代理下发挂载乘客相对载体脚底的局部 3D 偏移与朝向锁定状态。 */
@Getter
@RequiredArgsConstructor
public final class CustomSeatOffsetPayload extends BasePayload {
    public static final int ACTION_CLEAR = 0;
    public static final int ACTION_SET = 1;
    public static final int CLEAR_BYTES = 2 * Long.BYTES;
    public static final int SET_BYTES = 2 * Long.BYTES + 3 * Float.BYTES + 1 + Float.BYTES;

    private final int action;
    private final UUID passengerUuid;
    private final float offsetX;
    private final float offsetY;
    private final float offsetZ;
    private final boolean lockRotation;
    private final float rotationOffsetDegrees;

    public static CustomSeatOffsetPayload set(UUID passengerUuid, float offsetX, float offsetY, float offsetZ,
                                              boolean lockRotation, float rotationOffsetDegrees) {
        return new CustomSeatOffsetPayload(ACTION_SET, passengerUuid, offsetX, offsetY, offsetZ,
                lockRotation, rotationOffsetDegrees);
    }

    public static CustomSeatOffsetPayload clear(UUID passengerUuid) {
        return new CustomSeatOffsetPayload(ACTION_CLEAR, passengerUuid, 0.0F, 0.0F, 0.0F, false, 0.0F);
    }
}
