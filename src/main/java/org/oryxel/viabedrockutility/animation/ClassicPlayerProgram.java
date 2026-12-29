package org.oryxel.viabedrockutility.animation;

import net.easecation.bedrockmotion.animation.Animation;
import net.easecation.bedrockmotion.pack.PackManager;
import net.easecation.bedrockmotion.pack.definitions.AnimationDefinitions;
import org.oryxel.viabedrockutility.renderer.ClassicPlayers;
import org.cube.converter.data.bedrock.BedrockEntityData;
import org.cube.converter.data.bedrock.BedrockEntityData.Scripts;
import org.cube.converter.data.bedrock.BedrockEntityData.Scripts.Animate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 仅允许显式声明的普通动作使用原版姿态基础层，或在全身动作独占标准人体时
 * 跳过被覆盖的基础层。动态动作仍由原有 BedrockMotion 运行时绑定、混合、计时和采样。
 */
final class ClassicPlayerProgram {
    private static final Pattern ORNAMENT = Pattern.compile("(?:controller_)?ornament(?:[1-9]|10)");
    private static final Pattern EQUIPMENT = Pattern.compile(
            "v\\.(bow|crossbow|trident|(?:diamond|golden|iron|netherite|stone|wooden)_sword)\\s*=\\s*"
                    + "q\\.get_equipped_item_name\\('main_hand'\\)\\s*==\\s*'\\1';");
    private static final Set<String> BASE_VARIABLES = Set.of(
            "helmet_layer_visible", "leg_layer_visible", "boot_layer_visible", "chest_layer_visible",
            "attack_body_rot_y", "tcos0", "first_person_rotation_factor", "first_person_item_rotation_factor",
            "hand_bob", "map_angle", "item_use_duration", "item_use_normalized", "melee_spear_equipped",
            "easecation_custom", "easecation_custom_spectator", "easecation_custom_armor_status",
            "swords", "attack_anim_style", "defense_anim_style", "defense");
    private static final Set<String> JOINTS = Set.of("root", "waist", "body", "head", "leftarm", "rightarm",
            "leftleg", "rightleg", "leftitem", "rightitem");

    private final PackManager packs;
    private final BedrockEntityData definition;
    private final boolean standard;
    // 只追踪少量可证明已退出的显式通道。复杂控制器始终交给完整宿主。
    private static final int MAX_CHANNELS = 4;
    private final Map<String, Layer> layers = new HashMap<>();
    private boolean incompatible;
    private String channel;
    private Layer onlyLayer;
    private int fadeTicks = -1;
    private long readyAt = Long.MIN_VALUE;
    private Motion active;
    private Motion inherited;

    private enum Layer {
        BODY,
        PARTIAL,
        OTHER
    }

    record Motion(String channel, String animation, PlayerAnimationOwner owner) {
    }

    ClassicPlayerProgram(BedrockEntityData source, Map<String, String> overrides, PackManager packs) {
        this.packs = packs;
        Scripts scripts = source.getScripts();
        boolean supported = true;
        boolean root = false;
        boolean armor = false;
        int ornaments = 0;
        List<Animate> selected = new ArrayList<>(scripts.animates().size());
        for (Animate entry : scripts.animates()) {
            String name = entry.name();
            String alias = overrides.getOrDefault(name, source.getAnimations().get(name));
            if (name.equals("root") && "controller.animation.player.root".equals(alias)
                    && "!query.is_baby".equals(entry.expression())) {
                root = true;
                selected.add(new Animate(name, "!query.vbu_native_body && !query.is_baby"));
            } else if (entry.expression().isBlank() && ORNAMENT.matcher(name).matches()) {
                ornaments++;
                selected.add(new Animate(name, "!query.vbu_classic"));
            } else if (entry.expression().isBlank() && name.equals("armor_status")
                    && "animation.armor_status".equals(alias)) {
                armor = true;
                selected.add(new Animate(name, "!query.vbu_native_body"));
            } else {
                // 幼体另有剧情控制器。普通成人不会进入该分支，幼体必须保留完整宿主。
                supported &= "query.is_baby".equals(entry.expression());
                selected.add(entry);
            }
        }
        List<String> pre = scripts.pre_animation();
        // 只有标准 EC 玩家定义会声明十对装扮槽和护甲状态。其他资源直接使用原始脚本。
        standard = supported && root && armor && ornaments == 20 && !pre.isEmpty()
                && pre.stream().allMatch(ClassicPlayerProgram::assignment);
        if (!standard) {
            definition = source;
            return;
        }
        // 保留简单赋值的表达式和顺序，复杂脚本已经在上面返回。
        pre = List.of("query.vbu_native_body ? 0 : {" + String.join(" ", pre) + "};");
        Scripts gated = new Scripts(scripts.initialize(), pre, scripts.scale(), List.copyOf(selected));
        definition = new BedrockEntityData(source.getIdentifier(), gated, source.getControllers(),
                source.getMaterials(), source.getAnimations(), source.getTextures(), source.getGeometries(),
                source.getParticleEffects(), source.getSoundEffects());
    }

    private static boolean assignment(String script) {
        // 服务端也会给大厅玩家下发圣符定义，只放行其同名装备比较。
        if (EQUIPMENT.matcher(script).matches()) return true;
        int separator = script.indexOf('=');
        int start = script.startsWith("variable.") ? 9 : script.startsWith("v.") ? 2 : -1;
        return start > 0 && separator > start && BASE_VARIABLES.contains(script.substring(start, separator).strip())
                && script.endsWith(";") && script.indexOf(';') == script.length() - 1
                && !script.contains("{") && !script.contains("}") && !script.contains("//")
                && !script.contains("return") && !script.contains("->") && !script.contains("random")
                && separator == script.lastIndexOf('=');
    }

