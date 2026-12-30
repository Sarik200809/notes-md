package dev.sarik.notesmd;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import com.mojang.blaze3d.platform.InputConstants;

import dev.sarik.notesmd.config.NotesConfig;
import dev.sarik.notesmd.gui.NoteEditScreen;
import dev.sarik.notesmd.gui.NoteListScreen;
import dev.sarik.notesmd.gui.NoteViewScreen;
import dev.sarik.notesmd.gui.PinnedNoteHud;
import dev.sarik.notesmd.markdown.MdImages;
import dev.sarik.notesmd.note.Note;
import dev.sarik.notesmd.note.NoteIndex;
import dev.sarik.notesmd.note.NoteScope;
import dev.sarik.notesmd.note.NotesWatcher;
import dev.sarik.notesmd.util.NotesToast;
import dev.sarik.notesmd.util.StoragePaths;
import dev.sarik.notesmd.util.TextFiles;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.resources.Identifier;

/**
 * Client entrypoint for Notes MD: manages keybinds, file watcher lifecycle,
 * live vault hot-reload, config synchronization, and pinned HUD state.
 */
public final class NotesMd implements ClientModInitializer {

	public static final String MOD_ID = "notes_md";
	public static final Logger LOGGER = LogManager.getLogger(MOD_ID);

	public static volatile Note pinnedNote;

	private static KeyMapping openNotesKey;
	private static NotesWatcher watcher;
	private static String lastFolders = "";
	private static int lastMaxImageSize = NotesConfig.maxImageSize;
	private static int lastImageCacheMB = NotesConfig.imageCacheMB;
	private static long lastImageLoadGeneration = -1L;

