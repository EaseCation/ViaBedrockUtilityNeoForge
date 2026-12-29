package org.oryxel.viabedrockutility.util;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.client.model.PlayerModel;
import org.cube.converter.model.impl.bedrock.BedrockGeometryModel;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 从合并后的玩家图集挑出基础皮肤。SkinMerge 保留同名骨骼原有方块在前，
 * 装扮追加在后；只接受标准尺寸的首个身体方块，永远不把整张图集套在原版模型上。
 * 复用同一个纹理对象，不上传副本。特殊玩法模型没有可识别的身体时保持原状。
 */
public final class ClassicSkinProjection {
    private static final Set<String> BODY = Set.of("head", "body", "leftarm", "rightarm", "leftleg", "rightleg");

    private ClassicSkinProjection() {
    }

    public static boolean merged(String id) {
        return id != null && (id.startsWith("geometry.player.") || id.startsWith("geometry.preview.npc."));
    }

    public static PlayerModel create(JsonObject source, String id) {
        JsonObject projection = project(source, id);
        if (projection == null) return null;
        BedrockGeometryModel geometry = BedrockGeometryModel.fromJson(projection).getFirst();
        return (PlayerModel) GeometryUtil.buildModel(geometry, true,
                geometry.getIdentifier().equals("geometry.humanoid.customSlim"), geometry.getIdentifier());
    }

    static JsonObject project(JsonObject source, String id) {
        if (!merged(id) || !(source.get("minecraft:geometry") instanceof JsonArray entries)) return null;
        for (JsonElement element : entries) {
            if (!(element instanceof JsonObject entry)
                    || !(entry.get("description") instanceof JsonObject description)
                    || !description.has("identifier") || !id.equals(description.get("identifier").getAsString())) continue;
            return body(entry, description);
        }
        return null;
    }

    private static JsonObject body(JsonObject entry, JsonObject description) {
        Map<String, JsonObject> cubes = new HashMap<>();
        for (JsonElement element : entry.getAsJsonArray("bones")) {
            JsonObject bone = element.getAsJsonObject();
            if (bone.get("cubes") instanceof JsonArray parts && !parts.isEmpty()) {
                cubes.putIfAbsent(name(bone), parts.get(0).getAsJsonObject());
            }
        }
        if (!cubes.keySet().containsAll(BODY)) return null;
        int width = description.get("texture_width").getAsInt();
        int height = description.get("texture_height").getAsInt();
        if (width <= 0 || height <= 0) return null;

        boolean slim = cubes.get("rightarm").getAsJsonArray("size").get(0).getAsFloat() == 3.0F;
        JsonObject root = BundledPlayerModelFactory.template(slim);
        JsonObject standard = root.getAsJsonArray("minecraft:geometry").get(0).getAsJsonObject();
        JsonObject target = standard.getAsJsonObject("description");
        target.addProperty("texture_width", width);
        target.addProperty("texture_height", height);
        for (JsonElement element : standard.getAsJsonArray("bones")) {
            JsonObject bone = element.getAsJsonObject();
            if (!(bone.get("cubes") instanceof JsonArray parts) || parts.isEmpty()) continue;
            String name = name(bone);
            JsonObject original = cubes.get(name);
            JsonObject cube = parts.get(0).getAsJsonObject();
            if (original == null || !sameSize(original, cube) || !original.has("uv")) {
                if (BODY.contains(name)) return null;
                // 旧版 64×32 皮肤可能没有外套、袖口和裤腿。
                bone.remove("cubes");
                continue;
            }
            cube.add("uv", original.get("uv").deepCopy());
            if (original.has("mirror")) cube.add("mirror", original.get("mirror").deepCopy());
        }
        return root;
    }

    private static String name(JsonObject bone) {
        return bone.get("name").getAsString().toLowerCase(Locale.ROOT);
    }

    private static boolean sameSize(JsonObject a, JsonObject b) {
        JsonArray x = a.getAsJsonArray("size");
        JsonArray y = b.getAsJsonArray("size");
        if (x == null || x.size() != 3) return false;
        for (int axis = 0; axis < 3; axis++) {
            if (x.get(axis).getAsFloat() != y.get(axis).getAsFloat()) return false;
        }
        return true;
    }
}
