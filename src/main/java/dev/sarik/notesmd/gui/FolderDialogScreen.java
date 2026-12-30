package dev.sarik.notesmd.gui;

import java.util.HashSet;
import java.util.Set;
import java.util.function.Predicate;

import dev.sarik.notesmd.note.Note;
import dev.sarik.notesmd.note.NoteScope;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

/**
 * Smoked glass dialog asking for the name of a folder, either a new one or a new name for one that
 * exists, centered over the live world.
 */
public class FolderDialogScreen extends Screen {

	private static final int MAX_DIALOG_WIDTH = 280;
	private static final int PADDING = 14;
	private static final int BUTTON_WIDTH = 92;
	private static final int BUTTON_HEIGHT = 20;
	private static final int BUTTON_GAP = 12;
	private static final int FIELD_HEIGHT = 20;
	private static final int MAX_PATH_LENGTH = 1024;

	private final Screen parent;
	private final NoteScope scope;
	// The folder the new or renamed one is in, or "" for the top
	private final String parentFolder;
	// The folder being renamed, or null when creating one
	private final String oldPath;
	private final Predicate<String> action;

	private String draft;
	private Set<String> existing = Set.of();
	// The path the name stands for, or null while it cannot be used
	private String path;
	private Component error;

	private NoteTitleBox nameBox;
	private FlatButton confirmButton;
	private int dialogX;
	private int dialogY;
	private int dialogW;
	private int dialogH;
	private int fieldY;

	private FolderDialogScreen(Screen parent, NoteScope scope, String parentFolder, String oldPath, Predicate<String> action) {
		super(oldPath == null
				? Component.translatableWithFallback("notes_md.newFolder", "New folder")
				: Component.translatableWithFallback("notes_md.renameFolder", "Rename folder"));
		this.parent = parent;
		this.scope = scope;
		this.parentFolder = parentFolder;
		this.oldPath = oldPath;
		this.action = action;
		this.draft = oldPath == null ? "" : oldPath.substring(oldPath.lastIndexOf('/') + 1);
	}

	/**
	 * @param action makes the folder at the path it is given, which may be several folders deep, and
	 *               returns false if that failed
	 */
	public static FolderDialogScreen create(Screen parent, NoteScope scope, String parentFolder, Predicate<String> action) {
		return new FolderDialogScreen(parent, scope, parentFolder, null, action);
	}

	/** @param action renames the folder to the path it is given and returns false if that failed */
	public static FolderDialogScreen rename(Screen parent, NoteScope scope, String oldPath, Predicate<String> action) {
		return new FolderDialogScreen(parent, scope, oldPath.substring(0, Math.max(0, oldPath.lastIndexOf('/'))), oldPath,
				action);
	}

	@Override
	protected void init() {
		existing = new HashSet<>(Note.listFoldersInScope(scope));
		dialogW = Math.min(MAX_DIALOG_WIDTH, Math.max(220, width - 32));
		int subtitleHeight = hasSubtitle() ? font.lineHeight + 4 : 0;
		// Title, divider, the folder it goes in, the field, a line for what is wrong, the buttons
		int fieldOffset = PADDING + font.lineHeight + 16 + subtitleHeight;
		dialogH = fieldOffset + FIELD_HEIGHT + font.lineHeight + 14 + BUTTON_HEIGHT + PADDING;
		dialogX = (width - dialogW) / 2;
		dialogY = (height - dialogH) / 2;
		fieldY = dialogY + fieldOffset;

		Component label = Component.translatableWithFallback("notes_md.folderName", "Folder name");
		nameBox = addRenderableWidget(new NoteTitleBox(font, dialogX + PADDING, fieldY, dialogW - PADDING * 2, FIELD_HEIGHT,
				label));
		nameBox.setMaxLength(MAX_PATH_LENGTH);
		nameBox.setHint(label.copy().withColor(GuiDraw.TEXT_MUTED & 0xFFFFFF));
		nameBox.setValue(draft);
		nameBox.setResponder(text -> {
			draft = text;
			validate();
		});

		int buttonX = dialogX + (dialogW - BUTTON_WIDTH * 2 - BUTTON_GAP) / 2;
		int buttonY = dialogY + dialogH - PADDING - BUTTON_HEIGHT;
		confirmButton = addRenderableWidget(new FlatButton(buttonX, buttonY, BUTTON_WIDTH, BUTTON_HEIGHT,
				oldPath == null
						? Component.translatableWithFallback("notes_md.create", "Create")
						: Component.translatableWithFallback("notes_md.rename", "Rename"),
				button -> submit()));
		addRenderableWidget(new FlatButton(buttonX + BUTTON_WIDTH + BUTTON_GAP, buttonY, BUTTON_WIDTH, BUTTON_HEIGHT,
				Component.translatable("notes_md.cancel"), button -> onClose()));
		validate();
	}

