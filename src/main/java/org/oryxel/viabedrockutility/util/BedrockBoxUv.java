package org.oryxel.viabedrockutility.util;

import org.cube.converter.util.element.Direction;
import org.cube.converter.util.element.Position3V;
import org.cube.converter.util.element.UVMap;

final class BedrockBoxUv {
    private BedrockBoxUv() {
    }

    // 负尺寸旧模型沿用原来的翻面逻辑。残缺的展开表不能用缺失的面反推图集原点。
    static boolean usesBoxLayout(UVMap source, Position3V size) {
        return source.getUvType() == UVMap.UVType.BOX
                && size.getX() >= 0 && size.getY() >= 0 && size.getZ() >= 0
                && source.getUvMap().size() == 6
                && source.getUvMap().get(Direction.EAST) != null && source.getUvMap().get(Direction.DOWN) != null;
    }

    static UVMap forModel(UVMap source, Position3V size, boolean mirror) {
        if (!usesBoxLayout(source, size)) {
            return source.clone();
        }

        // 基岩盒式 UV 只用整像素展开，真实的几何尺寸与膨胀量保持原值。
        float x = (int) size.getX();
        float y = (int) size.getY();
        float z = (int) size.getZ();
        if (!mirror && x == size.getX() && y == size.getY() && z == size.getZ()) {
            return source.clone();
        }

        // CubeConverter 的东面包含展开原点 U，底面包含原点 V，直接读取可避免浮点相减。
        // 由 ModelPart 的 X 顶点交换统一镜像，展开时不再重复反转 U。
        Float[] east = source.getUvMap().get(Direction.EAST);
        Float[] down = source.getUvMap().get(Direction.DOWN);
        Float[] origin = {east[mirror ? 2 : 0], down[1]};
        return UVMap.fromBoxUV(new Position3V(x, y, z), origin, false);
    }
}
