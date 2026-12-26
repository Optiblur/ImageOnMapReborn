package pl.iomreborn.map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pl.iomreborn.storage.MapStorage;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * An emoji takes two chars, and a text with only one of them cannot be saved. Names must never get into that state,
 * and lists that already have such a name must still be read and saved with all their images.
 */
class MapNamesTest {

    private static final UUID OWNER = UUID.randomUUID();
    private static final String EMOJI = "\uD83D\uDE00";
    /** The first char of the emoji, without the second one. */
    private static final String HALF = "\uD83D";

    @Test
    void longNamesAreCutBetweenCharacters() {
        assertEquals("a".repeat(62) + EMOJI, MapManager.sanitizeName("a".repeat(62) + EMOJI + "b"));
        assertEquals("a".repeat(63), MapManager.sanitizeName("a".repeat(63) + EMOJI));
        assertEquals("a".repeat(63), MapManager.sanitizeName("a".repeat(63) + "e\u0301"), "e and its accent");
        assertEquals(EMOJI.repeat(32), MapManager.sanitizeName(EMOJI.repeat(40)));
    }

    @Test
    void charactersThatCannotBeSavedAreLeftOut() {
        assertEquals("ab", MapManager.sanitizeName("a" + HALF + "b"));
        assertEquals("ab", MapManager.sanitizeName("a\uDE00b\uFFFF"));
        assertEquals("", MapManager.sanitizeName(HALF));
        assertEquals("za\u017C\u00F3\u0142\u0107 " + EMOJI, MapManager.sanitizeName("za\u017C\u00F3\u0142\u0107 " + EMOJI));
    }

    @Test
    void aBrokenNameInMemoryIsSavedWithoutItsBrokenPart(@TempDir File dir) throws Exception {
        PlayerMapStore store = new PlayerMapStore(OWNER);
        store.add(new SingleMap(OWNER, "Cat" + HALF, "Cat" + HALF, 5));
        store.add(new PosterMap(OWNER, "Dog " + EMOJI, "Dog " + EMOJI, new int[] {6, 7}, 2, 1));
        Map<String, Object> unknown = new LinkedHashMap<>();
        unknown.put("type", "SOMETHING");
        unknown.put("texts", List.of("x" + HALF, "y"));
        store.addPreserved(unknown);

        PlayerMapStore copy = saveAndRead(store, dir);

        assertEquals("Cat", copy.getMaps().get(0).getName());
        assertEquals("Cat", copy.getMaps().get(0).getId());
        assertEquals("Dog " + EMOJI, copy.getMaps().get(1).getName());
        assertArrayEquals(new int[] {6, 7}, copy.getMaps().get(1).getMapIds());
        assertEquals(List.of("x", "y"), copy.getPreservedEntries().get(0).get("texts"));
    }

    /** Names of characters that YAML does not print are written as binary data, by this plugin and by ImageOnMap. */
    @Test
    void brokenNamesInFilesAreRepaired(@TempDir File dir) throws Exception {
        File file = new File(dir, OWNER + ".yml");
        Files.writeString(file.toPath(), String.join("\n",
                "PlayerMapStore:",
                "  mapList:",
                "  - {id: Cat, type: SINGLE, name: Cat, mapID: 1}",
                "  - {id: \"Cat\\ud83d\", type: SINGLE, name: \"Cat\\ud83d\", mapID: 2}",
                "  - {id: !!binary \"RG9nBw==\", type: SINGLE, name: !!binary \"RG9nBw==\", mapID: 3}",
                "  - {id: \"\\ud83d\", type: SINGLE, name: \"\\ud83d\", mapID: 4}",
                ""), StandardCharsets.UTF_8);

        PlayerMapStore store = MapStorage.read(file, OWNER, "Map", null);
        for (PlayerMapStore read : List.of(store, saveAndRead(store, dir))) {
            assertEquals(List.of("Cat", "Cat", "Dog", "Map"), read.getMaps().stream().map(ImageMap::getName).toList());
            assertEquals(List.of("Cat", "Cat-1", "Dog", "Map"), read.getMaps().stream().map(ImageMap::getId).toList());
            assertEquals(List.of(1, 2, 3, 4), read.getMaps().stream().map(ImageMap::getFirstMapId).toList());
        }
    }

    private static PlayerMapStore saveAndRead(PlayerMapStore store, File dir) throws Exception {
        File file = new File(dir, "saved.yml");
        String yaml = new MapStorage(dir).serialize(store);
        assertFalse(yaml.contains("!!binary"), yaml);
        assertTrue(yaml.startsWith("PlayerMapStore:\n  mapList:\n"), yaml);
        MapStorage.writeAtomic(file, yaml);
        return MapStorage.read(file, OWNER, "Map", null);
    }
}
