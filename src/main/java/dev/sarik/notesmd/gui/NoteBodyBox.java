package dev.sarik.notesmd.gui;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.MultiLineEditBox;
import net.minecraft.network.chat.Component;

/**
 * Multi-line note body editor with flat frame styling and programmatic text insertion.
 */
public class NoteBodyBox extends MultiLineEditBox {

	public NoteBodyBox(Font font, int x, int y, int width, int height) {
		super(font, x, y, width, height, Component.empty(), Component.empty(),
				GuiDraw.TEXT_PRIMARY, true, GuiDraw.TEXT_PRIMARY, true, true);
	}

	@Override
	protected void extractBackground(GuiGraphicsExtractor gui) {
		int bg = isActive() ? GuiDraw.PANEL_BG : GuiDraw.PANEL_BG_DISABLED;
		int border = isFocused() ? GuiDraw.BORDER_FOCUS : GuiDraw.BORDER_SUBTLE;
		GuiDraw.fillPanel(gui, getX(), getY(), getWidth(), getHeight(), bg, border);
	}

	@Override
	protected void extractScrollbar(GuiGraphicsExtractor gui, int mouseX, int mouseY) {
		if (scrollable()) {
			GuiDraw.drawScrollbar(gui, scrollBarX(), getY(), 6, getHeight(), scrollBarY(), scrollerHeight());
		}
	}

	public void insertText(String text) {
		if (text != null && !text.isEmpty()) {
			textField.insertText(text);
		}
	}

}
