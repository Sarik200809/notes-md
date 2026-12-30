package dev.sarik.notesmd.gui;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractScrollArea;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;

/** Obsidian-like live preview Markdown editor widget. */
public final class MarkdownEditor extends AbstractScrollArea {

	private static final int PAD = 8;
	private static final int CHECKBOX_INDENT = 15;
	private static final int SCROLLBAR_W = 6;
	private static final int MUTED = 0xFF7D8590;
	private static final int LINE_BG = 0x85000000;
	private static final int LINE_HEIGHT_MIN = 15;
	private static final int CODE_BLOCK_BG = 0x66000000;

	private final Minecraft mc;
	private final Font font;
	private final MarkdownEditorBuffer buffer = new MarkdownEditorBuffer("");
	private final List<Row> rows = new ArrayList<>();
	private final int lineHeight;
	private int lastLayoutWidth = -1;
	private boolean sourceMode;
	private boolean selecting;
	// The pixel column Up and Down aim for, or -1 until one of them is pressed
	private int preferredX = -1;
	private Consumer<String> valueListener = ignored -> {};
	private Consumer<String> wikiLinkClickHandler = ignored -> {};

	private record Piece(String text, int startCol, int endCol, MarkdownEditorBuffer.StyledSegment style, Component component, int width) {
	}

	private record Row(int sourceLine, int startCol, int endCol, int y, int leftIndent, List<Piece> pieces, int width,
			boolean firstRowOfLine) {
	}

	public MarkdownEditor(Minecraft mc, Font font, int x, int y, int width, int height) {
		super(x, y, width, height, Component.empty(), AbstractScrollArea.defaultSettings(14));
		this.mc = mc;
		this.font = font;
		this.lineHeight = Math.max(LINE_HEIGHT_MIN, font.lineHeight + 6);
		rebuild();
	}

	public String getValue() {
		return buffer.getText();
	}

	public void setValue(String text) {
		buffer.setText(text);
		preferredX = -1;
		rebuild();
		setScrollAmount(0);
	}

	public void setValueListener(Consumer<String> listener) {
		valueListener = listener == null ? ignored -> {} : listener;
	}

	public void setWikiLinkClickHandler(Consumer<String> handler) {
		wikiLinkClickHandler = handler == null ? ignored -> {} : handler;
	}

	public void setSourceMode(boolean value) {
		if (sourceMode != value) {
			sourceMode = value;
			preferredX = -1;
			rebuild();
			ensureCaretVisible();
		}
	}

	public boolean isSourceMode() {
		return sourceMode;
	}

	public void insertText(String text) {
		buffer.insertText(text);
		onTextChanged();
	}

	public void toggleBold() {
		buffer.toggleWrap("**");
		onTextChanged();
	}

	public void toggleItalic() {
		buffer.toggleWrap("*");
		onTextChanged();
	}

	public void toggleInlineCode() {
		buffer.toggleWrap("`");
		onTextChanged();
	}

	public void toggleTask() {
		buffer.toggleTaskPrefix();
		onTextChanged();
	}

	public void insertWikiLink() {
		buffer.insertWikiLink();
		onTextChanged();
	}

	public void undo() {
		if (buffer.undo()) {
			onTextChanged();
		}
	}

	public void redo() {
		if (buffer.redo()) {
			onTextChanged();
		}
	}

	public MarkdownEditorBuffer getBuffer() {
		return buffer;
	}

	@Override
	public void setFocused(boolean value) {
		super.setFocused(value);
		if (mc != null) {
			mc.onTextInputFocusChange(this, value);
		}
	}

	@Override
	public void refreshScrollAmount() {
		super.refreshScrollAmount();
	}

	@Override
	protected int contentHeight() {
		ensureLayout();
		return PAD * 2 + rows.size() * lineHeight;
	}

	@Override
	protected double scrollRate() {
		return lineHeight * 2.0;
	}

	@Override
	protected int scrollBarX() {
		return getX() + getWidth() - SCROLLBAR_W;
	}

	@Override
	protected void updateWidgetNarration(NarrationElementOutput output) {
	}

