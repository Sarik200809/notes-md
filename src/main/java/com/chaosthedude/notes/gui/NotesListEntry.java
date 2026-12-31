package com.chaosthedude.notes.gui;

import com.chaosthedude.notes.Notes;
import com.chaosthedude.notes.config.NotesConfig;
import com.chaosthedude.notes.note.Note;
import com.chaosthedude.notes.util.NotesToast;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.ObjectSelectionList;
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
	private long lastClick;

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
	public void render(GuiGraphics guiGraphics, int index, int top, int left, int width, int height, int mouseX, int mouseY, boolean isHovering, float partialTick) {
		boolean nowPinned = note.isPinned();
		Component header = (nowPinned == cachedHeaderPinned) ? cachedHeader : buildHeaderComponent(note, nowPinned);

		guiGraphics.drawString(mc.font, header, left + 5, top + 5, 0xffffffff);
		guiGraphics.drawString(mc.font, note.getPreview(notesList.getRowWidth() - 10), left + 5, top + 5 + (mc.font.lineHeight + 2), 0xff808080);
		guiGraphics.drawString(mc.font, note.getLastModifiedString(), left + 5, top + 5 + ((mc.font.lineHeight + 2) * 2), 0xff808080);
	}

	@Override
	public boolean mouseClicked(double mouseX, double mouseY, int button) {
		long now = System.currentTimeMillis();
		boolean doubleClick = now - lastClick < 250;
		lastClick = now;
		notesList.selectNote(this);
		if (doubleClick) {
			loadNote();
		}
		return true;
	}

	public void editNote() {
		note.ensureLoaded();
		if (NotesConfig.useInGameEditor || !note.tryOpenExternal()) {
			mc.setScreen(new EditNoteScreen(parentScreen, note));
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
			mc.setScreen(new ViewNoteScreen(parentScreen, note));
		}
	}

	public void togglePin() {
		if (isPinned()) {
			Notes.pinnedNote = null;
		} else {
			note.ensureLoaded();
			Notes.pinnedNote = note;
			mc.setScreen(null);
		}
	}

	public boolean isPinned() {
		return note.isPinned();
	}

	public Note getNote() {
		return note;
	}

	public void deleteNote() {
		mc.setScreen(new NotesConfirmScreen((result) -> {
			if (result) {
				note.delete();
			}

			NotesListEntry.this.mc.setScreen(NotesListEntry.this.parentScreen);
		}, NotesConfirmScreen.deleteQuestion(note), Component.literal(note.getTitle())));
	}

	@Override
	public Component getNarration() {
		return Component.literal(note.getTitle());
	}

}
