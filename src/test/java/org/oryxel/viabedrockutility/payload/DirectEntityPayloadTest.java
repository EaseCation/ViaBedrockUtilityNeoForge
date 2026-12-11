package org.oryxel.viabedrockutility.payload;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import org.junit.jupiter.api.Test;
import org.oryxel.viabedrockutility.payload.impl.entity.DirectEntityPayload;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class DirectEntityPayloadTest {
    private static final UUID ENTITY = UUID.fromString("00112233-4455-6677-8899-aabbccddeeff");

    @Test
    void modelUsesBigEndianPaperLayoutAndUtf8ByteLength() {
        var model = new DirectEntityPayload.Model(ENTITY, 42, "ns:猫", -1, 2, 3, 0.5F);
        String wire = "0100112233445566778899aabbccddeeff0000002a000000066e733ae78cabffffffff00000002000000033f000000";
        ByteBuf buf = Unpooled.buffer();
        try {
            DirectEntityPayload.STREAM_CODEC.encode(buf, model);
            assertEquals(wire, ByteBufUtil.hexDump(buf));
        } finally {
            buf.release();
        }
        assertEquals(model, decode(wire));
    }

    @Test
    void roundTripsOtherOpcodesAndModelClear() {
        List<DirectEntityPayload> messages = List.of(
                new DirectEntityPayload.Enable(),
                new DirectEntityPayload.Model(ENTITY, 42, "", 0, 0, 0, 1),
                new DirectEntityPayload.Properties(ENTITY, 42,
                        Map.of("ns:flag", true, "ns:count", -7, "ns:tint", 0.25F, "ns:state", "就绪")),
                new DirectEntityPayload.Animate(ENTITY, 42, "animation.once"));

        ByteBuf buf = Unpooled.buffer();
        try {
            for (var message : messages) {
                DirectEntityPayload.STREAM_CODEC.encode(buf, message);
                assertEquals(message, DirectEntityPayload.STREAM_CODEC.decode(buf));
                assertEquals(0, buf.readableBytes());
                buf.clear();
            }
        } finally {
            buf.release();
        }
    }

    @Test
    void rejectsMalformedMessagesAndConsumesTheirBodies() {
        String entity = "00112233445566778899aabbccddeeff0000002a";
        for (String wire : List.of("", "ff", "0000", "01", "03" + entity + "ffffffff",
                "03" + entity + "0000000261", "03" + entity + "00000001ff",
                "03" + entity + "000000016100", "02" + entity + "ffffffff",
                "02" + entity + "7fffffff", "02" + entity + "00000001000000000400",
                "02" + entity + "00000001000000000002", "02" + entity + "00000001000000000200")) {
            assertInstanceOf(DirectEntityPayload.Invalid.class, decode(wire), wire);
        }
    }

    private static DirectEntityPayload decode(String wire) {
        ByteBuf buf = Unpooled.wrappedBuffer(ByteBufUtil.decodeHexDump(wire));
        try {
            var payload = DirectEntityPayload.STREAM_CODEC.decode(buf);
            assertEquals(0, buf.readableBytes(), wire);
            return payload;
        } finally {
            buf.release();
        }
    }
}
