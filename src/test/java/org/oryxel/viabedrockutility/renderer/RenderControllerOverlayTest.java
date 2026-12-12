package org.oryxel.viabedrockutility.renderer;

import net.easecation.bedrockmotion.mocha.MoLangEngine;
import net.easecation.bedrockmotion.pack.content.Content;
import org.junit.jupiter.api.Test;
import team.unnamed.mocha.runtime.value.MutableObjectBinding;
import team.unnamed.mocha.runtime.value.Value;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class RenderControllerOverlayTest {
    @Test
    void readsOnlyOverlayAndEvaluatesCurrentFrameRgba() {
        Content pack = new Content();
        pack.put("render_controllers/test.json", """
                {"render_controllers":{
                  "controller.render.overlay":{"overlay_color":{"r":"v.red","g":0.25,"b":"2","a":"v.strength"}},
                  "controller.render.multiplier":{"color":{"r":1,"g":0,"b":0,"a":1}}
                }}
                """.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var overlays = RenderControllerOverlay.load(List.of(pack));
        assertFalse(overlays.containsKey("controller.render.multiplier"));
        var overlay = overlays.get("controller.render.overlay");
        var scope = MoLangEngine.newScope();
        var variables = new MutableObjectBinding();
        scope.set("variable", variables);
        scope.set("v", variables);
        variables.set("red", Value.of(1));
        variables.set("strength", Value.of(0.5));
        assertEquals(0x80FF40FF, overlay.evaluate(scope));
        variables.set("red", Value.of(0));
        variables.set("strength", Value.of(0));
        assertEquals(0x000040FF, overlay.evaluate(scope));
    }
}
