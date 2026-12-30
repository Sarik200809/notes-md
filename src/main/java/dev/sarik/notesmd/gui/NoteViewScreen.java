package dev.sarik.notesmd.gui;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import dev.sarik.notesmd.NotesMd;
import dev.sarik.notesmd.config.NotesConfig;
import dev.sarik.notesmd.markdown.MdImages;
import dev.sarik.notesmd.note.Note;
import dev.sarik.notesmd.note.NoteIndex;
import dev.sarik.notesmd.note.NoteScope;
import dev.sarik.notesmd.util.NotesToast;

import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Shows one note on its own as formatted text and follows links between notes. */
public class NoteViewScreen extends Screen {

	private static final int DISK_CHECK_TICKS = 20;
	private static final int MARGIN = 12;
	private static final int TOP_Y = 10;
	private static final int TOP_HEIGHT = 20;
	private static final int BANNER_HEIGHT = 22;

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
	private FlatButton editButton;
	private FlatButton obsidianButton;
	private FlatButton deleteButton;
	private FlatButton closeButton;
	private FlatButton reloadButton;

	private int pillWidth;
	private int bannerY;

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

	Screen getParent() {
		return parent;
	}

	@Override
	protected void init() {
		backButton = addButton("notes_md.back", this::goBack);
		pinButton = addButton("notes_md.pin", this::togglePin);
		pinButton.setStyle(FlatButton.Style.ACCENT);
		editButton = addButton("notes_md.edit", this::edit);
		obsidianButton = addButton("notes_md.scope.obsidian", () -> note.openInObsidian());
		obsidianButton.setTooltip(Tooltip.create(Component.translatable("notes_md.openInObsidian")));
		deleteButton = addButton("notes_md.delete", this::delete);
		deleteButton.setStyle(FlatButton.Style.DANGER);
		closeButton = addButton("notes_md.close", this::onClose);

		markdownView = addRenderableWidget(new MarkdownView(minecraft, this, MARGIN, TOP_Y + 28,
				width - MARGIN * 2, Math.max(40, height - TOP_Y - 28 - MARGIN)));
		markdownView.setWikiLinkHandler(this::handleWikiLink);
		reloadButton = addButton("notes_md.reload", this::refreshFromDisk);

		inVault = NoteScope.obsidianVaultFor(note.getDiskPath()) != null;
		layoutWidgets();
		markdownView.setNote(note, true);
		markdownView.setScrollAmount(savedScroll);
	}

	@Override
	protected void setInitialFocus() {
	}

	private FlatButton addButton(String key, Runnable action) {
		Component label = Component.translatable(key);
		int buttonWidth = Math.max(TOP_HEIGHT, font.width(label) + 12);
		return addRenderableWidget(new FlatButton(0, 0, buttonWidth, TOP_HEIGHT, label, button -> action.run()));
	}

	/** Places the top row, the banner and the text for the note now shown. */
	private void layoutWidgets() {
		backButton.visible = !backStack.isEmpty();
		obsidianButton.visible = inVault;
		boolean pinned = note.isPinned();
		Component pinLabel = Component.translatable(pinned ? "notes_md.unpin" : "notes_md.pin");
		pinButton.setMessage(pinLabel);
		pinButton.setHighlighted(pinned);
		pinButton.setWidth(font.width(pinLabel) + 12);

		List<FlatButton> buttons = new ArrayList<>();
		int total = -4;
		for (FlatButton button : new FlatButton[] { backButton, pinButton, editButton, obsidianButton, deleteButton, closeButton }) {
			if (button.visible) {
				total += button.getWidth() + 4;
				buttons.add(button);
			}
		}

		// The buttons move to a row of their own when they would leave the title no room
		int buttonY = TOP_Y;
		int room = width - MARGIN * 2 - total - 6;
		if (room < 100) {
			room = width - MARGIN * 2;
			buttonY += TOP_HEIGHT + 4;
		}
		int x = width - MARGIN - total;
		for (FlatButton button : buttons) {
			button.setPosition(x, buttonY);
			x += button.getWidth() + 4;
		}

		String folder = note.getRelativeFolder();
		int natural = font.width(Component.literal(note.getTitle()).withStyle(ChatFormatting.BOLD)) + 16
				+ (folder == null || folder.isEmpty() ? 0 : font.width(folder) + 8);
		pillWidth = Math.min(room, natural);

		bannerY = buttonY + TOP_HEIGHT + 8;
		reloadButton.visible = changedOnDisk;
		reloadButton.active = changedOnDisk;
		reloadButton.setRectangle(reloadButton.getWidth(), 18, width - MARGIN - 2 - reloadButton.getWidth(), bannerY + 2);

		int textY = bannerY + (changedOnDisk ? BANNER_HEIGHT + 2 : 0);
		markdownView.setRectangle(width - MARGIN * 2, Math.max(40, height - textY - MARGIN), MARGIN, textY);
		markdownView.refreshScrollAmount();
	}

