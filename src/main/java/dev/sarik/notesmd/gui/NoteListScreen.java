package dev.sarik.notesmd.gui;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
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
import dev.sarik.notesmd.util.NotesToast;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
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

	private NoteTitleBox searchBox;
	private NoteListWidget list;
	private MarkdownView markdownView;
	private ScopeTab[] tabs;
	private FlatButton newButton;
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

		searchBox = addRenderableWidget(new NoteTitleBox(font, MARGIN + 7, PANE_Y + 7, sidebarWidth - 14, 18,
				Component.translatable("notes_md.search")));
		searchBox.setHint(Component.translatable("notes_md.search").withColor(GuiDraw.TEXT_MUTED & 0xFFFFFF));
		searchBox.setValue(query);
		searchBox.setResponder(this::onSearch);

		loadNotes();
		addTabs();

		list = addRenderableWidget(new NoteListWidget(this, minecraft, MARGIN + 1, LIST_Y,
				sidebarWidth - 2, Math.max(28, height - MARGIN - 1 - LIST_Y)));

		backButton = addAction("notes_md.back", this::goBack);
		pinButton = addAction("notes_md.pin", this::togglePin);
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
		pinButton.setMessage(Component.translatable(shown && activeNote.isPinned() ? "notes_md.unpin" : "notes_md.pin"));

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
		// Its last note may have been moved or deleted
		if (!selectedFolder.isEmpty() && notes.stream().noneMatch(note -> isInside(folderOf(note), selectedFolder))) {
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
		return NoteTreeModel.build(items(visibleNotes()), collapsedFolders, !query.isBlank());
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
		if (collapsedInitialized || notes.isEmpty()) {
			return;
		}
		collapsedInitialized = true;
		collapsedFolders.addAll(NoteTreeModel.computeDefaultCollapsed(items(notes), folderOf(activeNote),
				folderOf(NotesMd.pinnedNote)));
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
					Note.forNewNoteInFolder(newNoteScope(), selectedFolder)));
		}
	}

	/** The scope of a note made in a folder, following the chosen tab. */
	private NoteScope newNoteScope() {
		boolean global = scopeFilter == ScopeFilter.GLOBAL
				|| scopeFilter == ScopeFilter.ALL && NoteScope.isVaultActive();
		return global || !NoteScope.hasValidWorldScope() ? NoteScope.GLOBAL : NoteScope.currentWorldScope();
	}

	private void updateNewTooltip() {
		if (newButton != null) {
			newButton.setTooltip(selectedFolder.isEmpty() ? null : Tooltip.create(
					Component.translatableWithFallback("notes_md.newInFolder", "New note in %s", selectedFolder)));
		}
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
					deletedIndex = Math.max(0, treeNotes().indexOf(doomed));
					doomed.delete();
					// Back to where a link was followed from, otherwise the neighbour in the list
					activeNote = backStack.isEmpty() ? null : backStack.pop();
					readerScroll = scrollStack.isEmpty() ? 0.0 : scrollStack.pop();
				}));
	}

	// Events

	@Override
	public boolean keyPressed(KeyEvent event) {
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
		// A click anywhere else leaves the search box, so that the shortcut keys work again
		if (getFocused() == searchBox && !searchBox.isMouseOver(event.x(), event.y())) {
			setFocused(null);
		}
		return super.mouseClicked(event, doubleClick);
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
		// Drawn before the widgets so that the Reload button ends up on top of the banner
		super.extractRenderState(gui, mouseX, mouseY, partialTicks);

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
