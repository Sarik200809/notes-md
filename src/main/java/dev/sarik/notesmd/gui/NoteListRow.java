package dev.sarik.notesmd.gui;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;

import dev.sarik.notesmd.config.NotesConfig;
import dev.sarik.notesmd.note.Note;
import dev.sarik.notesmd.note.NoteScope;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.ObjectSelectionList;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;

/** One line of the folder tree in the Workspace's sidebar: a folder or a note. */
public abstract class NoteListRow extends ObjectSelectionList.Entry<NoteListRow> {

	private static final int INSET = 7;
	private static final int INDENT = 8;
	private static final int MAX_INDENT_LEVELS = 5;
	private static final int ACCENT_WIDTH = 2;
	private static final int BG_HOVER = 0x14FFFFFF;
	private static final int INDENT_GUIDE = 0x1AFFFFFF;

	final NoteListScreen screen;
	final NoteListWidget list;
	private final int levels;

	private NoteListRow(NoteListScreen screen, NoteListWidget list, int depth) {
		this.screen = screen;
		this.list = list;
		this.levels = Math.min(depth, MAX_INDENT_LEVELS);
	}

	static NoteListRow forNote(NoteListScreen screen, NoteListWidget list, NoteTreeModel.NoteRow<Note> row) {
		return new NoteEntry(screen, list, row.payload(), row.depth());
	}

	static NoteListRow forFolder(NoteListScreen screen, NoteListWidget list, NoteTreeModel.FolderRow<Note> row) {
		return new FolderEntry(screen, list, row);
	}

	/** The note of this row, or null for a folder. */
	public Note getNote() {
		return null;
	}

	/** The path of the folder of this row, or null for a note. */
	String folderPath() {
		return null;
	}

	/** The list's cursor has landed on this row. */
	abstract void onSelected();

	/** Draws a line for every level above this row and returns where its own content starts. */
	int extractIndent(GuiGraphicsExtractor gui) {
		for (int level = 0; level < levels; level++) {
			GuiDraw.drawVerticalDivider(gui, getX() + INSET + level * INDENT + 2, getY(), getHeight(), INDENT_GUIDE);
		}
		return getX() + INSET + levels * INDENT;
	}

	void extractHighlight(GuiGraphicsExtractor gui, boolean selected, boolean hovering, int accent) {
		if (selected || hovering) {
			gui.fill(getX(), getY(), getX() + getWidth(), getY() + getHeight(),
					selected ? GuiDraw.PANEL_BG_SELECTED : BG_HOVER);
		}
		if (selected) {
			gui.fill(getX(), getY(), getX() + ACCENT_WIDTH, getY() + getHeight(), accent);
		}
	}

	private static final class NoteEntry extends NoteListRow {

		private final Note note;
		private final boolean nested;
		private final String place;
		private final String modified;

		NoteEntry(NoteListScreen screen, NoteListWidget list, Note note, int depth) {
			super(screen, list, depth);
			this.note = note;
			this.nested = depth > 0;
			// The tree already shows the folder of a nested note
			this.place = nested ? scopeName(note) : folderName(note);
			this.modified = formatTime(note.getLastModified());
		}

		@Override
		public Note getNote() {
			return note;
		}

		@Override
		void onSelected() {
			screen.onRowSelected(note);
		}

		private static String folderName(Note note) {
			String folder = NoteTreeModel.normalizeFolder(note.getRelativeFolder());
			return folder.isEmpty() ? scopeName(note) : folder;
		}

		private static String scopeName(Note note) {
			String key = note.getScope() != NoteScope.GLOBAL ? "notes_md.scope.world"
					: NoteScope.isVaultActive() ? "notes_md.scope.obsidian" : "notes_md.scope.global";
			return Component.translatable(key).getString();
		}

		private static String formatTime(long millis) {
			ZonedDateTime time = ZonedDateTime.ofInstant(Instant.ofEpochMilli(millis), ZoneId.systemDefault());
			try {
				return DateTimeFormatter.ofPattern(NotesConfig.dateFormat).format(time);
			} catch (IllegalArgumentException e) {
				return DateTimeFormatter.ofPattern("d MMM yyyy").format(time);
			}
		}