	private void onNoteSwitched() {
		inVault = NoteScope.obsidianVaultFor(note.getDiskPath()) != null;
		layoutWidgets();
	}

	@Override
	public void tick() {
		if (++ticks % DISK_CHECK_TICKS == 0 && !changedOnDisk && note.isChangedOnDisk()) {
			changedOnDisk = true;
		}
		// The pin and the banner can change from outside this screen
		layoutWidgets();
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
			layoutWidgets();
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
		// The pinned note must stay one object, or the HUD would not follow changes made to it
		Note pinned = NotesMd.pinnedNote;
		note = pinned != null && resolved.equals(pinned.getDiskPath()) ? pinned : Note.fromPath(resolved);
		changedOnDisk = false;
		onNoteSwitched();
		markdownView.setNote(note, true);
		if (anchor != null && !anchor.isEmpty()) {
			markdownView.scrollToAnchor(anchor, isBlockAnchor);
		}
	}

	private void goBack() {
		if (backStack.isEmpty()) {
			return;
		}
		note = backStack.pop();
		double scroll = scrollStack.pop();
		note.ensureLoaded();
		changedOnDisk = false;
		onNoteSwitched();
		markdownView.setNote(note, false);
		markdownView.setScrollAmount(scroll);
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
					if (!doomed.delete()) {
						NotesToast.saveFailed(doomed.getTitle());
						return;
					}
					minecraft.gui.setScreen(parent);
				}));
	}

	private void togglePin() {
		if (note.isPinned()) {
			NotesMd.pinnedNote = null;
			layoutWidgets();
		} else {
			note.ensureLoaded();
			NotesMd.pinnedNote = note;
			// Closing every screen would throw away what an editor underneath has not saved
			minecraft.gui.setScreen(NoteEditScreen.hasUnsavedEditorInChain(parent) ? parent : null);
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
		GuiDraw.fillPanel(gui, MARGIN, TOP_Y, pillWidth, TOP_HEIGHT);
		GuiDraw.drawBoldText(gui, font, note.getTitle(), MARGIN + 8, TOP_Y + 6, pillWidth - 16, GuiDraw.TEXT_PRIMARY);
		String folder = note.getRelativeFolder();
		if (folder != null && !folder.isEmpty()) {
			int folderX = MARGIN + 16 + font.width(Component.literal(note.getTitle()).withStyle(ChatFormatting.BOLD));
			GuiDraw.drawEllipsizedText(gui, font, folder, folderX, TOP_Y + 6, MARGIN + pillWidth - 8 - folderX, GuiDraw.TEXT_MUTED, true);
		}
		// Drawn first so the Reload button ends up on top of it
		if (changedOnDisk) {
			GuiDraw.fillPanel(gui, MARGIN, bannerY, width - MARGIN * 2, BANNER_HEIGHT, GuiDraw.BANNER_WARN_BG, GuiDraw.BANNER_WARN_BORDER);
			gui.text(font, Component.translatable("notes_md.changedOnDisk"), MARGIN + 6, bannerY + 7, GuiDraw.BANNER_WARN_TEXT, true);
		}
		super.extractRenderState(gui, mouseX, mouseY, partialTicks);
	}

}
