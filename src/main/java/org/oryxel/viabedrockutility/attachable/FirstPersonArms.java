package org.oryxel.viabedrockutility.attachable;

import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.resources.ResourceLocation;
import org.cube.converter.data.bedrock.controller.BedrockRenderController;
import org.oryxel.viabedrockutility.ViaBedrockUtility;
import org.oryxel.viabedrockutility.item.BedrockItemIdentity;
import org.oryxel.viabedrockutility.renderer.BedrockPlayerModelMetadata;

import java.util.HashMap;
import java.util.Locale;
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
        return acquire(player, item, offhand, null);
    }

    // 只处理静态骨骼显隐，动画和物品定位仍由各自的运行时决定。
    public static Lease acquire(AbstractClientPlayer player, String item, boolean offhand, String controller) {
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
        final Lease next = new Lease(key, player, ResourceLocation.parse(item), controller);
        if (!next.isCurrent()) {
            throw new IllegalStateException("First-person arm requires the actual held item");
        }
        ACTIVE.put(key, next);
        return next;
    }

    /** 切换物品时原版会先画完旧物品的收起动作，所以要核对正在画的物品，不能只看手里现在拿着什么。 */
    static Lease current(UUID actor, ResourceLocation item, AttachableQueryContext.LogicalHand hand) {
        final Lease lease = ACTIVE.isEmpty() ? null : ACTIVE.get(new Key(actor, hand));
        return lease != null && lease.item.equals(item) && lease.isCurrent() ? lease : null;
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
        private final Map<String, Boolean> visibility;
        private BedrockPlayerModelMetadata cachedModel;
        private ModelPart[] hidden;
        private boolean[] previous;
        private boolean released;

        private Lease(Key key, AbstractClientPlayer player, ResourceLocation item, String controller) {
            this.key = key;
            this.player = player;
            this.item = item;
            final ViaBedrockUtility host = ViaBedrockUtility.getInstance();
            visibility = staticVisibility(host, controller);
            this.connection = host.getConnectionEpoch();
            this.generation = host.getPackGeneration().generation();
        }

        private static Map<String, Boolean> staticVisibility(ViaBedrockUtility host, String controller) {
            if (controller == null || host.getPackManager() == null) return Map.of();
            BedrockRenderController definition = host.getPackManager().getRenderControllerDefinitions().getRenderControllers().get(controller);
            if (definition == null) return Map.of();
            Map<String, Boolean> rules = new HashMap<>();
            for (Map.Entry<String, String> entry : definition.partVisibility().entrySet()) {
                String name = entry.getKey().toLowerCase(Locale.ROOT);
                String value = entry.getValue().trim();
                // 动态表达式和局部通配符不能当作常量误判，保留原有手臂行为。
                if (name.contains("*") && !name.equals("*")) return Map.of();
                switch (value) {
                    case "1", "1.0", "true" -> rules.put(name, true);
                    case "0", "0.0", "false" -> rules.put(name, false);
                    default -> { return Map.of(); }
                }
            }
            return Map.copyOf(rules);
        }

        void render(BedrockPlayerModelMetadata metadata, FirstPersonHostMeshRenderer renderer) {
            if (visibility.isEmpty() || metadata == null) {
                renderer.renderBoundArm();
                return;
            }
            if (cachedModel != metadata) {
                boolean fallback = visibility.getOrDefault("*", true);
                hidden = metadata.bones().stream()
                        .filter(bone -> !visibility.getOrDefault(bone.originalName().toLowerCase(Locale.ROOT), fallback))
                        .map(BedrockPlayerModelMetadata.Bone::part).distinct().toArray(ModelPart[]::new);
                previous = new boolean[hidden.length];
                cachedModel = metadata;
            }
            // 只隐藏本骨骼的网格，仍遍历子骨骼并保留绑定变换。共享模型必须原样归还。
            for (int i = 0; i < hidden.length; i++) {
                previous[i] = hidden[i].skipDraw;
                hidden[i].skipDraw = true;
            }
            try {
                renderer.renderBoundArm();
            } finally {
                for (int i = 0; i < hidden.length; i++) hidden[i].skipDraw = previous[i];
            }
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
