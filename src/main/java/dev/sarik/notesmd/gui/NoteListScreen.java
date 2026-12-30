package dev.sarik.notesmd.gui;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.FileVisitOption;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import dev.sarik.notesmd.NotesMd;
import dev.sarik.notesmd.config.NotesConfig;
import dev.sarik.notesmd.markdown.MdImages;
import dev.sarik.notesmd.note.Note;
import dev.sarik.notesmd.note.NoteIndex;
import dev.sarik.notesmd.note.NoteScope;
import dev.sarik.notesmd.note.Obsidian;
import dev.sarik.notesmd.util.NotesToast;
import dev.sarik.notesmd.util.StoragePaths;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.util.FormattedCharSequence;

/**
 * The notes Workspace: a searchable list of notes beside a reader for the selected one, as separate
 * panes floating over the world.
 */
public class NoteListScreen extends Screen {

	private static final int MARGIN = 12;
	private static final int TOP_Y = 10;
	private static final int TOP_HEIGHT = 20;
	private static final int PANE_Y = 38;
	private static final int PANE_GAP = 8;
	private static final int NARROW_WIDTH = 440;
	private static final int NARROW_SIDEBAR = 130;
	private static final int LIST_Y = PANE_Y + 48;
	private static final int ACTION_HEIGHT = 16;
	private static final int BANNER_HEIGHT = 22;
	private static final int DISK_CHECK_TICKS = 20;
	private static final int NEW_FOLDER_SIZE = 18;
	// How far the mouse moves with the button down before a click on a note becomes a drag
	private static final double DRAG_DISTANCE = 4.0;
	private static final int DRAG_PILL_WIDTH = 140;
	// As deep as the note list itself looks
	private static final int MAX_FOLDER_DEPTH = 16;

	private enum ScopeFilter {
		ALL, GLOBAL, WORLD
	}

	// Which folders are closed is remembered until the game closes, for one vault at a time
	private static final Set<String> collapsedFolders = new HashSet<>();
	private static String collapsedRoot;
	private static boolean collapsedInitialized;

	private final Screen parent;
	private final Deque<Note> backStack = new ArrayDeque<>();
	// Scroll positions of the notes in backStack
	private final Deque<Double> scrollStack = new ArrayDeque<>();

	// Kept here because every return to this screen rebuilds the widgets
	private List<Note> notes = List.of();
	private List<Note.FolderEntry> folders = List.of();
	private Note activeNote;
	// The note whose missing link is being written in the editor
	private Note linkOrigin;
	private String query = "";
	private ScopeFilter scopeFilter = ScopeFilter.ALL;
	private double listScroll;
	private double readerScroll;
	// Position in the list of the note just deleted, or -1
	private int deletedIndex = -1;
	// The folder that "+ New" writes into, or "" for the usual place
	private String selectedFolder = "";
	// The folder the list's cursor is on, or "" while it is on a note
	private String cursorFolder = "";
	private boolean revealSelection;
	private boolean vaultMissing;
	private boolean changedOnDisk;
	private boolean inVault;
	private int ticks;

	// The open actions of a folder, or null
	private GuiDraw.PopupMenu folderMenu;
	// The note or folder the mouse button went down on, dragged once the mouse has moved far enough
	private Note dragNote;
	private String dragFolder;
	private double dragStartX;
	private double dragStartY;
	private boolean dragging;
	// The folder the dragged item would land in, "" for the top, or null for nowhere
	private String dropTarget;

	private NoteTitleBox searchBox;
	private NoteListWidget list;
	private MarkdownView markdownView;
	private ScopeTab[] tabs;
	private FlatButton newButton;
	private NewFolderButton newFolderButton;
	private FlatButton backButton;
	private FlatButton pinButton;
	private FlatButton editButton;
	private FlatButton obsidianButton;
	private FlatButton copyButton;
	private FlatButton deleteButton;
	private FlatButton reloadButton;

	private int sidebarWidth;
	private int readerX;
	private int readerWidth;
	private int headerBottom;
	private int titleWidth;

	public NoteListScreen() {
		this(null);
	}

	public NoteListScreen(Screen parent) {
		super(Component.translatable("notes_md.selectNote"));
		this.parent = parent;
	}

	/** The note shown in the reader, or null. */
	public Note getSelectedNote() {
		return activeNote;
	}

	/** Shows {@code note} in the reader, such as the one the editor has just saved. */
	public void selectAndShow(Note note) {
		if (note == null) {
			return;
		}
		if (linkOrigin != null && !linkOrigin.equals(note)) {
			backStack.push(linkOrigin);
			scrollStack.push(readerScroll);
			readerScroll = 0.0;
		} else if (!note.equals(activeNote)) {
			backStack.clear();
			scrollStack.clear();
			readerScroll = 0.0;
		}
		linkOrigin = null;
		activeNote = note;
		NoteTreeModel.ancestorPaths(note.getRelativeFolder()).forEach(collapsedFolders::remove);
		followFolder(note);
		if (!matches(note)) {
			query = "";
			scopeFilter = ScopeFilter.ALL;
		}
		revealSelection = true;
		if (minecraft.gui.screen() == this) {
			rebuildWidgets();
		}
	}

	// Layout

