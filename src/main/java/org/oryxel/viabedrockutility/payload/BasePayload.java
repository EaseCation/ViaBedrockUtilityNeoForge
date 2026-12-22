package org.oryxel.viabedrockutility.payload;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import io.netty.handler.codec.DecoderException;
import org.oryxel.viabedrockutility.ViaBedrockUtility;
import org.oryxel.viabedrockutility.enums.bedrock.ActorFlags;
import org.oryxel.viabedrockutility.neoforge.ViaBedrockUtilityNeoForge;
import org.oryxel.viabedrockutility.payload.enums.PayloadType;
import org.oryxel.viabedrockutility.payload.impl.entity.*;
import org.oryxel.viabedrockutility.payload.impl.particle.*;
import org.oryxel.viabedrockutility.payload.impl.player.PlayerVisualStatePayload;
import org.oryxel.viabedrockutility.payload.impl.player.PlayerAnimatePayload;
import org.oryxel.viabedrockutility.payload.impl.player.InputLocksPayload;
import org.oryxel.viabedrockutility.payload.impl.player.InputLocksV2Payload;
import org.oryxel.viabedrockutility.payload.impl.player.InputLocksV3Payload;
import org.oryxel.viabedrockutility.payload.impl.skin.*;
import org.oryxel.viabedrockutility.util.EnumUtil;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@RequiredArgsConstructor
@Getter
public class BasePayload implements CustomPacketPayload {
    private static final int MAX_PAYLOAD_SIZE = 1_048_576;
    private static final int MAX_IDENTIFIER_BYTES = 1_024;
    public static final Type<BasePayload> ID = new Type<>(ResourceLocation.fromNamespaceAndPath(ViaBedrockUtilityNeoForge.MOD_ID, "data"));

