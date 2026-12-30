package dev.sarik.notesmd.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

/**
 * Flat smoked glass button with sharp corners and distinct hover, focus, highlighted and disabled
 * states.
 */
public class FlatButton extends Button {

	public enum Style {
		/** Smoked fill with a hairline border. */
		DEFAULT,
		/** Text only until hovered. */
		GHOST,
		/** Turns coral on hover, for actions that lose something. */
		DANGER,
		/** A toggle that is switched on: brighter border and a white underline. */
		ACTIVE,
		/** Warm gold highlight, for key actions like pinning a note to the HUD. */
		ACCENT
	}

	private Style style = Style.DEFAULT;
	private boolean highlighted;
	private boolean frameless;
	private boolean takesFocus = true;

	public FlatButton(int x, int y, int width, int height, Component label, OnPress onPress) {
		super(x, y, width, height, label, onPress, DEFAULT_NARRATION);
	}

	public void setStyle(Style style) {
		this.style = style != null ? style : Style.DEFAULT;
	}

	/** Drops the fill and border until hovered, for a DANGER button among GHOST ones. */
	public void setFrameless(boolean frameless) {
		this.frameless = frameless;
	}

	/** Off for toolbar buttons, so that clicking one leaves the cursor in the text. */
	public void setTakesFocus(boolean takesFocus) {
		this.takesFocus = takesFocus;
	}

	public void setHighlighted(boolean highlighted) {
		this.highlighted = highlighted;
	}

	@Override
	public boolean shouldTakeFocusAfterInteraction() {
		return takesFocus;
	}

	@Override
	public void extractContents(GuiGraphicsExtractor gui, int mouseX, int mouseY, float partialTicks) {
		if (!visible) {
			return;
		}
		Minecraft mc = Minecraft.getInstance();
		boolean ghost = style == Style.GHOST || frameless;
		int bgColor = ghost ? 0 : GuiDraw.PANEL_BG_READER;
		int borderColor = ghost ? 0 : GuiDraw.BORDER_SUBTLE;
		int textColor = ghost ? GuiDraw.TEXT_SECONDARY : GuiDraw.TEXT_PRIMARY;

		if (!active) {
			bgColor = ghost ? 0 : GuiDraw.PANEL_BG_DISABLED;
			borderColor = ghost ? 0 : GuiDraw.BORDER_DISABLED;
			textColor = GuiDraw.TEXT_DISABLED;
		} else if (style == Style.ACCENT) {
			if (highlighted) {
				bgColor = isHovered ? 0xC44A3710 : 0xA63B2C0D;
				borderColor = GuiDraw.TEXT_ACCENT;
				textColor = 0xFFFFF3C4;
			} else {
				bgColor = isHovered ? 0xB03D2E0E : 0x8C2A200A;
				borderColor = isHovered ? GuiDraw.TEXT_ACCENT : 0xCCF2CC60;
				textColor = isHovered ? 0xFFFFF3C4 : GuiDraw.TEXT_ACCENT;
			}
		} else if (highlighted) {
			bgColor = isHovered ? GuiDraw.PANEL_BG_HOVER : GuiDraw.PANEL_BG_SELECTED;
			borderColor = GuiDraw.BORDER_SELECTED;
			textColor = GuiDraw.TEXT_PRIMARY;
		} else if (isHovered) {
			bgColor = GuiDraw.PANEL_BG_HOVER;
			borderColor = style == Style.DANGER ? GuiDraw.TEXT_ERROR : GuiDraw.BORDER_HOVER;
			textColor = style == Style.DANGER ? GuiDraw.TEXT_ERROR : GuiDraw.TEXT_PRIMARY;
		} else if (style == Style.ACTIVE) {
			borderColor = GuiDraw.BORDER_HOVER;
		}

		GuiDraw.fillPanel(gui, getX(), getY(), getWidth(), getHeight(), bgColor, borderColor);
		if (style == Style.ACTIVE) {
			gui.fill(getX(), getY() + getHeight() - 2, getX() + getWidth(), getY() + getHeight(), GuiDraw.BORDER_SELECTED);
		}
		gui.centeredText(mc.font, getMessage(), getX() + getWidth() / 2, getY() + (getHeight() - 8) / 2, textColor);

		if (isFocused() && mc.getLastInputType().isKeyboard()) {
			GuiDraw.drawBorder(gui, getX(), getY(), getWidth(), getHeight(), GuiDraw.BORDER_FOCUS);
		}
	}

}
