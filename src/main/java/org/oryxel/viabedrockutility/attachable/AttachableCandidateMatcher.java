package org.oryxel.viabedrockutility.attachable;

import net.easecation.bedrockmotion.mocha.MoLangEngine;
import net.easecation.bedrockmotion.pack.PackManager;
import net.easecation.bedrockmotion.pack.definitions.AttachableDefinitions;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.HumanoidArm;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Matches an owner-held item against indexed attachable definitions by evaluating item conditions. */
final class AttachableCandidateMatcher {

    private AttachableCandidateMatcher() {
    }

    static Candidate match(PackManager packs, AttachableOwnerSnapshot owner, Entity ownerEntity,
                           AttachableItemSnapshot item,
                           AttachableQueryContext.LogicalHand hand, HumanoidArm arm,
                           AttachableQueryContext.ViewContext view, long tick, float partialTick) {
        String identifier = item.itemIdentifier().toString();
        List<AttachableDefinitions.AttachableDefinition> candidates =
                AttachableItems.candidates(packs.getAttachableDefinitions(), identifier);
        List<Candidate> matches = new ArrayList<>(candidates.size());
        for (AttachableDefinitions.AttachableDefinition definition : candidates) {
            String condition = definition.data().getItemConditions().get(identifier);
            try {
                // 无条件条目不需要临时求值环境。条件表达式仍读取当前持有者、手、视角和物品数据。
                if (condition != null && !condition.isBlank()) {
                    AttachableScopeFactory.RuntimeScope scope = AttachableScopeFactory.RuntimeScope.temporary(
                            owner, ownerEntity, item, hand, arm, view, tick, partialTick, definition.identifier());
                    if (!MoLangEngine.eval(scope.scope(), scope.context(), condition).getAsBoolean()) continue;
                }
                if (candidates.size() == 1) return new Candidate(definition);
                matches.add(new Candidate(definition));
            } catch (Throwable throwable) {
                AttachableDebugLog.warnOnce(definition.sourcePath() + ":item:" + condition,
                        "[Attachable] Item condition failed in " + definition.sourcePath(), throwable);
            }
        }
        if (matches.size() > 1) {
            final String identifiers = matches.stream().map(match -> match.definition().identifier()).toList().toString();
            AttachableDebugLog.warnOnce(item.itemIdentifier() + ":ambiguous:" + identifiers,
                    "[Attachable] Multiple definitions matched " + item.itemIdentifier() + ": " + identifiers,
                    null);
        }
        if (matches.isEmpty()) {
            return null;
        }

        // Bedrock player attachables commonly have a separate *.player definition that only
        // supplies player-specific geometry/materials. The owning player entity still declares
        // the 3rd-person item animation (3rdtool/3rdbow/etc.) on its companion definition. When
        // the selected player definition has no such animation, use that companion for third
        // person so the item inherits the same Bedrock hand pose instead of staying at origin.
        if (view == AttachableQueryContext.ViewContext.THIRD_PERSON
                && "minecraft:player".equalsIgnoreCase(owner.identifier())) {
            Candidate selected = matches.getFirst();
            if (!hasThirdPersonAnimation(selected.definition())) {
                for (Candidate candidate : matches) {
                    if (hasThirdPersonAnimation(candidate.definition())) {
                        selected = candidate;
                        break;
                    }
                }
            }
            return selected;
        }
        return matches.getFirst();
    }

    private static boolean hasThirdPersonAnimation(AttachableDefinitions.AttachableDefinition definition) {
        return definition.data().getAnimations().keySet().stream()
                .map(name -> name.toLowerCase(Locale.ROOT))
                .anyMatch(name -> name.startsWith("3rd"));
    }

    record Candidate(AttachableDefinitions.AttachableDefinition definition) {
    }
}