	@Override
	protected void setInitialFocus() {
		setFocused(nameBox);
	}

	private boolean hasSubtitle() {
		return oldPath == null && !parentFolder.isEmpty();
	}

	private void validate() {
		path = null;
		error = null;
		String input = draft.trim();
		// Renaming keeps the folder where it is
		boolean moves = oldPath != null && (input.indexOf('/') >= 0 || input.indexOf('\\') >= 0);
		if (!input.isEmpty()) {
			String name = NoteTreeModel.normalizeFolder(input);
			String candidate = parentFolder.isEmpty() ? name : parentFolder + "/" + name;
			if (moves || name.isEmpty() || !Note.isValidFolderPath(candidate)) {
				error = Component.translatableWithFallback("notes_md.folder.invalid", "Invalid folder path");
			} else if (!candidate.equals(oldPath) && existing.contains(candidate)) {
				error = Component.translatableWithFallback("notes_md.folderExists", "A folder with that name already exists");
			} else {
				path = candidate;
			}
		}
		confirmButton.active = path != null;
	}

	private void submit() {
		if (path == null) {
			return;
		}
		if (path.equals(oldPath)) {
			onClose();
			return;
		}
		if (!action.test(path)) {
			error = oldPath == null
					? Component.translatableWithFallback("notes_md.folderCreateFailed", "Could not create folder")
					: Component.translatableWithFallback("notes_md.folderActionFailed", "Could not update folder");
			return;
		}
		onClose();
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		boolean enter = event.key() == InputConstants.KEY_RETURN || event.key() == InputConstants.KEY_NUMPADENTER;
		// On a button, Enter presses that button
		if (enter && (getFocused() == null || getFocused() == nameBox)) {
			submit();
			return true;
		}
		return super.keyPressed(event);
	}

	@Override
	public void onClose() {
		minecraft.gui.setScreen(parent);
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor gui, int mouseX, int mouseY, float partialTicks) {
		// No blur and no dimming over a world: only the dialog itself is drawn
		if (minecraft.level == null) {
			super.extractBackground(gui, mouseX, mouseY, partialTicks);
		} else {
			minecraft.gui.hud.extractDeferredSubtitles();
		}
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor gui, int mouseX, int mouseY, float partialTicks) {
		GuiDraw.fillPanel(gui, dialogX, dialogY, dialogW, dialogH, GuiDraw.PANEL_BG_DARK, GuiDraw.BORDER_SUBTLE);

		int centerX = dialogX + dialogW / 2;
		int titleY = dialogY + PADDING;
		gui.centeredText(font, title, centerX, titleY, GuiDraw.TEXT_PRIMARY);
		GuiDraw.drawHorizontalDivider(gui, dialogX + PADDING, titleY + font.lineHeight + 6, dialogW - PADDING * 2, GuiDraw.DIVIDER);
		if (hasSubtitle()) {
			String subtitle = Component.translatableWithFallback("notes_md.folderIn", "In: %s", parentFolder).getString();
			gui.centeredText(font, GuiDraw.ellipsize(font, subtitle, dialogW - PADDING * 2), centerX,
					titleY + font.lineHeight + 14, GuiDraw.TEXT_MUTED);
		}
		if (error != null) {
			gui.centeredText(font, GuiDraw.ellipsize(font, error.getString(), dialogW - PADDING * 2), centerX,
					fieldY + FIELD_HEIGHT + 5, GuiDraw.TEXT_ERROR);
		}

		super.extractRenderState(gui, mouseX, mouseY, partialTicks);
	}

}
