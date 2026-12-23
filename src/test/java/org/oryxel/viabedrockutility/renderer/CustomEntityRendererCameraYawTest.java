package org.oryxel.viabedrockutility.renderer;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CustomEntityRendererCameraYawTest {

    @Test
    void yawToCameraIsAWorldAngleInBedrockYawConvention() {
        assertEquals(0.0F, CustomEntityRenderer.yawToCamera(0.0, 4.0), 1.0e-4F);
        assertEquals(90.0F, CustomEntityRenderer.yawToCamera(-4.0, 0.0), 1.0e-4F);
        assertEquals(-90.0F, CustomEntityRenderer.yawToCamera(4.0, 0.0), 1.0e-4F);
        assertEquals(180.0F, Math.abs(CustomEntityRenderer.yawToCamera(0.0, -4.0)), 1.0e-4F);
        assertEquals(45.0F, CustomEntityRenderer.yawToCamera(-3.0, 3.0), 1.0e-4F);
    }
}