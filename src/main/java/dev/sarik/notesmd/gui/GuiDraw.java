package dev.sarik.notesmd.gui;

import java.util.List;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;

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

	/** A 10 by 9 pixel folder outline with a plus at its bottom right. */
	public static void drawFolderPlus(GuiGraphicsExtractor gui, int x, int y, int color) {
		gui.fill(x, y, x + 3, y + 1, color);
		gui.fill(x, y + 1, x + 8, y + 2, color);
		gui.fill(x, y + 2, x + 1, y + 7, color);
		gui.fill(x + 7, y + 2, x + 8, y + 3, color);
		gui.fill(x + 1, y + 6, x + 4, y + 7, color);
		gui.fill(x + 5, y + 6, x + 10, y + 7, color);
		gui.fill(x + 7, y + 4, x + 8, y + 9, color);
	}

	/** An 8 by 7 pixel folder. */
	public static void drawFolderIcon(GuiGraphicsExtractor gui, int x, int y, int color) {
		gui.fill(x, y, x + 3, y + 1, color);
		gui.fill(x, y + 1, x + 8, y + 7, color);
	}

	/**
	 * A small floating menu, used for a folder's actions and for choosing a note's folder. The screen
	 * that opens it draws it last and hands it the mouse first.
	 */
	static final class PopupMenu {

		record Item(String label, Runnable action) {
		}

		private static final int ROW_HEIGHT = 16;
		private static final int MAX_ROWS = 8;
		private static final int MAX_WIDTH = 200;
		// Denser than a pane, so that the text underneath does not show through the words
		private static final int BACKGROUND = 0xEB0C0E12;
		private static final int HOVER = 0x22FFFFFF;

		private final List<Item> items;
		private final Item footer;
		private final int selected;
		private final int x;
		private final int y;
		private final int width;
		private final int height;
		private final int rows;
		private int first;

		/**
		 * @param footer   an item kept below a divider, outside the scrolling part, or null
		 * @param selected index of the item to mark, or -1
		 */
		PopupMenu(Font font, List<Item> items, Item footer, int selected, int anchorX, int anchorY, int minWidth,
				int screenWidth, int screenHeight) {
			this.items = List.copyOf(items);
			this.footer = footer;
			this.selected = selected;

			int widest = footer == null ? 0 : font.width(footer.label());
			for (Item item : items) {
				widest = Math.max(widest, font.width(item.label()));
			}
			width = Math.min(Math.max(minWidth, widest + 18), Math.min(MAX_WIDTH, screenWidth - 8));
			int footerHeight = footer == null ? 0 : ROW_HEIGHT + 3;
			int fitting = Math.max(1, (screenHeight - 12 - footerHeight) / ROW_HEIGHT);
			rows = Math.min(items.size(), Math.min(MAX_ROWS, fitting));
			height = rows * ROW_HEIGHT + footerHeight + 4;
			x = Math.max(4, Math.min(anchorX, screenWidth - width - 4));
			y = Math.max(4, Math.min(anchorY, screenHeight - height - 4));
			first = Math.max(0, Math.min(selected - rows / 2, items.size() - rows));
		}

		boolean contains(double mouseX, double mouseY) {
			return mouseX >= x && mouseX < x + width && mouseY >= y && mouseY < y + height;
		}

		void scroll(double amount) {
			first = Math.max(0, Math.min(first - (int) Math.signum(amount), items.size() - rows));
		}

		/** Runs the item under the mouse, if there is one. */
		void click(double mouseX, double mouseY) {
			Item item = itemAt(mouseX, mouseY);
			if (item != null) {
				Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
				item.action().run();
			}
		}

		private Item itemAt(double mouseX, double mouseY) {
			if (!contains(mouseX, mouseY) || mouseY < y + 2) {
				return null;
			}
			int row = (int) (mouseY - y - 2) / ROW_HEIGHT;
			if (row < rows) {
				return items.get(first + row);
			}
			return footer != null && mouseY >= footerY() && mouseY < footerY() + ROW_HEIGHT ? footer : null;
		}

		private int footerY() {
			return y + 2 + rows * ROW_HEIGHT + 3;
		}

		void extract(GuiGraphicsExtractor gui, Font font, int mouseX, int mouseY) {
			gui.nextStratum();
			fillPanel(gui, x, y, width, height, BACKGROUND, BORDER_SUBTLE);
			Item hovered = itemAt(mouseX, mouseY);
			for (int row = 0; row < rows; row++) {
				Item item = items.get(first + row);
				extractRow(gui, font, item, y + 2 + row * ROW_HEIGHT, item == hovered, first + row == selected);
			}
			if (items.size() > rows) {
				int track = rows * ROW_HEIGHT;
				int thumb = Math.max(8, track * rows / items.size());
				int thumbY = y + 2 + (track - thumb) * first / (items.size() - rows);
				drawScrollbar(gui, x + width - 3, y + 2, 2, track, thumbY, thumb);
			}
			if (footer != null) {
				drawHorizontalDivider(gui, x + 4, footerY() - 2, width - 8, DIVIDER);
				extractRow(gui, font, footer, footerY(), footer == hovered, false);
			}
		}

		private void extractRow(GuiGraphicsExtractor gui, Font font, Item item, int rowY, boolean hovered, boolean marked) {
			if (hovered) {
				gui.fill(x + 1, rowY, x + width - 1, rowY + ROW_HEIGHT, HOVER);
			}
			if (marked) {
				gui.fill(x + 1, rowY, x + 3, rowY + ROW_HEIGHT, BORDER_FOCUS);
			}
			drawEllipsizedText(gui, font, item.label(), x + 8, rowY + 4, width - 14,
					hovered || marked ? TEXT_PRIMARY : TEXT_SECONDARY, true);
		}

	}

}
