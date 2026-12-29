package org.oryxel.viabedrockutility.renderer;

import org.junit.jupiter.api.Test;
import org.oryxel.viabedrockutility.config.LodConfig;
import org.oryxel.viabedrockutility.config.LodConfig.PlayerAppearance;

import static org.junit.jupiter.api.Assertions.*;

class ClassicPlayersTest {
    @Test
    void disabledAndManualPreferencesAlwaysWin() {
        ClassicPlayers.Request<Object> request = new ClassicPlayers.Request<>();
        Object world = new Object();
        assertFalse(request.active(PlayerAppearance.AUTO, world));
        assertTrue(request.active(PlayerAppearance.CLASSIC, world));
        Object owner = new Object();
        request.set(owner, world, true);
        assertFalse(request.active(PlayerAppearance.FULL, world));
        assertTrue(request.active(PlayerAppearance.AUTO, world));
        request.set(owner, world, false);
        assertFalse(request.active(PlayerAppearance.AUTO, world));
        assertTrue(request.active(PlayerAppearance.CLASSIC, world));
    }

    @Test
    void cameraCannotOutliveWorldOrClearItsSuccessor() {
        ClassicPlayers.Request<Object> request = new ClassicPlayers.Request<>();
        Object world = new Object();
        Object otherWorld = new Object();
        Object owner = new Object();
        Object replacement = new Object();
        request.set(owner, world, true);
        assertFalse(request.active(PlayerAppearance.AUTO, otherWorld));
        request.set(replacement, otherWorld, true);
        request.set(owner, world, false);
        assertFalse(request.active(PlayerAppearance.AUTO, world));
        assertTrue(request.active(PlayerAppearance.AUTO, otherWorld));
        request.clear();
        assertFalse(request.active(PlayerAppearance.AUTO, otherWorld));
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
