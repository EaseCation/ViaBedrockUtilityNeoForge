package org.oryxel.viabedrockutility.animation;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.RemotePlayer;
import org.oryxel.viabedrockutility.renderer.ClassicPlayers;
import org.oryxel.viabedrockutility.config.LodConfig;
import net.minecraft.world.entity.Entity;
import team.unnamed.mocha.runtime.value.MutableObjectBinding;
import team.unnamed.mocha.runtime.value.NumberValue;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 按实体保存的 {@code query.mod.*} 数值，对应基岩端脚本逐帧写入的实体查询变量。自定义实体、玩家（第一、第三人称）
 * 和玩家手持附加物的表达式都能读到；没写过的变量按 0 计。数值的含义和更新时机由调用方决定，实体离开世界后自动清除。
 */
public final class ModQueries {
    private record Slot(Entity entity, MutableObjectBinding values, Map<String, Double> written) {
        boolean current() {
            return !entity.isRemoved() && entity.level() == Minecraft.getInstance().level;
        }
    }

    private static final Map<UUID, Slot> ACTIVE = new HashMap<>();

    private ModQueries() {
    }

    /**
     * 按相机距离抽样远端玩家的连续动作变量。首次写入、换动作或撤回由调用方立即处理。
     * 自定义实体的渲染器已有预算与分档，不要对它们重复抽样。
     */
    public static boolean shouldSampleMotion(Entity entity, int frame) {
        if (!(entity instanceof RemotePlayer)) {
            return true;
        }
        // 经典玩家对最终姿态做一次采样，变量始终接收当前节拍，避免按两套时钟分别错帧。
        if (ClassicPlayers.active() || enabled(entity.getUUID(), "animation_camera_target")) return true;
        LodConfig config = LodConfig.getInstance();
        if (config.getPreset() == LodConfig.Preset.HIGH_QUALITY) {
            return true;
        }
        double distance = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition()
                .distanceTo(entity.position());
        return config.shouldAnimate(distance, frame + entity.getId());
    }

    /** 写入一组变量，名字不带 {@code query.mod.} 前缀；同一实体上没有提到的变量保持不变。 */
    public static void publish(Entity entity, Map<String, Double> values) {
        requireThread();
        values.forEach((name, value) -> {
            if (name.isBlank() || name.indexOf('.') >= 0 || value == null || !Double.isFinite(value)) {
                throw new IllegalArgumentException("Invalid mod query " + name + '=' + value);
            }
        });
        Slot slot = ACTIVE.get(entity.getUUID());
        if (slot == null || slot.entity != entity) {
            slot = new Slot(entity, new MutableObjectBinding(), new HashMap<>());
            ACTIVE.put(entity.getUUID(), slot);
        }
        for (Map.Entry<String, Double> entry : values.entrySet()) {
            if (!entry.getValue().equals(slot.written.put(entry.getKey(), entry.getValue()))) {
                slot.values.set(entry.getKey(), NumberValue.of(entry.getValue()));
            }
        }
    }

    /** 撤回变量；一个实体的变量全部撤回后不再占用。 */
    public static void remove(Entity entity, Collection<String> names) {
        requireThread();
        final Slot slot = ACTIVE.get(entity.getUUID());
        if (slot == null || slot.entity != entity) {
            return;
        }
        for (String name : names) {
            if (slot.written.remove(name) != null) {
                slot.values.set(name, null);
            }
        }
        if (slot.written.isEmpty()) {
            ACTIVE.remove(entity.getUUID());
        }
    }

    static boolean enabled(UUID player, String key) {
        Slot slot = ACTIVE.get(player);
        return slot != null && slot.current() && slot.written.getOrDefault(key, 0.0) > 0.5;
    }

    /** 绑定到 {@code query.mod} 的对象；没有变量时为 null。 */
    public static MutableObjectBinding binding(UUID entity) {
        final Slot slot = entity == null ? null : ACTIVE.get(entity);
        return slot != null && slot.current() ? slot.values : null;
    }

    public static void tick() {
        ACTIVE.values().removeIf(slot -> !slot.current());
    }

    private static void requireThread() {
        if (!Minecraft.getInstance().isSameThread()) {
            throw new IllegalStateException("Mod queries require the client thread");
        }
    }
}