	@Override
	public void onInitializeClient() {
		NotesConfig.load();
		lastFolders = configuredFolders();
		lastMaxImageSize = NotesConfig.maxImageSize;
		lastImageCacheMB = NotesConfig.imageCacheMB;

		KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath(MOD_ID, "keys"));
		openNotesKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
				"key.notes_md.open",
				InputConstants.KEY_N,
				category));

		PinnedNoteHud.register();

		watcher = new NotesWatcher(NotesWatcher.DEFAULT_DEBOUNCE_MS, LOGGER::warn);
		watcher.setFallbackActivePathsSupplier(NotesMd::collectActiveWatchedPaths);

		ClientLifecycleEvents.CLIENT_STARTED.register(client -> {
			Note.rebuildIndexOnly();
			syncWatcherState();
			notifyConfigOrVaultProblems();
		});

		ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> client.execute(() -> {
			Note.rebuildIndexOnly();
			syncWatcherRoots();
			notifyConfigOrVaultProblems();
		}));

		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(() -> {
			Note currentPinned = pinnedNote;
			if (currentPinned != null && (currentPinned.getScope() != NoteScope.GLOBAL || !isPinnedNoteValid(currentPinned))) {
				pinnedNote = null;
			}
			PinnedNoteHud.clearCachedState();
			Note.rebuildIndexOnly();
			syncWatcherRoots();
		}));

		lastImageLoadGeneration = MdImages.INSTANCE.getLoadGeneration();
		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			while (openNotesKey.consumeClick()) {
				openNotesScreen(client);
			}
			long imageLoadGen = MdImages.INSTANCE.getLoadGeneration();
			if (imageLoadGen != lastImageLoadGeneration) {
				lastImageLoadGeneration = imageLoadGen;
				Note currentPinned = pinnedNote;
				if (currentPinned != null) {
					currentPinned.invalidateRenderCaches();
				}
			}
			drainWatcherEvents(client);
		});

		ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
			if (watcher != null) {
				watcher.stop();
			}
			MdImages.INSTANCE.clearOnImageLoadedCallback();
			MdImages.INSTANCE.releaseAll();
		});
	}

	public static void openNotesScreen(Minecraft mc) {
		if (mc != null && mc.gui != null) {
			mc.gui.setScreen(new NoteListScreen(mc.gui.screen()));
		}
	}

	/** Cancels watch handles under {@code dir} before a rename/delete (Windows handle blocking). */
	public static void unregisterWatchedSubtree(Path dir) {
		if (watcher != null && dir != null) {
			watcher.unregisterSubtree(dir);
		}
	}

	public static void recordSelfWrite(Path path, long mtimeMillis, long size) {
		if (watcher != null && path != null) {
			watcher.recordSelfWrite(path, mtimeMillis, size);
		}
	}

	/**
	 * Applies updated {@link NotesConfig} values to the index, watcher, image cache, and pinned HUD.
	 *
	 * @return true if the configured vault or attachments directories changed
	 */
	public static boolean applyConfigChange() {
		String folders = configuredFolders();
		boolean foldersChanged = !folders.equals(lastFolders);
		lastFolders = folders;

		if (NotesConfig.maxImageSize != lastMaxImageSize) {
			lastMaxImageSize = NotesConfig.maxImageSize;
			lastImageCacheMB = NotesConfig.imageCacheMB;
			MdImages.INSTANCE.evictAll();
		} else if (NotesConfig.imageCacheMB != lastImageCacheMB) {
			lastImageCacheMB = NotesConfig.imageCacheMB;
			MdImages.INSTANCE.trimToBudget();
		}

		Note.rebuildIndexOnly();
		syncWatcherState();
		NotesConfig.bumpRevision();

		Note currentPinned = pinnedNote;
		if (currentPinned != null) {
			if (!isPinnedNoteValid(currentPinned)) {
				pinnedNote = null;
				PinnedNoteHud.clearCachedState();
			} else {
				currentPinned.invalidateRenderCaches();
			}
		}

		return foldersChanged;
	}

	public static void syncWatcherState() {
		if (watcher == null) {
			return;
		}
		if (NotesConfig.watchFiles) {
			if (!watcher.isRunning()) {
				watcher.start();
			}
			syncWatcherRoots();
		} else if (watcher.isRunning()) {
			watcher.stop();
		}
	}

	public static void syncWatcherRoots() {
		if (watcher == null || !watcher.isRunning()) {
			return;
		}
		File globalDir = NoteScope.GLOBAL.currentSaveDirectory();
		Path globalRoot = globalDir != null ? globalDir.toPath() : null;
		boolean recursiveGlobal = true;

		Path scopeRoot = null;
		if (NoteScope.hasValidWorldScope()) {
			File sd = NoteScope.currentWorldScope().currentSaveDirectory();
			if (sd != null) {
				scopeRoot = sd.toPath();
			}
		}

		watcher.updateRoots(globalRoot, recursiveGlobal, scopeRoot, NoteScope.attachmentsRoot(), NotesConfig.getFilePath());
	}

	/**
	 * Called after any note is saved. Invalidates render caches across the pinned HUD and open
	 * viewer/editor preview even if a different note was saved, keeping transcluded embeds fresh.
	 */
	public static void onNoteSaved(Note saved) {
		Note currentPinned = pinnedNote;
		if (currentPinned != null && saved != null && currentPinned != saved && currentPinned.equals(saved)) {
			currentPinned.reloadFromDisk();
		}
		Minecraft mc = Minecraft.getInstance();
		if (mc != null && mc.gui != null && saved != null) {
			Screen screen = mc.gui.screen();
			if (screen instanceof NoteViewScreen view && view.getNote() != null
					&& view.getNote() != saved && view.getNote().equals(saved)) {
				view.refreshFromDisk();
			}
		}
		invalidateActiveRenderCaches();
	}

	/**
	 * Called after any note is deleted. Unpins the note if it was pinned and invalidates embed
	 * caches on any open viewer/editor/HUD.
	 */
	public static void onNoteDeleted(Note deleted) {
		Note currentPinned = pinnedNote;
		if (currentPinned != null && currentPinned.equals(deleted)) {
			pinnedNote = null;
			PinnedNoteHud.clearCachedState();
		}
		invalidateActiveRenderCaches();
	}

	private static void invalidateActiveRenderCaches() {
		Note currentPinned = pinnedNote;
		if (currentPinned != null) {
			currentPinned.invalidateRenderCaches();
		}
		Minecraft mc = Minecraft.getInstance();
		if (mc == null || mc.gui == null) {
			return;
		}
		Screen screen = mc.gui.screen();
		if (screen instanceof NoteViewScreen view && view.getNote() != null) {
			view.getNote().invalidateRenderCaches();
		} else if (screen instanceof NoteEditScreen edit && edit.getNote() != null) {
			edit.getNote().invalidateRenderCaches();
		}
	}

	private static void notifyConfigOrVaultProblems() {
		if (NotesConfig.isFileBroken()) {
			NotesToast.configBroken();
		} else if (NoteScope.isVaultMissing()) {
			NotesToast.vaultMissing();
		}
	}

	private static boolean isPinnedNoteValid(Note note) {
		if (note == null || note.getScope() == null || !note.isValidScope()) {
			return false;
		}
		Path diskPath = note.getDiskPath();
		if (diskPath == null) {
			return true;
		}
		if (!Files.isRegularFile(diskPath)) {
			return false;
		}
		File scopeDir = note.getScope().currentSaveDirectory();
		if (scopeDir == null) {
			return false;
		}
		return StoragePaths.isUnder(diskPath, scopeDir.toPath());
	}

	private static String configuredFolders() {
		return NotesConfig.vaultPath + "\n" + NotesConfig.vaultSubfolder + "\n" + NotesConfig.attachmentsPath;
	}

	private static Collection<Path> collectActiveWatchedPaths() {
		List<Path> paths = new ArrayList<>(3);
		Note currentPinned = pinnedNote;
		if (currentPinned != null && currentPinned.getDiskPath() != null) {
			paths.add(currentPinned.getDiskPath());
		}
		Minecraft mc = Minecraft.getInstance();
		if (mc != null && mc.gui != null) {
			Screen screen = mc.gui.screen();
			if (screen instanceof NoteViewScreen view && view.getNote() != null && view.getNote().getCanonicalPath() != null) {
				paths.add(view.getNote().getCanonicalPath());
			} else if (screen instanceof NoteEditScreen edit && edit.getNote() != null && edit.getNote().getDiskPath() != null) {
				paths.add(edit.getNote().getDiskPath());
			} else if (screen instanceof NoteListScreen list && list.getSelectedNote() != null
					&& list.getSelectedNote().getDiskPath() != null) {
				paths.add(list.getSelectedNote().getDiskPath());
			}
		}
		return paths;
	}

	private static void drainWatcherEvents(Minecraft client) {
		if (watcher == null || !NotesConfig.watchFiles) {
			return;
		}
		NotesWatcher.DrainResult result = watcher.drainSettled();
		if (result.isEmpty()) {
			return;
		}

		boolean needListRefresh = false;
		boolean configChanged = false;
		boolean anyImageChanged = false;
		boolean anyNoteChanged = false;
		List<Path> createdNotes = new ArrayList<>();

		if (result.overflowed()) {
			Note.rebuildIndexOnly();
			needListRefresh = true;
			Note currentPinned = pinnedNote;
			if (currentPinned != null && !isBeingEdited(currentPinned, client)) {
				if (!isPinnedNoteValid(currentPinned)) {
					pinnedNote = null;
					PinnedNoteHud.clearCachedState();
				} else {
					currentPinned.reloadFromDisk();
				}
			}
			Screen screen = client.gui.screen();
			if (screen instanceof NoteViewScreen view) {
				view.refreshFromDisk();
			} else if (screen instanceof NoteEditScreen edit) {
				edit.markExternalConflict();
			}
		}

		Path globalRoot = NoteScope.GLOBAL.currentSaveDirectory() != null
				? StoragePaths.canonicalize(NoteScope.GLOBAL.currentSaveDirectory().toPath())
				: null;
		Path scopeRoot = NoteScope.hasValidWorldScope() && NoteScope.currentWorldScope().currentSaveDirectory() != null
				? StoragePaths.canonicalize(NoteScope.currentWorldScope().currentSaveDirectory().toPath())
				: null;
		Path attachmentsRoot = NoteScope.attachmentsRoot();
		// Directory deletions are deferred until createdNotes is fully populated (external rename).
		List<Path> pendingDirDeletions = new ArrayList<>();
		List<List<Path>> pendingRemovedNotes = new ArrayList<>();

		for (NotesWatcher.FileChange change : result.changes()) {
			if (change.isConfig()) {
				configChanged = true;
				continue;
			}
			Path p = StoragePaths.canonicalize(change.path());
			String name = p != null && p.getFileName() != null ? p.getFileName().toString() : "";

			if (StoragePaths.isImageFileName(name)) {
				anyImageChanged = true;
				MdImages.INSTANCE.evict(p);
				if (change.kind() == NotesWatcher.EventKind.DELETE) {
					NoteIndex.INSTANCE.removeFile(p);
				} else {
					NoteIndex.INSTANCE.indexFile(p, resolveIndexRoot(p, globalRoot, scopeRoot, attachmentsRoot));
				}
				continue;
			}

			boolean inNoteRoot = p != null
					&& ((globalRoot != null && p.startsWith(globalRoot))
							|| (scopeRoot != null && p.startsWith(scopeRoot)));

			if (StoragePaths.isNoteFileName(name) && inNoteRoot) {
				needListRefresh = true;
				anyNoteChanged = true;
				if (change.kind() == NotesWatcher.EventKind.DELETE) {
					NoteIndex.INSTANCE.removeFile(p);
				} else {
					NoteIndex.INSTANCE.indexFile(p, resolveIndexRoot(p, globalRoot, scopeRoot, attachmentsRoot));
					if (change.kind() == NotesWatcher.EventKind.CREATE) {
						createdNotes.add(p);
					}
				}
				continue;
			}

			if (StoragePaths.isNoteFileName(name)) {
				// Note-like file only under attachmentsRoot: never index/process as a note.
				continue;
			}

			// Directory deletion: prune all indexed children under that folder and unpin if affected
			if (change.kind() == NotesWatcher.EventKind.DELETE && p != null && NoteIndex.INSTANCE.hasEntriesUnder(p)) {
				List<Path> removedNotes = NoteIndex.INSTANCE.removeUnder(p);
				needListRefresh = true;
				anyNoteChanged = true;
				pendingDirDeletions.add(p);
				pendingRemovedNotes.add(removedNotes);
			} else if (p != null && !hasHiddenPathComponent(p, globalRoot, scopeRoot, attachmentsRoot)) {
				// An empty folder was created/deleted on disk: no indexed notes under it, but the
				// folder tree shown by NoteListScreen must still refresh live.
				if (change.kind() == NotesWatcher.EventKind.DELETE
						|| (change.kind() == NotesWatcher.EventKind.CREATE && Files.isDirectory(p))) {
					needListRefresh = true;
				}
			}
		}

		for (int i = 0; i < pendingDirDeletions.size(); i++) {
			handleDirectoryDeletion(pendingDirDeletions.get(i), pendingRemovedNotes.get(i), client, createdNotes);
		}

		if (configChanged) {
			if (NotesConfig.reload()) {
				needListRefresh |= applyConfigChange();
				Screen screen = client.gui.screen();
				if (screen instanceof NoteViewScreen view) {
					view.refreshFromDisk();
				}
			} else if (NotesConfig.isFileBroken()) {
				NotesToast.configBroken();
			}
		}

		boolean pinnedReloaded = false;
		boolean viewerRefreshed = false;

		for (NotesWatcher.FileChange change : result.changes()) {
			if (change.isConfig()) {
				continue;
			}
			Path changedPath = StoragePaths.canonicalize(change.path());
			String name = changedPath != null && changedPath.getFileName() != null ? changedPath.getFileName().toString() : "";
			if (!StoragePaths.isNoteFileName(name)) {
				continue;
			}
			boolean inNoteRoot2 = changedPath != null
					&& ((globalRoot != null && changedPath.startsWith(globalRoot))
							|| (scopeRoot != null && changedPath.startsWith(scopeRoot)));
			if (!inNoteRoot2) {
				continue;
			}

			Note currentPinned = pinnedNote;
			if (currentPinned != null && changedPath.equals(currentPinned.getDiskPath()) && !isBeingEdited(currentPinned, client)) {
				pinnedReloaded = true;
				if (change.kind() == NotesWatcher.EventKind.DELETE) {
					Path renamed = findMatchingContentHash(currentPinned.getContentHash(), createdNotes);
					if (renamed != null) {
						currentPinned.repointPath(renamed);
					} else {
						pinnedNote = null;
						PinnedNoteHud.clearCachedState();
					}
				} else {
					currentPinned.reloadFromDisk();
				}
			}

			Screen screen = client.gui.screen();
			if (screen instanceof NoteViewScreen view && view.getNote() != null
					&& changedPath.equals(view.getNote().getCanonicalPath())) {
				viewerRefreshed = true;
				if (change.kind() == NotesWatcher.EventKind.DELETE) {
					Path renamed = findMatchingContentHash(view.getNote().getContentHash(), createdNotes);
					if (renamed != null) {
						view.getNote().repointPath(renamed);
					}
				}
				view.refreshFromDisk();
			} else if (screen instanceof NoteEditScreen edit && edit.getNote() != null
					&& changedPath.equals(edit.getNote().getDiskPath())) {
				edit.markExternalConflict();
			}
		}

		// Invalidate render caches for transcluded embeds and changed images
		if (anyImageChanged || anyNoteChanged) {
			Note currentPinned = pinnedNote;
			if (currentPinned != null && !pinnedReloaded) {
				currentPinned.invalidateRenderCaches();
			}
			Screen screen = client.gui.screen();
			if (screen instanceof NoteViewScreen view && !viewerRefreshed) {
				if (view.getNote() != null) {
					view.getNote().invalidateRenderCaches();
				}
				view.refreshFromDisk();
			} else if (screen instanceof NoteEditScreen edit && edit.getNote() != null) {
				edit.getNote().invalidateRenderCaches();
			} else if (screen instanceof NoteListScreen list && list.getSelectedNote() != null) {
				// The Workspace's inline reader shows the selected note
				list.getSelectedNote().invalidateRenderCaches();
			}
		}

		// The Workspace's list and inline reader refresh together; images can change what the reader shows
		if ((needListRefresh || anyImageChanged) && client.gui.screen() instanceof NoteListScreen listScreen) {
			listScreen.refreshFromWatcher();
		}
	}

	/** True if any component of {@code p} relative to a known root (or of {@code p} itself) is a hidden/dot name. */
	private static boolean hasHiddenPathComponent(Path p, Path... roots) {
		if (p == null) {
			return true;
		}
		if (roots != null) {
			for (Path root : roots) {
				if (root != null && p.startsWith(root) && !p.equals(root)) {
					for (Path part : root.relativize(p)) {
						if (part.toString().startsWith(".")) {
							return true;
						}
					}
					return false;
				}
			}
		}
		for (Path part : p) {
			if (part.toString().startsWith(".")) {
				return true;
			}
		}
		return false;
	}

	private static void handleDirectoryDeletion(Path deletedDir, List<Path> removedNotes, Minecraft client,
			List<Path> createdNotes) {
		Note currentPinned = pinnedNote;
		if (currentPinned != null && !isBeingEdited(currentPinned, client)) {
			Path pinnedPath = currentPinned.getDiskPath();
			if (pinnedPath != null && (pinnedPath.startsWith(deletedDir) || removedNotes.contains(pinnedPath))) {
				Path renamed = findMatchingContentHash(currentPinned.getContentHash(), createdNotes);
				if (renamed != null) {
					currentPinned.repointPath(renamed);
				} else {
					pinnedNote = null;
					PinnedNoteHud.clearCachedState();
				}
			}
		}

		Screen screen = client.gui.screen();
		if (screen instanceof NoteViewScreen view && view.getNote() != null) {
			Path viewPath = view.getNote().getCanonicalPath();
			if (viewPath != null && (viewPath.startsWith(deletedDir) || removedNotes.contains(viewPath))) {
				Path renamed = findMatchingContentHash(view.getNote().getContentHash(), createdNotes);
				if (renamed != null) {
					view.getNote().repointPath(renamed);
				}
				view.refreshFromDisk();
			}
		} else if (screen instanceof NoteEditScreen edit && edit.getNote() != null) {
			Path editPath = edit.getNote().getDiskPath();
			if (editPath != null && (editPath.startsWith(deletedDir) || removedNotes.contains(editPath))) {
				edit.markExternalConflict();
			}
		}
	}

	private static boolean isBeingEdited(Note note, Minecraft client) {
		if (note == null || client == null || client.gui == null) {
			return false;
		}
		Screen screen = client.gui.screen();
		return screen instanceof NoteEditScreen edit && edit.getNote() != null && edit.getNote().equals(note);
	}

	/**
	 * Matches a renamed note by decoding candidate file text via {@link TextFiles#read(Path)}
	 * and comparing {@link Note#sha256Text(String)} against the expected hash (handles UTF-16/Latin-1/BOM).
	 */
	private static Path findMatchingContentHash(String expectedHash, List<Path> createdCandidates) {
		if (expectedHash == null || expectedHash.isEmpty() || createdCandidates.isEmpty()) {
			return null;
		}
		for (Path candidate : createdCandidates) {
			try {
				String decoded = TextFiles.read(candidate);
				if (expectedHash.equals(Note.sha256Text(decoded))) {
					return candidate;
				}
			} catch (IOException ignored) {
			}
		}
		return null;
	}

	private static Path resolveIndexRoot(Path file, Path globalRoot, Path scopeRoot, Path attachmentsRoot) {
		Path norm = StoragePaths.canonicalize(file);
		if (norm == null) {
			return null;
		}
		if (scopeRoot != null && norm.startsWith(scopeRoot)) {
			return scopeRoot;
		}
		if (globalRoot != null && norm.startsWith(globalRoot)) {
			return globalRoot;
		}
		if (attachmentsRoot != null && norm.startsWith(attachmentsRoot)) {
			return attachmentsRoot;
		}
		return norm.getParent();
	}

}
