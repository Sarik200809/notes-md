package com.chaosthedude.notes.config;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class NotesConfigMigrationTest {

	@Test
	void migratesLegacyConfigWithoutDeletingIt(@TempDir Path tmp) throws Exception {
		Path legacy = tmp.resolve("notes.json");
		Path current = tmp.resolve("notes_md.json");
		String json = "{\"dateFormat\":\"yyyy-MM-dd\",\"vaultPath\":\"/tmp/vault\",\"maxImageSize\":512,\"imagesInPinnedNote\":false}";
		Files.writeString(legacy, json, StandardCharsets.UTF_8);

		assertTrue(NotesConfig.migrateLegacyIfNeeded(current, legacy));
		assertTrue(Files.isRegularFile(current));
		assertTrue(Files.isRegularFile(legacy), "legacy config must be left untouched");
		assertEquals(json, Files.readString(current, StandardCharsets.UTF_8));
		assertEquals(json, Files.readString(legacy, StandardCharsets.UTF_8));
	}

	@Test
	void doesNotOverwriteExistingCurrentConfig(@TempDir Path tmp) throws Exception {
		Path legacy = tmp.resolve("notes.json");
		Path current = tmp.resolve("notes_md.json");
		Files.writeString(legacy, "{\"dateFormat\":\"legacy\"}", StandardCharsets.UTF_8);
		Files.writeString(current, "{\"dateFormat\":\"existing\"}", StandardCharsets.UTF_8);

		assertFalse(NotesConfig.migrateLegacyIfNeeded(current, legacy));
		assertEquals("{\"dateFormat\":\"existing\"}", Files.readString(current, StandardCharsets.UTF_8));
		assertEquals("{\"dateFormat\":\"legacy\"}", Files.readString(legacy, StandardCharsets.UTF_8));
	}

	@Test
	void noMigrationWhenLegacyMissingOrNotRegularFile(@TempDir Path tmp) throws Exception {
		Path legacy = tmp.resolve("notes.json");
		Path current = tmp.resolve("notes_md.json");

		assertFalse(NotesConfig.migrateLegacyIfNeeded(current, legacy));
		assertFalse(Files.exists(current));

		Files.createDirectory(legacy);
		assertFalse(NotesConfig.migrateLegacyIfNeeded(current, legacy));
		assertFalse(Files.exists(current));
	}

	@Test
	void noMigrationWhenPathsAreIdentical(@TempDir Path tmp) throws Exception {
		Path same = tmp.resolve("notes.json");
		String json = "{\"dateFormat\":\"same\"}";
		Files.writeString(same, json, StandardCharsets.UTF_8);

		assertFalse(NotesConfig.migrateLegacyIfNeeded(same, same));
		assertEquals(json, Files.readString(same, StandardCharsets.UTF_8));
	}

	@Test
	void resetDefaultsRestoresEveryField() {
		NotesConfig.dateFormat = "yyyy-MM-dd";
		NotesConfig.useInGameEditor = false;
		NotesConfig.useInGameViewer = false;
		NotesConfig.pinnedNotePosition = "top_left";
		NotesConfig.pinnedNoteX = 0.5;
		NotesConfig.pinnedNoteY = 0.5;
		NotesConfig.pinnedWidthScale = 0.7;
		NotesConfig.pinnedHeightScale = 0.8;
		NotesConfig.wrapNote = false;
		NotesConfig.vaultPath = "/tmp/vault";
		NotesConfig.attachmentsPath = "/tmp/attachments";
		NotesConfig.newNoteExtension = "txt";
		NotesConfig.renderMarkdown = false;
		NotesConfig.markdownInPinnedNote = false;
		NotesConfig.renderImages = false;
		NotesConfig.imagesInPinnedNote = false;
		NotesConfig.maxImageSize = 1024;
		NotesConfig.imageCacheMB = 64;
		NotesConfig.renderMermaid = false;
		NotesConfig.mermaidInPinnedNote = false;
		NotesConfig.frontmatterDisplay = "expanded";
		NotesConfig.watchFiles = false;

		try {
			NotesConfig.resetDefaults();

			assertEquals("M/d/yy h:mm a", NotesConfig.dateFormat);
			assertTrue(NotesConfig.useInGameEditor);
			assertTrue(NotesConfig.useInGameViewer);
			assertEquals("center_right", NotesConfig.pinnedNotePosition);
			assertEquals(-1.0, NotesConfig.pinnedNoteX, 1e-9);
			assertEquals(-1.0, NotesConfig.pinnedNoteY, 1e-9);
			assertEquals(0.2, NotesConfig.pinnedWidthScale, 1e-9);
			assertEquals(1.0, NotesConfig.pinnedHeightScale, 1e-9);
			assertTrue(NotesConfig.wrapNote);
			assertEquals("", NotesConfig.vaultPath);
			assertEquals("", NotesConfig.attachmentsPath);
			assertEquals("md", NotesConfig.newNoteExtension);
			assertTrue(NotesConfig.renderMarkdown);
			assertTrue(NotesConfig.markdownInPinnedNote);
			assertTrue(NotesConfig.renderImages);
			assertTrue(NotesConfig.imagesInPinnedNote);
			assertEquals(256, NotesConfig.maxImageSize);
			assertEquals(16, NotesConfig.imageCacheMB);
			assertTrue(NotesConfig.renderMermaid);
			assertTrue(NotesConfig.mermaidInPinnedNote);
			assertEquals("collapsed", NotesConfig.frontmatterDisplay);
			assertTrue(NotesConfig.watchFiles);
			assertEquals("md", NotesConfig.newNoteExtension.toLowerCase(Locale.ROOT));
		} finally {
			NotesConfig.resetDefaults();
		}
	}

}
