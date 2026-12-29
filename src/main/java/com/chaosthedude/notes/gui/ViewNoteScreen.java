package com.chaosthedude.notes.gui;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Deque;

import com.chaosthedude.notes.Notes;
import com.chaosthedude.notes.config.NotesConfig;
import com.chaosthedude.notes.markdown.MdImages;
import com.chaosthedude.notes.note.Note;
import com.chaosthedude.notes.note.NoteIndex;
import com.chaosthedude.notes.note.Scope;
import com.chaosthedude.notes.util.NotesToast;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public class ViewNoteScreen extends Screen {

	private record HistoryEntry(Note note, double scrollAmount) {
	}

	private final Screen parentScreen;
	private final Deque<HistoryEntry> backStack = new ArrayDeque<>();

	private NotesButton backButton;
	private NotesButton editButton;
	private NotesButton deleteButton;
	private NotesButton pinButton;
	private NotesButton obsidianButton;
	private NotesButton doneButton;
	private MarkdownView markdownView;

	private Note note;
	private String pendingAnchor;
	private boolean pendingAnchorIsBlock;

	public ViewNoteScreen(Screen parentScreen, Note note) {
		super(Component.literal(note.getTitle()));
		this.parentScreen = parentScreen;
		this.note = note;
		this.note.ensureLoaded();
		if (this.note.isLoadFailed()) {
			NotesToast.readFailed(this.note.getTitle());
		}
	}

	@Override
	public void init() {
		setupButtons();
		markdownView = addRenderableWidget(new MarkdownView(minecraft, this, 130, 35, width - 140, height - 45));
		markdownView.setWikiLinkHandler(this::handleWikiLink);
		markdownView.setNote(note, true);
		if (pendingAnchor != null) {
			markdownView.scrollToAnchor(pendingAnchor, pendingAnchorIsBlock);
			pendingAnchor = null;
		}
		updateButtonStates();
	}

	@Override
	public void tick() {
		updateButtonStates();
	}

	private void updateButtonStates() {
		if (backButton != null) {
			backButton.active = !backStack.isEmpty();
		}
		if (pinButton != null) {
			pinButton.setMessage(isPinned() ? Component.translatable("notes.unpin") : Component.translatable("notes.pin"));
		}
		if (obsidianButton != null) {
			obsidianButton.visible = Scope.getObsidianVault(note.getDiskPath()) != null;
		}
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor guiGraphics, int mouseX, int mouseY, float partialTicks) {
		super.extractRenderState(guiGraphics, mouseX, mouseY, partialTicks);
		String header = note.getTitle();
		if (note.getRelativeFolder() != null && !note.getRelativeFolder().isEmpty()) {
			header = note.getRelativeFolder() + header;
		}
		guiGraphics.centeredText(font, header, 130 + (width - 140) / 2, 15, 0xffffffff);
	}

	@Override
	public void removed() {
		super.removed();
		MdImages.INSTANCE.setOnImageLoadedCallback(null);
		if (!NotesConfig.imagesInPinnedNote || Notes.pinnedNote == null) {
			MdImages.INSTANCE.releaseAll();
		}
	}

	public Note getNote() {
		return note;
	}

	public void onNoteChangedExternally() {
		if (markdownView != null && note != null) {
			note.reloadFromDisk();
			markdownView.reloadNotePreservingScroll(note);
		}
	}

	public void onNoteRenamedExternally(Path newPath) {
		if (note != null) {
			note.repointPath(newPath);
			if (markdownView != null) {
				markdownView.reloadNotePreservingScroll(note);
			}
		}
	}

	public void onNoteDeletedExternally() {
		if (minecraft != null) {
			minecraft.gui.setScreen(parentScreen);
		}
	}

	private void handleWikiLink(String target, String anchor, boolean isBlockAnchor) {
		if ((target == null || target.isEmpty()) && anchor != null) {
			if (markdownView != null) {
				markdownView.scrollToAnchor(anchor, isBlockAnchor);
			}
			return;
		}

		Path currentDir = note.getCanonicalPath() != null ? note.getCanonicalPath().getParent() : null;
		Path resolved = NoteIndex.INSTANCE.resolveNote(target, currentDir);
		if (resolved != null) {
			backStack.push(new HistoryEntry(note, markdownView != null ? markdownView.scrollAmount() : 0.0));
			Note targetNote = Note.fromPath(resolved);
			this.note = targetNote;
			if (markdownView != null) {
				markdownView.setNote(targetNote, true);
				if (anchor != null && !anchor.isEmpty()) {
					markdownView.scrollToAnchor(anchor, isBlockAnchor);
				}
			} else {
				this.pendingAnchor = anchor;
				this.pendingAnchorIsBlock = isBlockAnchor;
			}
			updateButtonStates();
			return;
		}

		// Missing target -> open a new, unsaved note in the editor. Saving it creates
		// the file; cancelling leaves the vault untouched.
		minecraft.gui.setScreen(EditNoteScreen.forUnsavedNote(this, Note.forMissingLink(target, note)));
	}

	private void goBack() {
		if (backStack.isEmpty()) {
			return;
		}
		HistoryEntry prev = backStack.pop();
		this.note = prev.note();
		this.note.ensureLoaded();
		if (markdownView != null) {
			markdownView.setNote(this.note, false);
			markdownView.setScrollAmount(prev.scrollAmount());
		}
		updateButtonStates();
	}

	private void setupButtons() {
		editButton = addRenderableWidget(new NotesButton(10, 40, 110, 20, Component.translatable("notes.edit"), (onPress) -> {
			if (NotesConfig.useInGameEditor || !note.tryOpenExternal()) {
				minecraft.gui.setScreen(new EditNoteScreen(ViewNoteScreen.this.parentScreen, note));
			}
		}));
		deleteButton = addRenderableWidget(new NotesButton(10, 65, 110, 20, Component.translatable("notes.delete"), (onPress) -> {
			deleteNote();
		}));
		pinButton = addRenderableWidget(new NotesButton(10, 90, 110, 20, isPinned() ? Component.translatable("notes.unpin") : Component.translatable("notes.pin"), (onPress) -> {
			togglePin();
			if (isPinned()) {
				minecraft.gui.setScreen(null);
			}
		}));
		backButton = addRenderableWidget(new NotesButton(10, 125, 110, 20, Component.translatable("notes.back"), (onPress) -> {
			goBack();
		}));
		obsidianButton = addRenderableWidget(new NotesButton(10, 150, 110, 20, Component.translatable("notes.openInObsidian"), (onPress) -> {
			note.openInObsidian();
		}));
		doneButton = addRenderableWidget(new NotesButton(10, height - 30, 110, 20, Component.translatable("gui.done"), (onPress) -> {
			minecraft.gui.setScreen(parentScreen);
		}));
	}

	private boolean isPinned() {
		return note.equals(Notes.pinnedNote);
	}

	private void togglePin() {
		if (isPinned()) {
			Notes.pinnedNote = null;
			pinButton.setMessage(Component.translatable("notes.pin"));
		} else {
			note.ensureLoaded();
			Notes.pinnedNote = note;
			pinButton.setMessage(Component.translatable("notes.unpin"));
		}
	}

	private void deleteNote() {
		minecraft.gui.setScreen(new NotesConfirmScreen((result) -> {
			if (result) {
				note.delete();
			}

			ViewNoteScreen.this.minecraft.gui.setScreen(parentScreen);
		}, NotesConfirmScreen.deleteQuestion(note), Component.literal(note.getTitle())));
	}

}
