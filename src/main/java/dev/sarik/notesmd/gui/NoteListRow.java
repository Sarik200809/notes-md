package dev.sarik.notesmd.gui;

import dev.sarik.notesmd.note.Note;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.ObjectSelectionList;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;

/** One note in the list: folder, title and scope, then a preview and the date. */
public class NoteListRow extends ObjectSelectionList.Entry<NoteListRow> {

	private static final int INSET = 5;

	private final NoteListScreen screen;
	private final NoteListWidget list;
	private final Note note;

	public NoteListRow(NoteListScreen screen, NoteListWidget list, Note note) {
		this.screen = screen;
		this.list = list;
		this.note = note;
	}

	public Note getNote() {
		return note;
	}

	@Override
	public void extractContent(GuiGraphicsExtractor gui, int mouseX, int mouseY, boolean hovering, float partialTick) {
		Font font = Minecraft.getInstance().font;
		boolean selected = list.getSelected() == this;
		int background = selected ? GuiDraw.PANEL_BG_SELECTED : hovering ? GuiDraw.PANEL_BG_HOVER : GuiDraw.PANEL_BG;
		gui.fill(getX(), getY(), getX() + getWidth(), getY() + getHeight() - 1, background);
		if (selected) {
			gui.outline(getX(), getY(), getWidth(), getHeight() - 1, GuiDraw.BORDER_SELECTED);
		}

		int x = getX() + INSET;
		int y = getY() + INSET;
		int textWidth = getWidth() - INSET * 2;
		int step = font.lineHeight + 2;

		String scope = " (" + Component.translatable(note.getScope().translationKey()).getString() + ")";
		String pinned = note.isPinned() ? " " + Component.translatable("notes_md.pinned").getString() : "";
		int nameWidth = Math.max(0, textWidth - font.width(scope) - font.width(pinned));

		String relative = note.getRelativeFolder();
		String folder = relative == null ? "" : GuiDraw.ellipsize(font, relative, nameWidth / 2);
		String name = GuiDraw.ellipsize(font, note.getTitle(), nameWidth - font.width(folder));

		int nextX = x;
		gui.text(font, folder, nextX, y, GuiDraw.TEXT_MUTED, true);
		nextX += font.width(folder);
		gui.text(font, name, nextX, y, GuiDraw.TEXT_PRIMARY, true);
		nextX += font.width(name);
		gui.text(font, scope, nextX, y, GuiDraw.TEXT_MUTED, true);
		nextX += font.width(scope);
		gui.text(font, pinned, nextX, y, GuiDraw.TEXT_ACCENT, true);

		gui.text(font, note.getPreview(textWidth), x, y + step, GuiDraw.TEXT_SECONDARY, true);
		GuiDraw.drawEllipsizedText(gui, font, note.getLastModifiedString(), x, y + step * 2, textWidth, GuiDraw.TEXT_MUTED, true);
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
