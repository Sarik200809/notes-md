package dev.sarik.notesmd.gui;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import dev.sarik.notesmd.NotesMd;
import dev.sarik.notesmd.markdown.MdImages;
import dev.sarik.notesmd.note.Note;
import dev.sarik.notesmd.note.NoteIndex;
import dev.sarik.notesmd.note.NoteScope;
import dev.sarik.notesmd.util.NotesToast;
import dev.sarik.notesmd.util.TextFiles;
import dev.sarik.notesmd.util.WorldTextUtils;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/**
 * Edits a note in the Live Preview editor. Everything typed stays in this screen until Save,
 * because the Note object is shared with the pinned note and the viewer.
 */
public class NoteEditScreen extends Screen {

	private static final int MARGIN = 12;
	private static final int TOP_Y = 10;
	private static final int TOP_HEIGHT = 20;
	private static final int TOOL_HEIGHT = 18;
	private static final int BODY_Y = 58;
	private static final int BANNER_HEIGHT = 24;
	private static final int PATH_MIN_WIDTH = 110;
	private static final int FOLDER_NAME_WIDTH = 115;
	private static final int DISK_CHECK_TICKS = 20;

	// Text that was not saved when its editor was closed from outside, such as by dying or
	// disconnecting. Kept until the game closes.
	private static final Map<String, RecoveryDraft> recoveryDrafts = new HashMap<>();

	/** @param loadedRawText the file's text that the draft was written over */
	private record RecoveryDraft(NoteEditScreen owner, String title, String body, NoteScope scope, String folder,
			String loadedRawText) {
	}

	/** What a file looked like when the player chose to keep their own text over it. */
	private record DiskState(long modified, long size) {
		private static final DiskState GONE = new DiskState(-1L, -1L);
	}

	private final Screen parent;
	private final Note note;
	private final boolean newNote;

	private String draftTitle;
	private String draftBody;
	private NoteScope draftScope;
	private String draftFolder;
	// Where the note goes in draftScope unless the player chooses another folder
	private String scopeFolder;
	private boolean folderChosen;
	private boolean folderInvalid;

	// What was loaded, to tell whether there is something to lose
	private String baseTitle;
	private String baseBody;
	private NoteScope baseScope;
	private String baseFolder;
	private String loadedRawText;
	private boolean baseCaptured;

	private boolean conflict;
	private boolean keptMine;
	// The version of the file that Keep mine accepted; only valid while keptMine
	private DiskState acceptedState;
	private String acceptedRawText;
	private boolean sourceMode;

	// Set once the text is saved or given up on, so that there is nothing to recover
	private boolean closedCleanly;
	private RecoveryDraft pendingRecovery;
	private boolean initialFocusSet;
	private boolean titleHadFocus;

	private NoteTitleBox titleBox;
	private FlatButton folderButton;
	// The open list of folders, or null
	private GuiDraw.PopupMenu folderMenu;
	private int ticks;
	// Kept across rebuilds, so that the cursor and undo history survive a dialog or a followed link
	private MarkdownEditor editor;
	private FlatButton scopeButton;
	private FlatButton sourceButton;
	private FlatButton saveButton;
	private FlatButton cancelButton;
	private FlatButton[] formatButtons;
	private FlatButton[] insertButtons;
	private FlatButton reloadButton;
	private FlatButton keepMineButton;

	private String saveAsText = "";
	private int pathY;
	private int pathX;
	private int pathRoom;
	private int bannerY;

	/**
	 * @param note the note to edit, an unsaved note prepared by the caller (such as the target of
	 *             a missing link), or null to start a new one
	 */
	public NoteEditScreen(Screen parent, Note note) {
		super(Component.translatable(note == null || note.getDiskPath() == null ? "notes_md.newNote" : "notes_md.editNote"));
		this.parent = parent;
		if (note == null) {
			NoteScope scope = NoteScope.isVaultActive() || !NoteScope.hasValidWorldScope()
					? NoteScope.GLOBAL
					: NoteScope.currentWorldScope();
			this.note = new Note("New Note", "", scope);
		} else {
			this.note = note;
			note.ensureLoaded();
			if (note.isLoadFailed()) {
				NotesToast.readFailed(note.getTitle());
			}
		}
		newNote = this.note.getDiskPath() == null;
		loadDrafts();
		pendingRecovery = takeRecoveryDraft();
	}

