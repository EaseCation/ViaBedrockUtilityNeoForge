package org.oryxel.viabedrockutility.attachable;

import net.easecation.bedrockmotion.pack.PackManager;
import net.easecation.bedrockmotion.pack.content.Content;
import net.easecation.bedrockmotion.pack.definitions.AttachableDefinitions;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AttachableItemsTest {

    @Test
    void attachableWithoutItemMatchesTheItemOfTheSameName() throws Exception {
        final AttachableDefinitions definitions = definitions(Map.of("stick", attachable("test:stick", "")));

        assertEquals(List.of("test:stick"), identifiers(definitions, "test:stick"));
        assertEquals(Set.of("test:stick"), AttachableItems.itemIdentifiers(definitions));
        assertTrue(identifiers(definitions, "test:other").isEmpty());
    }

    @Test
    void explicitItemKeepsPrecedenceAndDoesNotImplyItsOwnName() throws Exception {
        final AttachableDefinitions definitions = definitions(Map.of(
                "stick", attachable("test:stick", ""),
                "player", attachable("test:stick.player", ",\"item\":{\"test:stick\":\"q.is_owner_identifier_any('minecraft:player')\"}")));

        assertEquals(List.of("test:stick.player"), identifiers(definitions, "test:stick"));
        assertTrue(identifiers(definitions, "test:stick.player").isEmpty());
        assertEquals(Set.of("test:stick"), AttachableItems.itemIdentifiers(definitions));
    }

    private static List<String> identifiers(AttachableDefinitions definitions, String item) {
        return AttachableItems.candidates(definitions, item).stream()
                .map(AttachableDefinitions.AttachableDefinition::identifier).toList();
    }

    private static String attachable(String identifier, String extra) {
        return "{\"format_version\":\"1.10.0\",\"minecraft:attachable\":{\"description\":{\"identifier\":\"" + identifier
                + "\",\"materials\":{\"default\":\"entity_emissive\"},\"textures\":{\"default\":\"textures/a\"},"
                + "\"geometry\":{\"default\":\"geometry.a\"},\"render_controllers\":[\"controller.render.a\"]" + extra + "}}}";
    }

    private static AttachableDefinitions definitions(Map<String, String> attachables) throws Exception {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            for (Map.Entry<String, String> entry : attachables.entrySet()) {
                zip.putNextEntry(new ZipEntry("attachables/" + entry.getKey() + ".json"));
                zip.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return new PackManager(List.of(new Content(bytes.toByteArray()))).getAttachableDefinitions();
    }
}
