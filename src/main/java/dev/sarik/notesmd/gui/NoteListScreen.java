package dev.sarik.notesmd.gui;

import dev.sarik.notesmd.NotesMd;
import dev.sarik.notesmd.config.NotesConfig;
import dev.sarik.notesmd.note.Note;
import dev.sarik.notesmd.note.NoteScope;
import dev.sarik.notesmd.util.NotesToast;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** The list of notes with the actions for the selected one. */
public class NoteListScreen extends Screen {

	private final Screen parent;
	private NoteListWidget list;
	private FlatButton viewButton;
	private FlatButton editButton;
	private FlatButton copyButton;
	private FlatButton deleteButton;
	private FlatButton pinButton;
	private boolean vaultMissing;

	public NoteListScreen() {
		this(null);
	}

	public NoteListScreen(Screen parent) {
		super(Component.translatable("notes_md.selectNote"));
		this.parent = parent;
	}

	@Override
	protected void init() {
		// Kept so that coming back from another screen does not lose the place in the list
		NoteListWidget previous = list;

		// The usual spacing needs 255 pixels; the smallest window has 240, so close the gaps there
		boolean compact = height < 255;
		int firstY = compact ? 64 : 75;
		int step = compact ? 24 : 25;

		addButton(40, "notes_md.new", () -> minecraft.gui.setScreen(new NoteEditScreen(this, null)));
		viewButton = addButton(firstY, "notes_md.view", this::viewSelected);
		editButton = addButton(firstY + step, "notes_md.edit", this::editSelected);
		copyButton = addButton(firstY + step * 2, "notes_md.copy", this::copySelected);
		deleteButton = addButton(firstY + step * 3, "notes_md.delete", this::deleteSelected);
		pinButton = addButton(firstY + step * 4, "notes_md.pin", this::togglePinSelected);
		addButton(height - 55, "notes_md.settings", () -> minecraft.gui.setScreen(new NotesConfigScreen(this)));
		addButton(height - 30, "notes_md.cancel", this::onClose);

		vaultMissing = NoteScope.isVaultMissing();
		list = addRenderableWidget(new NoteListWidget(this, minecraft, 130, 40, width - 140, height - 50));
		if (previous == null) {
			refreshList();
		} else {
			list.populate(previous.selectedPath(), previous.scrollAmount());
			updateButtons();
		}
	}

	private FlatButton addButton(int y, String key, Runnable action) {
		return addRenderableWidget(new FlatButton(10, y, 110, 20, Component.translatable(key), button -> action.run()));
	}

	/** Reloads the list from the start, with nothing selected. */
	private void refreshList() {
		list.populate(null, 0.0);
		updateButtons();
	}

	/** Reloads the list after files changed, keeping the selection and scroll position. */
	public void refreshFromWatcher() {
		if (list == null) {
			return;
		}
		vaultMissing = NoteScope.isVaultMissing();
		list.populate(list.selectedPath(), list.scrollAmount());
		updateButtons();
	}

	void updateButtons() {
		if (pinButton == null) {
			return;
		}
		Note selected = selectedNote();
		boolean enabled = selected != null;
		viewButton.active = enabled;
		editButton.active = enabled;
		copyButton.active = enabled;
		deleteButton.active = enabled;
		pinButton.active = enabled;
		pinButton.setMessage(Component.translatable(enabled && selected.isPinned() ? "notes_md.unpin" : "notes_md.pin"));
	}

	private Note selectedNote() {
		NoteListRow row = list != null ? list.getSelected() : null;
		return row != null ? row.getNote() : null;
	}

	void viewSelected() {
		Note selected = selectedNote();
		if (selected == null) {
			return;
		}
		selected.ensureLoaded();
		if (NotesConfig.useInGameViewer || !selected.tryOpenExternal()) {
			minecraft.gui.setScreen(new NoteViewScreen(this, selected));
		}
	}

	private void editSelected() {
		Note selected = selectedNote();
		if (selected == null) {
			return;
		}
		selected.ensureLoaded();
		if (NotesConfig.useInGameEditor || !selected.tryOpenExternal()) {
			minecraft.gui.setScreen(new NoteEditScreen(this, selected));
		}
	}

	private void copySelected() {
		Note selected = selectedNote();
		if (selected == null) {
			return;
		}
		selected.ensureLoaded();
		if (!selected.copy()) {
			NotesToast.saveFailed(selected.getTitle());
		}
		refreshList();
	}

	private void deleteSelected() {
		Note selected = selectedNote();
		if (selected == null) {
			return;
		}
		minecraft.gui.setScreen(new ConfirmDialogScreen(this, Component.literal(selected.getTitle()),
				ConfirmDialogScreen.deleteQuestion(selected), selected::delete));
	}

	private void togglePinSelected() {
		Note selected = selectedNote();
		if (selected == null) {
			return;
		}
		if (selected.isPinned()) {
			NotesMd.pinnedNote = null;
			refreshList();
		} else {
			selected.ensureLoaded();
			NotesMd.pinnedNote = selected;
			minecraft.gui.setScreen(null);
		}
	}

	@Override
	public void onClose() {
		minecraft.gui.setScreen(parent);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor gui, int mouseX, int mouseY, float partialTicks) {
		super.extractRenderState(gui, mouseX, mouseY, partialTicks);
		int center = 130 + (width - 140) / 2;
		gui.centeredText(font, title, center, 15, GuiDraw.TEXT_PRIMARY);
		if (vaultMissing) {
			gui.centeredText(font, Component.translatable("notes_md.vaultMissing"), center, 27, GuiDraw.TEXT_ERROR);
		}
	}

}
