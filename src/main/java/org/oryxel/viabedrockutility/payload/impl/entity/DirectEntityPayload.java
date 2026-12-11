package org.oryxel.viabedrockutility.payload.impl.entity;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

public sealed interface DirectEntityPayload extends CustomPacketPayload {
    Type<DirectEntityPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("ecbedrock", "entity"));
    StreamCodec<ByteBuf, DirectEntityPayload> STREAM_CODEC =
            StreamCodec.of(DirectEntityPayload::encode, DirectEntityPayload::decode);

    @Override
    default Type<DirectEntityPayload> type() {
        return TYPE;
    }

    record Enable() implements DirectEntityPayload {}
    record Invalid(String reason) implements DirectEntityPayload {}

    sealed interface EntityMessage extends DirectEntityPayload {
        UUID uuid();
        int javaId();
    }

    record Model(UUID uuid, int javaId, String identifier, int variant, int markVariant, int skinId,
                 float scale) implements EntityMessage {}
    record Properties(UUID uuid, int javaId, Map<String, Object> values) implements EntityMessage {}
    record Animate(UUID uuid, int javaId, String animation) implements EntityMessage {}

    private static DirectEntityPayload decode(ByteBuf buf) {
        try {
            int opcode = buf.readUnsignedByte();
            if (opcode > 3) throw new IllegalArgumentException("unknown opcode " + opcode);
            DirectEntityPayload payload;
            if (opcode == 0) {
                payload = new Enable();
            } else {
                UUID uuid = new UUID(buf.readLong(), buf.readLong());
                int javaId = buf.readInt();
                payload = switch (opcode) {
                    case 1 -> new Model(uuid, javaId, readString(buf), buf.readInt(), buf.readInt(),
                            buf.readInt(), buf.readFloat());
                    case 2 -> new Properties(uuid, javaId, readProperties(buf));
                    case 3 -> new Animate(uuid, javaId, readString(buf));
                    default -> throw new IllegalArgumentException("unknown opcode " + opcode);
                };
            }
            if (buf.isReadable()) throw new IllegalArgumentException("trailing bytes");
            return payload;
        } catch (IndexOutOfBoundsException exception) {
            return discard(buf, "truncated payload");
        } catch (IllegalArgumentException exception) {
            return discard(buf, exception.getMessage());
        }
    }

    private static Invalid discard(ByteBuf buf, String reason) {
        // Return a payload so a malformed plugin message does not abort Minecraft's packet decoder.
        buf.skipBytes(buf.readableBytes());
        return new Invalid(reason);
    }

    private static Map<String, Object> readProperties(ByteBuf buf) {
        int count = buf.readInt();
        if (count < 0 || count > buf.readableBytes() / 6) {
            throw new IllegalArgumentException("invalid property count");
        }
        Map<String, Object> values = new LinkedHashMap<>();
        for (int i = 0; i < count; i++) {
            String name = readString(buf);
            int type = buf.readUnsignedByte();
            Object value = switch (type) {
                case 0 -> {
                    int flag = buf.readUnsignedByte();
                    if (flag > 1) throw new IllegalArgumentException("invalid boolean");
                    yield flag == 1;
                }
                case 1 -> buf.readInt();
                case 2 -> buf.readFloat();
                case 3 -> readString(buf);
                default -> throw new IllegalArgumentException("unknown property type " + type);
            };
            values.put(name, value);
        }
        return Map.copyOf(values);
    }

    private static String readString(ByteBuf buf) {
        int length = buf.readInt();
        if (length < 0 || length > buf.readableBytes()) {
            throw new IllegalArgumentException("invalid string length");
        }
        if (!ByteBufUtil.isText(buf, buf.readerIndex(), length, StandardCharsets.UTF_8)) {
            throw new IllegalArgumentException("invalid UTF-8");
        }
        return buf.readCharSequence(length, StandardCharsets.UTF_8).toString();
    }

    private static void encode(ByteBuf buf, DirectEntityPayload payload) {
        int opcode = switch (payload) {
            case Enable ignored -> 0;
            case Model ignored -> 1;
            case Properties ignored -> 2;
            case Animate ignored -> 3;
            case Invalid ignored -> throw new IllegalArgumentException("Cannot encode an invalid entity payload");
        };
        buf.writeByte(opcode);
        if (payload instanceof EntityMessage entity) {
            buf.writeLong(entity.uuid().getMostSignificantBits());
            buf.writeLong(entity.uuid().getLeastSignificantBits());
            buf.writeInt(entity.javaId());
        }
        switch (payload) {
            case Model model -> {
                writeString(buf, model.identifier());
                buf.writeInt(model.variant());
                buf.writeInt(model.markVariant());
                buf.writeInt(model.skinId());
                buf.writeFloat(model.scale());
            }
            case Properties properties -> {
                buf.writeInt(properties.values().size());
                properties.values().forEach((name, value) -> {
                    writeString(buf, name);
                    switch (value) {
                        case Boolean flag -> buf.writeByte(0).writeBoolean(flag);
                        case Integer number -> buf.writeByte(1).writeInt(number);
                        case Float number -> buf.writeByte(2).writeFloat(number);
                        case String nameValue -> {
                            buf.writeByte(3);
                            writeString(buf, nameValue);
                        }
                        default -> throw new IllegalArgumentException("Invalid entity property type");
                    }
                });
            }
            case Animate animate -> writeString(buf, animate.animation());
            case Enable ignored -> {}
            case Invalid ignored -> throw new IllegalArgumentException("Cannot encode an invalid entity payload");
        }
    }

    private static void writeString(ByteBuf buf, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        buf.writeInt(bytes.length).writeBytes(bytes);
    }
}
