package com.chaosthedude.notes.compat;

import static org.junit.jupiter.api.Assertions.*;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.spongepowered.asm.mixin.MixinEnvironment;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/** Checks the files that ship inside the JAR. */
class ModResourcesTest {

	private static JsonObject modJson() throws Exception {
		try (Reader reader = Files.newBufferedReader(Path.of("src/main/resources/fabric.mod.json"), StandardCharsets.UTF_8)) {
			return JsonParser.parseReader(reader).getAsJsonObject();
		}
	}

	private static JsonObject lang(Path file) throws Exception {
		try (InputStream in = Files.newInputStream(file); Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
			return JsonParser.parseReader(reader).getAsJsonObject();
		}
	}

	@Test
	void everyMixinApplies() {
		MixinEnvironment.getCurrentEnvironment().audit();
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
	void refusesToRunNextToTheOriginalMod() throws Exception {
		JsonObject mod = modJson();
		assertTrue(mod.has("breaks") && mod.getAsJsonObject("breaks").has("notes"),
				"both mods draw a pinned note and open on the same key, so the loader should explain the conflict");
	}

	@Test
	void translationsOnlyUseKnownKeys() throws Exception {
		Path dir = Path.of("src/main/resources/assets/notes/lang");
		JsonObject english = lang(dir.resolve("en_us.json"));
		List<Path> files;
		try (Stream<Path> stream = Files.list(dir)) {
			files = stream.filter(p -> p.toString().endsWith(".json")).toList();
		}
		assertTrue(files.size() > 1);
		for (Path file : files) {
			for (String key : lang(file).keySet()) {
				assertTrue(!key.startsWith("notes.") || english.has(key), file.getFileName() + " has a key en_us.json does not: " + key);
			}
		}
	}

}
