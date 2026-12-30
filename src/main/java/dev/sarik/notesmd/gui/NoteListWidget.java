package dev.sarik.notesmd.gui;

import java.util.List;

import dev.sarik.notesmd.note.Note;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.ObjectSelectionList;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;

/** Scrolling folder tree of notes in the Workspace's sidebar. */
public class NoteListWidget extends ObjectSelectionList<NoteListRow> {

	private static final int ROW_HEIGHT = 28;
	private static final int FOLDER_HEIGHT = 16;
	private static final int SCROLLBAR_WIDTH = 4;

	private final NoteListScreen screen;
	private boolean populating;

	public NoteListWidget(NoteListScreen screen, Minecraft mc, int x, int y, int width, int height) {
		super(mc, width, height, y, ROW_HEIGHT);
		this.screen = screen;
		setX(x);
	}

	/**
	 * Rebuilds the rows. The cursor goes to the folder {@code cursorFolder} if it has a row, and
	 * otherwise to the row of the note {@code selected}.
	 *
	 * @param reveal scroll the selected note into view instead of staying at {@code scroll}
	 */
	void populate(List<NoteTreeModel.TreeRow<Note>> rows, Note selected, String cursorFolder, double scroll, boolean reveal) {
		populating = true;
		setSelected(null);
		clearEntries();
		NoteListRow noteRow = null;
		NoteListRow folderRow = null;
		for (NoteTreeModel.TreeRow<Note> row : rows) {
			switch (row) {
				case NoteTreeModel.NoteRow<Note> line -> {
					NoteListRow entry = NoteListRow.forNote(screen, this, line);
					addEntry(entry);
					if (selected != null && selected.equals(line.payload())) {
						noteRow = entry;
					}
				}
				case NoteTreeModel.FolderRow<Note> folder -> {
					NoteListRow entry = NoteListRow.forFolder(screen, this, folder);
					addEntry(entry, FOLDER_HEIGHT);
					if (folder.folderPath().equals(cursorFolder)) {
						folderRow = entry;
					}
				}
			}
		}
		NoteListRow cursor = folderRow != null ? folderRow : noteRow;
		setSelected(cursor);
		restoreFocus();
		setScrollAmount(Math.min(scroll, maxScrollAmount()));
		if (reveal && cursor != null) {
			scrollToEntry(cursor);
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
		restoreFocus();
		populating = false;
	}

	/** The path of the folder whose row is at this point, or null. */
	String folderAt(double x, double y) {
		if (!isMouseOver(x, y)) {
			return null;
		}
		NoteListRow row = getEntryAtPosition(x, y);
		return row == null ? null : row.folderPath();
	}

	/** Rows are rebuilt under the keyboard focus, which must not stay on one that is gone. */
	private void restoreFocus() {
		NoteListRow focused = getFocused();
		if (focused != null && !children().contains(focused)) {
			boolean before = populating;
			populating = true;
			setFocused(getSelected());
			populating = before;
		}
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		boolean handled = super.mouseClicked(event, doubleClick);
		// A click on a folder replaces the row that was clicked, which then gets the focus
		restoreFocus();
		return handled;
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		boolean handled = super.keyPressed(event);
		restoreFocus();
		return handled;
	}

	@Override
	public void setSelected(NoteListRow row) {
		super.setSelected(row);
		// Also covers selection by keyboard
		if (screen != null && !populating && row != null) {
			row.onSelected();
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