	/** New notes are told apart by the file they would become. */
	private String recoveryKey() {
		return newNote ? "__new__:" + note.getSaveFile().getAbsolutePath() : note.getDiskPath().toString();
	}

	private RecoveryDraft takeRecoveryDraft() {
		String key = recoveryKey();
		RecoveryDraft draft = recoveryDrafts.get(key);
		// An editor still underneath this one keeps its own text
		for (Screen screen = parent; draft != null && screen != null; screen = parentOf(screen)) {
			if (screen == draft.owner()) {
				return null;
			}
		}
		recoveryDrafts.remove(key);
		return draft;
	}

	private void forgetRecoveryDraft() {
		recoveryDrafts.values().removeIf(draft -> draft.owner() == this);
	}

	private static Screen parentOf(Screen screen) {
		if (screen instanceof NoteEditScreen edit) {
			return edit.parent;
		}
		return screen instanceof NoteViewScreen view ? view.getParent() : null;
	}

	/** True if this screen or one underneath it is an editor with text that is not saved. */
	static boolean hasUnsavedEditorInChain(Screen screen) {
		for (; screen != null; screen = parentOf(screen)) {
			if (screen instanceof NoteEditScreen edit && edit.hasUnsavedEdits()) {
				return true;
			}
		}
		return false;
	}

	public static NoteEditScreen forUnsavedNote(Screen parent, Note note) {
		return new NoteEditScreen(parent, note);
	}

	private void loadDrafts() {
		draftTitle = note.getTitle();
		draftBody = note.getFilteredText();
		draftScope = note.getScope();
		draftFolder = NoteTreeModel.normalizeFolder(note.getRelativeFolder());
		scopeFolder = draftFolder;
		folderChosen = false;
		loadedRawText = note.getRawText();
		baseCaptured = false;
	}

	public Note getNote() {
		return note;
	}

	/** The file changed while it was open here. The typed text is only replaced if the player asks. */
	public void markExternalConflict() {
		// The watcher can also report a write that this screen already loaded or was told to overwrite
		if (newNote || !changedUnderneath()) {
			return;
		}
		keptMine = false;
		if (!conflict) {
			conflict = true;
			layoutWidgets();
		}
	}

	/** True if the file holds something that saving would overwrite without the player knowing. */
	private boolean changedUnderneath() {
		if (!keptMine) {
			return note.isChangedOnDisk() || !loadedRawText.equals(note.getRawText());
		}
		DiskState now = diskState();
		if (now.equals(acceptedState)) {
			return false;
		}
		// Written again, but possibly with the same text
		if (!Objects.equals(acceptedRawText, readDisk())) {
			return true;
		}
		acceptedState = now;
		return false;
	}

	private DiskState diskState() {
		Path path = note.getDiskPath();
		if (path == null || !Files.isRegularFile(path)) {
			return DiskState.GONE;
		}
		try {
			return new DiskState(Files.getLastModifiedTime(path).toMillis(), Files.size(path));
		} catch (IOException e) {
			return DiskState.GONE;
		}
	}

	/** The file's text, or null if there is none to read. */
	private String readDisk() {
		Path path = note.getDiskPath();
		if (path == null || !Files.isRegularFile(path)) {
			return null;
		}
		try {
			return TextFiles.read(path);
		} catch (IOException e) {
			return null;
		}
	}

	// Layout

