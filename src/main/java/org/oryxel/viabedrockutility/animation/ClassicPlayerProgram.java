package org.oryxel.viabedrockutility.animation;

import net.easecation.bedrockmotion.animation.Animation;
import net.easecation.bedrockmotion.pack.PackManager;
import net.easecation.bedrockmotion.pack.definitions.AnimationDefinitions;
import org.oryxel.viabedrockutility.renderer.ClassicPlayers;
import org.cube.converter.data.bedrock.BedrockEntityData;
import org.cube.converter.data.bedrock.BedrockEntityData.Scripts;
import org.cube.converter.data.bedrock.BedrockEntityData.Scripts.Animate;

import java.util.ArrayList;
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
    private static final Set<String> JOINTS = Set.of("root", "waist", "body", "head", "leftarm", "rightarm",
            "leftleg", "rightleg", "leftitem", "rightitem");

    private final PackManager packs;
    private final BedrockEntityData definition;
    private boolean supportsRoot;
    private boolean standard = true;
    private String channel;
    private boolean incompatible;
    private boolean ownsBody;
    private boolean simpleCommand;
    private int fadeTicks;
    private long readyAt;

    ClassicPlayerProgram(BedrockEntityData source, Map<String, String> overrides, PackManager packs) {
        this.packs = packs;
        Scripts scripts = source.getScripts();
        List<Animate> selected = new ArrayList<>(scripts.animates().size());
        for (Animate entry : scripts.animates()) {
            String name = entry.name();
            String alias = overrides.getOrDefault(name, source.getAnimations().get(name));
            if (name.equals("root") && "controller.animation.player.root".equals(alias)
                    && "!query.is_baby".equals(entry.expression())) {
                supportsRoot = true;
                selected.add(new Animate(name, "!query.vbu_native_body && !query.is_baby"));
            } else if (entry.expression().isBlank() && ORNAMENT.matcher(name).matches()) {
                selected.add(new Animate(name, "!query.vbu_classic"));
            } else if (entry.expression().isBlank() && name.equals("armor_status")
                    && "animation.armor_status".equals(alias)) {
                selected.add(new Animate(name, "!query.vbu_native_body"));
            } else {
                // 幼体另有剧情控制器。普通成人不会进入该分支，幼体必须保留完整宿主。
                standard &= "query.is_baby".equals(entry.expression());
                selected.add(entry);
            }
        }
        standard &= supportsRoot && scripts.pre_animation().stream().allMatch(ClassicPlayerProgram::assignment);
        List<String> pre = scripts.pre_animation();
        if (standard && !pre.isEmpty()) {
            // 只合并标准宿主的简单赋值。保留每条原始表达式及顺序，复杂脚本仍按原路径运行。
            pre = List.of("query.vbu_native_body ? 0 : {" + String.join(" ", pre) + "};");
        }
        Scripts gated = new Scripts(scripts.initialize(), pre, scripts.scale(), List.copyOf(selected));
        definition = new BedrockEntityData(source.getIdentifier(), gated, source.getControllers(),
                source.getMaterials(), source.getAnimations(), source.getTextures(), source.getGeometries(),
                source.getParticleEffects(), source.getSoundEffects());
    }

    private static boolean assignment(String script) {
        return (script.startsWith("variable.") || script.startsWith("v."))
                && script.endsWith(";") && script.indexOf(';') == script.length() - 1
                && !script.contains("{") && !script.contains("}") && !script.contains("//")
                && !script.contains("return") && script.indexOf('=') > 0;
    }

    boolean nativeBase(PlayerAnimationState state) {
        return standard && canReuse() && ordinary(state) && state.offHandIdentifier().isEmpty()
                && ClassicPlayers.allows(channel, state.mainHandIdentifier());
    }

    BedrockEntityData definition() {
        return definition;
    }

    void command(String animation, String next, String stop, String controller, float blendSeconds) {
        // 其他通道可以依赖基础动画。角色更换或资源代次切换前，保守保留完整求值。
        if (channel != null && !channel.equals(controller)) incompatible = true;
        channel = controller;
        AnimationDefinitions.AnimationData data = packs.getAnimationDefinitions().getAnimations().get(animation);
        simpleCommand = data != null && !incompatible && "default".equals(next) && stop.isEmpty()
                && !packs.getAnimationControllerDefinitions().getControllers().containsKey(controller)
                && !definition.getAnimations().containsKey(controller)
                && data.animation().getTimeline().isEmpty() && data.animation().getSoundEffects().isEmpty()
                && data.animation().getParticleEffects().isEmpty()
                && Boolean.TRUE.equals(data.animation().getLoop().getValue());
        ownsBody = supportsRoot && simpleCommand && complete(data);
        fadeTicks = (int) Math.ceil(blendSeconds * 20.0F);
        readyAt = Long.MIN_VALUE;
    }

    boolean canReuse() {
        return supportsRoot && (channel == null || simpleCommand);
    }

    private static boolean complete(AnimationDefinitions.AnimationData data) {
        if (data == null || !data.compiled().boneAnimations().keySet().containsAll(JOINTS)) return false;
        Animation clip = data.animation();
        return clip.isResetBeforePlay() && clip.getBlendWeightExpression().isBlank()
                && clip.getStartDelay().isBlank() && clip.getLoopDelay().isBlank();
    }

    boolean skipRoot(PlayerAnimationState state, boolean enabled) {
        if (!ownsBody) return false;
        if (readyAt == Long.MIN_VALUE) readyAt = state.tick() + fadeTicks + 1L;
        return enabled && state.tick() >= readyAt && ordinary(state);
    }

    static boolean ordinary(PlayerAnimationState state) {
        return state.view() == PlayerAnimationState.View.THIRD_PERSON && state.alive()
                && !state.baby() && !state.riding() && !state.crouching() && !state.sleeping()
                && !state.swimming() && !state.gliding() && state.swimAmount() == 0.0F
                && !state.spectator() && !state.usingItem() && !state.blocking()
                && !state.charging() && !state.bowAiming() && !state.brandishingSpear() && !state.itemCharged();
    }
}
