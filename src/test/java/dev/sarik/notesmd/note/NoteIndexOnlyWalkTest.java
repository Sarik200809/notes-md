package dev.sarik.notesmd.note;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.sarik.notesmd.config.NotesConfig;

/**
 * Tests the index-only walk. {@link Note#rebuildIndexOnly()} fills {@link NoteIndex#INSTANCE} from paths
 * and file attributes only - it never constructs Note objects or reads file contents.
 */
class NoteIndexOnlyWalkTest {

	@BeforeEach
	void reset() {
		NotesConfig.resetDefaults();
	}

	@AfterEach
	void restore() {
		NotesConfig.resetDefaults();
	}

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

		NotesConfig.vaultPath = vault.toString();
		NotesConfig.attachmentsPath = attachments.toString();
		Note.rebuildIndexOnly();
		NoteIndex index = NoteIndex.INSTANCE;

		assertEquals(2, index.noteCount(), "nested notes indexed, dot-folder skipped, attachments notes ignored");
		assertEquals(2, index.imageCount(), "vault and attachment images indexed, dot-folder image skipped");
		assertEquals(nested.resolve("Deep.md").toAbsolutePath().normalize(), index.resolveNote("Projects/Sub/Deep"));
		assertEquals(nested.resolve("Deep.md").toAbsolutePath().normalize(), index.resolveNote("Deep.md"));
		assertNull(index.resolveNote("Hidden"), "dot-folder notes must not be indexed");
		assertEquals(nested.resolve("pic.png").toAbsolutePath().normalize(), index.resolveImage("pic.png"));
		assertEquals(attachments.resolve("map.jpg").toAbsolutePath().normalize(), index.resolveImage("map.jpg"));
		assertNull(index.resolveNote("ignored"), "attachments root is images-only");
	}

	@Test
	void nativeNonVaultGlobalAndWorldRootsIndexNestedFoldersRecursively(@TempDir Path tmp) throws Exception {
		Path worldRoot = tmp.resolve("local/Survival");
		Path worldNested = worldRoot.resolve("Nether/Hub");
		Path worldHidden = worldRoot.resolve(".hidden");
		Path globalRoot = tmp.resolve("global");
		Path globalNested = globalRoot.resolve("Farms");
		Path globalHidden = globalRoot.resolve(".trash");
		Files.createDirectories(worldNested);
		Files.createDirectories(worldHidden);
		Files.createDirectories(globalNested);
		Files.createDirectories(globalHidden);

		Files.writeString(worldRoot.resolve("Spawn.md"), "# Spawn");
		Files.writeString(worldNested.resolve("IceRoad.md"), "# IceRoad");
		Files.writeString(worldHidden.resolve("SecretWorld.md"), "# Hidden");
		Files.writeString(globalRoot.resolve("Todo.md"), "# Todo");
		Files.writeString(globalNested.resolve("Iron.md"), "# Iron");
		Files.writeString(globalHidden.resolve("Deleted.md"), "# Deleted");

		NoteIndex index = Note.buildIndexFromRoots(worldRoot, globalRoot, null, false);

		assertEquals(4, index.noteCount(), "nested notes in native world and global roots must be indexed while dot-folders are skipped");
		assertEquals(worldNested.resolve("IceRoad.md").toAbsolutePath().normalize(), index.resolveNote("Nether/Hub/IceRoad"));
		assertEquals(globalNested.resolve("Iron.md").toAbsolutePath().normalize(), index.resolveNote("Farms/Iron"));
		assertNull(index.resolveNote("SecretWorld"), "world dot-folder notes must not be indexed");
		assertNull(index.resolveNote("Deleted"), "global dot-folder notes must not be indexed");
	}

}
