package org.oryxel.viabedrockutility.renderer;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.easecation.bedrockmotion.mocha.MoLangEngine;
import net.easecation.bedrockmotion.pack.content.Content;
import org.oryxel.viabedrockutility.neoforge.ViaBedrockUtilityNeoForge;
import team.unnamed.mocha.runtime.Scope;
import team.unnamed.mocha.runtime.value.Value;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class RenderControllerOverlay {
    private static final List<String> COMPONENTS = List.of("a", "r", "g", "b");
    private final MoLangEngine.CompiledExpression[] components;

    private RenderControllerOverlay(JsonObject color) throws IOException {
        this.components = new MoLangEngine.CompiledExpression[COMPONENTS.size()];
        for (int i = 0; i < components.length; i++) {
            JsonElement value = color.get(COMPONENTS.get(i));
            if (value != null && value.isJsonPrimitive()) {
                components[i] = MoLangEngine.compileForEvaluation(value.getAsString());
            }
        }
    }

    public static Map<String, RenderControllerOverlay> load(List<Content> packs) {
        Map<String, RenderControllerOverlay> overlays = new HashMap<>();
        // Follow the same bottom-to-top order as BedrockMotion's controller definitions.
        for (Content pack : packs) {
            for (String path : pack.getFilesDeep("render_controllers/", ".json")) {
                try {
                    JsonObject controllers = JsonParser.parseString(pack.getString(path))
                            .getAsJsonObject().getAsJsonObject("render_controllers");
                    if (controllers == null) continue;
                    for (var entry : controllers.entrySet()) {
                        if (!entry.getValue().isJsonObject()) continue;
                        overlays.remove(entry.getKey());
                        JsonElement color = entry.getValue().getAsJsonObject().get("overlay_color");
                        if (color != null && color.isJsonObject()) {
                            overlays.put(entry.getKey(), new RenderControllerOverlay(color.getAsJsonObject()));
                        }
                    }
                } catch (IOException | RuntimeException e) {
                    ViaBedrockUtilityNeoForge.LOGGER.warn("Could not read overlay_color from {}", path, e);
                }
            }
        }
        return Map.copyOf(overlays);
    }

    int evaluate(Scope frameScope) {
        Scope scope = frameScope.copy();
        scope.set("this", Value.of(0));
        int argb = 0;
        for (MoLangEngine.CompiledExpression component : this.components) {
            float value = component == null ? 0 : (float) MoLangEngine.eval(scope, component).getAsNumber();
            argb = (argb << 8) | Math.round(Math.clamp(value, 0f, 1f) * 255f);
        }
        return argb;
    }
}