	@Override
	protected void init() {
		linkOrigin = null;
		folderMenu = null;
		endDrag();
		sidebarWidth = width < NARROW_WIDTH ? NARROW_SIDEBAR : Math.min(200, Math.max(150, width / 3));
		readerX = MARGIN + sidebarWidth + PANE_GAP;
		readerWidth = width - readerX - MARGIN;

		int right = width - MARGIN;
		int closeWidth = TOP_HEIGHT;
		int settingsWidth = textWidth("notes_md.settings") + 14;
		int newWidth = textWidth("notes_md.newPlus") + 14;
		int closeX = right - closeWidth;
		int settingsX = closeX - 4 - settingsWidth;
		int newX = settingsX - 4 - newWidth;
		newButton = addButton(newX, TOP_Y, newWidth, TOP_HEIGHT, "notes_md.newPlus", this::newNote);
		addButton(settingsX, TOP_Y, settingsWidth, TOP_HEIGHT, "notes_md.settings",
				() -> minecraft.gui.setScreen(new NotesConfigScreen(this)));
		addButton(closeX, TOP_Y, closeWidth, TOP_HEIGHT, "notes_md.close", this::onClose);

		searchBox = addRenderableWidget(new NoteTitleBox(font, MARGIN + 7, PANE_Y + 7,
				sidebarWidth - 14 - NEW_FOLDER_SIZE - 3, 18, Component.translatable("notes_md.search")));
		searchBox.setHint(Component.translatable("notes_md.search").withColor(GuiDraw.TEXT_MUTED & 0xFFFFFF));
		searchBox.setValue(query);
		searchBox.setResponder(this::onSearch);
		newFolderButton = addRenderableWidget(new NewFolderButton(MARGIN + sidebarWidth - 7 - NEW_FOLDER_SIZE, PANE_Y + 7,
				() -> openNewFolder("")));

		loadNotes();
		addTabs();

		list = addRenderableWidget(new NoteListWidget(this, minecraft, MARGIN + 1, LIST_Y,
				sidebarWidth - 2, Math.max(28, height - MARGIN - 1 - LIST_Y)));

		backButton = addAction("notes_md.back", this::goBack);
		pinButton = addAction("notes_md.pin", this::togglePin);
		pinButton.setStyle(FlatButton.Style.ACCENT);
		editButton = addAction("notes_md.edit", this::editSelected);
		obsidianButton = addAction("notes_md.scope.obsidian", () -> activeNote.openInObsidian());
		obsidianButton.setTooltip(Tooltip.create(Component.translatable("notes_md.openInObsidian")));
		copyButton = addAction("notes_md.copy", this::copySelected);
		deleteButton = addAction("notes_md.delete", this::deleteSelected);
		deleteButton.setStyle(FlatButton.Style.DANGER);
		deleteButton.setFrameless(true);

		markdownView = addRenderableWidget(new MarkdownView(minecraft, this, readerX + 1, PANE_Y + 34,
				readerWidth - 2, Math.max(20, height - PANE_Y - MARGIN - 35)));
		markdownView.setDrawBackground(false);
		markdownView.setWikiLinkHandler(this::handleWikiLink);
		reloadButton = addButton(0, 0, textWidth("notes_md.reload") + 12, 18, "notes_md.reload", this::reload);

		syncActiveNote();
		collapseByDefault();
		updateNewTooltip();
		populateList(listScroll, revealSelection);
		revealSelection = false;
		showActiveNote();
		markdownView.setScrollAmount(readerScroll);
	}

	/** The box keeps the cursor out of the search field, so that the shortcut keys work at once. */
	@Override
	protected void setInitialFocus() {
	}

	private int textWidth(String key) {
		return font.width(Component.translatable(key));
	}

	private FlatButton addButton(int x, int y, int width, int height, String key, Runnable action) {
		return addRenderableWidget(new FlatButton(x, y, width, height, Component.translatable(key), button -> action.run()));
	}

	/** A button in the reader's header, placed by {@link #layoutReader()}. */
	private FlatButton addAction(String key, Runnable action) {
		FlatButton button = addButton(0, 0, 20, ACTION_HEIGHT, key, action);
		button.setStyle(FlatButton.Style.GHOST);
		return button;
	}

	private void addTabs() {
		String globalKey = NoteScope.isVaultActive() ? "notes_md.scope.obsidian" : "notes_md.scope.global";
		String[] keys = { "notes_md.scope.all", globalKey, "notes_md.scope.world" };
		int total = 0;
		for (String key : keys) {
			total += textWidth(key) + 2;
		}
		int gap = Math.max(2, Math.min(12, (sidebarWidth - 14 - total) / 2));
		int x = MARGIN + 7;
		tabs = new ScopeTab[keys.length];
		for (ScopeFilter filter : ScopeFilter.values()) {
			int i = filter.ordinal();
			int tabWidth = textWidth(keys[i]) + 2;
			tabs[i] = addRenderableWidget(new ScopeTab(x, PANE_Y + 30, tabWidth, Component.translatable(keys[i]),
					() -> selectScope(filter)));
			tabs[i].selected = filter == scopeFilter;
			x += tabWidth + gap;
		}
	}

	/** Places the header buttons, the banner and the text of the reader for the note now shown. */
	private void layoutReader() {
		boolean shown = activeNote != null;
		backButton.visible = shown && !backStack.isEmpty();
		pinButton.visible = shown;
		editButton.visible = shown;
		obsidianButton.visible = shown && inVault;
		copyButton.visible = shown;
		deleteButton.visible = shown;
		boolean pinned = shown && activeNote.isPinned();
		pinButton.setMessage(Component.translatable(pinned ? "notes_md.unpin" : "notes_md.pin"));
		pinButton.setHighlighted(pinned);

		List<FlatButton> actions = new ArrayList<>();
		int total = 0;
		for (FlatButton button : new FlatButton[] { backButton, pinButton, editButton, obsidianButton, copyButton, deleteButton }) {
			if (button.visible) {
				button.setWidth(font.width(button.getMessage()) + 10);
				total += button.getWidth() + 1;
				actions.add(button);
			}
		}

		int right = readerX + readerWidth - 5;
		if (total <= readerWidth - 110) {
			// Beside the title
			int x = right - total;
			titleWidth = x - readerX - 16;
			for (FlatButton button : actions) {
				button.setPosition(x, PANE_Y + 7);
				x += button.getWidth() + 1;
			}
			headerBottom = PANE_Y + 32;
		} else {
			// Below the title, on as many rows as it takes
			titleWidth = readerWidth - 20;
			int x = readerX + 5;
			int y = PANE_Y + 30;
			for (FlatButton button : actions) {
				if (x + button.getWidth() > right && x > readerX + 5) {
					x = readerX + 5;
					y += ACTION_HEIGHT + 1;
				}
				button.setPosition(x, y);
				x += button.getWidth() + 1;
			}
			headerBottom = shown ? y + ACTION_HEIGHT + 3 : PANE_Y + 32;
		}

		boolean banner = shown && changedOnDisk;
		reloadButton.visible = banner;
		reloadButton.active = banner;
		reloadButton.setPosition(readerX + readerWidth - 6 - reloadButton.getWidth(), headerBottom + 3);

		int textY = headerBottom + 1 + (banner ? BANNER_HEIGHT + 2 : 0);
		markdownView.visible = shown;
		markdownView.active = shown;
		markdownView.setRectangle(readerWidth - 2, Math.max(20, height - MARGIN - 1 - textY), readerX + 1, textY);
		markdownView.refreshScrollAmount();
	}

