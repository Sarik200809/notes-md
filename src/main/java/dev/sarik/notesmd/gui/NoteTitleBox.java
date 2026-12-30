package dev.sarik.notesmd.gui;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;

/**
 * Single-line smoked glass input box, used for note titles and the note search, without vanilla
 * box chrome.
 */
public class NoteTitleBox extends EditBox {

	public static final int MAX_TITLE_LENGTH = 255;

	public NoteTitleBox(Font font, int x, int y, int width, int height, Component narration) {
		super(font, x, y, width, height, narration);
		setMaxLength(MAX_TITLE_LENGTH);
	}

	@Override
	public int getInnerWidth() {
		return Math.max(0, getWidth() - 8);
	}

	@Override
	public void extractWidgetRenderState(GuiGraphicsExtractor gui, int mouseX, int mouseY, float partialTicks) {
		if (isVisible()) {
			int bg = isActive() ? GuiDraw.PANEL_BG_READER : GuiDraw.PANEL_BG_DISABLED;
			int border = isFocused() ? GuiDraw.BORDER_FOCUS : GuiDraw.BORDER_SUBTLE;
			GuiDraw.fillPanel(gui, getX(), getY(), getWidth(), getHeight(), bg, border);
		}

		// Suppress EditBox's default sprite frame. Writing the field instead of calling setBordered
		// keeps the text where a bordered box puts it: padded and vertically centred.
		bordered = false;
		try {
			super.extractWidgetRenderState(gui, mouseX, mouseY, partialTicks);
		} finally {
			bordered = true;
		}
	}

}