	@Override
	protected void extractWidgetRenderState(GuiGraphicsExtractor gui, int mouseX, int mouseY, float partialTicks) {
		ensureLayout();
		int x = getX();
		int y = getY();
		int w = getWidth();
		int h = getHeight();
		gui.fill(x, y, x + w, y + h, LINE_BG);
		gui.outline(x, y, w, h, isFocused() ? GuiDraw.BORDER_FOCUS : GuiDraw.BORDER_SUBTLE);
		gui.enableScissor(x + 1, y + 1, x + w - SCROLLBAR_W - 1, y + h - 1);
		int baseY = y + PAD - (int) Math.round(scrollAmount());
		int contentX = x + PAD;
		// Only the rows on screen are drawn: a long note has thousands
		int first = Math.max(0, (int) ((scrollAmount() - PAD) / lineHeight));
		int last = Math.min(rows.size() - 1, (int) ((scrollAmount() - PAD + h) / lineHeight) + 1);
		drawSelection(gui, contentX, baseY, first, last);
		for (int i = first; i <= last; i++) {
			Row row = rows.get(i);
			renderRow(gui, row, contentX, baseY + row.y);
		}
		drawCaret(gui, contentX, baseY);
		gui.disableScissor();
		if (scrollable()) {
			GuiDraw.drawScrollbar(gui, scrollBarX(), y + 1, SCROLLBAR_W - 1, h - 2, scrollBarY(), scrollerHeight());
		}
	}

	private void renderRow(GuiGraphicsExtractor gui, Row row, int x, int y) {
		MarkdownEditorBuffer.VisualLineInfo info = buffer.describeLine(row.sourceLine, sourceMode);
		int innerW = Math.max(0, getWidth() - PAD * 2 - SCROLLBAR_W - 2);
		if (info.callout()) {
			gui.fill(x, y, x + 2, y + lineHeight, GuiDraw.TEXT_ACCENT);
			gui.fill(x + 2, y, x + innerW, y + lineHeight, 0x26000000);
		}
		if (info.codeBlock()) {
			gui.fill(x, y, x + innerW, y + lineHeight, CODE_BLOCK_BG);
		}
		if (info.divider() && !info.unfolded()) {
			gui.fill(x, y + lineHeight / 2, x + innerW, y + lineHeight / 2 + 1, 0x44FFFFFF);
			return;
		}
		if (info.checkbox() && !info.unfolded() && row.firstRowOfLine) {
			drawCheckbox(gui, x + row.leftIndent - CHECKBOX_INDENT, y, info.checked());
		}
		int textX = x + row.leftIndent;
		if (info.tableRow() && !info.unfolded()) {
			drawTableRow(gui, row, textX, y, info);
			return;
		}
		int px = textX;
		int textY = y + (lineHeight - font.lineHeight) / 2;
		for (Piece p : row.pieces) {
			MarkdownEditorBuffer.StyledSegment s = p.style;
			if (s.code() && !info.codeBlock()) {
				gui.fill(px - 2, y + 2, px + p.width + 2, y + lineHeight - 2, 0x99000000);
				gui.outline(px - 2, y + 2, p.width + 4, lineHeight - 4, GuiDraw.BORDER_SUBTLE);
			}
			int color = s.muted() ? MUTED : s.color();
			if (info.checkbox() && !info.unfolded() && info.checked() && !s.muted()) {
				color = GuiDraw.TEXT_DONE;
			}
			gui.text(font, p.component, px, textY, color, false);
			px += p.width;
		}
		if (info.heading() && !info.unfolded()) {
			gui.fill(x, y + lineHeight - 1, x + innerW, y + lineHeight, 0x28FFFFFF);
		}
	}

	private void drawCheckbox(GuiGraphicsExtractor gui, int x, int y, boolean checked) {
		int c = checked ? GuiDraw.TEXT_DONE : 0xAAFFFFFF;
		int cy = y + (lineHeight - 9) / 2;
		gui.outline(x, cy, 9, 9, c);
		if (checked) {
			gui.fill(x + 2, cy + 4, x + 4, cy + 6, c);
			gui.fill(x + 4, cy + 2, x + 7, cy + 4, c);
		}
	}