	// The list

	private void loadNotes() {
		vaultMissing = NoteScope.isVaultMissing();
		String root = String.valueOf(NoteScope.vaultRoot());
		if (!root.equals(collapsedRoot)) {
			collapsedRoot = root;
			collapsedFolders.clear();
			collapsedInitialized = false;
			selectedFolder = "";
			cursorFolder = "";
		}
		List<Note> loaded = new ArrayList<>(Note.listCurrentNotes());
		// Stable, so the rest stay newest first
		loaded.sort(Comparator.comparing((Note note) -> !note.isPinned()));
		notes = loaded;
		folders = Note.listCurrentFolders();
		// It may have been moved or deleted
		if (!selectedFolder.isEmpty() && notes.stream().noneMatch(note -> isInside(folderOf(note), selectedFolder))
				&& folders.stream().noneMatch(folder -> isInside(folder.relativePath(), selectedFolder))) {
			selectedFolder = "";
			cursorFolder = "";
			updateNewTooltip();
		}
	}

	private boolean matches(Note note) {
		boolean global = note.getScope() == NoteScope.GLOBAL;
		if (scopeFilter == ScopeFilter.GLOBAL && !global || scopeFilter == ScopeFilter.WORLD && global) {
			return false;
		}
		String needle = query.trim().toLowerCase(Locale.ROOT);
		if (needle.isEmpty()) {
			return true;
		}
		String folder = note.getRelativeFolder() == null ? "" : note.getRelativeFolder();
		return (folder + note.getTitle()).toLowerCase(Locale.ROOT).contains(needle);
	}

	private List<Note> visibleNotes() {
		return notes.stream().filter(this::matches).toList();
	}

	// The folder tree

	private static String folderOf(Note note) {
		return note == null ? "" : NoteTreeModel.normalizeFolder(note.getRelativeFolder());
	}

	private static boolean isInside(String folder, String ancestor) {
		return folder.equals(ancestor) || folder.startsWith(ancestor + "/");
	}

	private static List<NoteTreeModel.Item<Note>> items(List<Note> from) {
		return from.stream()
				.map(note -> new NoteTreeModel.Item<>(note.getRelativeFolder(), note.getTitle(), note.isPinned(),
						note.getLastModified(), note))
				.toList();
	}

	private List<NoteTreeModel.TreeRow<Note>> rows() {
		// Search results are never hidden in a closed folder
		return NoteTreeModel.build(items(visibleNotes()), visibleFolders(), collapsedFolders, !query.isBlank());
	}

	/** The folders to list even without a note in them: those of the chosen tab that match the search. */
	private Set<String> visibleFolders() {
		String needle = query.trim().toLowerCase(Locale.ROOT);
		Set<String> visible = new HashSet<>();
		for (Note.FolderEntry folder : folders) {
			boolean global = folder.scope() == NoteScope.GLOBAL;
			if (scopeFilter == ScopeFilter.GLOBAL && !global || scopeFilter == ScopeFilter.WORLD && global) {
				continue;
			}
			if (folder.relativePath().toLowerCase(Locale.ROOT).contains(needle)) {
				visible.add(folder.relativePath());
			}
		}
		return visible;
	}

	private Set<String> allFolderPaths() {
		Set<String> paths = new HashSet<>();
		folders.forEach(folder -> paths.add(folder.relativePath()));
		return paths;
	}

	/** The listed notes from top to bottom. */
	private List<Note> treeNotes() {
		List<Note> ordered = new ArrayList<>();
		for (NoteTreeModel.TreeRow<Note> row : rows()) {
			if (row instanceof NoteTreeModel.NoteRow<Note> line) {
				ordered.add(line.payload());
			}
		}
		return ordered;
	}

	private void populateList(double scroll, boolean reveal) {
		list.populate(rows(), activeNote, cursorFolder, scroll, reveal);
	}

	/** Closes the folders of a big workspace the first time it is shown. */
	private void collapseByDefault() {
		if (collapsedInitialized || notes.isEmpty() && folders.isEmpty()) {
			return;
		}
		collapsedInitialized = true;
		collapsedFolders.addAll(NoteTreeModel.computeDefaultCollapsed(items(notes), allFolderPaths(),
				folderOf(activeNote), folderOf(NotesMd.pinnedNote)));
	}

	/** The folder "+ New" writes into, or "". */
	String selectedFolder() {
		return selectedFolder;
	}

	/** The list's cursor is on a folder. */
	void onFolderSelected(String path) {
		selectedFolder = path;
		cursorFolder = path;
		updateNewTooltip();
	}

	/** A folder was clicked, or opened or closed with the keyboard. */
	void toggleFolder(String path) {
		onFolderSelected(path);
		// While searching every folder is open
		if (query.isBlank()) {
			if (!collapsedFolders.remove(path)) {
				collapsedFolders.add(path);
			}
			populateList(list.scrollAmount(), false);
		}
	}

	/** A note was chosen: "+ New" only stays with a folder while the note is directly in it. */
	private void followFolder(Note note) {
		cursorFolder = "";
		if (!selectedFolder.isEmpty() && !selectedFolder.equals(folderOf(note))) {
			selectedFolder = "";
			updateNewTooltip();
		}
	}

	/** Highlights a note opened from the reader, opening the folders it is in. */
	private void revealInList(Note note) {
		followFolder(note);
		boolean opened = false;
		for (String path : NoteTreeModel.ancestorPaths(note.getRelativeFolder())) {
			opened |= collapsedFolders.remove(path);
		}
		if (opened) {
			populateList(list.scrollAmount(), true);
		} else {
			list.highlight(note);
		}
	}

	private void newNote() {
		if (selectedFolder.isEmpty()) {
			minecraft.gui.setScreen(new NoteEditScreen(this, null));
		} else {
			minecraft.gui.setScreen(NoteEditScreen.forUnsavedNote(this,
					Note.forNewNoteInFolder(scopeForFolder(selectedFolder), selectedFolder)));
		}
	}

	/** The scope of a note made in a folder, following the chosen tab. */
	private NoteScope newNoteScope() {
		boolean global = scopeFilter == ScopeFilter.GLOBAL
				|| scopeFilter == ScopeFilter.ALL && NoteScope.isVaultActive();
		return global || !NoteScope.hasValidWorldScope() ? NoteScope.GLOBAL : NoteScope.currentWorldScope();
	}

