package org.oryxel.viabedrockutility.attachable;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import org.oryxel.viabedrockutility.ViaBedrockUtility;
import org.oryxel.viabedrockutility.item.BedrockItemIdentity;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * 手持附加物发光部分的运行时颜色。只作用于 {@code entity_emissive} 材质：贴图透明度不超过一半的像素算发光部分，
 * 透明度同时是色带位置（64/255 为最亮端），受光部分（手柄）不变色。颜色从哪里来、何时变化由调用方决定。
 */
public final class AttachableTints {
    /**
     * @param red    发光颜色，0..1
     * @param dim    压暗程度，0 不变，1 全黑
     * @param amount 从贴图原色过渡到该颜色的程度，0..1
     */
    public record Tint(float red, float green, float blue, float dim, float amount) {
        public Tint {
            if (!unit(red) || !unit(green) || !unit(blue) || !unit(dim) || !unit(amount)) {
                throw new IllegalArgumentException("Attachable tint components must be within 0..1");
            }
        }

        private static boolean unit(float value) {
            return value >= 0.0F && value <= 1.0F;
        }

        /** 顶点颜色：RGB 为发光颜色，alpha 为过渡程度。 */
        int color() {
            return Math.round(amount * 255.0F) << 24 | Math.round(red * 255.0F) << 16
                    | Math.round(green * 255.0F) << 8 | Math.round(blue * 255.0F);
        }

        /** 附加物不用受伤闪红，借覆盖层坐标传压暗程度。 */
        int overlay() {
            return OverlayTexture.pack(Math.round(dim * 255.0F), 0);
        }
    }

    private record Key(UUID actor, AttachableQueryContext.LogicalHand hand) {
    }

    private static final Map<Key, Lease> ACTIVE = new HashMap<>();

    private AttachableTints() {
    }

    public static Lease acquire(AbstractClientPlayer player, String item, boolean offhand) {
        requireThread();
        final var hand = offhand ? AttachableQueryContext.LogicalHand.OFF_HAND : AttachableQueryContext.LogicalHand.MAIN_HAND;
        final Key key = new Key(player.getUUID(), hand);
        final Lease previous = ACTIVE.get(key);
        if (previous != null) {
            if (previous.isCurrent()) {
                throw new IllegalStateException("Attachable tint already owned");
            }
            previous.close();
        }
        final Lease next = new Lease(key, player, ResourceLocation.parse(item));
        if (!next.isCurrent()) {
            throw new IllegalStateException("Tint requires the actual held item");
        }
        ACTIVE.put(key, next);
        return next;
    }

    public static final class Lease implements AutoCloseable {
        private final Key key;
        private final AbstractClientPlayer player;
        private final ResourceLocation item;
        private final long connection;
        private final long generation;
        private Tint tint;
        private boolean released;

        private Lease(Key key, AbstractClientPlayer player, ResourceLocation item) {
            this.key = key;
            this.player = player;
            this.item = item;
            final ViaBedrockUtility host = ViaBedrockUtility.getInstance();
            this.connection = host.getConnectionEpoch();
            this.generation = host.getPackGeneration().generation();
        }

        public boolean isCurrent() {
            requireThread();
            final var level = Minecraft.getInstance().level;
            if (released || level == null || player.level() != level || player.isRemoved()
                    || level.getEntity(player.getId()) != player) {
                return false;
            }
            final ViaBedrockUtility host = ViaBedrockUtility.getInstance();
            return host.getConnectionEpoch() == connection && host.getPackGeneration().generation() == generation
                    && item.equals(BedrockItemIdentity.resolve(key.hand == AttachableQueryContext.LogicalHand.MAIN_HAND
                    ? player.getMainHandItem() : player.getOffhandItem()));
        }

        public void publish(Tint value) {
            if (!isCurrent()) {
                throw new IllegalStateException("Tint lease retired");
            }
            tint = Objects.requireNonNull(value);
        }

        @Override
        public void close() {
            requireThread();
            released = true;
            tint = null;
            ACTIVE.remove(key, this);
        }
    }

    static void tick() {
        ACTIVE.values().removeIf(lease -> {
            if (lease.isCurrent()) {
                return false;
            }
            lease.released = true;
            lease.tint = null;
            return true;
        });
    }

    static Tint sample(UUID actor, String item, AttachableQueryContext.LogicalHand hand) {
        if (ACTIVE.isEmpty()) {
            return null;
        }
        final Lease lease = ACTIVE.get(new Key(actor, hand));
        return lease != null && lease.tint != null && lease.tint.amount() > 0.0F
                && lease.item.toString().equals(item) && lease.isCurrent() ? lease.tint : null;
    }

    private static void requireThread() {
        if (!Minecraft.getInstance().isSameThread()) {
            throw new IllegalStateException("Tint mutations require client thread");
        }
    }
}
