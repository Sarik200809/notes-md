package dev.sarik.notesmd.gui;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * Shared drawing primitives and color tokens for Notes MD screens and widgets.
 */
public final class GuiDraw {

	public static final int PANEL_BG = 0xAA10131A;
	public static final int PANEL_BG_DARK = 0xCC0B0E14;
	public static final int PANEL_BG_HOVER = 0xBB1E2634;
	public static final int PANEL_BG_SELECTED = 0xCC243248;
	public static final int PANEL_BG_DISABLED = 0x770A0C10;

	public static final int BORDER_SUBTLE = 0x66475569;
	public static final int BORDER_DISABLED = 0x44334155;
	public static final int BORDER_FOCUS = 0xFF7DD3FC;
	public static final int BORDER_SELECTED = 0xFF93C5FD;
	public static final int DIVIDER = 0x55334155;

	public static final int SCROLLBAR_TRACK = 0x55090B10;
	public static final int SCROLLBAR_THUMB = 0xAA94A3B8;

	public static final int TEXT_PRIMARY = 0xFFFFFFFF;
	public static final int TEXT_SECONDARY = 0xFFB8C0CC;
	public static final int TEXT_MUTED = 0xFF8492A6;
	public static final int TEXT_DISABLED = 0xFFA0A0A0;
	public static final int TEXT_ACCENT = 0xFFFFD166;
	public static final int TEXT_ERROR = 0xFFFF7070;

	public static final int BANNER_WARN_BG = 0xCC4A3010;
	public static final int BANNER_WARN_BORDER = 0xFFFFB74D;
	public static final int BANNER_WARN_TEXT = 0xFFFFE082;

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

}