	@Override
	protected void init() {
		// Back on top, so this screen holds its own text again
		closedCleanly = false;
		forgetRecoveryDraft();

		// The title and the text come first: they are the first two children of this screen
		titleBox = addRenderableWidget(new NoteTitleBox(font, MARGIN, TOP_Y, width - MARGIN * 2, TOP_HEIGHT, title));

		if (editor == null) {
			editor = new MarkdownEditor(minecraft, font, MARGIN, BODY_Y, width - MARGIN * 2, Math.max(40, height - BODY_Y - 10));
			editor.setValue(draftBody);
			editor.setSourceMode(sourceMode);
			editor.setValueListener(text -> draftBody = text);
			editor.setWikiLinkClickHandler(this::handleWikiLink);
		} else {
			// The same editor, so that the cursor, scroll position and undo history survive a resize
			editor.setWidth(width - MARGIN * 2);
		}
		addRenderableWidget(editor);

		scopeButton = addButton(Component.translatable("notes_md.global"), this::toggleScope);
		sourceButton = addButton(Component.translatable("notes_md.source"), this::toggleSource);
		saveButton = addButton(Component.translatable("notes_md.save"), this::save);
		cancelButton = addButton(Component.translatable("notes_md.cancel"), this::onClose);

		formatButtons = new FlatButton[] {
				addTool("notes_md.formatBold", () -> editor.toggleBold()),
				addTool("notes_md.formatItalic", () -> editor.toggleItalic()),
				addTool("notes_md.formatCode", () -> editor.toggleInlineCode()),
				addTool("notes_md.formatTask", () -> editor.toggleTask()),
				addTool("notes_md.formatLink", () -> editor.insertWikiLink())
		};
		insertButtons = new FlatButton[] {
				addTool("notes_md.insertCoords", () -> insert(WorldTextUtils.formatCoordinates(minecraft))),
				addTool("notes_md.insertChunk", () -> insert(WorldTextUtils.formatChunk(minecraft))),
				addTool("notes_md.insertBiome", () -> insert(WorldTextUtils.formatBiome(minecraft)))
		};

		reloadButton = addButton(Component.translatable("notes_md.reload"), this::reload);
		keepMineButton = addButton(Component.translatable("notes_md.keepMine"), this::keepMine);

		// After the buttons, so that the title and the text stay the first two children
		folderButton = addRenderableWidget(new FlatButton(0, 0, TOOL_HEIGHT, TOOL_HEIGHT, Component.empty(),
				button -> openFolderMenu()));
		folderButton.setTakesFocus(false);
		folderMenu = null;

		titleBox.setValue(draftTitle);
		// The boxes may adjust what they are given, so compare against what they show
		draftTitle = titleBox.getValue();
		draftBody = editor.getValue();
		if (!baseCaptured) {
			baseCaptured = true;
			baseTitle = draftTitle;
			baseBody = draftBody;
			baseScope = draftScope;
			baseFolder = draftFolder;
			// After the base values, so that what is recovered counts as unsaved
			if (pendingRecovery != null) {
				restore(pendingRecovery);
				pendingRecovery = null;
			}
		}
		updateScopeButton();
		updateSourceButton();
		updateFolderButton();
		layoutWidgets();
		titleBox.setResponder(text -> {
			draftTitle = text;
			updateSaveAs();
		});
		updateSaveAs();
		updateInsertButtons();
		// The file may have changed while another screen was on top
		markExternalConflict();
	}

	private void restore(RecoveryDraft draft) {
		titleBox.setValue(draft.title());
		draftTitle = titleBox.getValue();
		editor.setValue(draft.body());
		draftBody = editor.getValue();
		draftScope = draft.scope();
		scopeFolder = defaultFolder();
		draftFolder = draft.folder();
		folderChosen = !draftFolder.equals(scopeFolder);
		// The file moved on since the text was written: ask before overwriting it
		conflict = !newNote && !draft.loadedRawText().equals(loadedRawText);
	}

	/** Runs again after every rebuild, where it gives the focus back to what had it. */
	@Override
	protected void setInitialFocus() {
		if (!initialFocusSet) {
			initialFocusSet = true;
			titleHadFocus = newNote;
		}
		setFocused(titleHadFocus ? titleBox : editor);
	}

	@Override
	public void setFocused(GuiEventListener focused) {
		super.setFocused(focused);
		if (focused != null && (focused == titleBox || focused == editor)) {
			titleHadFocus = focused == titleBox;
		}
	}

	private FlatButton addButton(Component label, Runnable action) {
		return addRenderableWidget(new FlatButton(0, 0, font.width(label) + 14, TOP_HEIGHT, label, button -> action.run()));
	}

