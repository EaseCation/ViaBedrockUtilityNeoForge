package org.oryxel.viabedrockutility.util;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.cube.converter.model.impl.bedrock.BedrockGeometryModel;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ClassicSkinProjectionTest {
    private static final String SKIN = "geometry.player.alex.1229";

    private static JsonObject first(JsonObject root) {
        return root.getAsJsonArray("minecraft:geometry").get(0).getAsJsonObject();
    }

    private static JsonObject source(boolean slim) {
        JsonObject root = BundledPlayerModelFactory.template(slim);
        JsonObject desc = first(root).getAsJsonObject("description");
        desc.addProperty("identifier", SKIN);
        desc.addProperty("texture_width", 128);
        return root;
    }

    private static JsonObject bone(JsonObject root, String name) {
        for (var elem : first(root).getAsJsonArray("bones")) {
            JsonObject b = elem.getAsJsonObject();
            if (name.equalsIgnoreCase(b.get("name").getAsString())) return b;
        }
        throw new IllegalArgumentException(name);
    }

    @Test
    void baseUvsAndHandPivotsSurviveAppendedGeometryInBothWidths() {
        for (boolean slim : new boolean[]{false, true}) {
            JsonObject skin = source(slim);
            JsonArray head = bone(skin, "head").getAsJsonArray("cubes");
            head.get(0).getAsJsonObject().add("uv", JsonParser.parseString("[80,15]"));
            head.add(JsonParser.parseString("{\"origin\":[3,4,5],\"size\":[1,1,1],\"uv\":[0,1]}"));
            first(skin).getAsJsonArray("bones").add(JsonParser.parseString("{\"name\":\"wings\"}"));
            JsonObject projected = ClassicSkinProjection.project(skin, SKIN);
            assertNotNull(projected);
            assertEquals(2, head.size());
            assertEquals(1, bone(projected,"head").getAsJsonArray("cubes").size());
            assertEquals(JsonParser.parseString("[80,15]"), bone(projected,"head").getAsJsonArray("cubes")
                    .get(0).getAsJsonObject().get("uv"));
            assertThrows(IllegalArgumentException.class, () -> bone(projected, "wings"));
            assertEquals(slim ? 14.5F : 15F, bone(projected, "rightItem").getAsJsonArray("pivot").get(1).getAsFloat());
            assertEquals(128, BedrockGeometryModel.fromJson(projected).getFirst().getTextureSize().getX());
            assertEquals(64, first(BundledPlayerModelFactory.template(slim)).getAsJsonObject("description")
                    .get("texture_width").getAsInt());
        }
    }

    @Test
    void ignoresUnknownActorsAndDoesNotInventASecondLayer() {
        JsonObject source = source(false);
        bone(source, "leftSleeve").remove("cubes");
        assertFalse(bone(ClassicSkinProjection.project(source, SKIN), "leftSleeve").has("cubes"));
        assertNull(ClassicSkinProjection.project(source, "geometry.maid"));
        assertNull(ClassicSkinProjection.project(source, SKIN + "2"));
        bone(source, "head").remove("cubes");
        assertNull(ClassicSkinProjection.project(source, SKIN));
    }
}
