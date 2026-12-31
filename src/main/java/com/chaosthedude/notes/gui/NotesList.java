package com.chaosthedude.notes.gui;

import java.nio.file.Path;

import com.chaosthedude.notes.note.Note;
import com.chaosthedude.notes.util.RenderUtils;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.ObjectSelectionList;

public class NotesList extends ObjectSelectionList<NotesListEntry> {

	private final SelectNoteScreen parentScreen;

	public NotesList(SelectNoteScreen notesScreen, Minecraft mc, int x, int y, int width, int height, int itemHeight) {
		super(mc, width, height, y, itemHeight);
		this.parentScreen = notesScreen;
		setX(x);
		refreshList();
	}

	@Override
	protected int getScrollbarPosition() {
		return getRowLeft() + getRowWidth();
	}

	@Override
	public int getRowWidth() {
		return getWidth();
	}

	@Override
	public void renderWidget(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTicks) {
		enableScissor(guiGraphics);
		for (int i = 0; i < getItemCount(); ++i) {
			if (getRowBottom(i) >= getY() && getRowTop(i) <= getBottom()) {
				int fillColor = RenderUtils.getBackgroundColor(true, children().get(i) == getSelected());
				guiGraphics.fill(getRowLeft(), getRowTop(i), getRowLeft() + getRowWidth(), getRowTop(i) + itemHeight, fillColor);
			}
		}
		renderListItems(guiGraphics, mouseX, mouseY, partialTicks);
		guiGraphics.disableScissor();
		if (getMaxScroll() > 0) {
			int x = getScrollbarPosition();
			int thumb = Math.max(32, getHeight() * getHeight() / getMaxPosition());
			int y = getY() + (int) (getScrollAmount() * (getHeight() - thumb) / getMaxScroll());
			guiGraphics.fill(x, getY(), x + 6, getBottom(), RenderUtils.getBackgroundColor(false, false));
			guiGraphics.fill(x, y, x + 6, y + thumb, RenderUtils.getBackgroundColor(true, true));
		}
	}

	@Override
	protected void renderSelection(GuiGraphics guiGraphics, int top, int width, int height, int outerColor, int innerColor) {
		// Selection is rendered in renderWidget()
	}

	public void refreshList() {
		clearEntries();
		for (Note note : Note.getCurrentNotes()) {
			NotesListEntry entry = new NotesListEntry(this, note);
			if (note.isPinned()) {
				addEntryToTop(entry);
			} else {
				addEntry(entry);
			}
		}
		setScrollAmount(0);
	}

	public void refreshListPreservingScroll() {
		double prevScroll = getScrollAmount();
		Path prevSelected = getSelected() != null ? getSelected().getNote().getCanonicalPath() : null;

		clearEntries();
		NotesListEntry reselect = null;
		for (Note note : Note.getCurrentNotes()) {
			NotesListEntry entry = new NotesListEntry(this, note);
			if (note.isPinned()) {
				addEntryToTop(entry);
			} else {
				addEntry(entry);
			}
			if (prevSelected != null && prevSelected.equals(note.getCanonicalPath())) {
				reselect = entry;
			}
		}
		selectNote(reselect);
		setScrollAmount(Math.min(prevScroll, getMaxScroll()));
	}

	public void selectNote(NotesListEntry entry) {
		setSelected(entry);
		parentScreen.selectNote(entry);
	}

	public SelectNoteScreen getParentScreen() {
		return parentScreen;
	}

}