	/** A toolbar button, which leaves the cursor in the text. */
	private FlatButton addTool(String key, Runnable action) {
		Component label = Component.translatable(key);
		FlatButton button = addRenderableWidget(new FlatButton(0, 0, Math.max(TOOL_HEIGHT, font.width(label) + 10), TOOL_HEIGHT,
				label, pressed -> {
					action.run();
					if (getFocused() != editor) {
						setFocused(editor);
					}
				}));
		button.setTakesFocus(false);
		return button;
	}

	private void layoutWidgets() {
		if (folderButton == null) {
			return;
		}

		FlatButton[] top = { scopeButton, sourceButton, saveButton, cancelButton };
		int total = -4;
		for (FlatButton button : top) {
			total += button.getWidth() + 4;
		}
		// The buttons move below the title when they would squeeze it
		int buttonY = TOP_Y;
		int titleWidth = width - MARGIN * 2 - total - 6;
		if (titleWidth < 100) {
			titleWidth = width - MARGIN * 2;
			buttonY += TOP_HEIGHT + 4;
		}
		titleBox.setRectangle(titleWidth, TOP_HEIGHT, MARGIN, TOP_Y);
		int x = width - MARGIN - total;
		for (FlatButton button : top) {
			button.setPosition(x, buttonY);
			x += button.getWidth() + 4;
		}

		int toolY = buttonY + TOP_HEIGHT + 5;
		x = MARGIN;
		for (FlatButton[] group : new FlatButton[][] { formatButtons, insertButtons }) {
			for (FlatButton button : group) {
				if (x + button.getWidth() > width - MARGIN) {
					x = MARGIN;
					toolY += TOOL_HEIGHT + 2;
				}
				button.setPosition(x, toolY);
				x += button.getWidth() + 2;
			}
			x += 6;
		}
		// The folder follows on the same row, and where the note is saved fills what is left
		if (x + folderButton.getWidth() > width - MARGIN) {
			x = MARGIN;
			toolY += TOOL_HEIGHT + 2;
		}
		folderButton.setPosition(x, toolY);
		pathX = x + folderButton.getWidth() + 6;
		pathY = toolY;
		pathRoom = width - MARGIN - pathX;

		bannerY = toolY + TOOL_HEIGHT + 5;
		reloadButton.visible = conflict;
		reloadButton.active = conflict;
		keepMineButton.visible = conflict;
		keepMineButton.active = conflict;
		int keepX = width - MARGIN - 2 - keepMineButton.getWidth();
		keepMineButton.setPosition(keepX, bannerY + 2);
		reloadButton.setPosition(keepX - 4 - reloadButton.getWidth(), bannerY + 2);

		int bodyY = conflict ? bannerY + BANNER_HEIGHT + 4 : bannerY;
		editor.setY(bodyY);
		editor.setHeight(Math.max(40, height - bodyY - 10));
		editor.refreshScrollAmount();
	}

	// Actions

	@Override
	public void tick() {
		updateInsertButtons();
		// Also works with live updates off
		if (++ticks % DISK_CHECK_TICKS == 0 && !conflict) {
			markExternalConflict();
		}
	}

	private void updateInsertButtons() {
		boolean canInsert = minecraft.player != null && minecraft.level != null;
		for (FlatButton button : insertButtons) {
			button.active = canInsert;
		}
	}

	private void insert(String text) {
		if (minecraft.player != null && minecraft.level != null) {
			editor.insertText(text);
		}
	}

	/** True once the folder differs from where saving would put the note anyway. */
	private boolean movesFolder() {
		return !draftFolder.equals(scopeFolder);
	}

	/** The folder a note goes to in the scope now chosen, if the player does not say. */
	private String defaultFolder() {
		// Back in its own scope the note stays where it is
		String folder = draftScope == note.getScope()
				? note.getRelativeFolder()
				: new Note("New Note", "", draftScope).getRelativeFolder();
		return NoteTreeModel.normalizeFolder(folder);
	}

	private void toggleScope() {
		if (draftScope != NoteScope.GLOBAL) {
			draftScope = NoteScope.GLOBAL;
		} else if (NoteScope.hasValidWorldScope()) {
			draftScope = NoteScope.currentWorldScope();
		}
		scopeFolder = defaultFolder();
		if (!folderChosen) {
			draftFolder = scopeFolder;
		}
		updateScopeButton();
		updateFolderButton();
		updateSaveAs();
		layoutWidgets();
	}

