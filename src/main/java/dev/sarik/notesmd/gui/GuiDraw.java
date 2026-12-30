package dev.sarik.notesmd.gui;

import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

/**
 * Shared drawing primitives and color tokens for Notes MD screens and widgets.
 */
public final class GuiDraw {

	// Smoked black panes that float over the open world. Neutral greys, one ice blue for focus.
	public static final int PANEL_BG = 0x7A000000;
	public static final int PANEL_BG_READER = 0x85000000;
	public static final int PANEL_BG_DARK = 0x94000000;
	public static final int PANEL_BG_HOVER = 0x991C222C;
	public static final int PANEL_BG_SELECTED = 0x99263244;
	public static final int PANEL_BG_DISABLED = 0x55000000;

	public static final int BORDER_SUBTLE = 0x2EFFFFFF;
	public static final int BORDER_HOVER = 0x66FFFFFF;
	public static final int BORDER_DISABLED = 0x1AFFFFFF;
	public static final int BORDER_FOCUS = 0xFF7CC8FF;
	public static final int BORDER_SELECTED = 0xFFFFFFFF;
	public static final int DIVIDER = 0x24FFFFFF;

	public static final int SCROLLBAR_TRACK = 0x44000000;
	public static final int SCROLLBAR_THUMB = 0x88FFFFFF;

	public static final int TEXT_PRIMARY = 0xFFFFFFFF;
	public static final int TEXT_SECONDARY = 0xFFC8CDD6;
	public static final int TEXT_MUTED = 0xFFAEB5C1;
	public static final int TEXT_DISABLED = 0xFF7D8590;
	public static final int TEXT_LINK = 0xFF79C0FF;
	public static final int TEXT_DONE = 0xFF7EE787;
	public static final int TEXT_ACCENT = 0xFFF2CC60;
	public static final int TEXT_ERROR = 0xFFFF7B72;

	public static final int BANNER_WARN_BG = 0xAA3A270B;
	public static final int BANNER_WARN_BORDER = 0xFFF2CC60;
	public static final int BANNER_WARN_TEXT = 0xFFFDE68A;

	private static final String ELLIPSIS = "...";

	private GuiDraw() {
	}

	public static void fillPanel(GuiGraphicsExtractor gui, int x, int y, int width, int height) {
		fillPanel(gui, x, y, width, height, PANEL_BG, BORDER_SUBTLE);
	}

	public static void fillPanel(GuiGraphicsExtractor gui, int x, int y, int width, int height, int bgColor, int borderColor) {
		if (width <= 0 || height <= 0) {
			return;
		}
		gui.fill(x, y, x + width, y + height, bgColor);
		if (borderColor != 0) {
			gui.outline(x, y, width, height, borderColor);
		}
	}

	public static void drawBorder(GuiGraphicsExtractor gui, int x, int y, int width, int height, int color) {
		if (width > 0 && height > 0) {
			gui.outline(x, y, width, height, color);
		}
	}

	public static void drawHorizontalDivider(GuiGraphicsExtractor gui, int x, int y, int width, int color) {
		if (width > 0) {
			gui.fill(x, y, x + width, y + 1, color);
		}
	}

	public static void drawVerticalDivider(GuiGraphicsExtractor gui, int x, int y, int height, int color) {
		if (height > 0) {
			gui.fill(x, y, x + 1, y + height, color);
		}
	}

	public static void drawScrollbar(GuiGraphicsExtractor gui, int x, int y, int width, int height, int thumbY, int thumbHeight) {
		gui.fill(x, y, x + width, y + height, SCROLLBAR_TRACK);
		gui.fill(x, thumbY, x + width, thumbY + thumbHeight, SCROLLBAR_THUMB);
	}

	public static String ellipsize(Font font, String text, int maxWidth) {
		if (text == null || text.isEmpty() || maxWidth <= 0) {
			return "";
		}
		if (font.width(text) <= maxWidth) {
			return text;
		}
		int ellipsisW = font.width(ELLIPSIS);
		if (maxWidth <= ellipsisW) {
			return font.plainSubstrByWidth(ELLIPSIS, maxWidth);
		}
		return font.plainSubstrByWidth(text, maxWidth - ellipsisW) + ELLIPSIS;
	}

	public static void drawEllipsizedText(
			GuiGraphicsExtractor gui,
			Font font,
			String text,
			int x,
			int y,
			int maxWidth,
			int color,
			boolean shadow) {
		String fitted = ellipsize(font, text, maxWidth);
		if (!fitted.isEmpty()) {
			gui.text(font, fitted, x, y, color, shadow);
		}
	}

	/** A title in bold, cut short with an ellipsis to fit {@code maxWidth}. */
	public static void drawBoldText(GuiGraphicsExtractor gui, Font font, String text, int x, int y, int maxWidth, int color) {
		int width = maxWidth;
		Component bold = bold(ellipsize(font, text, width));
		// Bold glyphs are wider than the plain ones ellipsize measures
		while (width > 0 && font.width(bold) > maxWidth) {
			width -= 4;
			bold = bold(ellipsize(font, text, width));
		}
		gui.text(font, bold, x, y, color, true);
	}

	private static Component bold(String text) {
		return Component.literal(text).withStyle(ChatFormatting.BOLD);
	}

	/** A 6 by 7 pixel push pin, marking the pinned note. */
	public static void drawPin(GuiGraphicsExtractor gui, int x, int y, int color) {
		gui.fill(x + 1, y, x + 5, y + 1, color);
		gui.fill(x + 2, y + 1, x + 4, y + 3, color);
		gui.fill(x + 1, y + 3, x + 5, y + 4, color);
		gui.fill(x, y + 4, x + 6, y + 5, color);
		gui.fill(x + 2, y + 5, x + 4, y + 7, color);
	}

}
