package org.oryxel.viabedrockutility.payload;

import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.ResourceLocation;
import org.oryxel.viabedrockutility.neoforge.ViaBedrockUtilityNeoForge;
import org.oryxel.viabedrockutility.renderer.ClassicPlayers;
import org.oryxel.viabedrockutility.renderer.CustomPlayerRenderer;
import org.oryxel.viabedrockutility.util.ClassicSkinProjection;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 一次连接内按需分配的经典皮肤批次。只在多人场景启用，不替换原版皮肤缓存，
 * 不复用角色模型或控制器。渲染线程在帧开始时分批上传，提交成功前旧模型一直可用。
 */
final class ClassicSkinAtlas {
    private static final int SIZE = 128;
    private static final int STRIDE = SIZE + 2;
    private static final int ROW = 8;
    private static final int PAGE = ROW * ROW;
    private static final int EDGE = ROW * STRIDE;
    private static final int LIMIT = 4 * PAGE;
    private final LinkedHashMap<UUID, Candidate> pending = new LinkedHashMap<>();
    private final Map<UUID, Lease> assigned = new HashMap<>();
    private int nextSweep;
    private final BitSet used = new BitSet(LIMIT);
    private final List<ResourceLocation> pages = new ArrayList<>();
    private boolean failed;

    private record Candidate(CustomPlayerRenderer renderer, ResourceLocation texture, JsonObject skin) {
    }

    private record Lease(int slot, CustomPlayerRenderer renderer) {
        void release(BitSet used) {
            // 先还原原模型和独立纹理，再归还槽位，避免重生或跨世界时采样到下一位玩家。
            renderer.releaseClassicAtlas();
            used.clear(slot);
        }
    }

    void offer(UUID id, CustomPlayerRenderer renderer, ResourceLocation texture, JsonObject skin) {
        retire(id);
        if (skin == null || failed) return;
        Candidate candidate = new Candidate(renderer, texture, skin);
        renderer.setClassicBatchRequest(() -> {
            if (!failed && pending.size() < LIMIT) pending.putIfAbsent(id, candidate);
        });
    }

    void retire(UUID id) {
        pending.remove(id);
        Lease previous = assigned.remove(id);
        if (previous != null) previous.release(used);
    }

    void clear() {
        pending.clear();
        for (Lease lease : assigned.values()) lease.release(used);
        nextSweep = 0;
        assigned.clear();
        used.clear();
        if (!pages.isEmpty()) {
            TextureManager textures = Minecraft.getInstance().getTextureManager();
            pages.forEach(textures::release);
            pages.clear();
        }
        failed = false;
    }

    void pump() {
        if (failed || pending.isEmpty() && assigned.isEmpty()) return;
        Minecraft client = Minecraft.getInstance();
        if (client.level == null || client.player == null) return;
        // 皮肤缓存有时需要跨重生保留，但图集只服务在场的远端玩家。
        if (--nextSweep <= 0) {
            nextSweep = 30;
            Set<UUID> present = new HashSet<>();
            client.level.players().forEach(player -> present.add(player.getUUID()));
            assigned.entrySet().removeIf(entry -> {
                if (present.contains(entry.getKey())) return false;
                entry.getValue().release(used);
                return true;
            });
            pending.keySet().retainAll(present);
        }
        if (pending.isEmpty() || assigned.size() + pending.size() < 16
                || !ClassicPlayers.active() || !ClassicPlayers.allows(null, "")) return;
        long start = System.nanoTime();
        for (int count = 0; count < 4 && !pending.isEmpty(); count++) {
            int slot = used.nextClearBit(0);
            if (slot >= LIMIT) return;
            Map.Entry<UUID, Candidate> entry = pending.pollFirstEntry();
            if (client.player.getUUID().equals(entry.getKey())) continue;
            try {
                if (install(client.getTextureManager(), slot, entry.getValue())) {
                    used.set(slot);
                    assigned.put(entry.getKey(), new Lease(slot, entry.getValue().renderer()));
                } else {
                    entry.getValue().renderer().setClassicBatchRequest(null);
                }
            } catch (RuntimeException exception) {
                failed = true;
                pending.clear();
                ViaBedrockUtilityNeoForge.LOGGER.warn("[Skin] Classic batch unavailable, keeping individual textures", exception);
                return;
            }
            if (System.nanoTime() - start >= 750_000L) return;
        }
    }

    private boolean install(TextureManager textures, int slot, Candidate source) {
        if (!(textures.getTexture(source.texture()) instanceof DynamicTexture original)) return false;
        NativeImage image = original.getPixels();
        if (image == null || image.getWidth() > SIZE || image.getHeight() > SIZE) return false;
        int x = slot % ROW * STRIDE + 1;
        int y = slot % PAGE / ROW * STRIDE + 1;
        JsonObject projection = ClassicSkinProjection.inAtlas(source.skin(),
                image.getWidth(), image.getHeight(), x, y, EDGE);
        if (projection == null) return false;
        boolean binary = ClassicSkinProjection.opaqueBody(projection, x, y, image::getPixel);
        PlayerModel model = ClassicSkinProjection.build(projection);
        int index = slot / PAGE;
        if (index == pages.size()) {
            ResourceLocation id = ResourceLocation.fromNamespaceAndPath(
                    ViaBedrockUtilityNeoForge.MOD_ID, "classic/players_" + index);
            DynamicTexture texture = new DynamicTexture(id::toString, EDGE, EDGE, true);
            try {
                texture.upload();
                textures.register(id, texture);
            } catch (RuntimeException exception) {
                texture.close();
                throw exception;
            }
            pages.add(id);
        }
        ResourceLocation id = pages.get(index);
        if (!(textures.getTexture(id) instanceof DynamicTexture page) || page.getPixels() == null) return false;
        image.copyRect(page.getPixels(), 0, 0, x, y, image.getWidth(), image.getHeight(), false, false);
        RenderSystem.getDevice().createCommandEncoder().writeToTexture(page.getTexture(),
                image, 0, 0, x, y, image.getWidth(), image.getHeight(), 0, 0);
        source.renderer().installClassicAtlas(model, id, binary);
        return true;
    }
}
