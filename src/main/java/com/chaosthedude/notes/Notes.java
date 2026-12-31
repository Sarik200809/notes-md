package com.chaosthedude.notes;

import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.chaosthedude.notes.config.NotesConfig;
import com.chaosthedude.notes.gui.EditNoteScreen;
import com.chaosthedude.notes.gui.NotesConfirmScreen;
import com.chaosthedude.notes.gui.PinnedNoteHud;
import com.chaosthedude.notes.gui.SelectNoteScreen;
import com.chaosthedude.notes.gui.ViewNoteScreen;
import com.chaosthedude.notes.markdown.MdImages;
import com.chaosthedude.notes.note.Note;
import com.chaosthedude.notes.note.NoteIndex;
import com.chaosthedude.notes.note.NotesWatcher;
import com.chaosthedude.notes.note.Scope;
import com.chaosthedude.notes.util.FileUtils;
import com.chaosthedude.notes.util.NotesToast;
import com.mojang.blaze3d.platform.InputConstants;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.GameShuttingDownEvent;
import com.chaosthedude.notes.gui.NotesConfigScreen;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

@Mod(value = Notes.MODID, dist = Dist.CLIENT)
public class Notes {

	private static boolean started;

	public static final String MODID = "notes_md";

	public static final Logger LOGGER = LogManager.getLogger(MODID);

	public static Note pinnedNote;

	private static KeyMapping openNotes;
	private static NotesWatcher watcher;
	private static String lastFolders = "";
	private static long lastImageLoadGeneration = -1L;

