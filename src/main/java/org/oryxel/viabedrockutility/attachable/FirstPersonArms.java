package org.oryxel.viabedrockutility.attachable;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.resources.ResourceLocation;
import org.oryxel.viabedrockutility.ViaBedrockUtility;
import org.oryxel.viabedrockutility.item.BedrockItemIdentity;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 第一人称手持附加物时画出握着它的那只手臂（玩家自己的皮肤）。默认不画，与基岩版一致。
 * 手臂的姿态照常来自玩家动画与 {@code PlayerPoseLayers}，这里只决定画不画。
 */
public final class FirstPersonArms {
    private record Key(UUID actor, AttachableQueryContext.LogicalHand hand) {
    }

    private static final Map<Key, Lease> ACTIVE = new HashMap<>();

    private FirstPersonArms() {
    }

    public static Lease acquire(AbstractClientPlayer player, String item, boolean offhand) {
        requireThread();
        final Key key = new Key(player.getUUID(), offhand
                ? AttachableQueryContext.LogicalHand.OFF_HAND : AttachableQueryContext.LogicalHand.MAIN_HAND);
        final Lease previous = ACTIVE.get(key);
        if (previous != null) {
            if (previous.isCurrent()) {
                throw new IllegalStateException("First-person arm already owned");
            }
            previous.close();
        }
        final Lease next = new Lease(key, player, ResourceLocation.parse(item));
        if (!next.isCurrent()) {
            throw new IllegalStateException("First-person arm requires the actual held item");
        }
        ACTIVE.put(key, next);
        return next;
    }

    /** 切换物品时原版会先画完旧物品的收起动作，所以要核对正在画的物品，不能只看手里现在拿着什么。 */
    static FirstPersonHostMeshPolicy policy(UUID actor, ResourceLocation item, AttachableQueryContext.LogicalHand hand) {
        final Lease lease = ACTIVE.isEmpty() ? null : ACTIVE.get(new Key(actor, hand));
        return lease != null && lease.item.equals(item) && lease.isCurrent() ? FirstPersonHostMeshPolicy.BOUND_ARM : FirstPersonHostMeshPolicy.HIDDEN;
    }

    static void tick() {
        ACTIVE.values().removeIf(lease -> !lease.isCurrent());
    }

    public static final class Lease implements AutoCloseable {
        private final Key key;
        private final AbstractClientPlayer player;
        private final ResourceLocation item;
        private final long connection;
        private final long generation;
        private boolean released;

        private Lease(Key key, AbstractClientPlayer player, ResourceLocation item) {
            this.key = key;
            this.player = player;
            this.item = item;
            final ViaBedrockUtility host = ViaBedrockUtility.getInstance();
            this.connection = host.getConnectionEpoch();
            this.generation = host.getPackGeneration().generation();
        }

        /** 换了手持物、换世界、断线或资源包重载后失效，由调用方重新申请。 */
        public boolean isCurrent() {
            requireThread();
            final var level = Minecraft.getInstance().level;
            if (released || level == null || player.level() != level || player.isRemoved()) {
                return false;
            }
            final ViaBedrockUtility host = ViaBedrockUtility.getInstance();
            return host.getConnectionEpoch() == connection && host.getPackGeneration().generation() == generation
                    && item.equals(BedrockItemIdentity.resolve(key.hand == AttachableQueryContext.LogicalHand.MAIN_HAND
                    ? player.getMainHandItem() : player.getOffhandItem()));
        }

        @Override
        public void close() {
            requireThread();
            released = true;
            ACTIVE.remove(key, this);
        }
    }

    private static void requireThread() {
        if (!Minecraft.getInstance().isSameThread()) {
            throw new IllegalStateException("First-person arm ownership requires the client thread");
        }
    }
}