	private void updateNewTooltip() {
		if (newFolderButton != null) {
			newFolderButton.setTooltip(Tooltip.create(Component.translatableWithFallback("notes_md.newFolder", "New folder")));
		}
		if (newButton != null) {
			newButton.setTooltip(selectedFolder.isEmpty() ? null : Tooltip.create(
					Component.translatableWithFallback("notes_md.newInFolder", "New note in %s", selectedFolder)));
		}
	}

	// Folders

	/** The scope a folder row stands for: that of the chosen tab, or wherever the folder is. */
	private NoteScope scopeForFolder(String path) {
		if (scopeFilter == ScopeFilter.GLOBAL) {
			return NoteScope.GLOBAL;
		}
		if (scopeFilter == ScopeFilter.WORLD) {
			return NoteScope.currentWorldScope();
		}
		NoteScope found = null;
		for (Note.FolderEntry folder : folders) {
			if (folder.relativePath().equals(path)) {
				if (folder.scope() == NoteScope.GLOBAL) {
					return NoteScope.GLOBAL;
				}
				found = folder.scope();
			}
		}
		return found != null ? found : newNoteScope();
	}

	/** The folder's name without the folders it is in. */
	private static String leafName(String path) {
		return path.substring(path.lastIndexOf('/') + 1);
	}

	/** The folder containing {@code path}, or "" for a top-level folder. */
	private static String parentFolder(String path) {
		int slash = path.lastIndexOf('/');
		return slash >= 0 ? path.substring(0, slash) : "";
	}

	/** Actions of a folder, opened with a right click. The rows carry no buttons of their own. */
	void openFolderMenu(String path, double x, double y) {
		List<GuiDraw.PopupMenu.Item> menu = new ArrayList<>();
		menu.add(menuItem("notes_md.folderNewNote", "New note", () -> {
			onFolderSelected(path);
			newNote();
		}));
		menu.add(menuItem("notes_md.folderNewSubfolder", "New folder", () -> openNewFolder(path)));
		menu.add(menuItem("notes_md.rename", "Rename", () -> openRenameFolder(path)));
		if (path.contains("/")) {
			menu.add(menuItem("notes_md.moveToRoot", "Move to root", () -> moveFolder(path, "")));
		}
		menu.add(menuItem("notes_md.delete", "Delete", () -> confirmDeleteFolder(path)));
		folderMenu = new GuiDraw.PopupMenu(font, menu, null, -1, (int) x, (int) y, 90, width, height);
	}

	private static GuiDraw.PopupMenu.Item menuItem(String key, String fallback, Runnable action) {
		return new GuiDraw.PopupMenu.Item(Component.translatableWithFallback(key, fallback).getString(), action);
	}

	private void openNewFolder(String parentFolder) {
		NoteScope scope = parentFolder.isEmpty() ? newNoteScope() : scopeForFolder(parentFolder);
		minecraft.gui.setScreen(FolderDialogScreen.create(this, scope, parentFolder, path -> {
			if (!Note.createFolder(scope, path)) {
				return false;
			}
			NoteTreeModel.ancestorPaths(path).forEach(collapsedFolders::remove);
			collapsedInitialized = true;
			selectedFolder = path;
			cursorFolder = path;
			// A search would hide the new folder
			query = "";
			revealSelection = true;
			return true;
		}));
	}

	private void openRenameFolder(String path) {
		NoteScope scope = scopeForFolder(path);
		minecraft.gui.setScreen(FolderDialogScreen.rename(this, scope, path, renamed -> renameFolder(scope, path, renamed)));
	}

	private boolean renameFolder(NoteScope scope, String path, String renamed) {
		File oldDirectory = NoteScope.folderInScope(scope, path);
		Path from = oldDirectory == null ? null : StoragePaths.canonicalize(oldDirectory.toPath());
		Path open = activeNote == null ? null : activeNote.getDiskPath();
		if (!Note.renameFolder(scope, path, renamed)) {
			return false;
		}
		File newDirectory = NoteScope.folderInScope(scope, renamed);
		// Not checked against the disk: after a change of case only, the old path still "exists" on some systems
		if (!path.equals(renamed) && from != null && newDirectory != null && open != null && open.startsWith(from)) {
			activeNote = Note.fromPath(newDirectory.toPath().resolve(from.relativize(open)));
		}
		List<String> closed = collapsedFolders.stream().filter(folder -> isInside(folder, path)).toList();
		for (String folder : closed) {
			collapsedFolders.remove(folder);
			collapsedFolders.add(renamed + folder.substring(path.length()));
		}
		if (!selectedFolder.isEmpty() && isInside(selectedFolder, path)) {
			selectedFolder = renamed + selectedFolder.substring(path.length());
		}
		if (!cursorFolder.isEmpty() && isInside(cursorFolder, path)) {
			cursorFolder = renamed + cursorFolder.substring(path.length());
		}
		// Notes to go back to may have moved with the folder
		backStack.clear();
		scrollStack.clear();
		return true;
	}

	private void confirmDeleteFolder(String path) {
		NoteScope scope = scopeForFolder(path);
		File directory = NoteScope.folderInScope(scope, path);
		// Note files and other files
		long[] found = new long[2];
		if (directory != null && directory.isDirectory()) {
			try {
				countFiles(directory.toPath(), found);
			} catch (IOException | UncheckedIOException e) {
				NotesMd.LOGGER.warn("Failed to look into folder {}", directory, e);
				NotesToast.readFailed(path);
				return;
			}
		}
		long noteFiles = found[0];
		long otherFiles = found[1];
		// Asked of the folder, since it may hold attachments only
		boolean trashed = scope == NoteScope.GLOBAL && directory != null
				&& Obsidian.keepsDeletedNotes(NoteScope.obsidianVaultFor(directory.toPath()));
		MutableComponent question;
		if (noteFiles == 0 && otherFiles == 0) {
			question = Component.translatableWithFallback("notes_md.confirmDeleteFolderEmpty", "Delete empty folder \"%s\"?", path);
		} else if (trashed) {
			question = Component.translatableWithFallback("notes_md.confirmTrashFolder",
					"Move %s note(s) in \"%s\" to the vault's trash and remove the folder?", noteFiles, path);
		} else {
			question = Component.translatableWithFallback("notes_md.confirmDeleteFolder", "Delete folder \"%s\" and %s note(s)?",
					path, noteFiles);
		}
		// Images and other attachments go with the folder, which the count of notes does not show
		if (otherFiles > 0) {
			question.append(" ").append(Component.translatableWithFallback("notes_md.confirmDeleteFolderOthers",
					"It also holds %s other file(s).", otherFiles));
		}
		minecraft.gui.setScreen(new ConfirmDialogScreen(this, Component.literal(leafName(path)), question, () -> {
			if (!Note.deleteFolder(scope, path)) {
				NotesToast.saveFailed(path);
				return;
			}
			if (!selectedFolder.isEmpty() && isInside(selectedFolder, path)) {
				selectedFolder = "";
				cursorFolder = "";
			}
			backStack.clear();
			scrollStack.clear();
		}));
	}