	private void updateScopeButton() {
		boolean global = draftScope == NoteScope.GLOBAL;
		boolean vaultActive = NoteScope.isVaultActive();
		String labelKey = vaultActive ? "notes_md.saveToObsidian" : "notes_md.global";
		String tooltipKey = vaultActive ? "notes_md.saveToObsidian.tooltip" : "notes_md.global.tooltip";
		MutableComponent state = Component.translatable(global ? "notes_md.on" : "notes_md.off")
				.withColor((global ? GuiDraw.TEXT_DONE : GuiDraw.TEXT_MUTED) & 0xFFFFFF);
		Component label = Component.translatable(labelKey).append(": ").append(state);
		scopeButton.setMessage(label);
		scopeButton.setWidth(font.width(label) + 14);
		scopeButton.setTooltip(Tooltip.create(Component.translatable(tooltipKey)));
		scopeButton.active = !global || NoteScope.hasValidWorldScope();
	}

	/** Names the chosen folder, shortened to its last part when the whole path is too long. */
	private void updateFolderButton() {
		String name = draftFolder;
		if (name.isEmpty()) {
			name = Component.translatableWithFallback("notes_md.folder.root", "Root").getString();
		} else if (font.width(name) > FOLDER_NAME_WIDTH) {
			name = GuiDraw.ellipsize(font, name.substring(name.lastIndexOf('/') + 1), FOLDER_NAME_WIDTH);
		}
		Component label = Component.translatableWithFallback("notes_md.folder", "Folder").append(": " + name);
		folderButton.setMessage(label);
		folderButton.setWidth(font.width(label) + 14);
	}

	private void openFolderMenu() {
		List<String> paths = new ArrayList<>(Note.listFoldersInScope(draftScope));
		// Such as the folder of a missing link, which saving creates
		if (!draftFolder.isEmpty() && !paths.contains(draftFolder)) {
			paths.add(draftFolder);
			paths.sort(String.CASE_INSENSITIVE_ORDER);
		}
		paths.add(0, "");
		List<GuiDraw.PopupMenu.Item> menu = new ArrayList<>();
		for (String path : paths) {
			String label = path.isEmpty() ? Component.translatableWithFallback("notes_md.folder.root", "Root").getString() : path;
			menu.add(new GuiDraw.PopupMenu.Item(label, () -> chooseFolder(path)));
		}
		GuiDraw.PopupMenu.Item create = new GuiDraw.PopupMenu.Item(
				"+ " + Component.translatableWithFallback("notes_md.newFolder", "New folder").getString(), this::createFolder);
		folderMenu = new GuiDraw.PopupMenu(font, menu, create, paths.indexOf(draftFolder), folderButton.getX(),
				folderButton.getY() + folderButton.getHeight() + 2, folderButton.getWidth(), width, height);
	}

	private void chooseFolder(String path) {
		draftFolder = path;
		folderChosen = !draftFolder.equals(scopeFolder);
		updateFolderButton();
		updateSaveAs();
		layoutWidgets();
	}

	private void createFolder() {
		NoteScope scope = draftScope;
		minecraft.gui.setScreen(FolderDialogScreen.create(this, scope, "", path -> {
			if (!Note.createFolder(scope, path)) {
				return false;
			}
			draftFolder = path;
			folderChosen = true;
			return true;
		}));
	}

	private void toggleSource() {
		sourceMode = !sourceMode;
		editor.setSourceMode(sourceMode);
		updateSourceButton();
		setFocused(editor);
	}

	private void updateSourceButton() {
		sourceButton.setStyle(sourceMode ? FlatButton.Style.ACTIVE : FlatButton.Style.DEFAULT);
	}

