package com.chaosthedude.notes.gui;

import com.chaosthedude.notes.note.Note;

import it.unimi.dsi.fastutil.booleans.BooleanConsumer;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.network.chat.Component;

public class NotesConfirmScreen extends ConfirmScreen {

	private final Note editedNote;

	public NotesConfirmScreen(BooleanConsumer callbackFunction, Component title, Component subtitle) {
		this(callbackFunction, title, subtitle, null);
	}

	/** @param editedNote the note whose unsaved text this question is about */
	public NotesConfirmScreen(BooleanConsumer callbackFunction, Component title, Component subtitle, Note editedNote) {
		super(callbackFunction, title, subtitle);
		this.editedNote = editedNote;
	}

	public static Component deleteQuestion(Note note) {
		return Component.translatable(note.isDeletedToTrash() ? "notes.confirmTrash" : "notes.confirmDelete");
	}

	public Note getEditedNote() {
		return editedNote;
	}

	@Override
	protected void addButtons(int y) {
		addExitButton(new NotesButton(this.width / 2 - 155, y, 150, 20, Component.translatable("gui.yes"), (button) -> {
			callback.accept(true);
		}));
		addExitButton(new NotesButton(this.width / 2 - 155 + 160, y, 150, 20, Component.translatable("gui.no"), (button) -> {
			callback.accept(false);
		}));
	}

}
