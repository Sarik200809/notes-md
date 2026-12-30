package dev.sarik.notesmd.gui;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;

import dev.sarik.notesmd.config.NotesConfig;
import dev.sarik.notesmd.note.Note;
import dev.sarik.notesmd.note.NoteScope;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.ObjectSelectionList;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;

/** One note in the list: title and pin marker, then folder and time of the last change. */
public class NoteListRow extends ObjectSelectionList.Entry<NoteListRow> {

	private static final int INSET = 7;
	private static final int ACCENT_WIDTH = 2;
	private static final int BG_HOVER = 0x14FFFFFF;

	private final NoteListScreen screen;
	private final NoteListWidget list;
	private final Note note;
	private final String folder;
	private final String modified;

	public NoteListRow(NoteListScreen screen, NoteListWidget list, Note note) {
		this.screen = screen;
		this.list = list;
		this.note = note;
		this.folder = folderName(note);
		this.modified = formatTime(note.getLastModified());
	}

	public Note getNote() {
		return note;
	}

	private static String folderName(Note note) {
		String relative = note.getRelativeFolder();
		if (relative != null && !relative.isEmpty()) {
			return relative.endsWith("/") ? relative.substring(0, relative.length() - 1) : relative;
		}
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
		boolean selected = list.getSelected() == this;
		if (selected || hovering) {
			gui.fill(getX(), getY(), getX() + getWidth(), getY() + getHeight(),
					selected ? GuiDraw.PANEL_BG_SELECTED : BG_HOVER);
		}
		if (selected) {
			gui.fill(getX(), getY(), getX() + ACCENT_WIDTH, getY() + getHeight(), GuiDraw.BORDER_SELECTED);
		}

		int x = getX() + INSET;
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
		GuiDraw.drawEllipsizedText(gui, font, folder, x, detailY, textWidth - timeWidth - 6, detailColor, true);
		gui.text(font, time, right - timeWidth, detailY, detailColor, true);
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		list.setSelected(this);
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
