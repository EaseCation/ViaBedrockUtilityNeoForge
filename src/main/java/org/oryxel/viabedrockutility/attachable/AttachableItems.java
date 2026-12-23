package org.oryxel.viabedrockutility.attachable;

import net.easecation.bedrockmotion.pack.definitions.AttachableDefinitions;
import net.easecation.bedrockmotion.pack.definitions.AttachableDefinitions.AttachableDefinition;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 物品与附加物的对应关系。附加物没写 {@code item} 时，基岩端按附加物自己的标识匹配同名物品；
 * 已经有附加物明确写了这个物品时，以写明的为准。
 */
public final class AttachableItems {
    private AttachableItems() {
    }

    public static List<AttachableDefinition> candidates(AttachableDefinitions definitions, String item) {
        final List<AttachableDefinition> declared = definitions.candidatesFor(item);
        if (!declared.isEmpty()) {
            return declared;
        }
        final AttachableDefinition implicit = definitions.getAttachables().get(item);
        return implicit != null && implicit.data().getItemConditions().isEmpty() ? List.of(implicit) : List.of();
    }

    static Set<String> itemIdentifiers(AttachableDefinitions definitions) {
        final Set<String> items = new LinkedHashSet<>(definitions.getItemCandidates().keySet());
        for (AttachableDefinition definition : definitions.getAttachables().values()) {
            if (definition.data().getItemConditions().isEmpty()) {
                items.add(definition.identifier());
            }
        }
        return items;
    }
}
