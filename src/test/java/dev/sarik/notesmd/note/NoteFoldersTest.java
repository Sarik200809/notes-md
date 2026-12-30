package dev.sarik.notesmd.note;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Folder discovery/CRUD helpers, tested directly on a temp dir without Minecraft. */
class NoteFoldersTest {

	@TempDir
	Path temp;

	private Path tmp;

	@BeforeEach
	void useRealPath() throws Exception {
		tmp = temp.toRealPath();
	}

	private Path dir(String relative) throws Exception {
		return Files.createDirectories(tmp.resolve(relative));
	}

	private Path file(String relative, String content) throws Exception {
		Path parent = Files.createDirectories(tmp.resolve(relative).getParent());
		return Files.writeString(parent.resolve(tmp.resolve(relative).getFileName()), content);
	}

	@Test
	void validFolderPathsAreAccepted() {
		for (String path : List.of(
				"Farms",
				"Farms/Iron",
				"Iron Farms/Old ones",
				"Farms\\Iron",
				"/Farms//Iron/",
				"  Farms/Iron  ",
				"0. Inbox/New",
				"Farms/CONsole",
				"v1.2 notes")) {
			assertTrue(Note.isValidFolderPath(path), path);
		}
	}

	@Test
	void invalidFolderPathsAreRejected() {
		for (String path : List.of(
				"..",
				".",
				"Farms/../Iron",
				"Farms/./Iron",
				".obsidian",
				".trash",
				"Farms/.hidden",
				"Farms.",
				"Farms./Iron",
				"Farms /Iron",
				"Farms:Iron",
				"Farms*Iron",
				"Farms?Iron",
				"Farms\"Iron",
				"Farms<Iron",
				"Farms>Iron",
				"Farms|Iron",
				"CON",
				"con",
				"CON.txt",
				"NUL",
				"Farms/NUL",
				"COM1",
				"LPT9")) {
			assertFalse(Note.isValidFolderPath(path), path);
		}
		assertFalse(Note.isValidFolderPath(null));
		assertFalse(Note.isValidFolderPath(""));
		assertFalse(Note.isValidFolderPath("   "));
		assertFalse(Note.isValidFolderPath("/"));
		assertFalse(Note.isValidFolderPath("Fa\tarms"), "tab is a control char");
		assertFalse(Note.isValidFolderPath("Fa\u007Frms"), "DEL is a control char");
	}

	@Test
	void listsEmptyAndNestedFoldersSkippingHiddenOnes() throws Exception {
		dir("Farms/Iron");
		dir("Empty");
		file("Farms/Overview.md", "overview");
		dir(".obsidian/plugins");
		dir(".trash");
		dir("Farms/.hiddenInner");
		file("Root note.md", "root");

		assertEquals(List.of("Empty", "Farms", "Farms/Iron"), Note.listFoldersUnder(tmp));
		assertEquals(List.of(), Note.listFoldersUnder(tmp.resolve("does-not-exist")));
		assertEquals(List.of(), Note.listFoldersUnder(null));
	}

	@Test
	void createsFoldersUnderRootAndRejectsBadPaths() throws Exception {
		assertTrue(Note.createFolderUnder(tmp, "Farms/Iron"));
		assertTrue(Files.isDirectory(tmp.resolve("Farms/Iron")));
		assertTrue(Note.createFolderUnder(tmp, "Farms/Iron"), "creating an existing folder is fine");
		assertEquals(List.of("Farms", "Farms/Iron"), Note.listFoldersUnder(tmp));

		assertFalse(Note.createFolderUnder(tmp, ".obsidian"));
		assertFalse(Files.exists(tmp.resolve(".obsidian")));
		assertFalse(Note.createFolderUnder(tmp, "../outside"));
		assertFalse(Files.exists(tmp.resolve("../outside").normalize()));
		assertFalse(Note.createFolderUnder(tmp, "CON"));
		assertFalse(Note.createFolderUnder(tmp, null));
		assertFalse(Note.createFolderUnder(null, "Farms"));

		Files.writeString(tmp.resolve("Blocker"), "a file, not a folder");
		assertFalse(Note.createFolderUnder(tmp, "Blocker"));
	}

