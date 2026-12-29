package org.oryxel.viabedrockutility.util;

import org.cube.converter.util.element.Direction;
import org.cube.converter.util.element.UVMap;

import java.util.Map;

final class CoincidentFaceUv {
    private static final float EPSILON = 1.0E-5F;

    private CoincidentFaceUv() {
    }

    static Float[] southUv(UVMap map, float sizeZ, float inflate, float textureWidth, float textureHeight) {
        Map<Direction, Float[]> faces = map.getUvMap();
        if (!hasRepeatedFaces(map.getUvType(), faces, sizeZ, inflate, textureWidth, textureHeight)) {
            return faces.get(Direction.SOUTH);
        }

        // 盒式 UV 已统一为未镜像坐标，正反两面绕序相反，只需翻转背面的 U。
        return flipU(faces.get(Direction.NORTH));
    }

    private static boolean hasRepeatedFaces(UVMap.UVType uvType, Map<Direction, Float[]> faces,
                                            float sizeZ, float inflate,
                                            float textureWidth, float textureHeight) {
        return uvType == UVMap.UVType.BOX
                && Math.abs(sizeZ) <= EPSILON
                && Math.abs(inflate) <= EPSILON
                && repeatEquivalent(faces.get(Direction.NORTH), faces.get(Direction.SOUTH),
                textureWidth, textureHeight);
    }

    private static Float[] flipU(Float[] uv) {
        return new Float[]{uv[2], uv[1], uv[0], uv[3]};
    }

    private static boolean repeatEquivalent(Float[] first, Float[] second,
                                             float textureWidth, float textureHeight) {
        if (first == null || second == null || textureWidth <= 0F || textureHeight <= 0F) {
            return false;
        }

        float deltaU = second[0] - first[0];
        float deltaV = second[1] - first[1];
        return close(second[2] - first[2], deltaU)
                && close(second[3] - first[3], deltaV)
                && wholeTextureOffset(deltaU, textureWidth)
                && wholeTextureOffset(deltaV, textureHeight);
    }

    private static boolean wholeTextureOffset(float delta, float textureSize) {
        return close(delta / textureSize, Math.round(delta / textureSize));
    }

    private static boolean close(float first, float second) {
        return Math.abs(first - second) <= EPSILON;
    }
}