	public Notes(IEventBus modBus, ModContainer container) {
		container.registerExtensionPoint(IConfigScreenFactory.class, (mod, parent) -> new NotesConfigScreen(parent));
		NotesConfig.load();
		lastFolders = configuredFolders();

		openNotes = new KeyMapping("key.openNotes", InputConstants.KEY_N, "key.category.notes_md.keys");
		modBus.addListener((RegisterKeyMappingsEvent event) -> event.register(openNotes));

		PinnedNoteHud.register();

		watcher = new NotesWatcher(NotesWatcher.DEFAULT_DEBOUNCE_MS, LOGGER::warn);
		watcher.setFallbackActivePathsSupplier(Notes::collectActiveWatchedPaths);

		Runnable onStarted = () -> {
			Note.rebuildIndexOnly();
			syncWatcherState();
			if (NotesConfig.isFileBroken()) {
				NotesToast.configBroken();
			} else if (Scope.isVaultMissing()) {
				NotesToast.vaultMissing();
			}
		};

		NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingIn event) -> Minecraft.getInstance().execute(() -> {
			Note.rebuildIndexOnly();
			syncWatcherRoots();
		}));

		NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut event) -> Minecraft.getInstance().execute(() -> {
			if (pinnedNote != null && pinnedNote.getScope() != Scope.GLOBAL) {
				pinnedNote = null;
			}
			Note.rebuildIndexOnly();
			syncWatcherRoots();
		}));

		lastImageLoadGeneration = MdImages.INSTANCE.getLoadGeneration();
		NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post event) -> {
			Minecraft client = Minecraft.getInstance();
			if (!started) {
				started = true;
				onStarted.run();
			}
			while (openNotes.consumeClick()) {
				client.setScreen(new SelectNoteScreen(client.screen));
			}
			long imageLoadGeneration = MdImages.INSTANCE.getLoadGeneration();
			if (imageLoadGeneration != lastImageLoadGeneration) {
				lastImageLoadGeneration = imageLoadGeneration;
				if (pinnedNote != null) {
					// Images finish loading asynchronously; rebuild the HUD document so
					// placeholder boxes are replaced by the real image sizes.
					pinnedNote.invalidateRenderCaches();
				}
			}
			drainWatcherEvents(client);
		});

		NeoForge.EVENT_BUS.addListener((RenderGuiEvent.Post event) -> {
			Minecraft mc = Minecraft.getInstance();
			if (!mc.options.hideGui && (mc.screen == null || mc.screen instanceof ChatScreen)) {
				PinnedNoteHud.render(event.getGuiGraphics(), mc);
			}
		});

		NeoForge.EVENT_BUS.addListener((GameShuttingDownEvent event) -> {
			if (watcher != null) {
				watcher.stop();
			}
			MdImages.INSTANCE.releaseAll();
		});
	}

	public static void recordSelfWrite(Path path, long mtimeMillis, long size) {
		if (watcher != null && path != null) {
			watcher.recordSelfWrite(path, mtimeMillis, size);
		}
	}

	/**
	 * Brings everything in line with changed settings.
	 *
	 * @return true if the notes now come from other folders
	 */
	public static boolean applyConfigChange() {
		String folders = configuredFolders();
		boolean foldersChanged = !folders.equals(lastFolders);
		if (foldersChanged) {
			lastFolders = folders;
			Note.rebuildIndexOnly();
		}
		syncWatcherState();
		if (pinnedNote != null) {
			pinnedNote.invalidateRenderCaches();
		}
		return foldersChanged;
	}

	private static String configuredFolders() {
		return NotesConfig.vaultPath + "\n" + NotesConfig.attachmentsPath;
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
		File globalDir = Scope.GLOBAL.getCurrentSaveDirectory();
		Path globalRoot = globalDir != null ? globalDir.toPath() : null;
		boolean recursiveGlobal = Scope.isVault();

		Path scopeRoot = null;
		if (Scope.currentScopeIsValid()) {
			File sd = Scope.getCurrentScope().getCurrentSaveDirectory();
			if (sd != null) {
				scopeRoot = sd.toPath();
			}
		}

		watcher.updateRoots(globalRoot, recursiveGlobal, scopeRoot, Scope.getAttachmentsRoot(), NotesConfig.getFilePath());
	}

	private static Collection<Path> collectActiveWatchedPaths() {
		List<Path> paths = new ArrayList<>(3);
		if (pinnedNote != null && pinnedNote.getDiskPath() != null) {
			paths.add(pinnedNote.getDiskPath());
		}
		Minecraft mc = Minecraft.getInstance();
		if (mc != null) {
			Screen screen = mc.screen;
			if (screen instanceof ViewNoteScreen v && v.getNote() != null && v.getNote().getCanonicalPath() != null) {
				paths.add(v.getNote().getCanonicalPath());
			} else if (screen instanceof EditNoteScreen e && e.getNote() != null && e.getNote().getDiskPath() != null) {
				paths.add(e.getNote().getDiskPath());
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
		List<Path> createdNotes = new ArrayList<>();

		if (result.overflowed()) {
			Note.rebuildIndexOnly();
			needListRefresh = true;
			if (pinnedNote != null && !isBeingEdited(pinnedNote, client)) {
				pinnedNote.reloadFromDisk();
			}
			Screen screen = client.screen;
			if (screen instanceof ViewNoteScreen v) {
				v.onNoteChangedExternally();
			} else if (screen instanceof EditNoteScreen e) {
				e.notifyChangedOnDisk();
			}
		}

		Path globalRoot = Scope.GLOBAL.getCurrentSaveDirectory() != null
				? FileUtils.canonicalize(Scope.GLOBAL.getCurrentSaveDirectory().toPath())
				: null;
		Path scopeRoot = Scope.currentScopeIsValid() && Scope.getCurrentScope().getCurrentSaveDirectory() != null
				? FileUtils.canonicalize(Scope.getCurrentScope().getCurrentSaveDirectory().toPath())
				: null;
		Path attachmentsRoot = Scope.getAttachmentsRoot();

		for (NotesWatcher.FileChange change : result.changes()) {
			if (change.isConfig()) {
				configChanged = true;
				continue;
			}
			Path p = change.path();
			String name = p.getFileName() != null ? p.getFileName().toString() : "";

			if (FileUtils.isImageFileName(name)) {
				anyImageChanged = true;
				MdImages.INSTANCE.evict(p);
				if (change.kind() == NotesWatcher.EventKind.DELETE) {
					NoteIndex.INSTANCE.removeFile(p);
				} else {
					NoteIndex.INSTANCE.indexFile(p, resolveIndexRoot(p, globalRoot, scopeRoot, attachmentsRoot));
				}
				continue;
			}

			if (FileUtils.isNoteFileName(name)) {
				needListRefresh = true;
				if (change.kind() == NotesWatcher.EventKind.DELETE) {
					NoteIndex.INSTANCE.removeFile(p);
				} else {
					NoteIndex.INSTANCE.indexFile(p, resolveIndexRoot(p, globalRoot, scopeRoot, attachmentsRoot));
					if (change.kind() == NotesWatcher.EventKind.CREATE) {
						createdNotes.add(p);
					}
				}
			}
		}

		if (configChanged) {
			if (NotesConfig.reload()) {
				needListRefresh |= applyConfigChange();
				Screen screen = client.screen;
				if (screen instanceof ViewNoteScreen v) {
					v.onNoteChangedExternally();
				}
			} else if (NotesConfig.isFileBroken()) {
				NotesToast.configBroken();
			}
		}

		if (anyImageChanged && pinnedNote != null) {
			pinnedNote.invalidateRenderCaches();
		}

		// Handle pinned note, ViewNoteScreen, EditNoteScreen for note changes
		for (NotesWatcher.FileChange change : result.changes()) {
			if (change.isConfig()) {
				continue;
			}
			Path changedPath = FileUtils.canonicalize(change.path());
			String name = changedPath.getFileName() != null ? changedPath.getFileName().toString() : "";
			if (!FileUtils.isNoteFileName(name)) {
				continue;
			}

			// 1. Pinned note (the editor asks before replacing text that is being typed)
			if (pinnedNote != null && changedPath.equals(pinnedNote.getDiskPath()) && !isBeingEdited(pinnedNote, client)) {
				if (change.kind() == NotesWatcher.EventKind.DELETE) {
					Path renamed = findMatchingContentHash(pinnedNote.getContentHash(), createdNotes);
					if (renamed != null) {
						pinnedNote.repointPath(renamed);
					} else {
						pinnedNote = null;
					}
				} else {
					pinnedNote.reloadFromDisk();
				}
			}

			// 2. Open screens
			Screen screen = client.screen;
			if (screen instanceof ViewNoteScreen v && v.getNote() != null
					&& changedPath.equals(v.getNote().getCanonicalPath())) {
				if (change.kind() == NotesWatcher.EventKind.DELETE) {
					Path renamed = findMatchingContentHash(v.getNote().getContentHash(), createdNotes);
					if (renamed != null) {
						v.onNoteRenamedExternally(renamed);
					} else {
						v.onNoteDeletedExternally();
					}
				} else {
					v.onNoteChangedExternally();
				}
			} else if (screen instanceof EditNoteScreen e && e.getNote() != null
					&& changedPath.equals(e.getNote().getDiskPath())) {
				e.notifyChangedOnDisk();
			}
		}

		if (anyImageChanged && client.screen instanceof ViewNoteScreen v) {
			v.onNoteChangedExternally();
		}

		if (needListRefresh && client.screen instanceof SelectNoteScreen selectScreen) {
			selectScreen.refreshNotesPreservingScroll();
		}
	}

	private static boolean isBeingEdited(Note note, Minecraft client) {
		Screen screen = client.screen;
		return (screen instanceof EditNoteScreen e && e.getNote() == note)
				|| (screen instanceof NotesConfirmScreen c && c.getEditedNote() == note);
	}

	private static Path findMatchingContentHash(String expectedHash, List<Path> createdCandidates) {
		if (expectedHash == null || expectedHash.isEmpty() || createdCandidates.isEmpty()) {
			return null;
		}
		for (Path candidate : createdCandidates) {
			String h = Note.sha256File(candidate);
			if (expectedHash.equals(h)) {
				return candidate;
			}
		}
		return null;
	}

	private static Path resolveIndexRoot(Path file, Path globalRoot, Path scopeRoot, Path attachmentsRoot) {
		Path norm = FileUtils.canonicalize(file);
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
