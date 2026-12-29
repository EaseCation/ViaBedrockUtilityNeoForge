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
    void atlasTranslatesEveryBoxWithoutChangingTheOriginalOrArmShape() {
        for (boolean slim : new boolean[]{false, true}) {
            JsonObject body = ClassicSkinProjection.project(source(slim), SKIN);
            JsonObject original = body.deepCopy();
            JsonObject moved = ClassicSkinProjection.inAtlas(body, 128, 64, 911, 911, 1040);
            assertNotNull(moved);
            assertEquals(body, original);
            for (int i = 0; i < first(body).getAsJsonArray("bones").size(); i++) {
                JsonObject src = first(body).getAsJsonArray("bones").get(i).getAsJsonObject();
                if (!src.has("cubes")) continue;
                JsonObject dst = first(moved).getAsJsonArray("bones").get(i).getAsJsonObject();
                JsonObject source = src.getAsJsonArray("cubes").get(0).getAsJsonObject();
                JsonObject target = dst.getAsJsonArray("cubes").get(0).getAsJsonObject();
                for (int axis = 0; axis < 2; axis++) {
                    assertEquals(911 + source.getAsJsonArray("uv").get(axis).getAsInt(),
                            target.getAsJsonArray("uv").get(axis).getAsInt());
                }
                assertEquals(source.get("size"), target.get("size"));
                assertEquals(source.get("mirror"), target.get("mirror"));
            }
            assertEquals(1040, BedrockGeometryModel.fromJson(moved).getFirst().getTextureSize().getX());
        }
    }

    @Test
    void noReadOutsideASkinTileEvenWhenAnAtlasSlotIsReused() {
        JsonObject body = ClassicSkinProjection.bundled(false);
        assertNull(ClassicSkinProjection.inAtlas(body, 128, 64, 0, 0, 1040));
        assertNull(ClassicSkinProjection.inAtlas(body, 64, 64, 1000, 0, 1040));
        JsonObject head = bone(body, "head").getAsJsonArray("cubes").get(0).getAsJsonObject();
        for (String uv : new String[]{"[-1,0]", "[33,0]", "[0,49]", "{}", "[0]"}) {
            head.add("uv", JsonParser.parseString(uv));
            assertNull(ClassicSkinProjection.inAtlas(body, 64, 64, 0, 0, 1040));
        }
        head.add("uv", JsonParser.parseString("[32,48]"));
        assertNotNull(ClassicSkinProjection.inAtlas(body, 64, 64, 0, 0, 1040));
    }

    @Test
    void transparentOuterLayerKeepsItsBoneAndPartialAlphaRequiresBlending() {
        JsonObject source = ClassicSkinProjection.bundled(true);
        JsonObject blank = ClassicSkinProjection.inAtlas(source, 64, 64, 131, 391, 1040);
        assertTrue(ClassicSkinProjection.opaqueBody(blank, 131, 391, (x, y) -> 0));
        assertFalse(bone(blank, "leftsleeve").has("cubes"));
        assertTrue(bone(blank, "leftarm").has("cubes"));
        assertDoesNotThrow(() -> ClassicSkinProjection.build(blank));
        JsonObject tinted = ClassicSkinProjection.inAtlas(source, 64, 64, 1, 1, 1040);
        assertFalse(ClassicSkinProjection.opaqueBody(tinted, 1, 1, (x, y) -> x == 5 && y == 5 ? 0x80304050 : -1));
        assertTrue(bone(tinted, "leftsleeve").has("cubes"));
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
