package dev.sarik.notesmd.compat;

import static org.junit.jupiter.api.Assertions.*;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.spongepowered.asm.mixin.MixinEnvironment;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonReader;

/** Checks the files that ship inside the JAR. */
class ModResourcesTest {

	private static final Path RESOURCES = Path.of("src/main/resources");
	private static final Path LANG_DIR = RESOURCES.resolve("assets/notes_md/lang");
	private static final Path EN_US = LANG_DIR.resolve("en_us.json");

	private static JsonObject modJson() throws Exception {
		try (Reader reader = Files.newBufferedReader(RESOURCES.resolve("fabric.mod.json"), StandardCharsets.UTF_8)) {
			return JsonParser.parseReader(reader).getAsJsonObject();
		}
	}

	private static JsonObject lang(Path file) throws Exception {
		try (InputStream in = Files.newInputStream(file); Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
			return JsonParser.parseReader(reader).getAsJsonObject();
		}
	}

	/** Gson keeps only the last value of a repeated key, so the names are read one by one to find repeats. */
	private static Set<String> duplicateKeys(Path file) throws Exception {
		Set<String> seen = new HashSet<>();
		Set<String> duplicates = new TreeSet<>();
		try (JsonReader reader = new JsonReader(Files.newBufferedReader(file, StandardCharsets.UTF_8))) {
			reader.beginObject();
			while (reader.hasNext()) {
				String name = reader.nextName();
				if (!seen.add(name)) {
					duplicates.add(name);
				}
				reader.skipValue();
			}
			reader.endObject();
		}
		return duplicates;
	}

	@Test
	void everyMixinApplies() {
		MixinEnvironment.getCurrentEnvironment().audit();
	}

	@Test
	void modJsonDescribesThisMod() throws Exception {
		JsonObject mod = modJson();
		assertEquals("notes_md", mod.get("id").getAsString());
		assertEquals("LGPL-3.0-or-later", mod.get("license").getAsString());
		assertEquals("client", mod.get("environment").getAsString());
		assertTrue(mod.getAsJsonArray("authors").toString().contains("Sarik"));

		String icon = mod.get("icon").getAsString();
		assertEquals("assets/notes_md/icon.png", icon);
		assertTrue(Files.isRegularFile(RESOURCES.resolve(icon)), "icon missing from resources: " + icon);
	}

	@Test
	void everyMixinConfigAndAccessWidenerIsShipped() throws Exception {
		JsonObject mod = modJson();
		for (JsonElement mixins : mod.getAsJsonArray("mixins")) {
			assertTrue(Files.isRegularFile(RESOURCES.resolve(mixins.getAsString())), "missing mixin config " + mixins.getAsString());
		}
		String widener = mod.get("accessWidener").getAsString();
		assertEquals("notes_md.accesswidener", widener);
		assertTrue(Files.isRegularFile(RESOURCES.resolve(widener)), "missing access widener " + widener);
	}

	/** The original Notes mod ships notes.mixins.json; reusing that name crashes the game with a mixin error. */
	@Test
	void doesNotReuseTheOriginalModsFileNames() throws Exception {
		JsonObject mod = modJson();
		for (JsonElement mixins : mod.getAsJsonArray("mixins")) {
			assertNotEquals("notes.mixins.json", mixins.getAsString());
		}
		assertNotEquals("notes.accesswidener", mod.get("accessWidener").getAsString());
	}

	@Test
	void usesStandalonePackageAndLicense() throws Exception {
		JsonObject mod = modJson();
		assertEquals("notes_md", mod.get("id").getAsString());
		assertEquals("LGPL-3.0-or-later", mod.get("license").getAsString());
		JsonObject entrypoints = mod.getAsJsonObject("entrypoints");
		for (JsonElement ep : entrypoints.getAsJsonArray("client")) {
			assertTrue(ep.getAsString().startsWith("dev.sarik.notesmd."),
					"client entrypoint should live under dev.sarik.notesmd: " + ep);
		}
	}

	@Test
	void englishTranslationIsValidJsonWithoutDuplicateKeysOrBrokenCharacters() throws Exception {
		String raw = Files.readString(EN_US, StandardCharsets.UTF_8);
		assertFalse(raw.contains("\uFFFD"), "en_us.json contains U+FFFD replacement characters (a bad encoding)");

		JsonObject english = lang(EN_US);
		assertFalse(english.keySet().isEmpty());
		assertEquals(Set.of(), duplicateKeys(EN_US), "en_us.json has repeated keys");
	}

	@Test
	void englishTranslationHasEveryKeyTheModUses() throws Exception {
		JsonObject english = lang(EN_US);
		List<String> required = List.of(
				"notes_md.cancel", "notes_md.confirm", "notes_md.md.properties", "notes_md.md.toggleTask",
				"notes_md.md.createNote", "notes_md.md.imageNotFound", "notes_md.md.embedNotFound",
				"notes_md.md.imagePlaceholder", "notes_md.md.imageLoading", "notes_md.md.imageFailed",
				"notes_md.saveToObsidian", "notes_md.saveToObsidian.tooltip", "notes_md.global.tooltip",
				"notes_md.md.footnote", "key.category.notes_md.keys", "key.notes_md.open",
				"modmenu.summaryTranslation.notes_md", "modmenu.descriptionTranslation.notes_md",
				"notes_md.search", "notes_md.scope.all", "notes_md.scope.obsidian", "notes_md.scope.world",
				"notes_md.source", "notes_md.newPlus", "notes_md.insertCoords", "notes_md.insertChunk",
				"notes_md.insertBiome",
				"notes_md.newFolder", "notes_md.renameFolder", "notes_md.deleteFolder",
				"notes_md.moveToRoot", "notes_md.create", "notes_md.rename");
		for (String key : required) {
			assertTrue(english.has(key), "en_us.json is missing " + key);
		}
	}

	@Test
	void translationsOnlyUseKnownKeys() throws Exception {
		JsonObject english = lang(EN_US);
		List<Path> files;
		try (Stream<Path> stream = Files.list(LANG_DIR)) {
			files = stream.filter(p -> p.toString().endsWith(".json")).toList();
		}
		assertFalse(files.isEmpty());
		for (Path file : files) {
			assertEquals(Set.of(), duplicateKeys(file), file.getFileName() + " has repeated keys");
			for (String key : lang(file).keySet()) {
				assertTrue(!key.startsWith("notes_md.") || english.has(key), file.getFileName() + " has a key en_us.json does not: " + key);
			}
		}
	}

}
