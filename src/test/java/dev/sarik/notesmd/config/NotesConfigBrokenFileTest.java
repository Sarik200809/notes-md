package dev.sarik.notesmd.config;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** One typo in notes_md.json must not wipe the player's settings. */
class NotesConfigBrokenFileTest {

	private static final String BROKEN = "{\n  \"vaultPath\": \"/home/me/vault\"\n  \"maxImageSize\": 512\n}";

	@TempDir
	Path tmp;
	private Path config;

	@BeforeEach
	void useTempConfig() {
		config = tmp.resolve("notes_md.json");
		NotesConfig.resetDefaults();
	}

	@AfterEach
	void restore() {
		NotesConfig.resetDefaults();
	}

	private List<String> contentsOfAllFiles() throws Exception {
		try (Stream<Path> files = Files.list(tmp)) {
			return files.filter(Files::isRegularFile).map(p -> {
				try {
					return Files.readString(p, StandardCharsets.UTF_8);
				} catch (Exception e) {
					throw new RuntimeException(e);
				}
			}).toList();
		}
	}

	@Test
	void brokenFileKeepsDefaultsAndIsFlagged() throws Exception {
		Files.writeString(config, BROKEN);
		NotesConfig.loadFrom(config);
		assertTrue(NotesConfig.isFileBroken(), "a file that cannot be read must be flagged");
		assertEquals(256, NotesConfig.maxImageSize, "defaults are used while the file is broken");
	}

	@Test
	void brokenFileSurvivesLoading() throws Exception {
		Files.writeString(config, BROKEN);
		NotesConfig.loadFrom(config);
		assertTrue(contentsOfAllFiles().contains(BROKEN), "the broken file must still exist somewhere");
	}

	@Test
	void brokenFileSurvivesALaterSave() throws Exception {
		Files.writeString(config, BROKEN);
		NotesConfig.loadFrom(config);
		// Dragging the pinned note or pressing Save in the settings screen
		NotesConfig.saveTo(config);
		assertTrue(contentsOfAllFiles().contains(BROKEN), "the broken file must be backed up before it is replaced");
	}

	@Test
	void validFileIsLoadedAndCompleted() throws Exception {
		Files.writeString(config, "{\"maxImageSize\": 512}");
		NotesConfig.loadFrom(config);
		assertEquals(512, NotesConfig.maxImageSize);
		assertTrue(Files.readString(config).contains("\"vaultPath\""), "missing options are added to the file");
	}

}
