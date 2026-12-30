package dev.sarik.notesmd.gui;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Deque;

import dev.sarik.notesmd.NotesMd;
import dev.sarik.notesmd.config.NotesConfig;
import dev.sarik.notesmd.markdown.MdImages;
import dev.sarik.notesmd.note.Note;
import dev.sarik.notesmd.note.NoteIndex;
import dev.sarik.notesmd.note.NoteScope;
import dev.sarik.notesmd.util.NotesToast;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Shows a note as formatted text and follows links between notes. */
public class NoteViewScreen extends Screen {

	private static final int DISK_CHECK_TICKS = 20;
	private static final int BODY_Y = 35;
	private static final int BANNER_HEIGHT = 24;

	private final Screen parent;
	private final Deque<Note> backStack = new ArrayDeque<>();
	// Scroll positions of the notes in backStack
	private final Deque<Double> scrollStack = new ArrayDeque<>();

	private Note note;
	private double savedScroll;
	private boolean changedOnDisk;
	private boolean inVault;
	private int ticks;

	private MarkdownView markdownView;
	private FlatButton backButton;
	private FlatButton pinButton;
	private FlatButton obsidianButton;
	private FlatButton reloadButton;

	public NoteViewScreen(Screen parent, Note note) {
		super(Component.literal(note.getTitle()));
		this.parent = parent;
		this.note = note;
		note.ensureLoaded();
		if (note.isLoadFailed()) {
			NotesToast.readFailed(note.getTitle());
		}
	}

	public Note getNote() {
		return note;
	}

	@Override
	protected void init() {
		addButton(40, "notes_md.edit", this::edit);
		addButton(65, "notes_md.delete", this::delete);
		pinButton = addButton(90, "notes_md.pin", this::togglePin);
		backButton = addButton(125, "notes_md.back", this::goBack);
		obsidianButton = addButton(150, "notes_md.openInObsidian", () -> note.openInObsidian());
		addRenderableWidget(new FlatButton(10, height - 30, 110, 20, Component.translatable("gui.done"), button -> onClose()));

		markdownView = addRenderableWidget(new MarkdownView(minecraft, this, 130, BODY_Y, width - 140, height - BODY_Y - 10));
		markdownView.setWikiLinkHandler(this::handleWikiLink);
		reloadButton = addRenderableWidget(new FlatButton(width - 82, BODY_Y + 2, 70, 20,
				Component.translatable("notes_md.reload"), button -> refreshFromDisk()));

		layoutBanner();
		markdownView.setNote(note, true);
		markdownView.setScrollAmount(savedScroll);
		onNoteSwitched();
	}

	private FlatButton addButton(int y, String key, Runnable action) {
		return addRenderableWidget(new FlatButton(10, y, 110, 20, Component.translatable(key), button -> action.run()));
	}

	private void layoutBanner() {
		int bodyY = changedOnDisk ? BODY_Y + BANNER_HEIGHT + 2 : BODY_Y;
		markdownView.setY(bodyY);
		markdownView.setHeight(Math.max(40, height - bodyY - 10));
		markdownView.invalidateLayout();
		reloadButton.visible = changedOnDisk;
		reloadButton.active = changedOnDisk;
	}

	private void onNoteSwitched() {
		inVault = NoteScope.obsidianVaultFor(note.getDiskPath()) != null;
		updateButtons();
	}

	private void updateButtons() {
		backButton.active = !backStack.isEmpty();
		pinButton.setMessage(Component.translatable(note.isPinned() ? "notes_md.unpin" : "notes_md.pin"));
		obsidianButton.visible = inVault;
	}

	@Override
	public void tick() {
		if (++ticks % DISK_CHECK_TICKS == 0 && !changedOnDisk && note.isChangedOnDisk()) {
			changedOnDisk = true;
			layoutBanner();
		}
		updateButtons();
	}

