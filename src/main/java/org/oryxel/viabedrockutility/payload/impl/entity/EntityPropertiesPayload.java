package org.oryxel.viabedrockutility.payload.impl.entity;

import lombok.Getter;
import org.oryxel.viabedrockutility.payload.BasePayload;

import java.util.Map;
import java.util.UUID;

@Getter
public class EntityPropertiesPayload extends BasePayload {
    private final UUID entityUuid;
    private final Map<String, Object> values;

    public EntityPropertiesPayload(final UUID entityUuid, final Map<String, Object> values) {
        this.entityUuid = entityUuid;
        this.values = values;
    }
}
