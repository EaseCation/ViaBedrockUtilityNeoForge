package org.oryxel.viabedrockutility.payload.impl.camera;

import nakern.be_camera.camera.CameraPresetManager;
import net.minecraft.client.CameraType;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CameraPerspectiveControllerTest {

    @Test
    void forcesThirdPersonAndRestoresOriginalPerspectiveOnClear() {
        AtomicReference<CameraType> current = new AtomicReference<>(CameraType.FIRST_PERSON);
        CameraPerspectiveController controller = new CameraPerspectiveController(current::get, current::set);

        controller.applyForcedPerspective(CameraType.THIRD_PERSON_BACK);
        assertTrue(controller.isActive());
        assertEquals(CameraType.THIRD_PERSON_BACK, current.get());

        // Repeated forced updates must preserve the original pre-override perspective.
        controller.applyForcedPerspective(CameraType.THIRD_PERSON_FRONT);
        assertEquals(CameraType.THIRD_PERSON_FRONT, current.get());

        controller.clear();
        assertFalse(controller.isActive());
        assertEquals(CameraType.FIRST_PERSON, current.get());
    }

    @Test
    void preservesExistingThirdPersonPerspectiveWhenCleared() {
        AtomicReference<CameraType> current = new AtomicReference<>(CameraType.THIRD_PERSON_FRONT);
        CameraPerspectiveController controller = new CameraPerspectiveController(current::get, current::set);

        controller.applyForcedPerspective(CameraType.THIRD_PERSON_BACK);
        assertEquals(CameraType.THIRD_PERSON_BACK, current.get());

        controller.clear();
        assertEquals(CameraType.THIRD_PERSON_FRONT, current.get());
    }

    @Test
    void resolvesBuiltinAndInheritedPerspectivePresetsAndGuardsCycles() {
        CameraPresetManager.Preset third = new CameraPresetManager.Preset(
                "minecraft:third_person", null, null, null, null, null, null, null, null);
        CameraPresetManager.Preset child = new CameraPresetManager.Preset(
                "easecation:treadmill_cam", "minecraft:third_person", null, null, null, null, null, null, null);
        CameraPresetManager.Preset free = new CameraPresetManager.Preset(
                "minecraft:free", null, 0f, 0f, 0f, 0f, 0f, null, null);
        CameraPresetManager.Preset loopA = new CameraPresetManager.Preset(
                "custom:a", "custom:b", null, null, null, null, null, null, null);
        CameraPresetManager.Preset loopB = new CameraPresetManager.Preset(
                "custom:b", "custom:a", null, null, null, null, null, null, null);
        Map<String, CameraPresetManager.Preset> lookup = Map.of(
                third.getName(), third,
                child.getName(), child,
                free.getName(), free,
                loopA.getName(), loopA,
                loopB.getName(), loopB
        );

        assertEquals(CameraType.THIRD_PERSON_BACK,
                CameraPerspectiveController.resolvePerspectivePreset(third, lookup::get));
        assertEquals(CameraType.THIRD_PERSON_BACK,
                CameraPerspectiveController.resolvePerspectivePreset(child, lookup::get));
        assertNull(CameraPerspectiveController.resolvePerspectivePreset(free, lookup::get));
        assertNull(CameraPerspectiveController.resolvePerspectivePreset(loopA, lookup::get));
    }
}
