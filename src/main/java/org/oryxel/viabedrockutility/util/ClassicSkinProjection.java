package org.oryxel.viabedrockutility.util;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import net.minecraft.client.model.PlayerModel;
import org.cube.converter.model.impl.bedrock.BedrockGeometryModel;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.IntBinaryOperator;

/**
 * 从合并后的玩家图集挑出基础皮肤。SkinMerge 保留同名骨骼原有方块在前，
 * 装扮追加在后；只接受标准尺寸的首个身体方块，永远不把整张图集套在原版模型上。
 * 多人场景可按受限尺寸合并绘制。特殊玩法模型没有可识别的身体时保持原状。
 */
public final class ClassicSkinProjection {
    private static final Set<String> BODY = Set.of("head", "body", "leftarm", "rightarm", "leftleg", "rightleg");

    private ClassicSkinProjection() {
    }

    public static boolean merged(String id) {
        return id != null && (id.startsWith("geometry.player.") || id.startsWith("geometry.preview.npc."));
    }

    public static JsonObject bundled(boolean slim) {
        return BundledPlayerModelFactory.template(slim);
    }

    public static boolean slim(JsonObject projection) {
        JsonObject entity = projection.getAsJsonArray("minecraft:geometry").get(0).getAsJsonObject();
        return "geometry.humanoid.customSlim".equals(entity.getAsJsonObject("description").get("identifier").getAsString());
    }

    public static PlayerModel build(JsonObject projection) {
        BedrockGeometryModel geometry = BedrockGeometryModel.fromJson(projection).getFirst();
        return (PlayerModel) GeometryUtil.buildModel(geometry, true,
                slim(projection), geometry.getIdentifier());
    }

    public static JsonObject project(JsonObject source, String id) {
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

    /**
     * 整个源图原样入槽，UV 只平移。逐面、越界、尺寸不一致的资源保留独立纹理，
     * 防止任何一张皮肤采样到相邻格。对临时副本操作，失败不污染回退模型。
     */
    public static JsonObject inAtlas(JsonObject projection, int width, int height, int x, int y, int edge) {
        if (width <= 0 || height <= 0 || x < 0 || y < 0 || edge - x < width || edge - y < height) return null;
        JsonObject copy = projection.deepCopy();
        JsonObject entry = copy.getAsJsonArray("minecraft:geometry").get(0).getAsJsonObject();
        JsonObject description = entry.getAsJsonObject("description");
        if (description.get("texture_width").getAsInt() != width
                || description.get("texture_height").getAsInt() != height) return null;
        for (JsonElement element : entry.getAsJsonArray("bones")) {
            if (!(element.getAsJsonObject().get("cubes") instanceof JsonArray cubes)) continue;
            for (JsonElement part : cubes) {
                JsonObject cube = part.getAsJsonObject();
                if (!(cube.get("uv") instanceof JsonArray uv) || uv.size() != 2) return null;
                JsonArray size = cube.getAsJsonArray("size");
                float u = uv.get(0).getAsFloat();
                float v = uv.get(1).getAsFloat();
                float depth = size.get(2).getAsFloat();
                if (!Float.isFinite(u) || !Float.isFinite(v) || u < 0 || v < 0
                        || u + 2 * (size.get(0).getAsFloat() + depth) > width
                        || v + depth + size.get(1).getAsFloat() > height) return null;
                uv.set(0, new JsonPrimitive(u + x));
                uv.set(1, new JsonPrimitive(v + y));
            }
        }
        description.addProperty("texture_width", edge);
        description.addProperty("texture_height", edge);
        return copy;
    }

    /**
     * 只用于已经通过 inAtlas 边界检查的方盒。只移除全透明的第二层方块，保留骨骼、挂点和皮肤开关。
     * 有任意半透明像素就保留原混合路径。读取源图在上传时完成，不在绘制中回读。
     */
    public static boolean opaqueBody(JsonObject layout, int x, int y, IntBinaryOperator readColor) {
        JsonObject entry = layout.getAsJsonArray("minecraft:geometry").get(0).getAsJsonObject();
        boolean binary = true;
        for (JsonElement element : entry.getAsJsonArray("bones")) {
            JsonObject part = element.getAsJsonObject();
            if (!(part.get("cubes") instanceof JsonArray cubes)) continue;
            boolean visible = false;
            for (JsonElement value : cubes) {
                JsonObject cube = value.getAsJsonObject();
                JsonArray uv = cube.getAsJsonArray("uv");
                JsonArray size = cube.getAsJsonArray("size");
                int u = uv.get(0).getAsInt() - x;
                int v = uv.get(1).getAsInt() - y;
                int depth = size.get(2).getAsInt();
                int width = 2 * (size.get(0).getAsInt() + depth);
                int height = depth + size.get(1).getAsInt();
                if (uv.get(0).getAsFloat() != u + x || uv.get(1).getAsFloat() != v + y) return false;
                for (int row = v; row < v + height; row++) {
                    for (int col = u; col < u + width; col++) {
                        int alpha = readColor.applyAsInt(col, row) >>> 24;
                        if (alpha != 0) {
                            visible = true;
                            if (alpha != 255) binary = false;
                        }
                    }
                }
            }
            if (!visible && !BODY.contains(name(part))) part.remove("cubes");
        }
        return binary;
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
