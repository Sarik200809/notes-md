package dev.sarik.notesmd.gui;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;

/**
 * Single-line flat title input box supporting long note titles without vanilla box chrome.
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
			int bg = isActive() ? GuiDraw.PANEL_BG : GuiDraw.PANEL_BG_DISABLED;
			int border = isFocused() ? GuiDraw.BORDER_FOCUS : GuiDraw.BORDER_SUBTLE;
			GuiDraw.fillPanel(gui, getX(), getY(), getWidth(), getHeight(), bg, border);
		}

		// Suppress EditBox's default sprite frame while preserving inner text layout.
		bordered = false;
		super.extractWidgetRenderState(gui, mouseX, mouseY, partialTicks);
		bordered = true;
	}

}