	private void drawTableRow(GuiGraphicsExtractor gui, Row row, int x, int y, MarkdownEditorBuffer.VisualLineInfo info) {
		String line = buffer.getLine(row.sourceLine);
		String[] cells = line.replaceAll("^\\s*\\||\\|\\s*$", "").split("\\|", -1);
		int avail = Math.max(40, getWidth() - PAD * 2 - SCROLLBAR_W - 4);
		int colW = Math.max(40, avail / Math.max(1, cells.length));
		int cx = x;
		int textY = y + (lineHeight - font.lineHeight) / 2;
		if (info.tableHeader()) {
			gui.fill(x, y, x + colW * cells.length, y + lineHeight, 0x33FFFFFF);
		}
		for (int i = 0; i < cells.length; i++) {
			String cell = info.tableSeparator() ? "" : cells[i].trim();
			if (!cell.isEmpty()) {
				gui.text(font, GuiDraw.ellipsize(font, cell, colW - 8), cx + 4, textY,
						info.tableHeader() ? GuiDraw.TEXT_PRIMARY : GuiDraw.TEXT_SECONDARY, false);
			}
			gui.fill(cx, y, cx + 1, y + lineHeight, 0x33FFFFFF);
			cx += colW;
		}
		gui.fill(cx, y, cx + 1, y + lineHeight, 0x33FFFFFF);
		gui.fill(x, y + lineHeight - 1, cx, y + lineHeight, 0x33FFFFFF);
	}

	private void drawSelection(GuiGraphicsExtractor gui, int x, int baseY, int first, int last) {
		if (!buffer.hasSelection()) {
			return;
		}
		int selStart = buffer.getSelectionStartOffset();
		int selEnd = buffer.getSelectionEndOffset();
		for (int i = first; i <= last; i++) {
			Row r = rows.get(i);
			int ls = buffer.getLineStartOffset(r.sourceLine);
			int rowStartOffset = ls + r.startCol;
			int rowEndOffset = ls + r.endCol;
			int sa = Math.max(selStart, rowStartOffset);
			int sb = Math.min(selEnd, rowEndOffset);
			if (sa > sb || (sa == sb && !(selStart <= rowEndOffset && selEnd > rowEndOffset))) {
				continue;
			}
			int colA = sa - ls;
			int colB = sb - ls;
			int px = x + r.leftIndent;
			int sy = baseY + r.y + 1;
			if (r.pieces.isEmpty()) {
				gui.fill(px, sy, px + 4, sy + lineHeight - 2, 0x557CC8FF);
				continue;
			}
			for (Piece p : r.pieces) {
				if (p.endCol <= colA || p.startCol >= colB) {
					px += p.width;
					continue;
				}
				int from = Math.max(colA, p.startCol) - p.startCol;
				int to = Math.min(colB, p.endCol) - p.startCol;
				from = Math.max(0, Math.min(from, p.text.length()));
				to = Math.max(from, Math.min(to, p.text.length()));
				int preW = widthOf(p.text.substring(0, from), p.style);
				int selW = Math.max(1, widthOf(p.text.substring(from, to), p.style));
				gui.fill(px + preW, sy, px + preW + selW, sy + lineHeight - 2, 0x557CC8FF);
				px += p.width;
			}
		}
	}

	private void drawCaret(GuiGraphicsExtractor gui, int x, int baseY) {
		if (!isFocused()) {
			return;
		}
		int index = caretRowIndex();
		if (index < 0) {
			return;
		}
		Row row = rows.get(index);
		int px = x + xOf(row, buffer.getCaretCol());
		int yy = baseY + row.y + (lineHeight - font.lineHeight) / 2;
		gui.fill(px, yy, px + 1, yy + font.lineHeight, GuiDraw.TEXT_PRIMARY);
	}