	/** Reads the note again, keeping the scroll position. Leaves the screen if the file is gone. */
	public void refreshFromDisk() {
		Path path = note.getDiskPath();
		if (path != null && !Files.exists(path)) {
			minecraft.gui.setScreen(parent);
			return;
		}
		note.reloadFromDisk();
		changedOnDisk = false;
		if (markdownView != null) {
			layoutBanner();
			markdownView.reloadNotePreservingScroll(note);
		}
	}

	/** Shows the note that the editor just saved; a different note can be left with Back. */
	void showSavedNote(Note saved) {
		if (saved != note) {
			remember(savedScroll);
			note = saved;
			savedScroll = 0.0;
		}
		changedOnDisk = false;
	}

	private void remember(double scroll) {
		backStack.push(note);
		scrollStack.push(scroll);
	}

	private void handleWikiLink(String target, String anchor, boolean isBlockAnchor) {
		if ((target == null || target.isEmpty()) && anchor != null) {
			markdownView.scrollToAnchor(anchor, isBlockAnchor);
			return;
		}

		Path currentDir = note.getCanonicalPath() != null ? note.getCanonicalPath().getParent() : null;
		Path resolved = NoteIndex.INSTANCE.resolveNote(target, currentDir);
		if (resolved == null) {
			// Nothing is written unless the player saves the new note
			minecraft.gui.setScreen(new NoteEditScreen(this, Note.forMissingLink(target, note)));
			return;
		}

		remember(markdownView.scrollAmount());
		note = Note.fromPath(resolved);
		changedOnDisk = false;
		layoutBanner();
		markdownView.setNote(note, true);
		if (anchor != null && !anchor.isEmpty()) {
			markdownView.scrollToAnchor(anchor, isBlockAnchor);
		}
		onNoteSwitched();
	}

	private void goBack() {
		if (backStack.isEmpty()) {
			return;
		}
		note = backStack.pop();
		double scroll = scrollStack.pop();
		note.ensureLoaded();
		changedOnDisk = false;
		layoutBanner();
		markdownView.setNote(note, false);
		markdownView.setScrollAmount(scroll);
		onNoteSwitched();
	}

	private void edit() {
		note.ensureLoaded();
		if (NotesConfig.useInGameEditor || !note.tryOpenExternal()) {
			minecraft.gui.setScreen(new NoteEditScreen(this, note));
		}
	}

	private void delete() {
		Note doomed = note;
		minecraft.gui.setScreen(new ConfirmDialogScreen(this, Component.literal(doomed.getTitle()),
				ConfirmDialogScreen.deleteQuestion(doomed), () -> {
					doomed.delete();
					minecraft.gui.setScreen(parent);
				}));
	}

	private void togglePin() {
		if (note.isPinned()) {
			NotesMd.pinnedNote = null;
			updateButtons();
		} else {
			note.ensureLoaded();
			NotesMd.pinnedNote = note;
			minecraft.gui.setScreen(null);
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
			savedScroll = markdownView.scrollAmount();
		}
		MdImages.INSTANCE.clearOnImageLoadedCallback();
		if (!NotesConfig.imagesInPinnedNote || NotesMd.pinnedNote == null) {
			MdImages.INSTANCE.releaseAll();
		}
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor gui, int mouseX, int mouseY, float partialTicks) {
		// Drawn first so the Reload button ends up on top of it
		if (changedOnDisk) {
			GuiDraw.fillPanel(gui, 130, BODY_Y, width - 140, BANNER_HEIGHT, GuiDraw.BANNER_WARN_BG, GuiDraw.BANNER_WARN_BORDER);
			gui.text(font, Component.translatable("notes_md.changedOnDisk"), 136, BODY_Y + 8, GuiDraw.BANNER_WARN_TEXT, true);
		}
		super.extractRenderState(gui, mouseX, mouseY, partialTicks);
		String folder = note.getRelativeFolder();
		String header = folder == null ? note.getTitle() : folder + note.getTitle();
		gui.centeredText(font, GuiDraw.ellipsize(font, header, width - 140), 130 + (width - 140) / 2, 15, GuiDraw.TEXT_PRIMARY);
	}

}
