package org.oryxel.viabedrockutility.attachable;

import team.unnamed.mocha.runtime.value.MutableObjectBinding;
import team.unnamed.mocha.runtime.value.ObjectProperty;
import team.unnamed.mocha.runtime.value.ObjectValue;
import team.unnamed.mocha.runtime.value.Value;

import java.util.Optional;

final class AttachableQueryBinding extends MutableObjectBinding {
    private final AttachableQueryContext context;
    private final String prefix;
    /** 按实体写入的 {@code query.mod.*}；没写过的变量仍交给查询提供者，两者可以同时存在。 */
    private final ObjectValue entityMod;

    AttachableQueryBinding(AttachableQueryContext context) {
        this(context, "", null);
    }

    AttachableQueryBinding(AttachableQueryContext context, ObjectValue entityMod) {
        this(context, "", entityMod);
    }

    private AttachableQueryBinding(AttachableQueryContext context, String prefix, ObjectValue entityMod) {
        this.context = context;
        this.prefix = prefix;
        this.entityMod = entityMod;
    }

    @Override
    public ObjectProperty getProperty(String name) {
        final ObjectProperty property = super.getProperty(name);
        if (property != null) {
            return property;
        }

        if (entityMod != null) {
            if (prefix.isEmpty()) {
                if (name.equalsIgnoreCase("mod")) {
                    return ObjectProperty.property(new AttachableQueryBinding(context, "mod", entityMod), false);
                }
            } else {
                final ObjectProperty written = entityMod.getProperty(name);
                if (written != null) {
                    return written;
                }
            }
        }

        final String fullName = prefix.isEmpty() ? name : prefix + "." + name;
        final Optional<AttachableQueryValue> provided = AttachableQueryProviders.resolveIfHandled(context, fullName);
        if (provided.isPresent()) {
            return ObjectProperty.property(toMocha(provided.get()), false);
        }
        if (AttachableQueryProviders.isNamespace(fullName)) {
            return ObjectProperty.property(new AttachableQueryBinding(context, fullName, null), false);
        }

        final Optional<AttachableQueryValue> fallback = AttachableQueryProviders.resolve(
                context, fullName, "query." + fullName);
        return fallback.<ObjectProperty>map(value -> ObjectProperty.property(toMocha(value), false)).orElse(null);
    }

    private static Value toMocha(AttachableQueryValue value) {
        return switch (value.kind()) {
            case NUMBER -> Value.of(value.number());
            case BOOLEAN -> Value.of(value.booleanValue() ? 1.0D : 0.0D);
            case STRING -> Value.of(value.stringValue());
        };
    }
}
