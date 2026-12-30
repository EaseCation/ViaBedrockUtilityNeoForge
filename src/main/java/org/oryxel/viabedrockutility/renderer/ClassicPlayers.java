package org.oryxel.viabedrockutility.renderer;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import org.oryxel.viabedrockutility.config.LodConfig;
import org.oryxel.viabedrockutility.config.LodConfig.PlayerAppearance;

import java.lang.ref.WeakReference;
import java.util.Set;

/**
 * 局部镜头只能借用当前世界的外观策略。仅在客户端线程调用，不改玩家档案。
 * 设置独立于硬件档位和场景请求，任何场景都不能覆盖用户明确选择的完整模式。
 */
public final class ClassicPlayers {
    private static final Request<ClientLevel> CAMERA = new Request<>();
    private static final Request<ClientLevel> SCENE = new Request<>();
    private static String sceneChannel = "";
    private static Set<String> simpleItems = Set.of();

    private ClassicPlayers() {
    }

    public static String preference() {
        return LodConfig.getInstance().getPlayerAppearance().name();
    }

    public static void select(String value) {
        PlayerAppearance next = PlayerAppearance.valueOf(value);
        LodConfig config = LodConfig.getInstance();
        if (config.getPlayerAppearance() != next) {
            config.setPlayerAppearance(next);
            config.save();
        }
    }

    public static void camera(Object owner, boolean enabled) {
        CAMERA.set(owner, Minecraft.getInstance().level, enabled);
    }

    /** 场景明确声明可叠加于标准人形的动作通道与普通握持物品。空通道表示归还。 */
    public static void scene(Object owner, String channel, Set<String> items) {
        ClientLevel level = Minecraft.getInstance().level;
        boolean enabled = !channel.isEmpty() && level != null;
        SCENE.set(owner, level, enabled);
        if (enabled) {
            sceneChannel = channel;
            simpleItems = Set.copyOf(items);
        } else if (SCENE.owner == null) {
            sceneChannel = "";
            simpleItems = Set.of();
        }
    }

    public static boolean allows(String channel, String item) {
        return !sceneChannel.isEmpty() && (channel == null || channel.equals(sceneChannel))
                && SCENE.current(Minecraft.getInstance().level)
                && (item.isEmpty() || simpleItems.contains(item));
    }

    public static boolean active() {
        return active(LodConfig.getInstance().getPlayerAppearance(), Minecraft.getInstance().level, SCENE, CAMERA);
    }

    // 用户偏好可以跨服保留，外观接管权只能由当前世界中明确适配的玩法授予。
    static <L> boolean active(PlayerAppearance mode, L world, Request<L> scene, Request<L> camera) {
        return scene.current(world) && (mode == PlayerAppearance.CLASSIC
                || mode == PlayerAppearance.AUTO && camera.current(world));
    }

    static final class Request<L> {
        private Object owner;
        private WeakReference<L> level;

        void set(Object token, L world, boolean enabled) {
            if (token == null) throw new IllegalArgumentException("A camera owner is required");
            if (enabled && world != null) {
                if (token != owner || level == null || level.get() != world) {
                    owner = token;
                    level = new WeakReference<>(world);
                }
            } else if (token == owner) {
                clear();
            }
        }

        void clear() {
            owner = null;
            level = null;
        }

        boolean current(L world) {
            return world != null && level != null && level.get() == world;
        }
    }
}
