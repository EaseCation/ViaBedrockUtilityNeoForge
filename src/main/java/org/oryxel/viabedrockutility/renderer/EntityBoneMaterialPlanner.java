package org.oryxel.viabedrockutility.renderer;

import net.minecraft.client.model.geom.ModelPart;
import org.oryxel.viabedrockutility.material.data.Material;
import org.oryxel.viabedrockutility.mixin.interfaces.IModelPart;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Resolves Bedrock render-controller {@code materials} rules per bone in strict declaration order.
 *
 * <p>Rules evaluate top-down with hierarchy inheritance (children of {@code interior_diorama}
 * automatically inherit {@code ec_rift_interior}). Later matching rules override earlier ones
 * (Bedrock parity). Passes are emitted in rule declaration order so stencil-writing mask bones
 * always execute strictly before stencil-reading interior bones.
 */
public final class EntityBoneMaterialPlanner {
    public record BoneMaterialRule(String pattern, Material material) {}

    public record PlannedBonePass(
            int ruleIndex,
            String pattern,
            Material material,
            Set<ModelPart> includedParts,
            boolean hasStencil,
            boolean writesStencil
    ) {}

    /** Pure tree node for headless unit testing without Minecraft GL/ModelPart setup. */
    public record BoneNode(String name, List<BoneNode> children) {
        public BoneNode(String name) {
            this(name, List.of());
        }
    }

    /** Pure pass description for headless unit testing. */
    public record PlannedNamePass(
            int ruleIndex,
            String pattern,
            String materialId,
            List<String> boneNames,
            boolean hasStencil,
            boolean writesStencil
    ) {}

    private EntityBoneMaterialPlanner() {}

    static Pattern compileSelector(String pattern) {
        if ("*".equals(pattern)) {
            return null;
        }
        return Pattern.compile("(?i)" + pattern.replace(".", "\\.").replace("*", ".*"));
    }

    /** Plans ordered {@link ModelPart} passes for a rendered entity model. */
    public static List<PlannedBonePass> planPasses(List<BoneMaterialRule> rules, ModelPart root) {
        if (rules == null || rules.isEmpty() || root == null) {
            return List.of();
        }
        final Pattern[] compiled = new Pattern[rules.size()];
        for (int i = 0; i < rules.size(); i++) {
            compiled[i] = compileSelector(rules.get(i).pattern());
        }
        final Map<Integer, Set<ModelPart>> grouped = new LinkedHashMap<>();
        assignModelPart(root, -1, rules, compiled, grouped);

        final List<Integer> orderedIndices = new ArrayList<>(grouped.keySet());
        Collections.sort(orderedIndices);
        final List<PlannedBonePass> passes = new ArrayList<>(orderedIndices.size());
        for (int ruleIndex : orderedIndices) {
            final BoneMaterialRule rule = rules.get(ruleIndex);
            final Material.MaterialInfo info = effectiveInfo(rule.material());
            passes.add(new PlannedBonePass(
                    ruleIndex,
                    rule.pattern(),
                    rule.material(),
                    grouped.get(ruleIndex),
                    info != null && info.hasStencilState(),
                    info != null && info.writesStencil()
            ));
        }
        return passes;
    }

    private static void assignModelPart(ModelPart part, int inheritedRule,
                                        List<BoneMaterialRule> rules, Pattern[] compiled,
                                        Map<Integer, Set<ModelPart>> grouped) {
        final IModelPart ext = (IModelPart) (Object) part;
        final String name = ext.viaBedrockUtility$getName();
        int winner = inheritedRule;
        if (name != null) {
            for (int i = 0; i < rules.size(); i++) {
                // Only apply the catch-all '*' rule when no rule has been inherited from an ancestor,
                // so descendants of 'interior_diorama' keep their inherited material instead of reverting
                // to the catch-all default. Specific rules still override with last-match-wins semantics.
                if (compiled[i] == null) {
                    if (winner < 0) {
                        winner = i;
                    }
                } else if (compiled[i].matcher(name).matches()) {
                    winner = i;
                }
            }
        }
        if (winner >= 0 && !ext.viaBedrockUtility$getCuboids().isEmpty()) {
            grouped.computeIfAbsent(winner, k -> Collections.newSetFromMap(new IdentityHashMap<>())).add(part);
        }
        for (ModelPart child : ext.viaBedrockUtility$getChildren().values()) {
            assignModelPart(child, winner, rules, compiled, grouped);
        }
    }

    /** Pure headless planner used by unit tests to verify ordering, inheritance, and shadow filtering. */
    public static List<PlannedNamePass> planNamePasses(List<BoneMaterialRule> rules, BoneNode root,
                                                       boolean shadowPass) {
        if (rules == null || rules.isEmpty() || root == null) {
            return List.of();
        }
        final Pattern[] compiled = new Pattern[rules.size()];
        for (int i = 0; i < rules.size(); i++) {
            compiled[i] = compileSelector(rules.get(i).pattern());
        }
        final Map<Integer, List<String>> grouped = new LinkedHashMap<>();
        assignNode(root, -1, rules, compiled, grouped);

        final List<Integer> orderedIndices = new ArrayList<>(grouped.keySet());
        Collections.sort(orderedIndices);
        final List<PlannedNamePass> result = new ArrayList<>(orderedIndices.size());
        for (int ruleIndex : orderedIndices) {
            final BoneMaterialRule rule = rules.get(ruleIndex);
            final Material.MaterialInfo info = effectiveInfo(rule.material());
            final boolean hasStencil = info != null && info.hasStencilState();
            final boolean writesStencil = info != null && info.writesStencil();
            if (shadowPass && hasStencil) {
                continue;
            }
            result.add(new PlannedNamePass(
                    ruleIndex,
                    rule.pattern(),
                    rule.material() != null ? rule.material().identifier() : "",
                    List.copyOf(grouped.get(ruleIndex)),
                    hasStencil,
                    writesStencil
            ));
        }
        return result;
    }

    private static void assignNode(BoneNode node, int inheritedRule,
                                   List<BoneMaterialRule> rules, Pattern[] compiled,
                                   Map<Integer, List<String>> grouped) {
        int winner = inheritedRule;
        if (node.name() != null) {
            for (int i = 0; i < rules.size(); i++) {
                if (compiled[i] == null) {
                    if (winner < 0) {
                        winner = i;
                    }
                } else if (compiled[i].matcher(node.name()).matches()) {
                    winner = i;
                }
            }
        }
        if (winner >= 0) {
            grouped.computeIfAbsent(winner, k -> new ArrayList<>()).add(node.name());
        }
        for (BoneNode child : node.children()) {
            assignNode(child, winner, rules, compiled, grouped);
        }
    }

    /** Returns {@code true} if any rule in {@code rules} configures stencil or {@code DisableColorWrite}. */
    public static boolean hasStencilOrMaskRule(Collection<BoneMaterialRule> rules) {
        if (rules == null || rules.isEmpty()) {
            return false;
        }
        for (BoneMaterialRule rule : rules) {
            Material.MaterialInfo info = effectiveInfo(rule.material());
            if (info != null && (info.hasStencilState() || info.disablesColorWrite())) {
                return true;
            }
        }
        return false;
    }

    /** Picks {@code skinning_color} variant when present, otherwise falls back to base material info. */
    public static Material.MaterialInfo effectiveInfo(Material material) {
        if (material == null || material.info() == null) {
            return null;
        }
        Material.MaterialInfo.Variant variant = material.info().getVariants().get("skinning_color");
        return variant != null ? variant : material.info();
    }
}