	/** Ctrl+click on a link: reads the linked note, or writes it if it does not exist yet. */
	private void handleWikiLink(String link) {
		if (link == null) {
			return;
		}
		// The text between the brackets may carry an alias or a heading
		String target = link;
		int alias = target.indexOf('|');
		if (alias >= 0) {
			target = target.substring(0, alias);
		}
		int anchor = target.indexOf('#');
		if (anchor >= 0) {
			target = target.substring(0, anchor);
		}
		// Inside a table the bar of an alias is written as \|
		if (target.endsWith("\\")) {
			target = target.substring(0, target.length() - 1);
		}
		target = target.trim();
		if (target.isEmpty()) {
			return;
		}

		Path currentDir = note.getCanonicalPath() != null ? note.getCanonicalPath().getParent() : null;
		Path resolved = NoteIndex.INSTANCE.resolveNote(target, currentDir);
		// Either way this editor stays underneath with its unsaved text
		if (resolved == null) {
			minecraft.gui.setScreen(forUnsavedNote(this, Note.forMissingLink(target, note)));
			return;
		}
		// The pinned note must stay one object, or the HUD would not follow changes made to it
		Note pinned = NotesMd.pinnedNote;
		Note linked = pinned != null && resolved.equals(pinned.getDiskPath()) ? pinned : Note.fromPath(resolved);
		minecraft.gui.setScreen(new NoteViewScreen(this, linked));
	}

	private void reload() {
		// With the file gone there is nothing to replace the typed text with
		if (note.getDiskPath() == null || !Files.isRegularFile(note.getDiskPath())) {
			NotesToast.readFailed(note.getTitle());
			return;
		}
		note.revertToDiskFile();
		note.reloadFromDisk();
		if (note.isLoadFailed()) {
			NotesToast.readFailed(note.getTitle());
			return;
		}
		conflict = false;
		keptMine = false;
		forgetRecoveryDraft();
		loadDrafts();
		editor = null;
		rebuildWidgets();
	}

	private void keepMine() {
		conflict = false;
		keptMine = true;
		acceptedState = diskState();
		acceptedRawText = readDisk();
		layoutWidgets();
		setFocused(editor);
	}

	/** Shows the file name that Save would use, without touching the note or the disk. */
	private void updateSaveAs() {
		String path;
		folderInvalid = false;
		if (movesFolder()) {
			File directory = NoteScope.folderInScope(draftScope, draftFolder);
			if (directory == null) {
				folderInvalid = true;
				path = null;
			} else {
				String fileName = new Note(draftTitle, "", draftScope, directory, note.getExtension()).getSaveFile().getName();
				path = draftFolder.isEmpty() ? fileName : draftFolder + "/" + fileName;
			}
		} else {
			path = unmovedPath();
		}
		saveButton.active = !folderInvalid;
		saveAsText = folderInvalid
				? Component.translatableWithFallback("notes_md.folder.invalid", "Invalid folder path").getString()
				: Component.translatableWithFallback("notes_md.savesTo", "Saves to %s", path).getString();
		folderButton.setTooltip(Tooltip.create(Component.literal(saveAsText)));
	}

	private String unmovedPath() {
		String fileName;
		String folder;
		boolean sameScope = draftScope == note.getScope();
		if (sameScope && draftTitle.equals(note.getTitle())) {
			fileName = note.getSaveFile().getName();
			folder = note.getRelativeFolder();
		} else {
			Note probe = sameScope
					? new Note(draftTitle, "", draftScope, note.getSaveFile().getParentFile(), note.getExtension())
					: new Note(draftTitle, "", draftScope);
			fileName = probe.getSaveFile().getName();
			int dot = fileName.lastIndexOf('.');
			if (dot > 0) {
				fileName = fileName.substring(0, dot + 1) + note.getExtension();
			}
			folder = probe.getRelativeFolder();
		}
		return (folder == null ? "" : folder) + fileName;
	}

