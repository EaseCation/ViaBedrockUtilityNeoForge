package org.oryxel.viabedrockutility.renderer;

import org.junit.jupiter.api.Test;
import org.oryxel.viabedrockutility.config.LodConfig;
import org.oryxel.viabedrockutility.config.LodConfig.PlayerAppearance;

import static org.junit.jupiter.api.Assertions.*;

class ClassicPlayersTest {
    @Test
    void manualPreferenceCannotOverrideMissingOrRetiredScene() {
        ClassicPlayers.Request<Object> scene = new ClassicPlayers.Request<>();
        ClassicPlayers.Request<Object> camera = new ClassicPlayers.Request<>();
        Object world = new Object();
        Object owner = new Object();
        camera.set(owner, world, true);
        for (PlayerAppearance mode : PlayerAppearance.values()) {
            assertFalse(ClassicPlayers.active(mode, world, scene, camera));
        }
        scene.set(owner, world, true);
        assertFalse(ClassicPlayers.active(PlayerAppearance.FULL, world, scene, camera));
        assertTrue(ClassicPlayers.active(PlayerAppearance.AUTO, world, scene, camera));
        assertTrue(ClassicPlayers.active(PlayerAppearance.CLASSIC, world, scene, camera));
        camera.set(owner, world, false);
        assertFalse(ClassicPlayers.active(PlayerAppearance.AUTO, world, scene, camera));
        assertTrue(ClassicPlayers.active(PlayerAppearance.CLASSIC, world, scene, camera));
        scene.set(owner, world, false);
        assertFalse(ClassicPlayers.active(PlayerAppearance.CLASSIC, world, scene, camera));
    }

    @Test
    void cameraCannotOutliveWorldOrClearItsSuccessor() {
        ClassicPlayers.Request<Object> scene = new ClassicPlayers.Request<>();
        ClassicPlayers.Request<Object> camera = new ClassicPlayers.Request<>();
        Object first = new Object();
        Object second = new Object();
        Object previous = new Object();
        Object current = new Object();
        scene.set(previous, first, true);
        camera.set(previous, first, true);
        assertFalse(ClassicPlayers.active(PlayerAppearance.AUTO, second, scene, camera));
        assertFalse(ClassicPlayers.active(PlayerAppearance.CLASSIC, second, scene, camera));
        scene.set(current, second, true);
        assertFalse(ClassicPlayers.active(PlayerAppearance.AUTO, second, scene, camera));
        camera.set(current, second, true);
        scene.set(previous, first, false);
        camera.set(previous, first, false);
        assertTrue(ClassicPlayers.active(PlayerAppearance.AUTO, second, scene, camera));
        assertFalse(ClassicPlayers.active(PlayerAppearance.AUTO, first, scene, camera));
        scene.clear();
        assertFalse(ClassicPlayers.active(PlayerAppearance.AUTO, second, scene, camera));
        assertFalse(ClassicPlayers.active(PlayerAppearance.CLASSIC, null, scene, camera));
    }

    @Test
    void changingFrameBudgetDoesNotResetAppearance() {
        LodConfig config = new LodConfig();
        assertEquals(PlayerAppearance.AUTO, config.getPlayerAppearance());
        config.setPlayerAppearance(PlayerAppearance.FULL);
        config.applyPreset(LodConfig.Preset.BALANCED);
        assertEquals(PlayerAppearance.FULL, config.getPlayerAppearance());
    }
}