	private static void countFiles(Path directory, long[] found) throws IOException {
		Files.walkFileTree(directory, EnumSet.noneOf(FileVisitOption.class), MAX_FOLDER_DEPTH, new SimpleFileVisitor<>() {
			@Override
			public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
				if (Files.isRegularFile(file)) {
					found[StoragePaths.isNoteFileName(file.getFileName().toString()) ? 0 : 1]++;
				}
				return FileVisitResult.CONTINUE;
			}

			@Override
			public FileVisitResult visitFileFailed(Path file, IOException e) {
				NotesMd.LOGGER.warn("Failed to look into {}", file, e);
				// Counted, so that the folder is not called empty
				found[1]++;
				return FileVisitResult.CONTINUE;
			}

			@Override
			public FileVisitResult postVisitDirectory(Path dir, IOException e) {
				if (e != null) {
					return visitFileFailed(dir, e);
				}
				return FileVisitResult.CONTINUE;
			}
		});
	}

	// Dragging a note or folder onto a folder (or back to root)

	void startDrag(Note note, double x, double y) {
		if (note.getDiskPath() == null) {
			return;
		}
		dragNote = note;
		dragFolder = null;
		dragStartX = x;
		dragStartY = y;
		dragging = false;
	}

	void startFolderDrag(String folderPath, double x, double y) {
		if (folderPath == null || folderPath.isEmpty()) {
			return;
		}
		dragFolder = folderPath;
		dragNote = null;
		dragStartX = x;
		dragStartY = y;
		dragging = false;
	}

	private boolean hasDragCandidate() {
		return dragNote != null || dragFolder != null;
	}

	private void endDrag() {
		dragNote = null;
		dragFolder = null;
		dragging = false;
		dropTarget = null;
	}

	/** The folder under the dragged item, "" for the top of the tree, or null if it cannot drop here. */
	String dropTarget() {
		return dropTarget;
	}

	private boolean draggedItemIsNested() {
		if (dragNote != null) {
			return !folderOf(dragNote).isEmpty();
		}
		return dragFolder != null && dragFolder.contains("/");
	}

	private String dropTargetAt(double x, double y) {
		if (!dragging || !hasDragCandidate()) {
			return null;
		}
		boolean onHeader = x >= MARGIN && x < MARGIN + sidebarWidth && y >= PANE_Y && y < LIST_Y;
		if (dragNote != null) {
			String from = folderOf(dragNote);
			String hovered = list.folderAt(x, y);
			if (hovered != null) {
				return hovered.equals(from) ? null : hovered;
			}
			// The top of the sidebar takes a note out of its folder
			return onHeader && !from.isEmpty() ? "" : null;
		}
		String parent = parentFolder(dragFolder);
		String hovered = list.folderAt(x, y);
		if (hovered != null) {
			if (isInside(hovered, dragFolder) || hovered.equals(parent)) {
				return null;
			}
			return hovered;
		}
		return onHeader && !parent.isEmpty() ? "" : null;
	}

	private void moveNote(Note note, String folder) {
		boolean open = note.equals(activeNote);
		boolean pinned = note.isPinned();
		if (!note.moveToFolder(folder)) {
			NotesToast.saveFailed(note.getTitle());
			return;
		}
		if (open) {
			activeNote = pinned ? NotesMd.pinnedNote : note;
			selectedFolder = "";
			cursorFolder = "";
			updateNewTooltip();
		}
		NoteTreeModel.ancestorPaths(folder).forEach(collapsedFolders::remove);
		backStack.clear();
		scrollStack.clear();
		refreshFromWatcher();
	}

	private void moveFolder(String fromPath, String targetParent) {
		if (fromPath == null || fromPath.isEmpty()) {
			return;
		}
		if (!targetParent.isEmpty() && isInside(targetParent, fromPath)) {
			return;
		}
		String leaf = leafName(fromPath);
		String destPath = targetParent.isEmpty() ? leaf : targetParent + "/" + leaf;
		if (destPath.equals(fromPath)) {
			return;
		}
		NoteScope scope = scopeForFolder(fromPath);
		if (!renameFolder(scope, fromPath, destPath)) {
			NotesToast.saveFailed(leaf);
			return;
		}
		if (!targetParent.isEmpty()) {
			NoteTreeModel.ancestorPaths(targetParent).forEach(collapsedFolders::remove);
		}
		refreshFromWatcher();
	}

	// The list's events

	private void onSearch(String text) {
		if (text.equals(query)) {
			return;
		}
		query = text;
		populateList(0.0, false);
	}

	private void selectScope(ScopeFilter filter) {
		scopeFilter = filter;
		for (ScopeFilter each : ScopeFilter.values()) {
			tabs[each.ordinal()].selected = each == filter;
		}
		// The folder may hold nothing of this scope
		selectedFolder = "";
		cursorFolder = "";
		updateNewTooltip();
		populateList(0.0, false);
	}

	/** Reloads the list after files changed, keeping the selection and both scroll positions. */
	public void refreshFromWatcher() {
		if (list == null) {
			return;
		}
		Note before = activeNote;
		double listPosition = list.scrollAmount();
		double readerPosition = markdownView.scrollAmount();
		loadNotes();
		syncActiveNote();
		collapseByDefault();
		populateList(listPosition, false);
		if (activeNote != null && activeNote.equals(before)) {
			changedOnDisk = false;
			inVault = NoteScope.obsidianVaultFor(activeNote.getDiskPath()) != null;
			layoutReader();
			markdownView.reloadNotePreservingScroll(activeNote);
			markdownView.setScrollAmount(readerPosition);
		} else {
			showActiveNote();
		}
	}

	/**
	 * Points the reader at an up to date copy of its note, or at another one if it is gone. With no
	 * note yet, takes the first of the list, which is the pinned one if there is a pinned note.
	 */
	private void syncActiveNote() {
		if (activeNote != null) {
			Path path = activeNote.getDiskPath();
			if (path == null || Files.exists(path)) {
				activeNote = current(activeNote);
				deletedIndex = -1;
				return;
			}
			activeNote = null;
		}
		readerScroll = 0.0;
		// The neighbour of a deleted note, otherwise the pinned or newest one
		List<Note> ordered = deletedIndex >= 0 ? treeNotes() : visibleNotes();
		if (ordered.isEmpty()) {
			ordered = visibleNotes();
		}
		if (!ordered.isEmpty()) {
			activeNote = current(ordered.get(Math.max(0, Math.min(deletedIndex, ordered.size() - 1))));
		}
		deletedIndex = -1;
	}

	/**
	 * The object to use for a note: the pinned one for the pinned note, so that ticking a task here
	 * also shows on the HUD, otherwise the one just listed.
	 */
	private Note current(Note note) {
		Note best = note;
		for (Note listed : notes) {
			if (listed.equals(note)) {
				best = listed;
				break;
			}
		}
		if (best.isPinned()) {
			best = NotesMd.pinnedNote;
		}
		if (best.isChangedOnDisk()) {
			best.reloadFromDisk();
		}
		return best;
	}

	// The reader

	private void showActiveNote() {
		changedOnDisk = false;
		inVault = false;
		if (activeNote != null) {
			activeNote.ensureLoaded();
			if (activeNote.isLoadFailed()) {
				NotesToast.readFailed(activeNote.getTitle());
			}
			inVault = NoteScope.obsidianVaultFor(activeNote.getDiskPath()) != null;
		}
		layoutReader();
		if (activeNote != null) {
			markdownView.setNote(activeNote, true);
		}
	}

	/** A note was picked in the list. */
	void onRowSelected(Note note) {
		followFolder(note);
		if (note.equals(activeNote)) {
			return;
		}
		backStack.clear();
		scrollStack.clear();
		activeNote = current(note);
		showActiveNote();
	}

	/** Opens the selected note on its own, for a double click or Enter. */
	void viewSelected() {
		if (activeNote == null) {
			return;
		}
		activeNote.ensureLoaded();
		if (NotesConfig.useInGameViewer || !activeNote.tryOpenExternal()) {
			minecraft.gui.setScreen(new NoteViewScreen(this, activeNote));
		}
	}

	private void handleWikiLink(String target, String anchor, boolean isBlockAnchor) {
		if (activeNote == null) {
			return;
		}
		if ((target == null || target.isEmpty()) && anchor != null) {
			markdownView.scrollToAnchor(anchor, isBlockAnchor);
			return;
		}

		Path currentDir = activeNote.getCanonicalPath() != null ? activeNote.getCanonicalPath().getParent() : null;
		Path resolved = NoteIndex.INSTANCE.resolveNote(target, currentDir);
		if (resolved == null) {
			// Nothing is written unless the player saves the new note
			linkOrigin = activeNote;
			minecraft.gui.setScreen(NoteEditScreen.forUnsavedNote(this, Note.forMissingLink(target, activeNote)));
			return;
		}

		backStack.push(activeNote);
		scrollStack.push(markdownView.scrollAmount());
		activeNote = current(Note.fromPath(resolved));
		showActiveNote();
		revealInList(activeNote);
		if (anchor != null && !anchor.isEmpty()) {
			markdownView.scrollToAnchor(anchor, isBlockAnchor);
		}
	}

	private void goBack() {
		if (backStack.isEmpty()) {
			return;
		}
		activeNote = current(backStack.pop());
		double scroll = scrollStack.pop();
		showActiveNote();
		revealInList(activeNote);
		markdownView.setScrollAmount(scroll);
	}

	private void reload() {
		if (activeNote == null) {
			return;
		}
		activeNote.reloadFromDisk();
		changedOnDisk = false;
		layoutReader();
		markdownView.reloadNotePreservingScroll(activeNote);
	}

	private void editSelected() {
		if (activeNote == null) {
			return;
		}
		activeNote.ensureLoaded();
		if (NotesConfig.useInGameEditor || !activeNote.tryOpenExternal()) {
			minecraft.gui.setScreen(new NoteEditScreen(this, activeNote));
		}
	}

	private void togglePin() {
		if (activeNote == null) {
			return;
		}
		if (activeNote.isPinned()) {
			NotesMd.pinnedNote = null;
		} else {
			activeNote.ensureLoaded();
			NotesMd.pinnedNote = activeNote;
		}
		loadNotes();
		activeNote = current(activeNote);
		populateList(list.scrollAmount(), false);
		layoutReader();
		markdownView.reloadNotePreservingScroll(activeNote);
	}

	private void copySelected() {
		if (activeNote == null) {
			return;
		}
		activeNote.ensureLoaded();
		if (!activeNote.copy()) {
			NotesToast.saveFailed(activeNote.getTitle());
		}
		loadNotes();
		populateList(list.scrollAmount(), false);
	}

	private void deleteSelected() {
		if (activeNote == null) {
			return;
		}
		Note doomed = activeNote;
		minecraft.gui.setScreen(new ConfirmDialogScreen(this, Component.literal(doomed.getTitle()),
				ConfirmDialogScreen.deleteQuestion(doomed), () -> {
					int position = Math.max(0, treeNotes().indexOf(doomed));
					if (!doomed.delete()) {
						NotesToast.saveFailed(doomed.getTitle());
						return;
					}
					deletedIndex = position;
					// Back to where a link was followed from, otherwise the neighbour in the list
					activeNote = backStack.isEmpty() ? null : backStack.pop();
					readerScroll = scrollStack.isEmpty() ? 0.0 : scrollStack.pop();
				}));
	}

	// Events

	@Override
	public boolean keyPressed(KeyEvent event) {
		boolean escape = event.key() == InputConstants.KEY_ESCAPE;
		if (folderMenu != null) {
			folderMenu = null;
			if (escape) {
				return true;
			}
		}
		if (hasDragCandidate() && escape) {
			boolean wasDragging = dragging;
			endDrag();
			if (wasDragging) {
				return true;
			}
		}
		if (getFocused() != searchBox && !event.hasControlDownWithQuirk() && !event.hasAltDown()) {
			int key = event.shortcutKey();
			if (key == '/') {
				setFocused(searchBox);
				return true;
			}
			if (key == 'e' && activeNote != null) {
				editSelected();
				return true;
			}
			if (key == 'p' && activeNote != null) {
				togglePin();
				return true;
			}
		}
		return super.keyPressed(event);
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (folderMenu != null) {
			GuiDraw.PopupMenu menu = folderMenu;
			folderMenu = null;
			if (menu.contains(event.x(), event.y())) {
				if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
					menu.click(event.x(), event.y());
				}
				return true;
			}
		}
		// A click anywhere else leaves the search box, so that the shortcut keys work again
		if (getFocused() == searchBox && !searchBox.isMouseOver(event.x(), event.y())) {
			setFocused(null);
		}
		return super.mouseClicked(event, doubleClick);
	}

	@Override
	public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
		if (hasDragCandidate() && event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
			if (!dragging && Math.hypot(event.x() - dragStartX, event.y() - dragStartY) >= DRAG_DISTANCE) {
				dragging = true;
			}
			return true;
		}
		return super.mouseDragged(event, dx, dy);
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		boolean handled = super.mouseReleased(event);
		if (!hasDragCandidate() || event.button() != InputConstants.MOUSE_BUTTON_LEFT) {
			return handled;
		}
		Note note = dragNote;
		String folder = dragFolder;
		boolean wasDragging = dragging;
		String target = wasDragging ? dropTargetAt(event.x(), event.y()) : null;
		endDrag();
		if (wasDragging) {
			if (target != null) {
				if (note != null) {
					moveNote(note, target);
				} else if (folder != null) {
					moveFolder(folder, target);
				}
			}
		} else if (folder != null) {
			toggleFolder(folder);
		}
		return true;
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
		if (folderMenu != null) {
			// The row it belongs to would scroll away
			folderMenu = null;
		}
		return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
	}

	@Override
	public void tick() {
		if (++ticks % DISK_CHECK_TICKS == 0 && !changedOnDisk && activeNote != null && activeNote.isChangedOnDisk()) {
			changedOnDisk = true;
			layoutReader();
		}
	}

	@Override
	public void onClose() {
		minecraft.gui.setScreen(parent);
	}

	@Override
	public void removed() {
		super.removed();
		folderMenu = null;
		endDrag();
		if (markdownView != null) {
			readerScroll = markdownView.scrollAmount();
		}
		if (list != null) {
			listScroll = list.scrollAmount();
		}
		MdImages.INSTANCE.clearOnImageLoadedCallback();
		if (!NotesConfig.imagesInPinnedNote || NotesMd.pinnedNote == null) {
			MdImages.INSTANCE.releaseAll();
		}
	}

	// Drawing

	@Override
	public void extractBackground(GuiGraphicsExtractor gui, int mouseX, int mouseY, float partialTicks) {
		// No blur and no dimming over a world: the game stays visible between the panes
		if (minecraft.level == null) {
			super.extractBackground(gui, mouseX, mouseY, partialTicks);
		} else {
			minecraft.gui.hud.extractDeferredSubtitles();
		}
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor gui, int mouseX, int mouseY, float partialTicks) {
		extractNamePill(gui);
		int paneHeight = height - PANE_Y - MARGIN;
		GuiDraw.fillPanel(gui, MARGIN, PANE_Y, sidebarWidth, paneHeight);
		GuiDraw.drawHorizontalDivider(gui, MARGIN + 1, LIST_Y - 1, sidebarWidth - 2, GuiDraw.BORDER_SUBTLE);
		GuiDraw.fillPanel(gui, readerX, PANE_Y, readerWidth, paneHeight, GuiDraw.PANEL_BG_READER, GuiDraw.BORDER_SUBTLE);
		if (activeNote != null) {
			extractHeader(gui);
		}
		dropTarget = dropTargetAt(mouseX, mouseY);
		// Nothing under an open menu lights up
		boolean onMenu = folderMenu != null && folderMenu.contains(mouseX, mouseY);
		// Drawn before the widgets so that the Reload button ends up on top of the banner
		super.extractRenderState(gui, onMenu ? -1 : mouseX, onMenu ? -1 : mouseY, partialTicks);

		if (list.children().isEmpty()) {
			extractWrapped(gui, Component.translatable("notes_md.emptyList"), MARGIN, LIST_Y + 8, sidebarWidth);
		}
		if (activeNote == null) {
			extractWrapped(gui, Component.translatable("notes_md.noNoteSelected"), readerX, PANE_Y + 40, readerWidth);
		}
		if (vaultMissing) {
			// The strip of open world below the panes
			gui.centeredText(font, Component.translatable("notes_md.vaultMissing"), width / 2, height - 10, GuiDraw.TEXT_ERROR);
		}
		if (dragging && hasDragCandidate()) {
			extractDrag(gui, mouseX, mouseY);
		}
		if (folderMenu != null) {
			folderMenu.extract(gui, font, mouseX, mouseY);
		}
	}

	/** The label following the mouse, and the drop strip to pull a nested item back to root. */
	private void extractDrag(GuiGraphicsExtractor gui, int mouseX, int mouseY) {
		gui.nextStratum();
		if (draggedItemIsNested()) {
			boolean hoveringRoot = dropTarget != null && dropTarget.isEmpty();
			Component label = Component.translatableWithFallback("notes_md.moveToRoot", "Move to root");
			int x = MARGIN + 4;
			int y = PANE_Y + 29;
			int stripWidth = sidebarWidth - 8;
			// Solid, so that the tabs underneath do not show through
			GuiDraw.fillPanel(gui, x, y, stripWidth, 16,
					hoveringRoot ? 0xF0142434 : 0xE610161F,
					hoveringRoot ? GuiDraw.BORDER_FOCUS : GuiDraw.BORDER_HOVER);
			int textX = x + (stripWidth - font.width(label) - 12) / 2;
			GuiDraw.drawFolderIcon(gui, textX, y + 4, hoveringRoot ? GuiDraw.BORDER_FOCUS : GuiDraw.TEXT_MUTED);
			gui.text(font, label, textX + 12, y + 4, hoveringRoot ? GuiDraw.TEXT_PRIMARY : GuiDraw.TEXT_SECONDARY, true);
		}
		boolean isFolder = dragFolder != null;
		String rawLabel = isFolder ? leafName(dragFolder) : dragNote.getTitle();
		int iconSpace = isFolder ? 12 : 0;
		String title = GuiDraw.ellipsize(font, rawLabel, DRAG_PILL_WIDTH - 12 - iconSpace);
		int pillWidth = font.width(title) + 12 + iconSpace;
		int x = Math.min(mouseX + 10, width - pillWidth - 2);
		int y = Math.max(2, mouseY - 8);
		GuiDraw.fillPanel(gui, x, y, pillWidth, 16, GuiDraw.PANEL_BG_DARK, GuiDraw.BORDER_FOCUS);
		if (isFolder) {
			GuiDraw.drawFolderIcon(gui, x + 6, y + 4, GuiDraw.BORDER_FOCUS);
		}
		gui.text(font, title, x + 6 + iconSpace, y + 4, GuiDraw.TEXT_PRIMARY, true);
	}

	/** "Notes" and where they are kept, floating at the top left. */
	private void extractNamePill(GuiGraphicsExtractor gui) {
		Component name = Component.translatableWithFallback("notes_md.notes", "Notes");
		Path vault = NoteScope.vaultRoot();
		String place = vault != null && vault.getFileName() != null
				? vault.getFileName().toString()
				: Component.translatable("notes_md.scope.local").getString();
		int nameWidth = font.width(name);
		int room = newButton.getX() - 6 - MARGIN;
		int pillWidth = Math.min(room, nameWidth + font.width(place) + 26);
		GuiDraw.fillPanel(gui, MARGIN, TOP_Y, pillWidth, TOP_HEIGHT);
		gui.text(font, name, MARGIN + 8, TOP_Y + 6, GuiDraw.TEXT_PRIMARY, true);
		GuiDraw.drawEllipsizedText(gui, font, place, MARGIN + 18 + nameWidth, TOP_Y + 6,
				pillWidth - nameWidth - 26, GuiDraw.TEXT_MUTED, true);
	}

	private void extractHeader(GuiGraphicsExtractor gui) {
		GuiDraw.drawBoldText(gui, font, activeNote.getTitle(), readerX + 10, PANE_Y + 7, titleWidth, GuiDraw.TEXT_PRIMARY);
		GuiDraw.drawEllipsizedText(gui, font, location(activeNote), readerX + 10, PANE_Y + 19, titleWidth, GuiDraw.TEXT_MUTED, true);
		GuiDraw.drawHorizontalDivider(gui, readerX + 1, headerBottom, readerWidth - 2, GuiDraw.DIVIDER);
		if (changedOnDisk) {
			GuiDraw.fillPanel(gui, readerX + 3, headerBottom + 1, readerWidth - 6, BANNER_HEIGHT,
					GuiDraw.BANNER_WARN_BG, GuiDraw.BANNER_WARN_BORDER);
			GuiDraw.drawEllipsizedText(gui, font, Component.translatable("notes_md.changedOnDisk").getString(), readerX + 9,
					headerBottom + 8, reloadButton.getX() - readerX - 13, GuiDraw.BANNER_WARN_TEXT, true);
		}
	}

	private static String location(Note note) {
		String folder = note.getRelativeFolder() == null ? "" : note.getRelativeFolder();
		if (note.getScope() != NoteScope.GLOBAL) {
			folder = Component.translatable("notes_md.scope.world").getString() + "/" + folder;
		}
		return folder + note.getSaveFile().getName();
	}

	private void extractWrapped(GuiGraphicsExtractor gui, Component text, int x, int y, int areaWidth) {
		for (FormattedCharSequence line : font.split(text, areaWidth - 16)) {
			gui.centeredText(font, line, x + areaWidth / 2, y, GuiDraw.TEXT_SECONDARY);
			y += font.lineHeight + 2;
		}
	}

	/** An icon beside the search box. Its label is only for the narrator. */
	private static final class NewFolderButton extends FlatButton {

		NewFolderButton(int x, int y, Runnable action) {
			super(x, y, NEW_FOLDER_SIZE, NEW_FOLDER_SIZE,
					Component.translatableWithFallback("notes_md.newFolder", "New folder"), button -> action.run());
		}

		@Override
		public void extractContents(GuiGraphicsExtractor gui, int mouseX, int mouseY, float partialTicks) {
			GuiDraw.fillPanel(gui, getX(), getY(), getWidth(), getHeight(),
					isHovered ? GuiDraw.PANEL_BG_HOVER : GuiDraw.PANEL_BG_READER,
					isHovered ? GuiDraw.BORDER_HOVER : GuiDraw.BORDER_SUBTLE);
			GuiDraw.drawFolderPlus(gui, getX() + 4, getY() + 5, isHovered ? GuiDraw.TEXT_PRIMARY : GuiDraw.TEXT_SECONDARY);
			if (isFocused() && Minecraft.getInstance().getLastInputType().isKeyboard()) {
				GuiDraw.drawBorder(gui, getX(), getY(), getWidth(), getHeight(), GuiDraw.BORDER_FOCUS);
			}
		}

	}

	/** A text tab of the scope filter, underlined while chosen. */
	private static final class ScopeTab extends FlatButton {

		private boolean selected;

		ScopeTab(int x, int y, int width, Component label, Runnable action) {
			super(x, y, width, 17, label, button -> action.run());
		}

		@Override
		public void extractContents(GuiGraphicsExtractor gui, int mouseX, int mouseY, float partialTicks) {
			int color = selected || isHoveredOrFocused() ? GuiDraw.TEXT_PRIMARY : GuiDraw.TEXT_SECONDARY;
			gui.centeredText(Minecraft.getInstance().font, getMessage(), getX() + getWidth() / 2, getY() + 4, color);
			if (selected) {
				gui.fill(getX(), getBottom() - 2, getRight(), getBottom(), GuiDraw.BORDER_SELECTED);
			}
		}

	}

}
