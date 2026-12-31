package com.chaosthedude.notes.gui;

import com.chaosthedude.notes.util.RenderUtils;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.MultiLineEditBox;
import net.minecraft.network.chat.Component;

public class NotesTextField extends MultiLineEditBox {

	NotesTextField(Font font, int x, int y, int width, int height) {
		super(font, x, y, width, height, Component.empty(), Component.empty());
	}

	@Override
	protected void renderBackground(GuiGraphics guiGraphics) {
		int fillColor = RenderUtils.getBackgroundColor(isActive(), false);
		guiGraphics.fill(getX(), getY(), getX() + getWidth(), getY() + getHeight(), fillColor);
	}

	public void scrollToTop() {
		setScrollAmount(0);
	}

	public void insertText(String text) {
		textField.insertText(text);
	}

}
