package org.oryxel.viabedrockutility.renderer;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import org.oryxel.viabedrockutility.config.LodConfig;
import org.oryxel.viabedrockutility.config.LodConfig.PlayerAppearance;

import java.lang.ref.WeakReference;

/**
 * 局部镜头只能借用当前世界的外观策略。仅在客户端线程调用，不改玩家档案。
 * 设置独立于硬件档位和场景请求，任何场景都不能覆盖用户明确选择的完整模式。
 */
public final class ClassicPlayers {
    private static final Request<ClientLevel> CAMERA = new Request<>();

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

    public static boolean active() {
        return CAMERA.active(LodConfig.getInstance().getPlayerAppearance(), Minecraft.getInstance().level);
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

        boolean active(PlayerAppearance mode, L world) {
            return world != null && (mode == PlayerAppearance.CLASSIC
                    || mode == PlayerAppearance.AUTO && level != null && level.get() == world);
        }
    }
}
