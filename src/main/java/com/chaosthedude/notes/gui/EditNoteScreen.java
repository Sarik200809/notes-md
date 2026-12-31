package com.chaosthedude.notes.gui;

import com.chaosthedude.notes.Notes;
import com.chaosthedude.notes.note.Note;
import com.chaosthedude.notes.note.Scope;
import com.chaosthedude.notes.util.NotesToast;
import com.chaosthedude.notes.util.RenderUtils;
import com.chaosthedude.notes.util.StringUtils;
import com.chaosthedude.notes.util.TextPreserve;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;

public class EditNoteScreen extends Screen {

	private final Screen parentScreen;
	private NotesButton saveButton;
	private NotesButton globalButton;
	private NotesButton previewButton;
	private NotesButton insertBiomeButton;
	private NotesButton insertChunkButton;
	private NotesButton insertCoordsButton;
	private NotesButton cancelButton;

	// External disk-change conflict banner buttons
	private NotesButton reloadDiskButton;
	private NotesButton keepMineButton;
	private boolean changedOnDisk = false;
	// Stays set after "Keep mine": snapshotText is then older than the file
	private boolean snapshotOutdated = false;

	private NotesTitleField noteTitleField;
	private NotesTextField noteTextField;
	private MarkdownView previewView;
	private boolean previewMode = false;

	private final boolean newNote;
	private final Note note;
	private Scope scope;
	private final boolean pinned;
	private boolean setTextFieldFocused;
	private boolean closed;

	// Original state of an existing note, used by Cancel/Esc to undo live buffer edits.
	private String snapshotText;
	private Scope snapshotScope;

	// What the two fields showed before any typing, to tell whether there is something to lose
	private String untouchedTitle;
	private String untouchedBody;

	// Cached save-as name to avoid calling File.exists() every frame
	private String cachedSaveAsName;
	private String lastTitleForSaveAs;
	private Scope lastScopeForSaveAs;

	public EditNoteScreen(Screen parentScreen, Note note) {
		super(Component.literal(note != null ? I18n.get("notes.editNote") : I18n.get("notes.newNote")));
		this.parentScreen = parentScreen;
		if (note != null) {
			this.note = note;
			this.note.ensureLoaded();
			newNote = false;
			if (this.note.isLoadFailed()) {
				NotesToast.readFailed(this.note.getTitle());
			}
		} else {
			this.note = new Note("New Note", "", Scope.getCurrentScope());
			newNote = true;
		}
		// The exact bytes as read from disk. Used both by discardEdits() and as the
		// baseline for re-applying the filtered editor buffer without rewriting them.
		snapshotText = this.note.getRawText();

		scope = this.note.getScope();
		snapshotScope = scope;
		pinned = this.note.isPinned();
		setTextFieldFocused = false;
	}

	/**
	 * Opens a prepared but unsaved note (e.g. a missing wikilink target) in new-note mode:
	 * Cancel/Esc discard it without touching disk, while Save writes it normally.
	 */
	public static EditNoteScreen forUnsavedNote(Screen parentScreen, Note unsavedNote) {
		return new EditNoteScreen(parentScreen, unsavedNote, true);
	}

	private EditNoteScreen(Screen parentScreen, Note unsavedNote, boolean newNoteMarker) {
		super(Component.literal(I18n.get("notes.newNote")));
		this.parentScreen = parentScreen;
		this.note = unsavedNote != null ? unsavedNote : new Note("New Note", "", Scope.getCurrentScope());
		newNote = newNoteMarker;
		snapshotText = this.note.getRawText();
		scope = this.note.getScope();
		snapshotScope = scope;
		pinned = this.note.isPinned();
		setTextFieldFocused = false;
	}

	@Override
	public void init() {
		setupTextFields();
		setupButtons();
		refreshSaveAsCache();
		updateBannerLayout();
		if (previewMode) {
			previewView.setPreviewText(note, noteTextField.getValue());
		}
		updatePreviewVisibility();
	}