	/** The row the caret is on. Where a line wraps, that is the row the column starts. */
	private int caretRowIndex() {
		int line = buffer.getCaretLine();
		int col = buffer.getCaretCol();
		int found = -1;
		for (int i = 0; i < rows.size(); i++) {
			Row r = rows.get(i);
			if (r.sourceLine > line) {
				break;
			}
			if (r.sourceLine == line && (found < 0 || col >= r.startCol)) {
				found = i;
			}
		}
		return found;
	}

	/** Horizontal position of a column within a row, from the left edge of the text area. */
	private int xOf(Row row, int col) {
		int px = row.leftIndent;
		for (Piece p : row.pieces) {
			if (col >= p.startCol && col <= p.endCol) {
				int sub = Math.max(0, Math.min(p.text.length(), col - p.startCol));
				return px + widthOf(p.text.substring(0, sub), p.style);
			}
			px += p.width;
		}
		return px;
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (!visible || !active || !isMouseOver(event.x(), event.y())) {
			return false;
		}
		if (scrollable() && event.x() >= scrollBarX() - 2) {
			return super.mouseClicked(event, doubleClick);
		}
		if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) {
			return super.mouseClicked(event, doubleClick);
		}
		ensureLayout();
		int idx = rowAt(event.y());
		if (idx < 0 || idx >= rows.size()) {
			setFocused(true);
			return true;
		}
		Row row = rows.get(idx);
		MarkdownEditorBuffer.VisualLineInfo info = buffer.describeLine(row.sourceLine, sourceMode);
		int boxLeft = getX() + PAD + row.leftIndent - CHECKBOX_INDENT;
		if (info.checkbox() && !info.unfolded() && row.firstRowOfLine
				&& event.x() >= boxLeft - 3 && event.x() < boxLeft + CHECKBOX_INDENT) {
			buffer.toggleCheckboxAtLine(row.sourceLine);
			onTextChanged();
			return true;
		}
		if (event.hasControlDownWithQuirk()) {
			int px = getX() + PAD + row.leftIndent;
			for (Piece p : row.pieces) {
				if (p.style.link() && p.style.linkTarget() != null && event.x() >= px && event.x() <= px + p.width) {
					wikiLinkClickHandler.accept(p.style.linkTarget());
					return true;
				}
				px += p.width;
			}
		}
		int col = columnAt(idx, event.x() - getX() - PAD);
		int off = buffer.getLineStartOffset(row.sourceLine) + col;
		preferredX = -1;
		setFocused(true);
		if (doubleClick) {
			buffer.selectWordAt(row.sourceLine, col);
			selecting = false;
		} else if (event.hasShiftDown()) {
			buffer.setCaretOffset(off, true);
			selecting = true;
		} else {
			buffer.setCaretOffset(off, false);
			selecting = true;
		}
		rebuild();
		ensureCaretVisible();
		return true;
	}

	@Override
	public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
		if (!selecting) {
			return super.mouseDragged(event, dx, dy);
		}
		ensureLayout();
		int idx = rowAt(event.y());
		if (idx >= 0 && idx < rows.size()) {
			Row r = rows.get(idx);
			buffer.setCaretOffset(buffer.getLineStartOffset(r.sourceLine) + columnAt(idx, event.x() - getX() - PAD), true);
			preferredX = -1;
			rebuild();
			ensureCaretVisible();
		}
		return true;
	}

	@Override
	public void onRelease(MouseButtonEvent event) {
		selecting = false;
		super.onRelease(event);
	}

	@Override
	public boolean keyPressed(KeyEvent e) {
		if (!isFocused()) {
			return super.keyPressed(e);
		}
		boolean shift = e.hasShiftDown();
		boolean mod = e.hasControlDownWithQuirk();
		int key = e.key();
		if (e.isCopy()) {
			if (buffer.hasSelection()) {
				mc.keyboardHandler.setClipboard(buffer.getSelectedText());
			}
			return true;
		}
		if (e.isCut()) {
			if (buffer.hasSelection()) {
				mc.keyboardHandler.setClipboard(buffer.getSelectedText());
				buffer.insertText("");
				onTextChanged();
			}
			return true;
		}
		if (e.isPaste()) {
			buffer.insertText(mc.keyboardHandler.getClipboard());
			onTextChanged();
			return true;
		}
		if (e.isSelectAll()) {
			buffer.selectAll();
			preferredX = -1;
			rebuild();
			return true;
		}
		if (mod && key == InputConstants.KEY_Z) {
			if (shift) {
				redo();
			} else {
				undo();
			}
			return true;
		}
		if (mod && key == InputConstants.KEY_Y) {
			redo();
			return true;
		}
		if (mod && key == InputConstants.KEY_B) {
			toggleBold();
			return true;
		}
		if (mod && key == InputConstants.KEY_I) {
			toggleItalic();
			return true;
		}
		if (mod && key == InputConstants.KEY_K) {
			insertWikiLink();
			return true;
		}

		// Navigation keys: do not fire valueListener
		switch (key) {
			case InputConstants.KEY_LEFT -> {
				buffer.moveHorizontal(-1, mod, shift);
				onCaretMoved();
				return true;
			}
			case InputConstants.KEY_RIGHT -> {
				buffer.moveHorizontal(1, mod, shift);
				onCaretMoved();
				return true;
			}
			case InputConstants.KEY_UP -> {
				moveByRows(-1, shift);
				return true;
			}
			case InputConstants.KEY_DOWN -> {
				moveByRows(1, shift);
				return true;
			}
			case InputConstants.KEY_PAGEUP -> {
				moveByRows(-Math.max(1, getHeight() / lineHeight - 1), shift);
				return true;
			}
			case InputConstants.KEY_PAGEDOWN -> {
				moveByRows(Math.max(1, getHeight() / lineHeight - 1), shift);
				return true;
			}
			case InputConstants.KEY_HOME -> {
				if (mod) {
					buffer.setCaretOffset(0, shift);
				} else {
					buffer.moveHome(shift);
				}
				onCaretMoved();
				return true;
			}
			case InputConstants.KEY_END -> {
				if (mod) {
					buffer.setCaretOffset(buffer.getText().length(), shift);
				} else {
					buffer.moveEnd(shift);
				}
				onCaretMoved();
				return true;
			}
			default -> {
			}
		}

		// Editing keys
		switch (key) {
			case InputConstants.KEY_BACKSPACE -> {
				buffer.backspace(mod);
				onTextChanged();
				return true;
			}
			case InputConstants.KEY_DELETE -> {
				buffer.deleteForward(mod);
				onTextChanged();
				return true;
			}
			case InputConstants.KEY_RETURN, InputConstants.KEY_NUMPADENTER -> {
				buffer.insertNewlineSmart();
				onTextChanged();
				return true;
			}
			case InputConstants.KEY_TAB -> {
				buffer.indentLines(shift);
				onTextChanged();
				return true;
			}
			default -> {
				return super.keyPressed(e);
			}
		}
	}

	@Override
	public boolean charTyped(CharacterEvent e) {
		if (!isFocused()) {
			return super.charTyped(e);
		}
		int cp = e.codepoint();
		if (Character.isISOControl(cp)) {
			return false;
		}
		buffer.insertText(new String(Character.toChars(cp)));
		onTextChanged();
		return true;
	}

	private int rowAt(double y) {
		if (rows.isEmpty()) {
			return -1;
		}
		double cy = y - getY() - PAD + scrollAmount();
		if (cy < 0) {
			return 0;
		}
		int i = (int) (cy / lineHeight);
		return Math.min(rows.size() - 1, i);
	}

	/** The column of a row closest to {@code areaX}, measured from the left edge of the text area. */
	private int columnAt(int index, double areaX) {
		Row r = rows.get(index);
		double x = areaX - r.leftIndent;
		int best = r.startCol;
		double bestDist = Double.MAX_VALUE;
		double pos = 0;
		for (Piece p : r.pieces) {
			for (int i = 0;; i = p.text.offsetByCodePoints(i, 1)) {
				double xx = pos + widthOf(p.text.substring(0, i), p.style);
				double d = Math.abs(xx - x);
				if (d < bestDist) {
					bestDist = d;
					best = p.startCol + i;
				}
				if (i >= p.text.length()) {
					break;
				}
			}
			pos += p.width;
		}
		int max = r.endCol;
		// Where a line wraps, its end column belongs to the next row
		if (index + 1 < rows.size() && rows.get(index + 1).sourceLine == r.sourceLine && max > r.startCol) {
			max = buffer.getLine(r.sourceLine).offsetByCodePoints(max, -1);
		}
		return Math.max(r.startCol, Math.min(max, best));
	}

	/** Up, Down and the Page keys move by rows as drawn, so that they work inside wrapped lines. */
	private void moveByRows(int delta, boolean extendSelection) {
		ensureLayout();
		int from = caretRowIndex();
		if (from < 0) {
			return;
		}
		if (preferredX < 0) {
			preferredX = xOf(rows.get(from), buffer.getCaretCol());
		}
		int to = Math.max(0, Math.min(rows.size() - 1, from + delta));
		if (to == from) {
			// Still ends the current undo step and drops a selection, like any other caret key
			buffer.setCaretOffset(buffer.getCaretOffset(), extendSelection);
			onCaretMovedVertically();
			return;
		}
		int line = rows.get(to).sourceLine;
		if (line != buffer.getCaretLine()) {
			// The line unfolds under the caret and may then wrap differently, so lay it out first
			int sub = to - firstRowOf(line);
			buffer.setCaret(line, 0, extendSelection);
			rebuild();
			int first = firstRowOf(line);
			int last = first;
			while (last + 1 < rows.size() && rows.get(last + 1).sourceLine == line) {
				last++;
			}
			to = delta == 1 ? first : delta == -1 ? last : Math.min(first + sub, last);
		}
		buffer.setCaretOffset(buffer.getLineStartOffset(line) + columnAt(to, preferredX), extendSelection);
		onCaretMovedVertically();
	}

	private int firstRowOf(int line) {
		for (int i = 0; i < rows.size(); i++) {
			if (rows.get(i).sourceLine == line) {
				return i;
			}
		}
		return 0;
	}

	private void onCaretMovedVertically() {
		rebuild();
		ensureCaretVisible();
	}

	private void onCaretMoved() {
		preferredX = -1;
		rebuild();
		ensureCaretVisible();
	}

	private void onTextChanged() {
		preferredX = -1;
		rebuild();
		ensureCaretVisible();
		valueListener.accept(buffer.getText());
	}

	private void ensureCaretVisible() {
		int index = caretRowIndex();
		if (index < 0) {
			return;
		}
		double top = rows.get(index).y;
		double bottom = top + lineHeight;
		double viewH = Math.max(lineHeight, getHeight() - PAD * 2);
		double current = scrollAmount();
		if (top < current) {
			setScrollAmount(top);
		} else if (bottom > current + viewH) {
			setScrollAmount(bottom - viewH);
		}
	}

	private void ensureLayout() {
		if (rows.isEmpty() || lastLayoutWidth != getWidth()) {
			rebuild();
		}
	}

	private void rebuild() {
		rows.clear();
		if (lastLayoutWidth != getWidth()) {
			preferredX = -1;
		}
		lastLayoutWidth = getWidth();
		int y = 0;
		int baseWidth = Math.max(24, getWidth() - PAD * 2 - SCROLLBAR_W - 4);
		int lineCount = buffer.getLineCount();
		for (int i = 0; i < lineCount; i++) {
			MarkdownEditorBuffer.VisualLineInfo info = buffer.describeLine(i, sourceMode);
			// A nested task keeps its indentation, which hiding the marker would take away
			int indent = info.checkbox() && !info.unfolded()
					? CHECKBOX_INDENT + Math.min(indentWidth(i), baseWidth / 2)
					: 0;
			int wrapWidth = Math.max(24, baseWidth - indent);
			List<Piece> pieces = piecesFor(i, info);
			if (pieces.isEmpty()) {
				int lineLen = buffer.getLine(i).length();
				rows.add(new Row(i, 0, lineLen, y, indent, List.of(), 0, true));
				y += lineHeight;
				continue;
			}
			// A folded table line is drawn cell by cell, as one row however long it is
			if (info.tableRow() && !info.unfolded()) {
				int total = 0;
				for (Piece p : pieces) {
					total += p.width;
				}
				rows.add(new Row(i, 0, buffer.getLine(i).length(), y, indent, List.copyOf(pieces), total, true));
				y += lineHeight;
				continue;
			}
			boolean firstRow = true;
			int start = pieces.get(0).startCol;
			int used = 0;
			List<Piece> current = new ArrayList<>();
			for (Piece original : pieces) {
				List<Piece> chunks = splitPiece(original, wrapWidth);
				for (Piece p : chunks) {
					if (used > 0 && used + p.width > wrapWidth) {
						rows.add(new Row(i, start, p.startCol, y, indent, List.copyOf(current), used, firstRow));
						firstRow = false;
						y += lineHeight;
						start = p.startCol;
						current.clear();
						used = 0;
					}
					current.add(p);
					used += p.width;
				}
			}
			int end = pieces.get(pieces.size() - 1).endCol;
			rows.add(new Row(i, start, end, y, indent, List.copyOf(current), used, firstRow));
			y += lineHeight;
		}
		super.refreshScrollAmount();
	}

	private int indentWidth(int line) {
		String raw = buffer.getLine(line);
		int end = 0;
		while (end < raw.length() && Character.isWhitespace(raw.charAt(end))) {
			end++;
		}
		return font.width(raw.substring(0, end).replace("\t", "    "));
	}

	private List<Piece> splitPiece(Piece p, int maxWidth) {
		if (p.width <= maxWidth || p.text.length() <= 1) {
			return List.of(p);
		}
		List<Piece> out = new ArrayList<>();
		int at = 0;
		while (at < p.text.length()) {
			// By code points, so that an emoji is never cut in two
			int end = at;
			while (end < p.text.length()) {
				int next = p.text.offsetByCodePoints(end, 1);
				if (widthOf(p.text.substring(at, next), p.style) > maxWidth) {
					break;
				}
				end = next;
			}
			if (end == at) {
				end = p.text.offsetByCodePoints(at, 1);
			}
			if (end < p.text.length() && !Character.isWhitespace(p.text.charAt(end))) {
				int space = p.text.lastIndexOf(' ', end - 1);
				if (space > at) {
					end = space + 1;
				}
			}
			String sub = p.text.substring(at, end);
			out.add(makePiece(sub, p.startCol + at, p.startCol + end, p.style));
			at = end;
		}
		return out;
	}

	private List<Piece> piecesFor(int line, MarkdownEditorBuffer.VisualLineInfo info) {
		String raw = buffer.getLine(line);
		List<Piece> out = new ArrayList<>();
		int at = 0;
		for (MarkdownEditorBuffer.StyledSegment seg : info.segments()) {
			int start;
			if (info.unfolded()) {
				start = at;
				at += seg.text().length();
			} else {
				start = raw.indexOf(seg.text(), at);
				if (start < 0) {
					start = Math.min(at, raw.length());
				}
				at = start + seg.text().length();
			}
			out.add(makePiece(seg.text(), start, Math.min(raw.length(), start + seg.text().length()), seg));
		}
		return out;
	}

	private Piece makePiece(String text, int startCol, int endCol, MarkdownEditorBuffer.StyledSegment seg) {
		Component component = styledComponent(text, seg);
		return new Piece(text, startCol, endCol, seg, component, font.width(component));
	}

	private Component styledComponent(String text, MarkdownEditorBuffer.StyledSegment seg) {
		Style style = Style.EMPTY
				.withBold(seg.bold())
				.withItalic(seg.italic())
				.withStrikethrough(seg.strike())
				.withUnderlined(seg.link() && !seg.muted());
		return Component.literal(text).withStyle(style);
	}

	private int widthOf(String text, MarkdownEditorBuffer.StyledSegment seg) {
		if (text.isEmpty()) {
			return 0;
		}
		return font.width(styledComponent(text, seg));
	}
}
