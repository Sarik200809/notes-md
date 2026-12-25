package com.chaosthedude.notes.note;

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

	@Test
	void watcherDebouncesCoalescesAndSuppressesSelfWrites(@TempDir Path tmp) throws Exception {
		Path vault = tmp.resolve("vault");
		Path obsidianDir = vault.resolve(".obsidian");
		Path configDir = tmp.resolve("config");
		Path configFile = configDir.resolve("notes.json");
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
					"Editing notes.json must emit a config change event");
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
