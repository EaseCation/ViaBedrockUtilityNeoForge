package org.oryxel.viabedrockutility.util;

import com.google.gson.JsonParser;
import org.cube.converter.util.element.Direction;
import org.cube.converter.util.element.Position3V;
import org.cube.converter.util.element.UVMap;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertFalse;

class BedrockBoxUvTest {
    @Test
    void fractionalBoxUsesWholeTexelsWithoutChangingGeometry() {
        Position3V size = new Position3V(8.7F, 9F, 1.5F);
        UVMap source = UVMap.fromBoxUV(size, new Float[]{64F, 35F}, false);
        UVMap result = BedrockBoxUv.forModel(source, size, false);
        assertArrayEquals(new Float[]{65F, 36F, 73F, 45F}, result.getUvMap().get(Direction.NORTH));
        assertArrayEquals(new Float[]{74F, 36F, 82F, 45F}, result.getUvMap().get(Direction.SOUTH));
        assertEquals(8.7F, size.getX());
        assertEquals(1.5F, size.getZ());
        assertEquals(65.5F, source.getUvMap().get(Direction.NORTH)[0]);
    }

    @Test
    void mirroredBoxLeavesReflectionToModelVertices() {
        for (float depth : new float[]{0.2F, 0.6F, 1.5F, 2F}) {
            Position3V size = new Position3V(4.75F, 3.75F, depth);
            UVMap source = UVMap.fromBoxUV(size, new Float[]{2.5F, 7F}, true);
            UVMap result = BedrockBoxUv.forModel(source, size, true);
            float u = 2.5F + (int) depth;
            float v = 7F + (int) depth;
            assertArrayEquals(new Float[]{u, v, u + 4F, v + 3F}, result.getUvMap().get(Direction.NORTH));
            assertArrayEquals(new Float[]{2.5F, v, u, v + 3F}, result.getUvMap().get(Direction.EAST));
        }
    }

    @Test
    void explicitFacesRetainFractionalAndReversedRegions() {
        UVMap source = UVMap.fromPerfaceUV(JsonParser.parseString("""
                {"uv":{"east":{"uv":[7.25,2],"uv_size":[-4.5,1.25]}}}
                """).getAsJsonObject());
        UVMap result = BedrockBoxUv.forModel(source, new Position3V(4.75F, 3.75F, 1.5F), true);
        assertEquals(1, result.getUvMap().size());
        assertArrayEquals(new Float[]{7.25F, 2F, 2.75F, 3.25F}, result.getUvMap().get(Direction.EAST));
        assertNotSame(source.getUvMap().get(Direction.EAST), result.getUvMap().get(Direction.EAST));
    }

    @Test
    void signedLegacyBoxesKeepTheirExistingLayout() {
        for (Position3V size : new Position3V[]{new Position3V(-0.264F, 1.976F, 3.656F), new Position3V(1, -1, 2.5F)}) {
            UVMap source = UVMap.fromBoxUV(size, new Float[]{55F, 69F}, true);
            assertFalse(BedrockBoxUv.usesBoxLayout(source, size));
            UVMap result = BedrockBoxUv.forModel(source, size, true);
            source.getUvMap().forEach((face, uv) -> assertArrayEquals(uv, result.getUvMap().get(face)));
        }
    }

    @Test
    void incompleteBoxDoesNotSynthesizeMissingFaces() {
        Position3V size = new Position3V(8.5F, 2F, 1F);
        UVMap source = UVMap.fromBoxUV(size, new Float[]{0F, 0F}, false);
        source.getUvMap().remove(Direction.EAST);
        UVMap result = BedrockBoxUv.forModel(source, size, false);
        assertFalse(result.getUvMap().containsKey(Direction.EAST));
        assertArrayEquals(source.getUvMap().get(Direction.NORTH), result.getUvMap().get(Direction.NORTH));
    }
}
