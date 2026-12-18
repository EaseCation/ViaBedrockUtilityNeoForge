package org.oryxel.viabedrockutility.payload.impl.camera;

import nakern.be_camera.camera.CameraPresetManager;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;

import javax.annotation.Nullable;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Manages temporary client camera perspective overrides requested by Bedrock camera presets
 * (e.g. {@code minecraft:third_person}, {@code minecraft:third_person_front}, {@code minecraft:first_person})
 * and restores the player's original perspective on camera clear or disconnect.
 */
public final class CameraPerspectiveController {

    private static final int MAX_PARENT_DEPTH = 16;

    private final Supplier<CameraType> cameraTypeGetter;
    private final Consumer<CameraType> cameraTypeSetter;
    @Nullable
    private CameraType savedCameraType;
    @Nullable
    private CameraType activeForcedType;

    public CameraPerspectiveController() {
        this(
                () -> {
                    Minecraft mc = Minecraft.getInstance();
                    return mc == null || mc.options == null ? null : mc.options.getCameraType();
                },
                type -> {
                    Minecraft mc = Minecraft.getInstance();
                    if (mc != null && mc.options != null && type != null) {
                        mc.options.setCameraType(type);
                    }
                }
        );
    }

    CameraPerspectiveController(Supplier<CameraType> cameraTypeGetter, Consumer<CameraType> cameraTypeSetter) {
        this.cameraTypeGetter = cameraTypeGetter;
        this.cameraTypeSetter = cameraTypeSetter;
    }

    @Nullable
    public static CameraType resolvePerspectivePreset(
            @Nullable CameraPresetManager.Preset preset,
            Function<String, CameraPresetManager.Preset> lookupByName) {
        if (preset == null) {
            return null;
        }
        Set<String> visited = new HashSet<>();
        CameraPresetManager.Preset current = preset;
        for (int depth = 0; depth < MAX_PARENT_DEPTH && current != null; depth++) {
            String name = current.getName();
            CameraType direct = mapBuiltinPresetName(name);
            if (direct != null) {
                return direct;
            }
            if (name != null && !visited.add(name.toLowerCase(Locale.ROOT))) {
                return null;
            }
            String parentName = current.getParent();
            if (parentName == null || parentName.isEmpty()) {
                return null;
            }
            CameraType parentDirect = mapBuiltinPresetName(parentName);
            if (parentDirect != null) {
                return parentDirect;
            }
            current = lookupByName.apply(parentName);
        }
        return null;
    }

    @Nullable
    private static CameraType mapBuiltinPresetName(@Nullable String name) {
        if (name == null || name.isEmpty()) {
            return null;
        }
        return switch (name.toLowerCase(Locale.ROOT)) {
            case "minecraft:first_person" -> CameraType.FIRST_PERSON;
            case "minecraft:third_person" -> CameraType.THIRD_PERSON_BACK;
            case "minecraft:third_person_front" -> CameraType.THIRD_PERSON_FRONT;
            default -> null;
        };
    }

    public void applyForcedPerspective(@Nullable CameraType target) {
        if (target == null) {
            return;
        }
        CameraType current = this.cameraTypeGetter.get();
        if (current == null) {
            return;
        }
        if (this.activeForcedType == null) {
            this.savedCameraType = current;
        }
        this.activeForcedType = target;
        if (current != target) {
            this.cameraTypeSetter.accept(target);
        }
    }

    public void clear() {
        if (this.activeForcedType == null) {
            this.savedCameraType = null;
            return;
        }
        CameraType restore = this.savedCameraType;
        this.savedCameraType = null;
        this.activeForcedType = null;
        if (restore != null) {
            CameraType current = this.cameraTypeGetter.get();
            if (current != restore) {
                this.cameraTypeSetter.accept(restore);
            }
        }
    }

    public boolean isActive() {
        return this.activeForcedType != null;
    }
}
