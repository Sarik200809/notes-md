package com.chaosthedude.notes.compat;

import com.chaosthedude.notes.gui.NotesConfigScreen;
import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;

public class NotesModMenuImpl implements ModMenuApi {

	@Override
	public ConfigScreenFactory<?> getModConfigScreenFactory() {
		return NotesConfigScreen::new;
	}

}
