package org.oryxel.viabedrockutility.util;

import org.cube.converter.util.element.Direction;
import org.cube.converter.util.element.Position3V;
import org.cube.converter.util.element.UVMap;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

class CoincidentFaceUvTest {
    @Test
    void leftWingFacesAlignToOutwardProjection() {
        UVMap faces = wingFaces(false);

        assertArrayEquals(new Float[]{0F, 0F, 64F, 64F},
                faces.getUvMap().get(Direction.NORTH));
        assertArrayEquals(new Float[]{64F, 0F, 0F, 64F},
                CoincidentFaceUv.southUv(faces, 0F, 0F, 64F, 64F));
    }

    @Test
    void mirroredRightWingFacesAlignToOutwardProjection() {
        UVMap faces = wingFaces(true);

        assertArrayEquals(new Float[]{0F, 0F, 64F, 64F},
                faces.getUvMap().get(Direction.NORTH));
        assertArrayEquals(new Float[]{64F, 0F, 0F, 64F},
                CoincidentFaceUv.southUv(faces, 0F, 0F, 64F, 64F));
    }

    @Test
    void distinctBackTextureIsPreserved() {
        UVMap faces = wingFaces(false);

        assertArrayEquals(new Float[]{64F, 0F, 128F, 64F},
                CoincidentFaceUv.southUv(faces, 0F, 0F, 128F, 64F));
    }

    @Test
    void inflatedPlaneKeepsBothBoxUvFaces() {
        UVMap faces = wingFaces(false);

        assertArrayEquals(new Float[]{64F, 0F, 128F, 64F},
                CoincidentFaceUv.southUv(faces, 0F, 0.25F, 64F, 64F));
    }

    private static UVMap wingFaces(boolean mirror) {
        Position3V size = new Position3V(64F, 64F, 0F);
        UVMap source = UVMap.fromBoxUV(size, new Float[]{0F, 0F}, mirror);
        return BedrockBoxUv.forModel(source, size, mirror);
    }
}
