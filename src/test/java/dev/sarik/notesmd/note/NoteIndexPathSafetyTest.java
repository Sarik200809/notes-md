package dev.sarik.notesmd.note;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class NoteIndexPathSafetyTest {

	@Test
	void blocksTraversalOutsideVaultRoot(@TempDir Path tmp) throws Exception {
		Path vault = tmp.resolve("vault");
		Path sub = vault.resolve("sub");
		Path outsideImage = tmp.resolve("secret.png");
		Path outsideNote = tmp.resolve("outside.md");
		Files.createDirectories(sub);
		Files.writeString(sub.resolve("Note.md"), "note");
		Files.writeString(outsideNote, "secret");
		Files.write(outsideImage, new byte[] { 1, 2, 3 });

		NoteIndex idx = new NoteIndex();
		idx.indexFile(sub.resolve("Note.md"), vault);

		assertNull(idx.resolveImage("../../secret.png", sub), "image traversal outside vault must be blocked");
		assertNull(idx.resolveNote("../../outside.md", sub), "note traversal outside vault must be blocked");
	}

	@Test
	void allowsParentTraversalWithinSameVaultRoot(@TempDir Path tmp) throws Exception {
		Path vault = tmp.resolve("vault");
		Path sub = vault.resolve("sub");
		Path attachments = vault.resolve("attachments");
		Path siblingNote = vault.resolve("other.md");
		Path attachmentImage = attachments.resolve("pic.png");
		Files.createDirectories(sub);
		Files.createDirectories(attachments);
		Files.writeString(sub.resolve("Note.md"), "note");
		Files.writeString(siblingNote, "other");
		Files.write(attachmentImage, new byte[] { 1, 2, 3 });

		NoteIndex idx = new NoteIndex();
		idx.indexFile(sub.resolve("Note.md"), vault);
		idx.indexFile(siblingNote, vault);
		idx.indexFile(attachmentImage, vault);

		assertEquals(attachmentImage.toAbsolutePath().normalize(),
				idx.resolveImage("../attachments/pic.png", sub));
		assertEquals(siblingNote.toAbsolutePath().normalize(),
				idx.resolveNote("../other.md", sub));
		assertEquals(sub.resolve("Note.md").toAbsolutePath().normalize(),
				idx.resolveNote("Note", sub));
	}

	@Test
	void rejectsAbsoluteAndWindowsDrivePaths(@TempDir Path tmp) throws Exception {
		Path vault = tmp.resolve("vault");
		Path sub = vault.resolve("sub");
		Path outsideImage = tmp.resolve("secret.png");
		Path outsideNote = tmp.resolve("outside.md");
		Files.createDirectories(sub);
		Files.writeString(sub.resolve("Note.md"), "note");
		Files.writeString(outsideNote, "secret");
		Files.write(outsideImage, new byte[] { 1 });

		NoteIndex idx = new NoteIndex();
		idx.indexFile(sub.resolve("Note.md"), vault);

		assertNull(idx.resolveImage(outsideImage.toAbsolutePath().toString(), sub));
		assertNull(idx.resolveNote(outsideNote.toAbsolutePath().toString(), sub));
		assertNull(idx.resolveImage("/etc/passwd", sub));
		assertNull(idx.resolveImage("C:\\Windows\\secret.png", sub));
		assertNull(idx.resolveImage("c:/Windows/secret.png", sub));
		assertNull(idx.resolveNote("\\\\server\\share\\note.md", sub));
	}

	@Test
	void blocksSymlinkEscapesOutsideRoot(@TempDir Path tmp) throws Exception {
		Path vault = tmp.resolve("vault");
		Path sub = vault.resolve("sub");
		Path outside = tmp.resolve("outside");
		Files.createDirectories(sub);
		Files.createDirectories(outside);
		Path outsideImage = outside.resolve("secret.png");
		Path outsideNote = outside.resolve("secret.md");
		Files.write(outsideImage, new byte[] { 1, 2, 3 });
		Files.writeString(outsideNote, "secret");
		Path linkImage = vault.resolve("escape.png");
		Path linkNote = vault.resolve("escape.md");
		Files.createSymbolicLink(linkImage, outsideImage);
		Files.createSymbolicLink(linkNote, outsideNote);
		Path realNote = vault.resolve("Real.md");
		Files.writeString(realNote, "real");

		NoteIndex idx = new NoteIndex();
		idx.indexFile(realNote, vault);
		idx.indexFile(linkImage, vault);
		idx.indexFile(linkNote, vault);

		assertNull(idx.resolveImage("escape.png", vault), "symlink escape via relative resolution must be blocked");
		assertNull(idx.resolveImage("escape.png"), "symlink escape via indexed lookup must be blocked");
		assertNull(idx.resolveNote("escape.md", vault), "note symlink escape via relative resolution must be blocked");
		assertNull(idx.resolveNote("escape"), "note symlink escape via basename lookup must be blocked");
		assertNull(idx.resolveNote("escape.md", sub), "note symlink escape via relative/basename lookup must be blocked");
	}

	@Test
	void confinesRelativeResolutionWhenNoteDirIsNotInAKnownRoot(@TempDir Path tmp) throws Exception {
		Path vault = tmp.resolve("vault");
		Path other = tmp.resolve("other");
		Files.createDirectories(vault);
		Files.createDirectories(other);
		Files.writeString(vault.resolve("Indexed.md"), "indexed");
		Path insideNote = other.resolve("inside.md");
		Path insideImage = other.resolve("inside.png");
		Files.writeString(insideNote, "inside");
		Files.write(insideImage, new byte[] { 1 });
		Files.writeString(tmp.resolve("escape.md"), "escape");
		Files.write(tmp.resolve("escape.png"), new byte[] { 1 });

		NoteIndex idx = new NoteIndex();
		idx.indexFile(vault.resolve("Indexed.md"), vault);

		assertEquals(insideImage.toAbsolutePath().normalize(), idx.resolveImage("inside.png", other));
		assertEquals(insideNote.toAbsolutePath().normalize(), idx.resolveNote("./inside.md", other));
		assertNull(idx.resolveImage("../escape.png", other), "must not escape an unindexed currentNoteDir");
		assertNull(idx.resolveNote("../escape.md", other), "must not escape an unindexed currentNoteDir");
	}

	@Test
	void allowsSymlinkWhoseTargetStaysInsideRoot(@TempDir Path tmp) throws Exception {
		Path vault = tmp.resolve("vault");
		Files.createDirectories(vault);
		Path realImage = vault.resolve("real.png");
		Path aliasImage = vault.resolve("alias.png");
		Files.write(realImage, new byte[] { 1, 2, 3 });
		Files.createSymbolicLink(aliasImage, realImage);

		NoteIndex idx = new NoteIndex();
		idx.indexFile(realImage, vault);
		idx.indexFile(aliasImage, vault);

		assertEquals(aliasImage.toAbsolutePath().normalize(), idx.resolveImage("alias.png", vault));
	}

	/** Windows refuses these names in any folder, with or without an extension, so a note called CON cannot be saved. */
	@Test
	void sanitizedNamesAvoidWindowsReservedDeviceNames() {
		for (String name : List.of("CON", "NUL", "COM1", "LPT9", "con", "Nul", "com1.txt", "LPT9.md", "aux", "PRN")) {
			String safe = Note.sanitizeFileName(name);
			assertFalse(isReservedWindowsName(safe), name + " became " + safe + ", which Windows cannot write");
		}
	}

	/** Windows silently drops trailing dots and spaces, so the file on disk would not match the note's name. */
	@Test
	void sanitizedNamesHaveNoTrailingDotsOrSpaces() {
		for (String name : List.of("Plan. ", "Plan...", "Plan   ", "Plan .")) {
			String safe = Note.sanitizeFileName(name);
			assertTrue(safe.startsWith("Plan"), name + " became " + safe);
			assertFalse(safe.endsWith(".") || safe.endsWith(" "), name + " became <" + safe + ">");
		}
	}

	private static boolean isReservedWindowsName(String name) {
		String base = name.contains(".") ? name.substring(0, name.indexOf('.')) : name;
		return base.toUpperCase(Locale.ROOT).matches("CON|PRN|AUX|NUL|COM[0-9]|LPT[0-9]");
	}

}
