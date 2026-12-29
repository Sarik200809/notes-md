package com.chaosthedude.notes.gui;

import com.chaosthedude.notes.Notes;
import com.chaosthedude.notes.config.NotesConfig;
import com.chaosthedude.notes.note.Note;
import com.chaosthedude.notes.util.NotesToast;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.ObjectSelectionList;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.sounds.SoundEvents;

public class NotesListEntry extends ObjectSelectionList.Entry<NotesListEntry> {

	private final Minecraft mc;
	private final SelectNoteScreen parentScreen;
	private final Note note;
	private final NotesList notesList;
	private final Component cachedHeader;
	private boolean cachedHeaderPinned;

	public NotesListEntry(NotesList notesList, Note note) {
		this.notesList = notesList;
		this.note = note;
		this.parentScreen = notesList.getParentScreen();
		this.mc = Minecraft.getInstance();
		this.cachedHeaderPinned = note.isPinned();
		this.cachedHeader = buildHeaderComponent(note, cachedHeaderPinned);
	}

	private static Component buildHeaderComponent(Note note, boolean pinned) {
		MutableComponent header = Component.empty();
		String folder = note.getRelativeFolder();
		if (folder != null && !folder.isEmpty()) {
			header.append(Component.literal(folder).withColor(0xff7a869a));
		}
		header.append(Component.literal(note.getTitle()).withColor(0xffffffff));
		header.append(Component.literal(" (").withColor(0xff808080)
				.append(Component.translatable(note.getScope().getUnlocalizedName()).withColor(0xff808080))
				.append(Component.literal(") ").withColor(0xff808080)));
		if (pinned) {
			header.append(Component.translatable("notes.pinned").withColor(0xffffd166));
		}
		return header;
	}

	@Override
	public void extractContent(GuiGraphicsExtractor guiGraphics, int mouseX, int mouseY, boolean isHovering, float partialTick) {
		boolean nowPinned = note.isPinned();
		Component header = (nowPinned == cachedHeaderPinned) ? cachedHeader : buildHeaderComponent(note, nowPinned);

		guiGraphics.text(mc.font, header, getX() + 5, getY() + 5, 0xffffffff);
		guiGraphics.text(mc.font, note.getPreview(notesList.getRowWidth() - 10), getX() + 5, getY() + 5 + (mc.font.lineHeight + 2), 0xff808080);
		guiGraphics.text(mc.font, note.getLastModifiedString(), getX() + 5, getY() + 5 + ((mc.font.lineHeight + 2) * 2), 0xff808080);
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		notesList.selectNote(this);
		if (doubleClick) {
			loadNote();
		}
		return true;
	}

	public void editNote() {
		note.ensureLoaded();
		if (NotesConfig.useInGameEditor || !note.tryOpenExternal()) {
			mc.gui.setScreen(new EditNoteScreen(parentScreen, note));
		}
	}

	public void copyNote() {
		if (!note.copy()) {
			NotesToast.saveFailed(note.getTitle());
		}
		notesList.refreshList();
	}

	public void loadNote() {
		note.ensureLoaded();
		mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
		if (NotesConfig.useInGameViewer || !note.tryOpenExternal()) {
			mc.gui.setScreen(new ViewNoteScreen(parentScreen, note));
		}
	}

	public void togglePin() {
		if (isPinned()) {
			Notes.pinnedNote = null;
		} else {
			note.ensureLoaded();
			Notes.pinnedNote = note;
			mc.gui.setScreen(null);
		}
	}

	public boolean isPinned() {
		return note.isPinned();
	}

	public Note getNote() {
		return note;
	}

	public void deleteNote() {
		mc.gui.setScreen(new NotesConfirmScreen((result) -> {
			if (result) {
				note.delete();
			}

			NotesListEntry.this.mc.gui.setScreen(NotesListEntry.this.parentScreen);
		}, Component.translatable("notes.confirmDelete"), Component.literal(note.getTitle())));
	}

	@Override
	public Component getNarration() {
		return Component.literal(note.getTitle());
	}

}
