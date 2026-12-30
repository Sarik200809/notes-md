package dev.sarik.notesmd.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

/**
 * Flat dark button with distinct active, hover, focus, highlighted, and disabled states.
 */
public class FlatButton extends Button {

	private boolean highlighted;

	public FlatButton(int x, int y, int width, int height, Component label, OnPress onPress) {
		super(x, y, width, height, label, onPress, DEFAULT_NARRATION);
	}

	public void setHighlighted(boolean highlighted) {
		this.highlighted = highlighted;
	}

	@Override
	public void extractContents(GuiGraphicsExtractor gui, int mouseX, int mouseY, float partialTicks) {
		if (!visible) {
			return;
		}
		Minecraft mc = Minecraft.getInstance();
		int bgColor;
		int borderColor;
		int textColor;

		if (!active) {
			bgColor = GuiDraw.PANEL_BG_DISABLED;
			borderColor = GuiDraw.BORDER_DISABLED;
			textColor = GuiDraw.TEXT_DISABLED;
		} else if (highlighted) {
			bgColor = isHovered ? GuiDraw.PANEL_BG_HOVER : GuiDraw.PANEL_BG_SELECTED;
			borderColor = GuiDraw.TEXT_ACCENT;
			textColor = GuiDraw.TEXT_PRIMARY;
		} else if (isHovered) {
			bgColor = GuiDraw.PANEL_BG_HOVER;
			borderColor = GuiDraw.BORDER_FOCUS;
			textColor = GuiDraw.TEXT_PRIMARY;
		} else {
			bgColor = GuiDraw.PANEL_BG;
			borderColor = GuiDraw.BORDER_SUBTLE;
			textColor = GuiDraw.TEXT_PRIMARY;
		}

		GuiDraw.fillPanel(gui, getX(), getY(), getWidth(), getHeight(), bgColor, borderColor);
		gui.centeredText(mc.font, getMessage(), getX() + getWidth() / 2, getY() + (getHeight() - 8) / 2, textColor);

		if (isFocused() && mc.getLastInputType().isKeyboard()) {
			GuiDraw.drawBorder(gui, getX(), getY(), getWidth(), getHeight(), GuiDraw.BORDER_FOCUS);
		}
	}

}
