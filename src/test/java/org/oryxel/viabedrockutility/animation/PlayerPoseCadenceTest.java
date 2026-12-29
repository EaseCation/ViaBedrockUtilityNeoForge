package org.oryxel.viabedrockutility.animation;

import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import org.junit.jupiter.api.Test;
import org.oryxel.viabedrockutility.config.LodConfig;

import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class PlayerPoseCadenceTest {
    private final Object entity = new Object();
    private final Object level = new Object();
    private final PlayerAnimationOwner owner = new PlayerAnimationOwner(entity, level);
    private final LodConfig lod = new LodConfig();
    private final PlayerPoseCadence cadence = new PlayerPoseCadence();

    @Test
    void distanceAndBudgetUseOneIntervalAndAlwaysAdvance() {
        lod.applyPreset(LodConfig.Preset.BALANCED);
        assertEquals(1, lod.animationInterval(20));
        assertEquals(2, lod.animationInterval(20.1));
        assertEquals(4, lod.animationInterval(45));
        assertEquals(6, lod.animationInterval(70));
        for (int range : new int[]{10, 25, 45, 70}) {
            for (boolean available : new boolean[]{true, false}) {
                cadence.clear();
                int count = 0;
                for (int i = 0; i < 120; i++) {
                    PlayerAnimationState state = state(i / 3, range, "stick", false, false);
                    if (!cadence.reuse(state, i, lod, () -> available)) count++;
                    assertTrue(cadence.reuse(state, i, lod, () -> fail("Duplicate pass charged twice")));
                }
                assertEquals(120 / Math.max(lod.animationInterval(range), available ? 1 : 3), count);
            }
        }
    }

    @Test
    void cutsNewItemsLostVisibilityAndRestartsWakeThePose() {
        lod.applyPreset(LodConfig.Preset.EXTREME);
        assertFalse(cadence.reuse(state(2, 55, "", false, false), 12, lod, () -> false));
        assertTrue(cadence.reuse(state(2, 55, "", false, false), 13, lod, () -> false));
        assertFalse(cadence.reuse(state(2, 55, "card", false, false), 14, lod, () -> false));
        assertFalse(cadence.reuse(state(2, 46, "card", false, false), 15, lod, () -> false));
        assertFalse(cadence.reuse(state(3, 46, "card", false, false), 20, lod, () -> false));
        assertFalse(cadence.reuse(state(1, 46, "card", false, false), 21, lod, () -> false));
        cadence.clear();
        assertFalse(cadence.reuse(state(1, 46, "card", false, false), 22, lod, () -> false));
    }

    @Test
    void nearFirstPersonAndSpecialPosesNeverThrottle() {
        lod.applyPreset(LodConfig.Preset.BALANCED);
        assertTrue(PlayerPoseCadence.eligible(state(1, 60, "stick", false, false), lod));
        assertFalse(PlayerPoseCadence.eligible(state(1, 3, "stick", false, false), lod));
        assertFalse(PlayerPoseCadence.eligible(state(1, 60, "stick", true, false), lod));
        assertFalse(PlayerPoseCadence.eligible(state(1, 60, "card", false, true), lod));
        lod.applyPreset(LodConfig.Preset.HIGH_QUALITY);
        assertFalse(PlayerPoseCadence.eligible(state(1, 60, "stick", false, false), lod));
    }

    private PlayerAnimationState state(int tick, int distance, String hand, boolean first, boolean riding) {
        return new PlayerAnimationState(new UUID(0, 0), owner,
                first ? PlayerAnimationState.View.FIRST_PERSON : PlayerAnimationState.View.THIRD_PERSON,
                tick, 0.5F, HumanoidArm.RIGHT, InteractionHand.MAIN_HAND, hand, "", Set.of(),
                tick, 0, 0, 0, 0, 0, 0, 0, distance, 1, false, true, true, riding, false, false, false, false,
                false, false, false, false, false, false, false, false, false,
                0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
    }
}
