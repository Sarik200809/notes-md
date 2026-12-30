package dev.sarik.notesmd.gui;

import java.util.List;

import dev.sarik.notesmd.note.Note;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.ObjectSelectionList;

/** Scrolling list of notes in the Workspace's sidebar. */
public class NoteListWidget extends ObjectSelectionList<NoteListRow> {

	private static final int ROW_HEIGHT = 28;
	private static final int SCROLLBAR_WIDTH = 4;

	private final NoteListScreen screen;
	private boolean populating;

	public NoteListWidget(NoteListScreen screen, Minecraft mc, int x, int y, int width, int height) {
		super(mc, width, height, y, ROW_HEIGHT);
		this.screen = screen;
		setX(x);
	}

	/**
	 * Rebuilds the rows and highlights {@code selected} if it is among them.
	 *
	 * @param reveal scroll the highlighted row into view instead of staying at {@code scroll}
	 */
	void populate(List<Note> notes, Note selected, double scroll, boolean reveal) {
		populating = true;
		setSelected(null);
		clearEntries();
		NoteListRow reselect = null;
		for (Note note : notes) {
			NoteListRow row = new NoteListRow(screen, this, note);
			addEntry(row);
			if (selected != null && selected.equals(note)) {
				reselect = row;
			}
		}
		setSelected(reselect);
		setScrollAmount(Math.min(scroll, maxScrollAmount()));
		if (reveal && reselect != null) {
			scrollToEntry(reselect);
		}
		populating = false;
	}

	/** Highlights the row of a note that was opened some other way, or none if it is not listed. */
	void highlight(Note note) {
		NoteListRow match = null;
		for (NoteListRow row : children()) {
			if (note != null && note.equals(row.getNote())) {
				match = row;
				break;
			}
		}
		populating = true;
		setSelected(match);
		populating = false;
	}

	@Override
	public void setSelected(NoteListRow row) {
		super.setSelected(row);
		// Also covers selection by keyboard
		if (screen != null && !populating && row != null) {
			screen.onRowSelected(row.getNote());
		}
	}

	@Override
	public int getRowWidth() {
		return getWidth() - (scrollable() ? SCROLLBAR_WIDTH + 1 : 0);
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
		// The sidebar pane behind the list is the background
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
