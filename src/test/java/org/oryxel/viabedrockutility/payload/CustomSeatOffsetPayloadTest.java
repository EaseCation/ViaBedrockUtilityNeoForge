package org.oryxel.viabedrockutility.payload;

import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;
import org.oryxel.viabedrockutility.ViaBedrockUtility;
import org.oryxel.viabedrockutility.entity.CustomSeatOffsetTracker;
import org.oryxel.viabedrockutility.neoforge.ViaBedrockUtilityNeoForge;
import org.oryxel.viabedrockutility.payload.enums.PayloadType;
import org.oryxel.viabedrockutility.payload.impl.entity.CustomSeatOffsetPayload;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class CustomSeatOffsetPayloadTest {

    private static final UUID PASSENGER_UUID = UUID.fromString("11112222-3333-4444-5555-666677778888");

    @Test
    void advertisesCustomSeatOffsetCapabilityChannel() {
        assertTrue(ViaBedrockUtility.registrationChannels().contains(
                ResourceLocation.fromNamespaceAndPath(ViaBedrockUtilityNeoForge.MOD_ID, "custom_seat_offset_v1")));
    }

    @Test
    void decodesViaBedrockSetAndClearWireFormatsExactly() {
        assertEquals(16, PayloadType.CUSTOM_SEAT_OFFSET.ordinal());

        final FriendlyByteBuf setBuf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            setBuf.writeInt(PayloadType.CUSTOM_SEAT_OFFSET.ordinal());
            setBuf.writeByte(CustomSeatOffsetPayload.ACTION_SET);
            setBuf.writeUUID(PASSENGER_UUID);
            setBuf.writeFloat(0.25F);
            setBuf.writeFloat(2.05F);
            setBuf.writeFloat(-0.5F);
            setBuf.writeBoolean(true);
            setBuf.writeFloat(90.0F);

            final BasePayload decoded = BasePayload.STREAM_CODEC.decode(setBuf);
            final CustomSeatOffsetPayload payload = assertInstanceOf(CustomSeatOffsetPayload.class, decoded);
            assertEquals(CustomSeatOffsetPayload.ACTION_SET, payload.getAction());
            assertEquals(PASSENGER_UUID, payload.getPassengerUuid());
            assertEquals(0.25F, payload.getOffsetX(), 1e-6F);
            assertEquals(2.05F, payload.getOffsetY(), 1e-6F);
            assertEquals(-0.5F, payload.getOffsetZ(), 1e-6F);
            assertTrue(payload.isLockRotation());
            assertEquals(90.0F, payload.getRotationOffsetDegrees(), 1e-6F);
        } finally {
            setBuf.release();
        }

        final FriendlyByteBuf clearBuf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            clearBuf.writeInt(PayloadType.CUSTOM_SEAT_OFFSET.ordinal());
            clearBuf.writeByte(CustomSeatOffsetPayload.ACTION_CLEAR);
            clearBuf.writeUUID(PASSENGER_UUID);

            final BasePayload decoded = BasePayload.STREAM_CODEC.decode(clearBuf);
            final CustomSeatOffsetPayload payload = assertInstanceOf(CustomSeatOffsetPayload.class, decoded);
            assertEquals(CustomSeatOffsetPayload.ACTION_CLEAR, payload.getAction());
            assertEquals(PASSENGER_UUID, payload.getPassengerUuid());
        } finally {
            clearBuf.release();
        }
    }

    @Test
    void rejectsMalformedCustomSeatOffsetPayloads() {
        // Unknown action
        assertThrows(DecoderException.class, () -> decode(buf -> {
            buf.writeInt(PayloadType.CUSTOM_SEAT_OFFSET.ordinal());
            buf.writeByte(9);
            buf.writeUUID(PASSENGER_UUID);
        }));

        // Non-finite offset
        assertThrows(DecoderException.class, () -> decode(buf -> {
            buf.writeInt(PayloadType.CUSTOM_SEAT_OFFSET.ordinal());
            buf.writeByte(CustomSeatOffsetPayload.ACTION_SET);
            buf.writeUUID(PASSENGER_UUID);
            buf.writeFloat(Float.NaN);
            buf.writeFloat(2.05F);
            buf.writeFloat(0F);
            buf.writeBoolean(true);
            buf.writeFloat(0F);
        }));

        // Invalid lockRotation boolean byte (> 1)
        assertThrows(DecoderException.class, () -> decode(buf -> {
            buf.writeInt(PayloadType.CUSTOM_SEAT_OFFSET.ordinal());
            buf.writeByte(CustomSeatOffsetPayload.ACTION_SET);
            buf.writeUUID(PASSENGER_UUID);
            buf.writeFloat(0F);
            buf.writeFloat(2.05F);
            buf.writeFloat(0F);
            buf.writeByte(2);
            buf.writeFloat(0F);
        }));

        // Trailing bytes on clear
        assertThrows(DecoderException.class, () -> decode(buf -> {
            buf.writeInt(PayloadType.CUSTOM_SEAT_OFFSET.ordinal());
            buf.writeByte(CustomSeatOffsetPayload.ACTION_CLEAR);
            buf.writeUUID(PASSENGER_UUID);
            buf.writeByte(0);
        }));
    }

    @Test
    void payloadHandlerStoresUpdatesAndCleansUpSeatOffsets() {
        final PayloadHandler handler = new PayloadHandler();
        handler.handleCustomSeatOffset(CustomSeatOffsetPayload.set(PASSENGER_UUID, 0F, 2.05F, 0F, true, 15F));
        final CustomSeatOffsetTracker.SeatOffset stored = handler.getCustomSeatOffsetTracker().get(PASSENGER_UUID);
        assertNotNull(stored);
        assertEquals(2.05F, stored.offsetY(), 1e-6F);
        assertTrue(stored.lockRotation());
        assertEquals(15F, stored.rotationOffsetDegrees(), 1e-6F);

        handler.handleCustomSeatOffset(CustomSeatOffsetPayload.clear(PASSENGER_UUID));
        assertNull(handler.getCustomSeatOffsetTracker().get(PASSENGER_UUID));

        // World reset clears all tracked seat offsets.
        handler.handleCustomSeatOffset(CustomSeatOffsetPayload.set(PASSENGER_UUID, 0F, 2.1F, 0F, true, 0F));
        assertEquals(1, handler.getCustomSeatOffsetTracker().size());
        handler.clearCustomEntityModels();
        assertEquals(0, handler.getCustomSeatOffsetTracker().size());

        // Entity removal clears that entity's seat offset only.
        final UUID otherUuid = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");
        handler.handleCustomSeatOffset(CustomSeatOffsetPayload.set(PASSENGER_UUID, 0F, 2.1F, 0F, true, 0F));
        handler.handleCustomSeatOffset(CustomSeatOffsetPayload.set(otherUuid, 0F, 1.9F, 0F, false, 0F));
        handler.removeCustomEntity(PASSENGER_UUID);
        assertNull(handler.getCustomSeatOffsetTracker().get(PASSENGER_UUID));
        assertNotNull(handler.getCustomSeatOffsetTracker().get(otherUuid));
    }

    private static void decode(java.util.function.Consumer<FriendlyByteBuf> writer) {
        final FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            writer.accept(buf);
            BasePayload.STREAM_CODEC.decode(buf);
        } finally {
            buf.release();
        }
    }
}
