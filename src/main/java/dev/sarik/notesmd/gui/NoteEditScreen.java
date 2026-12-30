package dev.sarik.notesmd.gui;

import dev.sarik.notesmd.NotesMd;
import dev.sarik.notesmd.markdown.MdImages;
import dev.sarik.notesmd.note.Note;
import dev.sarik.notesmd.note.NoteScope;
import dev.sarik.notesmd.util.NotesToast;
import dev.sarik.notesmd.util.WorldTextUtils;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;

/**
 * Edits a note. Everything typed stays in this screen until Save, because the Note object is
 * shared with the pinned note and the viewer.
 */
public class NoteEditScreen extends Screen {

	private static final int BODY_Y = 85;
	private static final int BANNER_Y = 78;
	private static final int BANNER_HEIGHT = 24;

	private final Screen parent;
	private final Note note;
	private final boolean newNote;

	private String draftTitle;
	private String draftBody;
	private NoteScope draftScope;

	// What was loaded, to tell whether there is something to lose
	private String baseTitle;
	private String baseBody;
	private NoteScope baseScope;
	private String loadedRawText;
	private boolean baseCaptured;

	private boolean conflict;
	private boolean keptMine;
	private boolean previewMode;
	private boolean focusBody;

	private NoteTitleBox titleBox;
	private NoteBodyBox bodyBox;
	private MarkdownView previewView;
	private FlatButton scopeButton;
	private FlatButton previewButton;
	private FlatButton biomeButton;
	private FlatButton chunkButton;
	private FlatButton coordsButton;
	private FlatButton reloadButton;
	private FlatButton keepMineButton;

