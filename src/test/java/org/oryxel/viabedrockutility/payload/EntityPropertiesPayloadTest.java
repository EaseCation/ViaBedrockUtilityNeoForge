package org.oryxel.viabedrockutility.payload;

import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import net.easecation.bedrockmotion.mocha.MoLangEngine;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;
import org.oryxel.viabedrockutility.ViaBedrockUtility;
import org.oryxel.viabedrockutility.payload.enums.PayloadType;
import org.oryxel.viabedrockutility.payload.handler.CustomEntityPayloadHandler;
import org.oryxel.viabedrockutility.payload.impl.entity.EntityPropertiesPayload;
import team.unnamed.mocha.runtime.Scope;
import team.unnamed.mocha.runtime.value.MutableObjectBinding;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EntityPropertiesPayloadTest {

    private static final UUID ENTITY_UUID = UUID.fromString("12345678-1234-5678-9abc-def012345678");

    @Test
    void decodesTypedEntityPropertiesPayloadAndEvaluatesMoLangQueries() throws Exception {
        assertTrue(ViaBedrockUtility.registrationChannels().contains(
                ResourceLocation.fromNamespaceAndPath("viabedrockutility", "entity_properties_v1")));

        final FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            buf.writeInt(PayloadType.ENTITY_PROPERTIES.ordinal());
            buf.writeUUID(ENTITY_UUID);
            buf.writeInt(4);

            writeString(buf, "easecation:effects_paused");
            buf.writeByte(0);
            buf.writeBoolean(true);

            writeString(buf, "easecation:dash_stage");
            buf.writeByte(1);
            buf.writeInt(1);

            writeString(buf, "easecation:spear_time");
            buf.writeByte(2);
            buf.writeFloat(0.4583F);

            writeString(buf, "easecation:phase");
            buf.writeByte(3);
            writeString(buf, "p2");

            final BasePayload decoded = BasePayload.STREAM_CODEC.decode(buf);
            final EntityPropertiesPayload payload = assertInstanceOf(EntityPropertiesPayload.class, decoded);
            assertEquals(ENTITY_UUID, payload.getEntityUuid());
            assertEquals(Boolean.TRUE, payload.getValues().get("easecation:effects_paused"));
            assertEquals(1, payload.getValues().get("easecation:dash_stage"));
            assertEquals(0.4583F, payload.getValues().get("easecation:spear_time"));
            assertEquals("p2", payload.getValues().get("easecation:phase"));

            final CustomEntityPayloadHandler handler = new CustomEntityPayloadHandler();
            handler.handle((BasePayload) payload);

            final Scope scope = CustomEntityPayloadHandler.BASE_SCOPE.copy();
            final MutableObjectBinding query = new MutableObjectBinding();
            handler.bindPropertyQueries(query, () -> ENTITY_UUID);
            scope.set("query", query);
            scope.set("q", query);

            assertEquals(1.0, MoLangEngine.eval(scope, MoLangEngine.parse("query.property('easecation:dash_stage')")).getAsNumber(), 1e-6);
            assertEquals(0.4583, MoLangEngine.eval(scope, MoLangEngine.parse("query.property('easecation:spear_time')")).getAsNumber(), 1e-4);
            assertEquals(1.0, MoLangEngine.eval(scope, MoLangEngine.parse("query.property('easecation:effects_paused')")).getAsNumber(), 1e-6);
            assertEquals(1.0, MoLangEngine.eval(scope, MoLangEngine.parse("query.has_property('easecation:phase')")).getAsNumber(), 1e-6);
            assertEquals("p2", MoLangEngine.eval(scope, MoLangEngine.parse("query.property('easecation:phase')")).getAsString());
            assertEquals(0.0, MoLangEngine.eval(scope, MoLangEngine.parse("query.property('easecation:missing')")).getAsNumber(), 1e-6);
        } finally {
            buf.release();
        }
    }

    @Test
    void rejectsNonFiniteFloatAndTrailingBytes() {
        final FriendlyByteBuf nanBuf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            nanBuf.writeInt(PayloadType.ENTITY_PROPERTIES.ordinal());
            nanBuf.writeUUID(ENTITY_UUID);
            nanBuf.writeInt(1);
            writeString(nanBuf, "easecation:spear_time");
            nanBuf.writeByte(2);
            nanBuf.writeFloat(Float.NaN);
            assertThrows(DecoderException.class, () -> BasePayload.STREAM_CODEC.decode(nanBuf));
        } finally {
            nanBuf.release();
        }

        final FriendlyByteBuf trailingBuf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            trailingBuf.writeInt(PayloadType.ENTITY_PROPERTIES.ordinal());
            trailingBuf.writeUUID(ENTITY_UUID);
            trailingBuf.writeInt(0);
            trailingBuf.writeByte(1);
            assertThrows(DecoderException.class, () -> BasePayload.STREAM_CODEC.decode(trailingBuf));
        } finally {
            trailingBuf.release();
        }
    }

    private static void writeString(final FriendlyByteBuf buf, final String text) {
        final byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        buf.writeInt(bytes.length);
        buf.writeBytes(bytes);
    }
}