	@Test
	void renamesFoldersAndRejectsMovingIntoSelfOrOntoExisting() throws Exception {
		dir("Farms/Iron");
		file("Farms/Iron/Golems.md", "golems");

		assertTrue(Note.renameFolderUnder(tmp, "Farms", "Bases"));
		assertFalse(Files.exists(tmp.resolve("Farms")));
		assertEquals("golems", Files.readString(tmp.resolve("Bases/Iron/Golems.md")));

		// Renaming into a not-yet-existing parent creates it.
		assertTrue(Note.renameFolderUnder(tmp, "Bases/Iron", "Farms/Iron"));
		assertTrue(Files.isDirectory(tmp.resolve("Farms/Iron")));

		// Equal paths are a no-op success.
		assertTrue(Note.renameFolderUnder(tmp, "Farms", "Farms"));

		// Moving a folder into itself is rejected and changes nothing.
		assertFalse(Note.renameFolderUnder(tmp, "Farms", "Farms/Sub"));
		assertTrue(Files.isDirectory(tmp.resolve("Farms/Iron")));
		assertFalse(Files.exists(tmp.resolve("Farms/Sub")));

		// Colliding with an existing folder is rejected and changes nothing.
		dir("Other");
		assertFalse(Note.renameFolderUnder(tmp, "Farms", "Other"));
		assertTrue(Files.isDirectory(tmp.resolve("Farms")));
		assertTrue(Files.isDirectory(tmp.resolve("Other")));

		assertFalse(Note.renameFolderUnder(tmp, "Missing", "New"));
		assertFalse(Note.renameFolderUnder(tmp, "Farms", ".hidden"));
		assertFalse(Note.renameFolderUnder(tmp, "..", "New"));
		assertFalse(Note.renameFolderUnder(tmp, null, "New"));
		assertFalse(Note.renameFolderUnder(null, "Farms", "New"));
	}

	@Test
	void caseOnlyRenameWorks() throws Exception {
		dir("farms");
		assertTrue(Note.renameFolderUnder(tmp, "farms", "Farms"));
		assertTrue(Files.isDirectory(tmp.resolve("Farms")));
	}

	@Test
	void deletesFoldersPermanentlyWhenThereIsNoTrashVault() throws Exception {
		dir("Farms/Iron");
		file("Farms/Iron/Golems.md", "golems");
		file("Farms/Overview.md", "overview");
		dir("Keep");
		file("Keep/Stay.md", "stay");

		assertTrue(Note.deleteFolderUnder(tmp, "Farms", null));
		assertFalse(Files.exists(tmp.resolve("Farms")));
		assertEquals("stay", Files.readString(tmp.resolve("Keep/Stay.md")));

		// The root itself (and missing/invalid paths) can never be deleted this way.
		assertFalse(Note.deleteFolderUnder(tmp, "", null));
		assertFalse(Note.deleteFolderUnder(tmp, ".", null));
		assertFalse(Note.deleteFolderUnder(tmp, "Missing", null));
		assertFalse(Note.deleteFolderUnder(tmp, null, null));
		assertFalse(Note.deleteFolderUnder(null, "Keep", null));
		assertTrue(Files.isDirectory(tmp));

		// A regular file is not a folder.
		file("NotADir.md", "note");
		assertFalse(Note.deleteFolderUnder(tmp, "NotADir.md", null));
		assertTrue(Files.exists(tmp.resolve("NotADir.md")));
	}

	@Test
	void deletesFolderToObsidianTrashWhenVaultGiven() throws Exception {
		Path vault = dir("Vault");
		Files.createDirectories(vault.resolve(".obsidian"));
		Files.createDirectories(vault.resolve("Farms/Iron"));
		Files.writeString(vault.resolve("Farms/Iron/Same.md"), "iron");
		Files.writeString(vault.resolve("Farms/Same.md"), "top");

		assertTrue(Note.deleteFolderUnder(vault, "Farms", vault));
		assertFalse(Files.exists(vault.resolve("Farms")));
		assertTrue(Files.isDirectory(vault), "the vault root itself is never deleted");
		// Every file went to .trash; the duplicate name was uniquified by Obsidian.moveToTrash.
		List<String> trashed;
		try (var stream = Files.list(vault.resolve(".trash"))) {
			trashed = stream.map(p -> {
				try {
					return Files.readString(p);
				} catch (Exception e) {
					throw new IllegalStateException(e);
				}
			}).sorted().toList();
		}
		assertEquals(List.of("iron", "top"), trashed);
	}

}
