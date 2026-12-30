package dev.sarik.notesmd.note;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class NoteIndexAndWatcherTest {

	@Test
	void noteIndexBreaksTiesByShortestPathAndResolvesAttachments(@TempDir Path tmp) throws Exception {
		Path deep = tmp.resolve("Notes/minecraft/deep/Base.md");
		Path shallow = tmp.resolve("Base.md");
		Path img = tmp.resolve("assets/map.png");
		Files.createDirectories(deep.getParent());
		Files.createDirectories(img.getParent());
		Files.writeString(deep, "deep");
		Files.writeString(shallow, "shallow");
		Files.write(img, new byte[] { 1, 2, 3 });

		NoteIndex idx = new NoteIndex();
		idx.indexFile(deep, tmp);
		idx.indexFile(shallow, tmp);
		idx.indexFile(img, tmp);

		assertEquals(shallow.toAbsolutePath().normalize(), idx.resolveNote("base"));
		assertEquals(deep.toAbsolutePath().normalize(), idx.resolveNote("Notes/minecraft/deep/Base"));
		assertEquals(img.toAbsolutePath().normalize(), idx.resolveImage("map.png"));
		assertEquals(img.toAbsolutePath().normalize(), idx.resolveImage("map"));

		idx.removeFile(shallow);
		assertEquals(deep.toAbsolutePath().normalize(), idx.resolveNote("base"));
	}

	/** Obsidian writes links with %20 and friends when a name has spaces or symbols in it. */
	@Test
	void resolvesPercentEncodedWikilinks(@TempDir Path tmp) throws Exception {
		Path plan = tmp.resolve("Plan (draft) v2.md");
		Path cafe = tmp.resolve("Caf\u00e9.md");
		Path photo = tmp.resolve("Photo (1) cafe.png");
		Files.writeString(plan, "plan", StandardCharsets.UTF_8);
		Files.writeString(cafe, "cafe", StandardCharsets.UTF_8);
		Files.write(photo, new byte[] { 1 });

		NoteIndex idx = new NoteIndex();
		idx.indexFile(plan, tmp);
		idx.indexFile(cafe, tmp);
		idx.indexFile(photo, tmp);

		assertEquals(plan.toAbsolutePath().normalize(), idx.resolveNote("Plan%20%28draft%29%20v2"));
		assertEquals(cafe.toAbsolutePath().normalize(), idx.resolveNote("Caf%C3%A9"));
		assertEquals(photo.toAbsolutePath().normalize(), idx.resolveImage("Photo%20%281%29%20cafe.png"));
		assertEquals(cafe.toAbsolutePath().normalize(), idx.resolveNote("Caf\u00e9"), "plain, unencoded names still work");
	}

	@Test
	void markdownWinsOverTextWithTheSameNameAndTextTakesOverWhenMarkdownIsDeleted(@TempDir Path tmp) throws Exception {
		Path md = tmp.resolve("Twin.md");
		Path txt = tmp.resolve("Twin.txt");
		Files.writeString(md, "markdown twin");
		Files.writeString(txt, "text twin");

		NoteIndex textFirst = new NoteIndex();
		textFirst.indexFile(txt, tmp);
		textFirst.indexFile(md, tmp);
		assertEquals(md.toAbsolutePath().normalize(), textFirst.resolveNote("Twin"), "the .md file wins whatever the index order");

		NoteIndex markdownFirst = new NoteIndex();
		markdownFirst.indexFile(md, tmp);
		markdownFirst.indexFile(txt, tmp);
		assertEquals(md.toAbsolutePath().normalize(), markdownFirst.resolveNote("Twin"));

		markdownFirst.removeFile(md);
		assertEquals(txt.toAbsolutePath().normalize(), markdownFirst.resolveNote("Twin"), "with the .md gone, the .txt answers the link");
	}

	@Test
	void removeUnderDropsEveryNoteAndImageInADeletedFolder(@TempDir Path tmp) throws Exception {
		Path gone = tmp.resolve("Gone");
		Path inner = gone.resolve("Deep");
		Files.createDirectories(inner);
		Path a = gone.resolve("A.md");
		Path b = inner.resolve("B.md");
		Path pic = inner.resolve("pic.png");
		Path keep = tmp.resolve("Keep.md");
		Files.writeString(a, "a");
		Files.writeString(b, "b");
		Files.write(pic, new byte[] { 1 });
		Files.writeString(keep, "keep");

		NoteIndex idx = new NoteIndex();
		idx.indexFile(a, tmp);
		idx.indexFile(b, tmp);
		idx.indexFile(pic, tmp);
		idx.indexFile(keep, tmp);
		assertEquals(3, idx.noteCount());
		assertEquals(1, idx.imageCount());

		idx.removeUnder(gone);

		assertNull(idx.resolveNote("A"), "note directly in the deleted folder");
		assertNull(idx.resolveNote("B"), "note in a sub-folder of the deleted folder");
		assertNull(idx.resolveImage("pic.png"), "image in a sub-folder of the deleted folder");
		assertEquals(keep.toAbsolutePath().normalize(), idx.resolveNote("Keep"), "notes outside the folder stay");
		assertEquals(1, idx.noteCount());
		assertEquals(0, idx.imageCount());
	}

	@Test
	void watcherDebouncesCoalescesAndSuppressesSelfWrites(@TempDir Path tmp) throws Exception {
		Path vault = tmp.resolve("vault");
		Path obsidianDir = vault.resolve(".obsidian");
		Path configDir = tmp.resolve("config");
		Path configFile = configDir.resolve("notes_md.json");
		Files.createDirectories(obsidianDir);
		Files.createDirectories(configDir);
		Files.writeString(configFile, "{}", StandardCharsets.UTF_8);

		NotesWatcher watcher = new NotesWatcher(100L, msg -> {});
		watcher.start();
		try {
			watcher.updateRoots(vault, true, null, configFile);

			// 1. Burst of writes to one note should coalesce into 1 settled event
			Path note = vault.resolve("test.md");
			Files.writeString(note, "v1", StandardCharsets.UTF_8);
			Files.writeString(note, "v2", StandardCharsets.UTF_8);
			Files.writeString(note, "v3", StandardCharsets.UTF_8);

			// Also write inside .obsidian — must be ignored
			Files.writeString(obsidianDir.resolve("workspace.json"), "{}", StandardCharsets.UTF_8);

			List<NotesWatcher.FileChange> batch1 = waitForSettled(watcher, 2500);
			long noteEvents = batch1.stream().filter(c -> c.path().getFileName().toString().equals("test.md")).count();
			assertEquals(1, noteEvents, "Burst writes should coalesce into one event");
			assertTrue(batch1.stream().noneMatch(c -> c.path().toString().contains(".obsidian")));

			// 2. Self-write suppression
			Files.writeString(note, "self-saved", StandardCharsets.UTF_8);
			watcher.recordSelfWrite(note);
			Thread.sleep(350);
			NotesWatcher.DrainResult suppressed = watcher.drainSettled();
			assertTrue(suppressed.changes().stream().noneMatch(c -> c.path().getFileName().toString().equals("test.md")),
					"Self-write should be suppressed");

			// 3. Config file edit should emit isConfig = true
			Files.writeString(configFile, "{\"watchFiles\":true}", StandardCharsets.UTF_8);
			List<NotesWatcher.FileChange> cfgBatch = waitForSettled(watcher, 2500);
			assertTrue(cfgBatch.stream().anyMatch(NotesWatcher.FileChange::isConfig),
					"Editing notes_md.json must emit a config change event");
		} finally {
			watcher.stop();
		}
	}

	/** New folders made inside the attachments folder must be watched too, or images added there go unnoticed. */
	@Test
	void watcherFollowsNewFoldersInsideTheAttachmentsRoot(@TempDir Path tmp) throws Exception {
		Path vault = tmp.resolve("vault");
		Path attachments = vault.resolve("5.Attachments");
		Path configDir = tmp.resolve("config");
		Path configFile = configDir.resolve("notes_md.json");
		Files.createDirectories(vault.resolve(".obsidian"));
		Files.createDirectories(attachments);
		Files.createDirectories(configDir);
		Files.writeString(configFile, "{}", StandardCharsets.UTF_8);

		NotesWatcher watcher = new NotesWatcher(100L, msg -> {});
		watcher.start();
		try {
			watcher.updateRoots(vault, true, null, attachments, configFile);

			Path newFolder = attachments.resolve("2027/Minecraft");
			Files.createDirectories(newFolder);
			Thread.sleep(500); // give the watcher time to register the new folder
			watcher.drainSettled(); // flush directory-creation events before testing the image write

			Files.write(newFolder.resolve("map.png"), new byte[] { 1, 2, 3 });
			List<NotesWatcher.FileChange> batch = waitForSettled(watcher, 3000);
			assertTrue(batch.stream().anyMatch(c -> c.path().getFileName().toString().equals("map.png")),
					"an image added to a folder created after startup should be reported, got " + batch);
		} finally {
			watcher.stop();
		}
	}

	/** When vaultSubfolder scopes notes to one subfolder, attachmentsRoot must report images only, never private notes. */
	@Test
	void attachmentsOutsideSubfolderIgnoreNotesButReportImages(@TempDir Path tmp) throws Exception {
		Path vault = tmp.resolve("vault");
		Path subfolder = vault.resolve("Minecraft");
		Path attachments = vault.resolve("5.Attachments");
		Path configDir = tmp.resolve("config");
		Path configFile = configDir.resolve("notes_md.json");
		Files.createDirectories(vault.resolve(".obsidian"));
		Files.createDirectories(subfolder);
		Files.createDirectories(attachments);
		Files.createDirectories(configDir);
		Files.writeString(configFile, "{}", StandardCharsets.UTF_8);

		NotesWatcher watcher = new NotesWatcher(100L, msg -> {});
		watcher.start();
		try {
			watcher.updateRoots(subfolder, true, null, attachments, configFile);

			Files.writeString(attachments.resolve("PrivateDiary.md"), "secret", StandardCharsets.UTF_8);
			Files.write(attachments.resolve("diagram.png"), new byte[] { 1, 2, 3 });
			List<NotesWatcher.FileChange> batch = waitForSettled(watcher, 3000);

			assertTrue(batch.stream().anyMatch(c -> c.path().getFileName().toString().equals("diagram.png")),
					"image inside attachmentsRoot should be reported, got " + batch);
			assertTrue(batch.stream().noneMatch(c -> c.path().getFileName().toString().equals("PrivateDiary.md")),
					"markdown note outside vaultSubfolder must not leak from attachmentsRoot, got " + batch);
		} finally {
			watcher.stop();
		}
	}

	private static List<NotesWatcher.FileChange> waitForSettled(NotesWatcher watcher, long timeoutMs) throws InterruptedException {
		long deadline = System.currentTimeMillis() + timeoutMs;
		List<NotesWatcher.FileChange> collected = new ArrayList<>();
		while (System.currentTimeMillis() < deadline) {
			NotesWatcher.DrainResult r = watcher.drainSettled();
			if (!r.changes().isEmpty()) {
				collected.addAll(r.changes());
				return collected;
			}
			Thread.sleep(50);
		}
		return collected;
	}

}