		@Override
		public void extractContent(GuiGraphicsExtractor gui, int mouseX, int mouseY, boolean hovering, float partialTick) {
			Font font = Minecraft.getInstance().font;
			// The note in the reader stays marked while the cursor is on a folder
			boolean selected = note.equals(screen.getSelectedNote());
			extractHighlight(gui, selected, hovering, GuiDraw.BORDER_SELECTED);

			int x = extractIndent(gui);
			int right = getX() + getWidth() - INSET + 1;
			int textWidth = right - x;
			int titleY = getY() + 4;
			int detailY = getY() + 16;

			boolean pinned = note.isPinned();
			GuiDraw.drawEllipsizedText(gui, font, note.getTitle(), x, titleY, textWidth - (pinned ? 10 : 0), GuiDraw.TEXT_PRIMARY, true);
			if (pinned) {
				GuiDraw.drawPin(gui, right - 6, titleY, GuiDraw.TEXT_PRIMARY);
			}

			String time = GuiDraw.ellipsize(font, modified, textWidth);
			int timeWidth = font.width(time);
			int detailColor = selected ? GuiDraw.TEXT_SECONDARY : GuiDraw.TEXT_MUTED;
			GuiDraw.drawEllipsizedText(gui, font, place, x, detailY, textWidth - timeWidth - 6, detailColor, true);
			gui.text(font, time, right - timeWidth, detailY, detailColor, true);
		}

		@Override
		public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
			list.setSelected(this);
			if (event.button() == InputConstants.MOUSE_BUTTON_LEFT && event.x() < getX() + getWidth()) {
				screen.startDrag(note, event.x(), event.y());
			}
			if (doubleClick) {
				open();
			}
			return true;
		}

		@Override
		public boolean keyPressed(KeyEvent event) {
			if (event.isSelection()) {
				list.setSelected(this);
				open();
				return true;
			}
			return super.keyPressed(event);
		}

		private void open() {
			Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
			screen.viewSelected();
		}

		@Override
		public Component getNarration() {
			return Component.literal(note.getTitle());
		}

	}

	private static final class FolderEntry extends NoteListRow {

		private static final int CHEVRON_WIDTH = 9;
		private static final int DROP_FILL = 0x287CC8FF;

		private final NoteTreeModel.FolderRow<Note> folder;

		FolderEntry(NoteListScreen screen, NoteListWidget list, NoteTreeModel.FolderRow<Note> folder) {
			super(screen, list, folder.depth());
			this.folder = folder;
		}

		@Override
		String folderPath() {
			return folder.folderPath();
		}

		@Override
		void onSelected() {
			screen.onFolderSelected(folder.folderPath());
		}

		@Override
		public void extractContent(GuiGraphicsExtractor gui, int mouseX, int mouseY, boolean hovering, float partialTick) {
			Font font = Minecraft.getInstance().font;
			// Where "+ New" will put a note
			boolean active = folder.folderPath().equals(screen.selectedFolder());
			extractHighlight(gui, active, hovering, GuiDraw.BORDER_FOCUS);
			if (folder.folderPath().equals(screen.dropTarget())) {
				gui.fill(getX(), getY(), getX() + getWidth(), getY() + getHeight(), DROP_FILL);
				gui.outline(getX(), getY(), getWidth(), getHeight(), GuiDraw.BORDER_FOCUS);
			}

			int x = extractIndent(gui);
			int right = getX() + getWidth() - INSET + 1;
			int textY = getY() + (getHeight() - 8) / 2;

			gui.text(font, folder.collapsed() ? "▸" : "▾", x, textY,
					hovering ? GuiDraw.TEXT_PRIMARY : GuiDraw.TEXT_MUTED, true);
			String count = Integer.toString(folder.noteCount());
			int countWidth = font.width(count);
			GuiDraw.drawEllipsizedText(gui, font, folder.displayName(), x + CHEVRON_WIDTH, textY,
					right - x - CHEVRON_WIDTH - countWidth - 6, active ? GuiDraw.TEXT_PRIMARY : GuiDraw.TEXT_SECONDARY, true);
			gui.text(font, count, right - countWidth, textY, GuiDraw.TEXT_DISABLED, true);
		}

		@Override
		public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
			if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
				if (event.x() < getX() + getWidth()) {
					screen.startFolderDrag(folder.folderPath(), event.x(), event.y());
				} else {
					screen.toggleFolder(folder.folderPath());
				}
			} else if (event.button() == InputConstants.MOUSE_BUTTON_RIGHT) {
				screen.openFolderMenu(folder.folderPath(), event.x(), event.y());
			}
			return true;
		}

		@Override
		public boolean keyPressed(KeyEvent event) {
			if (event.isSelection() || event.isLeft() && !folder.collapsed() || event.isRight() && folder.collapsed()) {
				screen.toggleFolder(folder.folderPath());
				return true;
			}
			return super.keyPressed(event);
		}

		@Override
		public Component getNarration() {
			return Component.literal(folder.displayName());
		}

	}

}
