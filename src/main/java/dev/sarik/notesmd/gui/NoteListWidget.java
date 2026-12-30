package dev.sarik.notesmd.gui;

import java.nio.file.Path;

import dev.sarik.notesmd.note.Note;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.ObjectSelectionList;

/** Scrolling list of notes, pinned note first. */
public class NoteListWidget extends ObjectSelectionList<NoteListRow> {

	private static final int ROW_HEIGHT = 40;
	private static final int SCROLLBAR_WIDTH = 6;

	private final NoteListScreen screen;

	public NoteListWidget(NoteListScreen screen, Minecraft mc, int x, int y, int width, int height) {
		super(mc, width, height, y, ROW_HEIGHT);
		this.screen = screen;
		setX(x);
	}

	/** Rebuilds the rows, selecting the note at {@code selectPath} if it is still there. */
	void populate(Path selectPath, double scroll) {
		setSelected(null);
		clearEntries();
		NoteListRow reselect = null;
		for (Note note : Note.listCurrentNotes()) {
			NoteListRow row = new NoteListRow(screen, this, note);
			if (note.isPinned()) {
				addEntryToTop(row);
			} else {
				addEntry(row);
			}
			if (selectPath != null && selectPath.equals(note.getCanonicalPath())) {
				reselect = row;
			}
		}
		setSelected(reselect);
		setScrollAmount(Math.min(scroll, maxScrollAmount()));
	}

	Path selectedPath() {
		NoteListRow row = getSelected();
		return row != null ? row.getNote().getCanonicalPath() : null;
	}

	@Override
	public void setSelected(NoteListRow row) {
		super.setSelected(row);
		// Also covers selection by keyboard
		if (screen != null) {
			screen.updateButtons();
		}
	}

	@Override
	public int getRowWidth() {
		return getWidth() - SCROLLBAR_WIDTH - 2;
	}

	@Override
	public int getRowLeft() {
		return getX();
	}

	@Override
	protected int scrollBarX() {
		return getRight() - SCROLLBAR_WIDTH;
	}

	@Override
	protected void extractListBackground(GuiGraphicsExtractor gui) {
		gui.fill(getX(), getY(), getRight(), getBottom(), GuiDraw.PANEL_BG);
	}

	@Override
	protected void extractListSeparators(GuiGraphicsExtractor gui) {
	}

	@Override
	protected void extractSelection(GuiGraphicsExtractor gui, NoteListRow row, int color) {
		// The row draws its own highlight
	}

	@Override
	protected void extractScrollbar(GuiGraphicsExtractor gui, int mouseX, int mouseY) {
		if (scrollable()) {
			GuiDraw.drawScrollbar(gui, scrollBarX(), getY(), SCROLLBAR_WIDTH, getHeight(), scrollBarY(), scrollerHeight());
		}
	}

}