    boolean nativeBase(PlayerAnimationState state) {
        return canReuse() && settled(state.tick()) && ordinary(state) && state.offHandIdentifier().isEmpty()
                && ClassicPlayers.allows(channel, state.mainHandIdentifier());
    }

    BedrockEntityData definition() {
        return definition;
    }

    // 一次性动作和带副作用的通道不能在重载后重放。只传递场景声明且由实时节拍驱动的循环。
    void remember(String channel, String name, String next, String stop, PlayerAnimationOwner owner) {
        if ("default".equals(next) && stop.isEmpty() && replayable(name)) {
            active = new Motion(channel, name, owner);
        }
    }

    void inherit(ClassicPlayerProgram previous) {
        inherited = previous.inherited == null ? previous.active : previous.inherited;
    }

    Motion takeInherited(PlayerAnimationOwner owner) {
        Motion motion = inherited;
        inherited = null;
        return motion != null && motion.owner().hasSameInstances(owner) ? motion : null;
    }

    void resume(PlayerAnimationRuntime runtime, PlayerAnimationState state) {
        Motion motion = takeInherited(state.owner());
        if (motion == null || !ClassicPlayers.allows(motion.channel(), "")
                || !ModQueries.enabled(state.playerUuid(), "animation_owned_body")
                || !replayable(motion.animation())) return;
        runtime.playAnimation(motion.animation(), "default", "", motion.channel(), 0.0F);
        active = motion;
    }

    boolean replayable(String name) {
        AnimationDefinitions.AnimationData data = packs.getAnimationDefinitions().getAnimations().get(name);
        if (data == null || data.compiled().boneAnimations().isEmpty()) return false;
        Animation clip = data.animation();
        return Boolean.TRUE.equals(clip.getLoop().getValue()) && clip.isResetBeforePlay()
                && clip.getTimeline().isEmpty() && clip.getParticleEffects().isEmpty() && clip.getSoundEffects().isEmpty()
                && clip.getTimePassExpression().contains("q.mod.");
    }

    void command(String animation, String next, String stop, String controller, float blendSeconds) {
        // 已通过宿主校验的新命令优先于换肤待恢复动作，包括首帧前收到的停止命令。
        if (inherited != null && inherited.channel().equals(controller)) inherited = null;
        if (active != null && active.channel().equals(controller)) active = null;
        if (!standard || incompatible) return;
        if (!"default".equals(next) || !stop.isEmpty() || definition.getAnimations().containsKey(controller)
                || packs.getAnimationControllerDefinitions().getControllers().containsKey(controller)) {
            incompatible = true;
            return;
        }
        AnimationDefinitions.AnimationData data = packs.getAnimationDefinitions().getAnimations().get(animation);
        Animation clip = data == null ? null : data.animation();
        boolean simple = clip != null && Boolean.TRUE.equals(clip.getLoop().getValue())
                && clip.getTimeline().isEmpty() && clip.getSoundEffects().isEmpty() && clip.getParticleEffects().isEmpty()
                && clip.getStartDelay().isBlank() && clip.getLoopDelay().isBlank();

        // 仅在该通道显式收到无骨骼、无副作用的空循环后撤销阻塞。单次动画不能靠推测时长提前移除。
        if (simple && data.compiled().boneAnimations().isEmpty() && !clip.isResetBeforePlay()
                && clip.getTimePassExpression().isBlank() && clip.getBlendWeightExpression().isBlank()) {
            if (layers.remove(controller) == null) return;
        } else {
            if (layers.size() >= MAX_CHANNELS && !layers.containsKey(controller)) {
                incompatible = true;
                return;
            }
            Layer layer = Layer.OTHER;
            if (simple && clip.getTimePassExpression().contains("q.mod.")) {
                layer = complete(data) ? Layer.BODY : Layer.PARTIAL;
            }
            layers.put(controller, layer);
        }
        channel = layers.size() == 1 ? layers.keySet().iterator().next() : null;
        onlyLayer = channel == null ? null : layers.get(channel);
        fadeTicks = Math.max(fadeTicks, (int) Math.ceil(blendSeconds * 20.0F));
    }

    boolean canReuse() {
        return standard && !incompatible && (layers.isEmpty() || onlyLayer == Layer.BODY || onlyLayer == Layer.PARTIAL);
    }

    boolean settled(long tick) {
        if (fadeTicks >= 0) {
            readyAt = Math.max(readyAt, tick + fadeTicks + 1L);
            fadeTicks = -1;
        }
        return tick >= readyAt;
    }

    private static boolean complete(AnimationDefinitions.AnimationData data) {
        if (data == null || !data.compiled().boneAnimations().keySet().containsAll(JOINTS)) return false;
        Animation clip = data.animation();
        return clip.isResetBeforePlay() && clip.getBlendWeightExpression().isBlank()
                && clip.getStartDelay().isBlank() && clip.getLoopDelay().isBlank();
    }

    boolean skipRoot(PlayerAnimationState state, boolean enabled) {
        return onlyLayer == Layer.BODY && !incompatible && settled(state.tick()) && enabled && ordinary(state);
    }

    static boolean ordinary(PlayerAnimationState state) {
        return state.view() == PlayerAnimationState.View.THIRD_PERSON && state.alive()
                && !state.baby() && !state.riding() && !state.crouching() && !state.sleeping()
                && !state.swimming() && !state.gliding() && state.swimAmount() == 0.0F
                && !state.spectator() && !state.usingItem() && !state.blocking()
                && !state.charging() && !state.bowAiming() && !state.brandishingSpear() && !state.itemCharged();
    }
}