	@Override
	public void tick() {
		boolean canInsert = !previewMode && noteTextField != null && noteTextField.isFocused();
		insertBiomeButton.active = insertChunkButton.active = insertCoordsButton.active = canInsert;
	}

	public Note getNote() {
		return note;
	}

	@Override
	public void onClose() {
		leaveWithoutSaving(super::onClose);
	}

	/** Leaves the editor for Esc and Cancel, asking first if that would throw away typed text. */
	private void leaveWithoutSaving(Runnable leave) {
		if (!hasUnsavedEdits()) {
			closed = true;
			discardEdits();
			leave.run();
			return;
		}
		updateNoteBuffer();
		minecraft.setScreen(new NotesConfirmScreen((discard) -> {
			if (discard) {
				closed = true;
				discardEdits();
				leave.run();
			} else {
				minecraft.setScreen(this);
				// The banner may have been missed while the question was on screen
				notifyChangedOnDisk();
			}
		}, Component.translatable("notes.confirmDiscard"), Component.literal(note.getTitle()), note));
	}

	private boolean hasUnsavedEdits() {
		return !noteTitleField.getValue().equals(untouchedTitle)
				|| !noteTextField.getValue().equals(untouchedBody)
				|| (!newNote && scope != snapshotScope);
	}

	/**
	 * Undoes the live in-memory edits made by updateNoteBuffer(). The Note object can
	 * be shared with the pinned HUD and the parent ViewNoteScreen, so it must be
	 * restored even when nothing is written to disk.
	 */
	private void discardEdits() {
		if (newNote) {
			return;
		}
		note.revertToDiskFile();
		if (snapshotOutdated) {
			note.reloadFromDisk();
		} else {
			note.setText(snapshotText);
		}
	}

	/**
	 * Called by NotesWatcher when the file open in EditNoteScreen changes on disk.
	 * Never silently overwrites the buffer — displays the Reload / Keep mine banner.
	 */
	public void notifyChangedOnDisk() {
		// The watcher also reports the write that this screen already loaded
		if (newNote || !note.isChangedOnDisk()) {
			return;
		}
		snapshotOutdated = true;
		if (!changedOnDisk) {
			changedOnDisk = true;
			updateBannerLayout();
		}
	}

	@Override
	public boolean mouseClicked(double x, double y, int button) {
		boolean ret = super.mouseClicked(x, y, button);
		if (setTextFieldFocused) {
			setFocused(noteTextField);
			setTextFieldFocused = false;
		}
		return ret;
	}

	@Override
	public boolean keyPressed(int key, int scanCode, int modifiers) {
		boolean ret = super.keyPressed(key, scanCode, modifiers);
		updateNoteBuffer();
		return ret;
	}

	@Override
	public boolean charTyped(char c, int modifiers) {
		boolean ret = super.charTyped(c, modifiers);
		updateNoteBuffer();
		return ret;
	}

	@Override
	public void setFocused(GuiEventListener listener) {
		super.setFocused(listener);
		if (listener != noteTextField && noteTextField != null) {
			noteTextField.setFocused(false);
		}
	}

	@Override
	public void renderBackground(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTicks) {
		super.renderBackground(guiGraphics, mouseX, mouseY, partialTicks);
		// Drawn first so the Reload and Keep mine buttons end up on top of it
		if (changedOnDisk) {
			int bx = 130;
			int by = 80;
			int bw = width - 140;
			int bh = 22;
			guiGraphics.fill(bx, by, bx + bw, by + bh, 0xCC5A3B12);
			guiGraphics.renderOutline(bx, by, bw, bh, 0xFFFFB74D);
			guiGraphics.drawString(font, Component.translatable("notes.changedOnDisk"), bx + 6, by + 7, 0xFFFFE082, true);
		}
	}

