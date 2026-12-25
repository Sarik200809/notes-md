package com.chaosthedude.notes.note;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests the Minecraft-free index-only walk. {@link Note#buildIndexFromRoots} returns a
 * NoteIndex built from paths and attributes only - it never constructs Note objects or
 * reads file contents.
 */
class NoteIndexOnlyWalkTest {

	@Test
	void indexOnlyWalkHandlesNestedFoldersDotFoldersAndAttachments(@TempDir Path tmp) throws Exception {
		Path vault = tmp.resolve("vault");
		Path nested = vault.resolve("Projects/Sub");
		Path dotDir = vault.resolve(".obsidian");
		Path attachments = tmp.resolve("attachments");
		Files.createDirectories(nested);
		Files.createDirectories(dotDir);
		Files.createDirectories(attachments);

		Files.writeString(vault.resolve("Root.md"), "# Root");
		Files.writeString(nested.resolve("Deep.md"), "# Deep");
		Files.writeString(dotDir.resolve("Hidden.md"), "hidden");
		Files.write(dotDir.resolve("hidden.png"), new byte[] { 1 });
		Files.write(nested.resolve("pic.png"), new byte[] { 1, 2, 3 });
		Files.write(attachments.resolve("map.jpg"), new byte[] { 1, 2 });
		Files.writeString(attachments.resolve("ignored.md"), "notes are not indexed from the attachments root");

		NoteIndex index = Note.buildIndexFromRoots(null, vault, attachments, true);

		assertEquals(2, index.noteCount(), "nested notes indexed, dot-folder skipped, attachments notes ignored");
		assertEquals(2, index.imageCount(), "vault and attachment images indexed, dot-folder image skipped");
		assertEquals(nested.resolve("Deep.md"), index.resolveNote("Projects/Sub/Deep"));
		assertEquals(nested.resolve("Deep.md"), index.resolveNote("Deep.md"));
		assertNull(index.resolveNote("Hidden"), "dot-folder notes must not be indexed");
		assertEquals(nested.resolve("pic.png"), index.resolveImage("pic.png"));
		assertEquals(attachments.resolve("map.jpg"), index.resolveImage("map.jpg"));
		assertNull(index.resolveNote("ignored"), "attachments root is images-only");
	}

	@Test
	void indexOnlyWalkKeepsNonVaultGlobalRootFlat(@TempDir Path tmp) throws Exception {
		Path global = tmp.resolve("global");
		Path nested = global.resolve("nested");
		Files.createDirectories(nested);
		Files.writeString(global.resolve("Top.md"), "top");
		Files.writeString(nested.resolve("Inner.md"), "inner");
		Files.write(nested.resolve("inner.png"), new byte[] { 1 });

		NoteIndex index = Note.buildIndexFromRoots(null, global, null, false);

		assertEquals(1, index.noteCount());
		assertEquals(0, index.imageCount());
		assertEquals(global.resolve("Top.md"), index.resolveNote("top"));
		assertNull(index.resolveNote("inner"), "non-vault global root stays flat");
	}
}