	private void save() {
		// The shortcut gets here while the button is off
		if (folderInvalid) {
			return;
		}
		// Also catches changes made while live updates are off
		if (!newNote && (conflict || changedUnderneath())) {
			conflict = true;
			keptMine = false;
			layoutWidgets();
			return;
		}
		boolean pinned = note.isPinned();
		// An untouched folder is not passed on: the note may be somewhere no folder name can express
		boolean saved = movesFolder()
				? note.saveDraft(draftTitle, draftBody, draftScope, draftFolder)
				: note.saveDraft(draftTitle, draftBody, draftScope);
		if (!saved) {
			NotesToast.saveFailed(note.getSaveFile().getName());
			return;
		}
		closedCleanly = true;
		forgetRecoveryDraft();
		if (pinned) {
			NotesMd.pinnedNote = note;
		}
		if (parent instanceof NoteListScreen workspace) {
			workspace.selectAndShow(note);
			minecraft.gui.setScreen(workspace);
		} else if (parent instanceof NoteViewScreen viewer) {
			viewer.showSavedNote(note);
			minecraft.gui.setScreen(viewer);
		} else {
			minecraft.gui.setScreen(new NoteViewScreen(parent, note));
		}
	}

	boolean hasUnsavedEdits() {
		return baseCaptured && (!draftTitle.equals(baseTitle) || !draftBody.equals(baseBody) || draftScope != baseScope
				|| !draftFolder.equals(baseFolder));
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (folderMenu != null) {
			folderMenu = null;
			// Only the list closes, not the editor
			if (event.key() == InputConstants.KEY_ESCAPE) {
				return true;
			}
		}
		if (event.hasControlDownWithQuirk() && !event.hasShiftDown() && !event.hasAltDown() && event.shortcutKey() == 's') {
			save();
			return true;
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
			// Its own button closes it rather than opening it again
			if (folderButton.isMouseOver(event.x(), event.y())) {
				return true;
			}
		}
		return super.mouseClicked(event, doubleClick);
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
		if (folderMenu != null) {
			if (folderMenu.contains(mouseX, mouseY)) {
				folderMenu.scroll(scrollY);
				return true;
			}
			folderMenu = null;
		}
		return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
	}

	@Override
	public void onClose() {
		if (!hasUnsavedEdits()) {
			minecraft.gui.setScreen(parent);
			return;
		}
		minecraft.gui.setScreen(new ConfirmDialogScreen(this, Component.literal(draftTitle),
				Component.translatable("notes_md.confirmDiscard"), () -> {
					closedCleanly = true;
					forgetRecoveryDraft();
					minecraft.gui.setScreen(parent);
				}));
	}

	@Override
	public void removed() {
		super.removed();
		// Also when a dialog or a linked note opens on top: the player can die while it is up.
		// Coming back here drops the copy again.
		if (!closedCleanly && hasUnsavedEdits()) {
			recoveryDrafts.put(recoveryKey(),
					new RecoveryDraft(this, draftTitle, draftBody, draftScope, draftFolder, loadedRawText));
		}
		MdImages.INSTANCE.clearOnImageLoadedCallback();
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
		String path = pathRoom >= PATH_MIN_WIDTH ? GuiDraw.ellipsize(font, saveAsText, pathRoom - 14) : "";
		if (!path.isEmpty()) {
			int pathWidth = font.width(path) + 14;
			int x = width - MARGIN - pathWidth;
			GuiDraw.fillPanel(gui, x, pathY, pathWidth, TOOL_HEIGHT, GuiDraw.PANEL_BG, 0);
			gui.text(font, path, x + 7, pathY + 5, folderInvalid ? GuiDraw.TEXT_ERROR : GuiDraw.TEXT_MUTED, true);
		}
		// Drawn first so the Reload and Keep mine buttons end up on top of it
		if (conflict) {
			GuiDraw.fillPanel(gui, MARGIN, bannerY, width - MARGIN * 2, BANNER_HEIGHT, GuiDraw.BANNER_WARN_BG, GuiDraw.BANNER_WARN_BORDER);
			GuiDraw.drawEllipsizedText(gui, font, Component.translatable("notes_md.changedOnDisk").getString(), MARGIN + 6,
					bannerY + 8, reloadButton.getX() - MARGIN - 10, GuiDraw.BANNER_WARN_TEXT, true);
		}
		boolean onMenu = folderMenu != null && folderMenu.contains(mouseX, mouseY);
		super.extractRenderState(gui, onMenu ? -1 : mouseX, onMenu ? -1 : mouseY, partialTicks);
		if (folderMenu != null) {
			folderMenu.extract(gui, font, mouseX, mouseY);
		}
	}

}