	@Override
	public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTicks) {
		super.render(guiGraphics, mouseX, mouseY, partialTicks);
		guiGraphics.drawCenteredString(font, title.getString(), width / 2 + 60, 15, 0xffffffff);
		guiGraphics.drawCenteredString(font, cachedSaveAsName != null ? cachedSaveAsName : "", width / 2 + 55, 65, 0xffaaaaaa);
	}

	private void setupButtons() {
		saveButton = addRenderableWidget(new NotesButton(10, 40, 110, 20, Component.translatable("notes.save"), (onPress) -> {
			updateNoteBuffer();
			note.setScope(scope);
			if (!note.save()) {
				NotesToast.saveFailed(note.getSaveFile().getName());
				return;
			}
			minecraft.setScreen(new ViewNoteScreen(parentScreen, note));
			if (pinned) {
				Notes.pinnedNote = note;
			}
		}));
		globalButton = addRenderableWidget(new NotesButton(10, 65, 110, 20, globalButtonMessage(), (onPress) -> {
			if (scope == Scope.GLOBAL) {
				scope = Scope.getCurrentScope();
			} else {
				scope = Scope.GLOBAL;
			}
			note.setScope(scope);
			refreshSaveAsCache();
			globalButton.setMessage(globalButtonMessage());
		}));
		previewButton = addRenderableWidget(new NotesButton(10, 90, 110, 20, Component.translatable("notes.preview"), (onPress) -> {
			previewMode = !previewMode;
			if (previewMode) {
				previewView.setPreviewText(note, noteTextField.getValue());
			}
			updatePreviewVisibility();
		}));
		insertBiomeButton = addRenderableWidget(new NotesButton(10, 125, 110, 20, Component.translatable("notes.biome"), (onPress) -> {
			insertBiome();
			setTextFieldFocused = true;
		}));
		insertChunkButton = addRenderableWidget(new NotesButton(10, 150, 110, 20, Component.translatable("notes.chunk"), (onPress) -> {
			insertChunk();
			setTextFieldFocused = true;
		}));
		insertCoordsButton = addRenderableWidget(new NotesButton(10, 175, 110, 20, Component.translatable("notes.coordinates"), (onPress) -> {
			insertCoords();
			setTextFieldFocused = true;
		}));
		cancelButton = addRenderableWidget(new NotesButton(10, height - 30, 110, 20, Component.translatable("gui.cancel"), (onPress) -> {
			leaveWithoutSaving(() -> minecraft.setScreen(parentScreen));
		}));

		int rightEdge = width - 10;
		reloadDiskButton = addRenderableWidget(new NotesButton(rightEdge - 146, 81, 70, 20, Component.translatable("notes.reload"), (onPress) -> {
			note.revertToDiskFile();
			note.reloadFromDisk();
			snapshotText = note.getRawText();
			snapshotOutdated = false;
			scope = note.getScope();
			globalButton.setMessage(globalButtonMessage());
			noteTitleField.setValue(note.getTitle());
			noteTextField.setValue(note.getFilteredText());
		noteTextField.scrollToTop();
			untouchedTitle = noteTitleField.getValue();
			untouchedBody = noteTextField.getValue();
			if (previewMode) {
				previewView.setPreviewText(note, noteTextField.getValue());
			}
			changedOnDisk = false;
			refreshSaveAsCache();
			updateBannerLayout();
		}));
		keepMineButton = addRenderableWidget(new NotesButton(rightEdge - 72, 81, 70, 20, Component.translatable("notes.keepMine"), (onPress) -> {
			changedOnDisk = false;
			updateBannerLayout();
		}));

		insertBiomeButton.active = false;
		insertChunkButton.active = false;
		insertCoordsButton.active = false;
	}

	private Component globalButtonMessage() {
		return Component.translatable("notes.global").append(": ")
				.append(Component.translatable(scope == Scope.GLOBAL ? "notes.on" : "notes.off"));
	}

	private void setupTextFields() {
		noteTitleField = addRenderableWidget(new NotesTitleField(font, 130, 40, width - 140, 20, Component.literal("")));
		noteTitleField.setValue(note.getTitle());
		if (newNote) {
			setFocused(noteTitleField);
		}

		int bodyY = changedOnDisk ? 106 : 85;
		int bodyH = height - bodyY - 10;
		noteTextField = addRenderableWidget(new NotesTextField(font, 130, bodyY, width - 140, bodyH));
		noteTextField.setValue(note.getFilteredText());
		noteTextField.scrollToTop();
		if (untouchedBody == null) {
			untouchedTitle = noteTitleField.getValue();
			untouchedBody = noteTextField.getValue();
		}
		if (!newNote) {
			setFocused(noteTextField);
		}

		previewView = addRenderableWidget(new MarkdownView(minecraft, this, 130, bodyY, width - 140, bodyH));
		previewView.visible = false;
		previewView.active = false;
	}

	private void updateBannerLayout() {
		if (reloadDiskButton != null) {
			reloadDiskButton.visible = changedOnDisk;
			reloadDiskButton.active = changedOnDisk;
		}
		if (keepMineButton != null) {
			keepMineButton.visible = changedOnDisk;
			keepMineButton.active = changedOnDisk;
		}
		int bodyY = changedOnDisk ? 106 : 85;
		int bodyH = Math.max(40, height - bodyY - 10);
		if (noteTextField != null) {
			noteTextField.setY(bodyY);
			noteTextField.setHeight(bodyH);
		}
		if (previewView != null) {
			previewView.setY(bodyY);
			previewView.setHeight(bodyH);
			previewView.invalidateLayout();
		}
	}

	private void updatePreviewVisibility() {
		if (previewButton != null) {
			previewButton.setMessage(previewMode ? Component.translatable("notes.raw") : Component.translatable("notes.preview"));
		}
		if (noteTextField != null) {
			noteTextField.visible = !previewMode;
			noteTextField.active = !previewMode;
		}
		if (previewView != null) {
			previewView.visible = previewMode;
			previewView.active = previewMode;
		}
	}

	private void updateNoteBuffer() {
		if (closed) {
			return;
		}
		if (noteTitleField != null) {
			String newTitle = noteTitleField.getValue();
			if (!newTitle.equals(lastTitleForSaveAs)) {
				note.setTitle(newTitle);
				refreshSaveAsCache();
			}
		}
		if (noteTextField != null) {
			// Compare against the original raw text, not the note's already-edited buffer,
			// so an untouched body (including a rename-only save) keeps CRLF and tabs.
			String originalRaw = snapshotText != null ? snapshotText : note.getRawText();
			note.setText(TextPreserve.applyEditorText(originalRaw, noteTextField.getValue()));
		}
	}

	private void refreshSaveAsCache() {
		String curTitle = noteTitleField != null ? noteTitleField.getValue() : note.getTitle();
		if (cachedSaveAsName != null && curTitle.equals(lastTitleForSaveAs) && scope == lastScopeForSaveAs) {
			return;
		}
		lastTitleForSaveAs = curTitle;
		lastScopeForSaveAs = scope;
		String name = I18n.get("notes.saveAs", note.getRelativeFolder() + note.getSaveFile().getName());
		cachedSaveAsName = font.width(name) > width - 140 ? RenderUtils.addEllipses(name, width - 140) : name;
	}

	private void insertBiome() {
		noteTextField.insertText(StringUtils.fixBiomeName(minecraft.level, minecraft.level.getBiome(minecraft.player.blockPosition()).value()));
		updateNoteBuffer();
	}

	private void insertChunk() {
		noteTextField.insertText((int) minecraft.player.chunkPosition().x + ", " + (int) minecraft.player.chunkPosition().z);
		updateNoteBuffer();
	}

	private void insertCoords() {
		noteTextField.insertText((int) minecraft.player.getBlockX() + ", " + (int) minecraft.player.getBlockY() + ", " + (int) minecraft.player.getBlockZ());
		updateNoteBuffer();
	}

}