	private String saveAsText = "";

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
	}

	public static NoteEditScreen forUnsavedNote(Screen parent, Note note) {
		return new NoteEditScreen(parent, note);
	}

	private void loadDrafts() {
		draftTitle = note.getTitle();
		draftBody = note.getFilteredText();
		draftScope = note.getScope();
		loadedRawText = note.getRawText();
		baseCaptured = false;
	}

	public Note getNote() {
		return note;
	}

	/** The file changed while it was open here. The typed text is only replaced if the player asks. */
	public void markExternalConflict() {
		// The watcher can also report a write that this screen already loaded
		if (newNote || (!note.isChangedOnDisk() && loadedRawText.equals(note.getRawText()))) {
			return;
		}
		keptMine = false;
		if (!conflict) {
			conflict = true;
			layoutBody();
		}
	}

	@Override
	protected void init() {
		addButton(40, "notes_md.save", this::save);
		scopeButton = addButton(65, "notes_md.global", this::toggleScope);
		previewButton = addButton(90, "notes_md.preview", this::togglePreview);
		biomeButton = addButton(125, "notes_md.biome", () -> insert(WorldTextUtils.formatBiome(minecraft)));
		chunkButton = addButton(150, "notes_md.chunk", () -> insert(WorldTextUtils.formatChunk(minecraft)));
		coordsButton = addButton(175, "notes_md.coordinates", () -> insert(WorldTextUtils.formatCoordinates(minecraft)));
		addButton(height - 30, "notes_md.cancel", this::onClose);

		titleBox = addRenderableWidget(new NoteTitleBox(font, 130, 40, width - 140, 20, title));
		titleBox.setValue(draftTitle);
		bodyBox = addRenderableWidget(new NoteBodyBox(font, 130, BODY_Y, width - 140, Math.max(40, height - BODY_Y - 10)));
		bodyBox.setValue(draftBody);
		bodyBox.setScrollAmount(0);

		// The boxes may adjust what they are given, so compare against what they show
		draftTitle = titleBox.getValue();
		draftBody = bodyBox.getValue();
		if (!baseCaptured) {
			baseCaptured = true;
			baseTitle = draftTitle;
			baseBody = draftBody;
			baseScope = draftScope;
		}
		titleBox.setResponder(text -> {
			draftTitle = text;
			updateSaveAs();
		});
		bodyBox.setValueListener(text -> draftBody = text);

		previewView = addRenderableWidget(new MarkdownView(minecraft, this, 130, BODY_Y, width - 140, Math.max(40, height - BODY_Y - 10)));

		reloadButton = addRenderableWidget(new FlatButton(width - 156, BANNER_Y + 2, 70, 20,
				Component.translatable("notes_md.reload"), button -> reload()));
		keepMineButton = addRenderableWidget(new FlatButton(width - 82, BANNER_Y + 2, 70, 20,
				Component.translatable("notes_md.keepMine"), button -> keepMine()));

		setFocused(newNote ? titleBox : bodyBox);
		updateScopeButton();
		updateSaveAs();
		layoutBody();
		updatePreview();
		updateInsertButtons();
	}

	private FlatButton addButton(int y, String key, Runnable action) {
		return addRenderableWidget(new FlatButton(10, y, 110, 20, Component.translatable(key), button -> action.run()));
	}

	@Override
	public void tick() {
		updateInsertButtons();
	}

	private void updateInsertButtons() {
		boolean canInsert = !previewMode && minecraft.player != null && minecraft.level != null;
		biomeButton.active = canInsert;
		chunkButton.active = canInsert;
		coordsButton.active = canInsert;
	}

	private void insert(String text) {
		if (minecraft.player == null || minecraft.level == null) {
			return;
		}
		bodyBox.insertText(text);
		focusBody = true;
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		boolean handled = super.mouseClicked(event, doubleClick);
		// The clicked Insert button takes focus after its action, so give it back afterwards
		if (focusBody) {
			focusBody = false;
			setFocused(bodyBox);
		}
		return handled;
	}

	private void toggleScope() {
		if (draftScope != NoteScope.GLOBAL) {
			draftScope = NoteScope.GLOBAL;
		} else if (NoteScope.hasValidWorldScope()) {
			draftScope = NoteScope.currentWorldScope();
		}
		updateScopeButton();
		updateSaveAs();
	}

	private void updateScopeButton() {
		boolean global = draftScope == NoteScope.GLOBAL;
		boolean vaultActive = NoteScope.isVaultActive();
		String labelKey = vaultActive ? "notes_md.saveToObsidian" : "notes_md.global";
		String tooltipKey = vaultActive ? "notes_md.saveToObsidian.tooltip" : "notes_md.global.tooltip";
		scopeButton.setMessage(Component.translatable(labelKey).append(": ")
				.append(Component.translatable(global ? "notes_md.on" : "notes_md.off")));
		scopeButton.setTooltip(Tooltip.create(Component.translatable(tooltipKey)));
		scopeButton.active = !global || NoteScope.hasValidWorldScope();
	}

	private void togglePreview() {
		previewMode = !previewMode;
		updatePreview();
		updateInsertButtons();
	}

	private void updatePreview() {
		previewButton.setMessage(Component.translatable(previewMode ? "notes_md.raw" : "notes_md.preview"));
		bodyBox.visible = !previewMode;
		bodyBox.active = !previewMode;
		previewView.visible = previewMode;
		previewView.active = previewMode;
		if (previewMode) {
			setFocused(null);
			previewView.setPreviewText(note, draftBody);
		}
	}

	private void layoutBody() {
		if (reloadButton == null) {
			return;
		}
		reloadButton.visible = conflict;
		reloadButton.active = conflict;
		keepMineButton.visible = conflict;
		keepMineButton.active = conflict;
		int bodyY = conflict ? BANNER_Y + BANNER_HEIGHT + 4 : BODY_Y;
		int bodyHeight = Math.max(40, height - bodyY - 10);
		bodyBox.setY(bodyY);
		bodyBox.setHeight(bodyHeight);
		previewView.setY(bodyY);
		previewView.setHeight(bodyHeight);
		previewView.invalidateLayout();
	}

	private void reload() {
		note.revertToDiskFile();
		note.reloadFromDisk();
		conflict = false;
		keptMine = false;
		loadDrafts();
		rebuildWidgets();
	}

	private void keepMine() {
		conflict = false;
		keptMine = true;
		layoutBody();
	}

	/** Shows the file name that Save would use, without touching the note or the disk. */
	private void updateSaveAs() {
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
		String path = (folder == null ? "" : folder) + fileName;
		saveAsText = GuiDraw.ellipsize(font, I18n.get("notes_md.saveAs", path), width - 140);
	}

	private void save() {
		// Also catches changes made while live updates are off
		if (!newNote && !keptMine && note.isChangedOnDisk()) {
			conflict = true;
			layoutBody();
			return;
		}
		boolean pinned = note.isPinned();
		if (!note.saveDraft(draftTitle, draftBody, draftScope)) {
			NotesToast.saveFailed(note.getSaveFile().getName());
			return;
		}
		if (pinned) {
			NotesMd.pinnedNote = note;
		}
		if (parent instanceof NoteViewScreen viewer) {
			viewer.showSavedNote(note);
			minecraft.gui.setScreen(viewer);
		} else {
			minecraft.gui.setScreen(new NoteViewScreen(parent, note));
		}
	}

	private boolean hasUnsavedEdits() {
		return !draftTitle.equals(baseTitle) || !draftBody.equals(baseBody) || draftScope != baseScope;
	}

	@Override
	public void onClose() {
		if (!hasUnsavedEdits()) {
			minecraft.gui.setScreen(parent);
			return;
		}
		minecraft.gui.setScreen(new ConfirmDialogScreen(this, Component.literal(draftTitle),
				Component.translatable("notes_md.confirmDiscard"), () -> minecraft.gui.setScreen(parent)));
	}

	@Override
	public void removed() {
		super.removed();
		MdImages.INSTANCE.clearOnImageLoadedCallback();
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor gui, int mouseX, int mouseY, float partialTicks) {
		// Drawn first so the Reload and Keep mine buttons end up on top of it
		if (conflict) {
			GuiDraw.fillPanel(gui, 130, BANNER_Y, width - 140, BANNER_HEIGHT, GuiDraw.BANNER_WARN_BG, GuiDraw.BANNER_WARN_BORDER);
			gui.text(font, Component.translatable("notes_md.changedOnDisk"), 136, BANNER_Y + 8, GuiDraw.BANNER_WARN_TEXT, true);
		}
		super.extractRenderState(gui, mouseX, mouseY, partialTicks);
		int center = 130 + (width - 140) / 2;
		gui.centeredText(font, title, center, 15, GuiDraw.TEXT_PRIMARY);
		if (!conflict) {
			gui.centeredText(font, saveAsText, center, 68, GuiDraw.TEXT_SECONDARY);
		}
	}

}