    public static final StreamCodec<FriendlyByteBuf, BasePayload> STREAM_CODEC = StreamCodec.of(null, buf -> {
        if (buf.readableBytes() > MAX_PAYLOAD_SIZE) {
            throw new DecoderException("ViaBedrockUtility payload exceeds " + MAX_PAYLOAD_SIZE + " bytes");
        }
        final int type = buf.readInt();
        if (type < 0 || type >= PayloadType.values().length) {
            throw new DecoderException("Invalid ViaBedrockUtility payload type: " + type);
        }

        switch (PayloadType.values()[type]) {
            case CONFIRM -> {
                // Confirm that ViaBedrock is present, this should be sent back right after we send confirm register channel.
                ViaBedrockUtility.getInstance().setViaBedrockPresent(true);
                ViaBedrockUtilityNeoForge.LOGGER.info("[Handshake] Received CONFIRM from ViaBedrock, handshake successful!");
                return new BasePayload();
            }
            case MODEL_REQUEST -> {
                final java.util.UUID uuid = buf.readUUID();
                final String identifier = readString(buf);

                BigInteger combinedFlags = BigInteger.ZERO;
                if (buf.readBoolean()) {
                    combinedFlags = combinedFlags.add(BigInteger.valueOf(buf.readLong()));
                }
                if (buf.readBoolean()) {
                    combinedFlags = combinedFlags.add(BigInteger.valueOf(buf.readLong()).shiftLeft(64));
                }

                Integer variant = null, mark_variant = null, skinId = null;
                Float scale = null;
                if (buf.readBoolean()) {
                    variant = buf.readInt();
                }
                if (buf.readBoolean()) {
                    mark_variant = buf.readInt();
                }
                if (buf.readBoolean()) {
                    skinId = buf.readInt();
                }
                if (buf.readBoolean()) {
                    scale = buf.readFloat();
                }

                return new ModelRequestPayload(identifier, EnumUtil.getEnumSetFromBitmask(ActorFlags.class, combinedFlags, ActorFlags::getValue), variant, mark_variant, skinId, scale, uuid);
            }

            case ANIMATE -> {
                final java.util.UUID uuid = buf.readUUID();
                final String animationName = readString(buf);
                return new AnimatePayload(uuid, animationName);
            }

            case PLAYER_ANIMATE -> {
                final java.util.UUID uuid = buf.readUUID();
                final String animation = readString(buf);
                final String nextState = readString(buf);
                final String stopExpression = readString(buf);
                final int stopExpressionVersion = buf.readInt();
                final String controller = readString(buf);
                final float blendOutTime = buf.readFloat();
                if (!Float.isFinite(blendOutTime) || blendOutTime < 0.0F) {
                    throw new DecoderException("Invalid player animation blend-out time: " + blendOutTime);
                }
                if (buf.isReadable()) {
                    throw new DecoderException("Trailing bytes in PLAYER_ANIMATE payload: " + buf.readableBytes());
                }
                return new PlayerAnimatePayload(uuid, animation, nextState, stopExpression,
                        stopExpressionVersion, controller, blendOutTime);
            }

            case CAPE -> {
                return CapeDataPayload.STREAM_DECODER.decode(buf);
            }
            case SKIN_INFORMATION -> {
                return BaseSkinPayload.STREAM_DECODER.decode(buf);
            }
            case SKIN_DATA -> {
                return SkinDataPayload.STREAM_DECODER.decode(buf);
            }
            case SKIN_ANIMATION_INFO -> {
                return SkinAnimationInfoPayload.STREAM_DECODER.decode(buf);
            }
            case SKIN_ANIMATION_DATA -> {
                return SkinAnimationDataPayload.STREAM_DECODER.decode(buf);
            }

            case SPAWN_PARTICLE -> {
                final String identifier = readString(buf);
                final float x = buf.readFloat();
                final float y = buf.readFloat();
                final float z = buf.readFloat();
                final String molangVarsJson = buf.readBoolean() ? readString(buf) : "";
                ViaBedrockUtilityNeoForge.LOGGER.debug("[Particle:L3] Decoded SPAWN_PARTICLE payload: {} at ({}, {}, {})", identifier, x, y, z);
                return new SpawnParticlePayload(identifier, x, y, z, molangVarsJson);
            }

            case SPAWN_PARTICLE_V2 -> {
                final String identifier = readString(buf, MAX_IDENTIFIER_BYTES, "particle identifier");
                final int anchorKind = buf.readUnsignedByte();
                final java.util.UUID ownerUuid = buf.readBoolean() ? buf.readUUID() : null;
                final float x = buf.readFloat();
                final float y = buf.readFloat();
                final float z = buf.readFloat();
                final String molangVarsJson = buf.readBoolean()
                        ? readString(buf, MAX_PAYLOAD_SIZE, "particle MoLang variables") : "";
                if (anchorKind != SpawnParticleV2Payload.WORLD_ANCHOR
                        && anchorKind != SpawnParticleV2Payload.ENTITY_ANCHOR) {
                    throw new DecoderException("Invalid particle anchor kind: " + anchorKind);
                }
                if ((anchorKind == SpawnParticleV2Payload.WORLD_ANCHOR) != (ownerUuid == null)) {
                    throw new DecoderException("Particle anchor kind and owner UUID are inconsistent");
                }
                if (!Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(z)) {
                    throw new DecoderException("Particle position contains a non-finite component");
                }
                if (buf.isReadable()) {
                    throw new DecoderException("Trailing bytes in SPAWN_PARTICLE_V2 payload: " + buf.readableBytes());
                }
                return new SpawnParticleV2Payload(identifier, anchorKind, ownerUuid, x, y, z, molangVarsJson);
            }

            case PLAYER_VISUAL_STATE -> {
                final java.util.UUID playerUuid = buf.readUUID();
                final int flags = buf.readUnsignedByte();
                if ((flags & ~PlayerVisualStatePayload.KNOWN_FLAGS) != 0) {
                    throw new DecoderException("Unknown player visual state flags: " + flags);
                }
                if (buf.isReadable()) {
                    throw new DecoderException("Trailing bytes in PLAYER_VISUAL_STATE payload: " + buf.readableBytes());
                }
                return new PlayerVisualStatePayload(playerUuid, flags);
            }

            case CUSTOM_ENTITY_MOTION -> {
                if (buf.readableBytes() < 1) {
                    throw new DecoderException("Missing custom entity motion action");
                }
                final int action = buf.readUnsignedByte();
                if (action == CustomEntityMotionPayload.ENABLE && !buf.isReadable()) {
                    return CustomEntityMotionPayload.enable();
                }
                if (action == CustomEntityMotionPayload.ENABLE_WITHER_SKULLS && !buf.isReadable()) {
                    return CustomEntityMotionPayload.enableWitherSkulls();
                }
                if ((action != CustomEntityMotionPayload.TELEPORT && action != CustomEntityMotionPayload.TELEPORT_WITHER_SKULL)
                        || buf.readableBytes() != CustomEntityMotionPayload.TELEPORT_BYTES) {
                    throw new DecoderException("Invalid custom entity motion action or payload length");
                }
                final java.util.UUID uuid = buf.readUUID();
                final double x = buf.readDouble();
                final double y = buf.readDouble();
                final double z = buf.readDouble();
                final float yaw = buf.readFloat();
                final float pitch = buf.readFloat();
                final int onGround = buf.readUnsignedByte();
                if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
                        || !Float.isFinite(yaw) || !Float.isFinite(pitch) || onGround > 1) {
                    throw new DecoderException("Invalid custom entity teleport position, rotation or ground flag");
                }
                return new CustomEntityMotionPayload(action, uuid, x, y, z, yaw, pitch, onGround == 1);
            }

            case INPUT_LOCKS -> {
                if (buf.readableBytes() != Integer.BYTES) {
                    throw new DecoderException("INPUT_LOCKS payload requires exactly 4 flag bytes, got " + buf.readableBytes());
                }
                return new InputLocksPayload(buf.readInt());
            }

            case INPUT_LOCKS_V2 -> {
                if (buf.readableBytes() != Integer.BYTES + 1) {
                    throw new DecoderException("INPUT_LOCKS_V2 payload requires exactly 5 bytes");
                }
                final int flags = buf.readInt();
                final int immobile = buf.readUnsignedByte();
                if ((flags & ~InputLocksPayload.SUPPORTED_FLAGS) != 0 || immobile > 1) {
                    throw new DecoderException("Invalid input lock flags or immobile value");
                }
                return new InputLocksV2Payload(flags, immobile == 1);
            }

            case INPUT_LOCKS_V3 -> {
                if (buf.readableBytes() != Integer.BYTES + 1) {
                    throw new DecoderException("INPUT_LOCKS_V3 payload requires exactly 5 bytes");
                }
                final int flags = buf.readInt();
                final int immobile = buf.readUnsignedByte();
                if ((flags & ~InputLocksV3Payload.SUPPORTED_FLAGS) != 0 || immobile > 1) {
                    throw new DecoderException("Invalid input lock flags or immobile value");
                }
                return new InputLocksV3Payload(flags, immobile == 1);
            }

            case CUSTOM_SEAT_OFFSET -> {
                if (buf.readableBytes() < 1) {
                    throw new DecoderException("Missing custom seat offset action");
                }
                final int action = buf.readUnsignedByte();
                if (action == CustomSeatOffsetPayload.ACTION_CLEAR) {
                    if (buf.readableBytes() != CustomSeatOffsetPayload.CLEAR_BYTES) {
                        throw new DecoderException("Invalid custom seat offset clear payload length: " + buf.readableBytes());
                    }
                    return CustomSeatOffsetPayload.clear(buf.readUUID());
                }
                if (action == CustomSeatOffsetPayload.ACTION_SET) {
                    if (buf.readableBytes() != CustomSeatOffsetPayload.SET_BYTES) {
                        throw new DecoderException("Invalid custom seat offset set payload length: " + buf.readableBytes());
                    }
                    final java.util.UUID passengerUuid = buf.readUUID();
                    final float offsetX = buf.readFloat();
                    final float offsetY = buf.readFloat();
                    final float offsetZ = buf.readFloat();
                    final int lockRotation = buf.readUnsignedByte();
                    final float rotationOffsetDegrees = buf.readFloat();
                    if (!Float.isFinite(offsetX) || !Float.isFinite(offsetY) || !Float.isFinite(offsetZ)
                            || !Float.isFinite(rotationOffsetDegrees) || lockRotation > 1) {
                        throw new DecoderException("Invalid custom seat offset coordinates, lock flag, or rotation offset");
                    }
                    return CustomSeatOffsetPayload.set(passengerUuid, offsetX, offsetY, offsetZ,
                            lockRotation == 1, rotationOffsetDegrees);
                }
                throw new DecoderException("Invalid custom seat offset action: " + action);
            }

            case ENTITY_PROPERTIES -> {
                if (buf.readableBytes() < 2 * Long.BYTES + Integer.BYTES) {
                    throw new DecoderException("Truncated entity properties payload header");
                }
                final UUID entityUuid = buf.readUUID();
                final int count = buf.readInt();
                if (count < 0 || count > 256 || count > buf.readableBytes() / 6) {
                    throw new DecoderException("Invalid entity properties count: " + count);
                }
                final Map<String, Object> values = new LinkedHashMap<>();
                for (int i = 0; i < count; i++) {
                    final String name = readString(buf, MAX_IDENTIFIER_BYTES, "entity property name");
                    if (buf.readableBytes() < 1) {
                        throw new DecoderException("Missing entity property type for " + name);
                    }
                    final int valueType = buf.readUnsignedByte();
                    final Object value = switch (valueType) {
                        case 0 -> {
                            if (buf.readableBytes() < 1) {
                                throw new DecoderException("Truncated boolean entity property: " + name);
                            }
                            final int flag = buf.readUnsignedByte();
                            if (flag > 1) {
                                throw new DecoderException("Invalid boolean entity property: " + flag);
                            }
                            yield flag == 1;
                        }
                        case 1 -> {
                            if (buf.readableBytes() < Integer.BYTES) {
                                throw new DecoderException("Truncated int entity property: " + name);
                            }
                            yield buf.readInt();
                        }
                        case 2 -> {
                            if (buf.readableBytes() < Float.BYTES) {
                                throw new DecoderException("Truncated float entity property: " + name);
                            }
                            final float number = buf.readFloat();
                            if (!Float.isFinite(number)) {
                                throw new DecoderException("Non-finite float entity property: " + name);
                            }
                            yield number;
                        }
                        case 3 -> readString(buf, MAX_IDENTIFIER_BYTES, "entity property value");
                        default -> throw new DecoderException("Unknown entity property type: " + valueType);
                    };
                    values.put(name, value);
                }
                if (buf.isReadable()) {
                    throw new DecoderException("Trailing bytes in entity properties payload: " + buf.readableBytes());
                }
                return new EntityPropertiesPayload(entityUuid, Map.copyOf(values));
            }

            default -> throw new IllegalStateException("Unexpected value: " + PayloadType.values()[type]);
        }
    });

    public void handle(final PayloadHandler handler) {
        try {
            handler.handle(this);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return ID;
    }

    public static String readString(FriendlyByteBuf buf) {
        return readString(buf, MAX_PAYLOAD_SIZE, "string");
    }

    private static String readString(FriendlyByteBuf buf, int maxBytes, String field) {
        int length = buf.readInt();
        if (length < 0 || length > maxBytes || length > buf.readableBytes()) {
            throw new DecoderException("Invalid " + field + " byte length: " + length);
        }
        String result = buf.toString(buf.readerIndex(), length, StandardCharsets.UTF_8);
        buf.readerIndex(buf.readerIndex() + length);
        return result;
    }
}
