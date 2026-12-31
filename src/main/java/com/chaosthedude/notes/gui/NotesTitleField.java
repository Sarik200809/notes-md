package com.chaosthedude.notes.gui;

import com.chaosthedude.notes.util.RenderUtils;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;

public class NotesTitleField extends EditBox {

	private static final int MAX_TITLE_LENGTH = 255;

	public NotesTitleField(Font font, int x, int y, int width, int height, Component label) {
		super(font, x, y, width, height, label);
		// Minecraft's default of 32 characters would cut off longer note titles
		setMaxLength(MAX_TITLE_LENGTH);
	}

	@Override
	public int getInnerWidth() {
		return getWidth() - 8;
	}

	@Override
	public void renderWidget(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTicks) {
		if (isVisible()) {
			int fillColor = RenderUtils.getBackgroundColor(isActive(), false);
			guiGraphics.fill(getX(), getY(), getX() + getWidth(), getY() + getHeight(), fillColor);
		}

		// Disable bordered to skip rendering the default background
		bordered = false;
		// Without a border the text is drawn in the corner, so move it in while drawing
		int x = getX();
		int y = getY();
		setX(x + 4);
		setY(y + (getHeight() - 8) / 2);
		super.renderWidget(guiGraphics, mouseX, mouseY, partialTicks);
		setX(x);
		setY(y);
		bordered = true;
	}

}
