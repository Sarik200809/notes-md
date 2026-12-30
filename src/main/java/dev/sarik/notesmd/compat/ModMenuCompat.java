package dev.sarik.notesmd.compat;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;

import dev.sarik.notesmd.gui.NotesConfigScreen;

public final class ModMenuCompat implements ModMenuApi {

	@Override
	public ConfigScreenFactory<?> getModConfigScreenFactory() {
		return NotesConfigScreen::new;
	}

}
