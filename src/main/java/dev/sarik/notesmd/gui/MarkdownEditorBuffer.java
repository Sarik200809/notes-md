package dev.sarik.notesmd.gui;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.function.LongSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Pure-Java editable Markdown text and live-preview presentation model. */
public final class MarkdownEditorBuffer {

	private static final int HISTORY_LIMIT = 200;
	// Typing or erasing without a longer pause than this is undone in one step
	private static final long MERGE_NANOS = 800_000_000L;
	private static final byte TEXT_LINE = 0;
	private static final byte FENCE_LINE = 1;
	private static final byte CODE_LINE = 2;
	private static final int WHITE = 0xFFFFFFFF;
	private static final int MUTED = 0xFF7D8590;
	private static final int LINK = 0xFF79C0FF;
	private static final int DONE = 0xFF7EE787;
	private static final int AMBER = 0xFFF2CC60;
	private static final int CODE = 0xFFE2E8F0;

	private static final Pattern HEADING = Pattern.compile("^(#{1,6}\\s+)");
	private static final Pattern DIVIDER = Pattern.compile("^(-{3,}|\\*{3,}|_{3,})\\s*$");
	private static final Pattern TASK = Pattern.compile("^(\\s*)([-*+] \\[)([ xX])(\\] )");
	private static final Pattern BULLET = Pattern.compile("^(\\s*)([-*+] )");
	private static final Pattern ORDERED = Pattern.compile("^(\\s*)(\\d+)(\\. )");
	private static final Pattern QUOTE = Pattern.compile("^(\\s*>\\s*)(?:\\[!([\\w-]+)\\][-+]?\\s*)?");
	private static final Pattern CALLOUT_LINE = Pattern.compile("^\\s*>\\s*(\\[![\\w-]+\\].*)?");
	private static final Pattern UNFOLDED_PREFIX = Pattern.compile(
			"^(#{1,6}\\s+|\\s*[-*+] \\[[ xX]\\] |\\s*[-*+] |\\s*\\d+\\. |\\s*>\\s*(?:\\[![\\w-]+\\][-+]?\\s*)?)");
	private static final Pattern TABLE_RULE = Pattern.compile("^\\|?[\\s:|\\-]+\\|?$");
	private static final Pattern FENCE = Pattern.compile("^\\s*(`{3,}|~{3,})(.*)$");
	private static final Pattern QUOTE_MARKER = Pattern.compile("^(\\s*> )");

	private String text;
	private int caret;
	private int anchor;
	private final ArrayDeque<State> undo = new ArrayDeque<>();
	private final ArrayDeque<State> redo = new ArrayDeque<>();

	// Derived from text, rebuilt on first use after a change
	private String[] cachedLines;
	private int[] cachedLineStarts;
	private byte[] cachedLineKinds;
	private int[][] cachedTableRanges;

	// The kind of the last edit, if the next one may be undone together with it
	private EditKind lastEdit = EditKind.NONE;
	private long lastEditNanos;
	LongSupplier clock = System::nanoTime;

	private enum EditKind {
		NONE, TYPE, BACKSPACE
	}

	private record State(String text, int caret, int anchor) {
	}

	public record StyledSegment(
			String text,
			boolean bold,
			boolean italic,
			boolean strike,
			boolean code,
			boolean link,
			boolean muted,
			int color,
			String linkTarget) {
	}

	public record VisualLineInfo(
			int sourceLine,
			boolean unfolded,
			boolean heading,
			int headingLevel,
			boolean divider,
			boolean callout,
			boolean checkbox,
			boolean checked,
			boolean tableRow,
			boolean tableHeader,
			boolean tableSeparator,
			boolean codeBlock,
			List<StyledSegment> segments) {
	}

	public MarkdownEditorBuffer(String initialText) {
		setText(initialText);
	}

	public String getText() {
		return text;
	}

	public void setText(String value) {
		assignText(normalize(value));
		caret = snap(Math.min(caret, text.length()));
		anchor = caret;
		undo.clear();
		redo.clear();
		lastEdit = EditKind.NONE;
	}

	public int getLineCount() {
		return lines().length;
	}

	public String getLine(int index) {
		String[] ls = lines();
		return index < 0 || index >= ls.length ? "" : ls[index];
	}

	/** Offset of the first character of a line, or the end of the text past the last line. */
	public int getLineStartOffset(int line) {
		return lineStart(line);
	}

	public int getCaretLine() {
		return lineAt(caret);
	}

	public int getCaretCol() {
		return caret - lineStart(getCaretLine());
	}

	public int getCaretOffset() {
		return caret;
	}

	public boolean hasSelection() {
		return anchor != caret;
	}

	public int getSelectionStartOffset() {
		return Math.min(anchor, caret);
	}

	public int getSelectionEndOffset() {
		return Math.max(anchor, caret);
	}

	public String getSelectedText() {
		return text.substring(getSelectionStartOffset(), getSelectionEndOffset());
	}

	public void setCaret(int line, int col, boolean extendSelection) {
		int clampedLine = Math.max(0, Math.min(line, getLineCount() - 1));
		int clampedCol = Math.max(0, Math.min(col, getLine(clampedLine).length()));
		setCaretOffset(lineStart(clampedLine) + clampedCol, extendSelection);
	}

	public void setCaretOffset(int offset, boolean extendSelection) {
		caret = snap(Math.max(0, Math.min(offset, text.length())));
		if (!extendSelection) {
			anchor = caret;
		}
		lastEdit = EditKind.NONE;
	}

	public void selectAll() {
		anchor = 0;
		caret = text.length();
		lastEdit = EditKind.NONE;
	}

	public void selectWordAt(int line, int col) {
		String s = getLine(line);
		int c = Math.max(0, Math.min(col, s.length()));
		if (c == s.length() && c > 0) {
			c--;
		}
		if (c >= s.length() || !isWordChar(s.charAt(c))) {
			setCaret(line, c, false);
			return;
		}
		int a = c;
		int b = c + 1;
		while (a > 0 && isWordChar(s.charAt(a - 1))) {
			a--;
		}
		while (b < s.length() && isWordChar(s.charAt(b))) {
			b++;
		}
		int start = lineStart(line);
		anchor = start + a;
		caret = start + b;
		lastEdit = EditKind.NONE;
	}

	public boolean isLineUnfolded(int lineIndex) {
		int caretLine = getCaretLine();
		if (lineIndex == caretLine) {
			return true;
		}
		int[] caretTable = tableRangeFor(caretLine);
		if (caretTable != null && lineIndex >= caretTable[0] && lineIndex <= caretTable[1]) {
			return true;
		}
		if (hasSelection()) {
			int selStartLine = lineAt(getSelectionStartOffset());
			int selEndLine = lineAt(getSelectionEndOffset());
			if (lineIndex >= selStartLine && lineIndex <= selEndLine) {
				return true;
			}
			// A table sticking out of the selection holds its first or its last line
			for (int end : new int[] { selStartLine, selEndLine }) {
				int[] range = tableRangeFor(end);
				if (range != null && lineIndex >= range[0] && lineIndex <= range[1]) {
					return true;
				}
			}
		}
		return false;
	}

	public void insertText(String value) {
		String inserted = normalize(value);
		boolean typed = inserted.codePointCount(0, inserted.length()) == 1 && !inserted.equals("\n");
		// A space starts a new undo step
		boolean merge = typed && !hasSelection() && !Character.isWhitespace(inserted.codePointAt(0))
				&& canMerge(EditKind.TYPE);
		replaceSelection(inserted, merge);
		if (typed) {
			mark(EditKind.TYPE);
		}
	}

	public void insertNewlineSmart() {
		int a = getSelectionStartOffset();
		int b = getSelectionEndOffset();
		int li = lineAt(a);
		int start = lineStart(li);
		String line = getLine(li);

		Matcher task = TASK.matcher(line);
		Matcher bullet = BULLET.matcher(line);
		Matcher ordered = ORDERED.matcher(line);
		Matcher quote = QUOTE_MARKER.matcher(line);

		String continuation = null;
		String marker = null;
		if (isCodeLine(li)) {
			// A list marker inside a code block is just code
			marker = null;
		} else if (task.find()) {
			marker = task.group();
			continuation = task.group(1) + "- [ ] ";
		} else if (bullet.find()) {
			marker = bullet.group();
			continuation = marker;
		} else if (ordered.find()) {
			marker = ordered.group();
			try {
				continuation = ordered.group(1) + (Integer.parseInt(ordered.group(2)) + 1) + ordered.group(3);
			} catch (NumberFormatException ignored) {
				continuation = marker;
			}
		} else if (quote.find()) {
			marker = quote.group();
			continuation = marker;
		}

		// With the caret before or inside the marker, the line is only pushed down
		if (marker != null && a - start < marker.length()) {
			marker = null;
			continuation = null;
		}

		if (marker != null && line.length() <= marker.length() && a == b) {
			replace(start, start + line.length(), "", start, start);
			return;
		}
		String insert = "\n" + (continuation == null ? "" : continuation);
		int nextCaret = a + insert.length();
		replace(a, b, insert, nextCaret, nextCaret);
	}

	public void backspace(boolean byWord) {
		if (hasSelection()) {
			replaceSelection("", false);
			return;
		}
		if (caret == 0) {
			return;
		}
		if (byWord) {
			int a = previousWord(caret);
			replace(a, caret, "", a, a);
			return;
		}
		int removed = text.codePointBefore(caret);
		int a = caret - Character.charCount(removed);
		boolean merge = !Character.isWhitespace(removed) && canMerge(EditKind.BACKSPACE);
		replace(a, caret, "", a, a, merge);
		// Erasing does not run on past a line break
		if (removed != '\n') {
			mark(EditKind.BACKSPACE);
		}
	}

	public void deleteForward(boolean byWord) {
		if (hasSelection()) {
			replaceSelection("", false);
			return;
		}
		if (caret >= text.length()) {
			return;
		}
		int b = byWord ? nextWord(caret) : caret + Character.charCount(text.codePointAt(caret));
		replace(caret, b, "", caret, caret);
	}

	public void moveHorizontal(int delta, boolean byWord, boolean extendSelection) {
		if (!extendSelection && hasSelection() && delta != 0) {
			int p = delta < 0 ? getSelectionStartOffset() : getSelectionEndOffset();
			setCaretOffset(p, false);
			return;
		}
		int p = caret;
		if (byWord) {
			p = delta < 0 ? previousWord(caret) : nextWord(caret);
		} else if (delta < 0 && caret > 0) {
			p = text.offsetByCodePoints(caret, -1);
		} else if (delta > 0 && caret < text.length()) {
			p = text.offsetByCodePoints(caret, 1);
		}
		setCaretOffset(p, extendSelection);
	}

	public void moveVertical(int deltaLines, boolean extendSelection) {
		int target = Math.max(0, Math.min(getLineCount() - 1, getCaretLine() + deltaLines));
		setCaret(target, getCaretCol(), extendSelection);
	}

	public void moveHome(boolean extendSelection) {
		int s = lineStart(getCaretLine());
		int p = s;
		while (p < caret && (text.charAt(p) == ' ' || text.charAt(p) == '\t')) {
			p++;
		}
		setCaretOffset(p == caret ? s : p, extendSelection);
	}

	public void moveEnd(boolean extendSelection) {
		int line = getCaretLine();
		setCaretOffset(lineStart(line) + getLine(line).length(), extendSelection);
	}

	public void indentLines(boolean unindent) {
		int startLine = lineAt(getSelectionStartOffset());
		int end = getSelectionEndOffset();
		int a = lineStart(startLine);
		if (hasSelection() && end > a && end == lineStart(lineAt(end))) {
			end--;
		}
		int endLine = lineAt(end);
		int z = lineStart(endLine) + getLine(endLine).length();
		String block = text.substring(a, z);
		String[] ls = block.split("\n", -1);
		StringBuilder out = new StringBuilder();
		int caretRel = caret - a;
		int anchorRel = anchor - a;
		int caretShift = 0;
		int anchorShift = 0;
		int pos = 0;
		for (int i = 0; i < ls.length; i++) {
			String old = ls[i];
			String updated = old;
			if (unindent) {
				if (old.startsWith("\t")) {
					updated = old.substring(1);
				} else if (old.startsWith("  ")) {
					updated = old.substring(2);
				} else if (old.startsWith(" ")) {
					updated = old.substring(1);
				}
			} else {
				updated = "  " + old;
			}
			int delta = updated.length() - old.length();
			if (caretRel >= pos) {
				caretShift += delta;
			}
			if (anchorRel >= pos) {
				anchorShift += delta;
			}
			if (i > 0) {
				out.append('\n');
			}
			out.append(updated);
			pos += old.length() + 1;
		}
		int newTotal = text.length() + out.length() - (z - a);
		int nextCaret = Math.max(a, Math.min(newTotal, caret + caretShift));
		int nextAnchor = Math.max(a, Math.min(newTotal, anchor + anchorShift));
		replace(a, z, out.toString(), nextCaret, nextAnchor);
	}

	public void toggleWrap(String delimiter) {
		int a = getSelectionStartOffset();
		int b = getSelectionEndOffset();
		if (!hasSelection()) {
			if (a < text.length() && isWordChar(text.charAt(a))) {
				while (a > 0 && isWordChar(text.charAt(a - 1))) {
					a--;
				}
				while (b < text.length() && isWordChar(text.charAt(b))) {
					b++;
				}
			} else if (a > 0 && isWordChar(text.charAt(a - 1))) {
				b = caret;
				a = caret - 1;
				while (a > 0 && isWordChar(text.charAt(a - 1))) {
					a--;
				}
			}
		}
		if (a == b) {
			replace(a, b, delimiter + delimiter, a + delimiter.length(), a + delimiter.length());
			return;
		}
		int dLen = delimiter.length();
		if (isWrapped(a, b, delimiter)) {
			int left = a - dLen;
			int right = b + dLen;
			String inner = text.substring(a, b);
			replace(left, right, inner, left + inner.length(), left);
		} else {
			String inner = text.substring(a, b);
			replace(a, b, delimiter + inner + delimiter, b + dLen, a + dLen);
		}
	}

	/** Whether the markers around a to b already include this one. */
	private boolean isWrapped(int a, int b, String delimiter) {
		int dLen = delimiter.length();
		if (a < dLen || !text.startsWith(delimiter, a - dLen) || !text.startsWith(delimiter, b)) {
			return false;
		}
		if (!delimiter.equals("*")) {
			return true;
		}
		// Two stars are bold, not italic: only one or three of them hold an italic marker
		int before = 0;
		while (a - before > 0 && text.charAt(a - before - 1) == '*') {
			before++;
		}
		int after = 0;
		while (b + after < text.length() && text.charAt(b + after) == '*') {
			after++;
		}
		return before % 2 == 1 && after % 2 == 1;
	}

	public void toggleTaskPrefix() {
		int lineIndex = getCaretLine();
		int start = lineStart(lineIndex);
		String line = getLine(lineIndex);
		Matcher m = TASK.matcher(line);
		if (m.find()) {
			int a = start + m.start(2);
			int b = start + m.end();
			int removed = b - a;
			int nextCaret = caret >= b ? caret - removed : Math.min(caret, a);
			int nextAnchor = anchor >= b ? anchor - removed : Math.min(anchor, a);
			replace(a, b, "", nextCaret, nextAnchor);
		} else {
			int at = start + leadingIndent(line);
			String prefix = "- [ ] ";
			int nextCaret = caret >= at ? caret + prefix.length() : caret;
			int nextAnchor = anchor >= at ? anchor + prefix.length() : anchor;
			replace(at, at, prefix, nextCaret, nextAnchor);
		}
	}

	public void insertWikiLink() {
		int a = getSelectionStartOffset();
		int b = getSelectionEndOffset();
		if (a == b) {
			replace(a, b, "[[]]", a + 2, a + 2);
		} else {
			String inside = text.substring(a, b);
			replace(a, b, "[[" + inside + "]]", b + 2, a + 2);
		}
	}

	public boolean toggleCheckboxAtLine(int lineIndex) {
		String l = getLine(lineIndex);
		Matcher m = TASK.matcher(l);
		if (!m.find()) {
			return false;
		}
		int p = lineStart(lineIndex) + m.start(3);
		push();
		char c = text.charAt(p);
		assignText(text.substring(0, p) + (c == ' ' ? 'x' : ' ') + text.substring(p + 1));
		return true;
	}

	public boolean undo() {
		if (undo.isEmpty()) {
			return false;
		}
		pushTo(redo, snapshot());
		restore(undo.removeLast());
		lastEdit = EditKind.NONE;
		return true;
	}

	public boolean redo() {
		if (redo.isEmpty()) {
			return false;
		}
		pushTo(undo, snapshot());
		restore(redo.removeLast());
		lastEdit = EditKind.NONE;
		return true;
	}

	public boolean canUndo() {
		return !undo.isEmpty();
	}

	public boolean canRedo() {
		return !redo.isEmpty();
	}

	public VisualLineInfo describeLine(int lineIndex, boolean sourceMode) {
		String line = getLine(lineIndex);
		boolean unfold = sourceMode || isLineUnfolded(lineIndex);
		if (isCodeLine(lineIndex)) {
			// Nothing inside a code block is Markdown
			boolean fence = cachedLineKinds[lineIndex] == FENCE_LINE;
			List<StyledSegment> code = new ArrayList<>(1);
			addSegment(code, line, false, false, false, true, false, fence, fence ? MUTED : CODE, null);
			return new VisualLineInfo(lineIndex, unfold, false, 0, false, false, false, false, false, false, false,
					true, List.copyOf(code));
		}
		boolean heading = false;
		boolean divider = false;
		boolean callout = false;
		boolean checkbox = false;
		boolean checked = false;
		boolean tableRow = isTable(line);
		boolean tableHeader = false;
		boolean tableSeparator = false;
		int level = 0;

		if (tableRow) {
			int[] range = tableRangeFor(lineIndex);
			tableHeader = range != null && lineIndex == range[0];
			tableSeparator = TABLE_RULE.matcher(line.trim()).matches();
		}

		if (!sourceMode) {
			Matcher h = HEADING.matcher(line);
			if (h.find()) {
				heading = true;
				level = h.group(1).stripTrailing().length();
			}
			if (DIVIDER.matcher(line).matches()) {
				divider = true;
			}
			Matcher tm = TASK.matcher(line);
			if (tm.find()) {
				checkbox = true;
				checked = !tm.group(3).equals(" ");
			}
			callout = CALLOUT_LINE.matcher(line).matches();
		}

		if (divider && !unfold) {
			return new VisualLineInfo(lineIndex, false, false, 0, true, false, false, false, false, false, false, false,
					List.of());
		}

		List<StyledSegment> out = new ArrayList<>();
		String body = line;
		if (unfold) {
			Matcher prefix = UNFOLDED_PREFIX.matcher(body);
			if (prefix.find() && prefix.end() > 0) {
				addSegment(out, prefix.group(), false, false, false, false, false, true, MUTED, null);
				body = body.substring(prefix.end());
			}
		} else {
			if (heading) {
				Matcher h = HEADING.matcher(body);
				if (h.find()) {
					body = body.substring(h.end());
				}
			}
			if (checkbox) {
				Matcher tm = TASK.matcher(body);
				if (tm.find()) {
					body = body.substring(tm.end());
				}
			}
			if (callout) {
				Matcher q = QUOTE.matcher(body);
				if (q.find()) {
					String title = q.group(2);
					body = body.substring(q.end());
					if (title != null && !title.isEmpty()) {
						String label = Character.toUpperCase(title.charAt(0)) + title.substring(1);
						addSegment(out, body.isEmpty() ? label : label + " ", true, false, false, false, false, false, AMBER, null);
					}
				}
			}
		}

		parseInline(body, out, unfold, heading && !unfold);
		return new VisualLineInfo(lineIndex, unfold, heading, level, divider, callout, checkbox, checked,
				tableRow, tableHeader, tableSeparator, false, List.copyOf(out));
	}

	private static void parseInline(String s, List<StyledSegment> out, boolean revealMarkers, boolean headingBold) {
		int i = 0;
		int len = s.length();
		StringBuilder plain = new StringBuilder();
		while (i < len) {
			// Wikilink [[target]] or [[target|alias]]
			if (s.startsWith("[[", i)) {
				int close = s.indexOf("]]", i + 2);
				if (close > i + 2) {
					flushPlain(plain, out, headingBold);
					String inner = s.substring(i + 2, close);
					int pipe = inner.indexOf('|');
					String target = pipe >= 0 ? inner.substring(0, pipe).trim() : inner.trim();
					String display = pipe >= 0 && pipe + 1 < inner.length() ? inner.substring(pipe + 1) : inner;
					if (revealMarkers) {
						addSegment(out, "[[", headingBold, false, false, false, false, true, MUTED, null);
						addSegment(out, inner, headingBold, false, false, false, true, false, LINK, target);
						addSegment(out, "]]", headingBold, false, false, false, false, true, MUTED, null);
					} else {
						addSegment(out, display, headingBold, false, false, false, true, false, LINK, target);
					}
					i = close + 2;
					continue;
				}
			}

			// Inline code `code`
			if (s.charAt(i) == '`') {
				int close = s.indexOf('`', i + 1);
				if (close > i + 1) {
					flushPlain(plain, out, headingBold);
					String inner = s.substring(i + 1, close);
					if (revealMarkers) {
						addSegment(out, "`", headingBold, false, false, false, false, true, MUTED, null);
						addSegment(out, inner, headingBold, false, false, true, false, false, CODE, null);
						addSegment(out, "`", headingBold, false, false, false, false, true, MUTED, null);
					} else {
						addSegment(out, inner, headingBold, false, false, true, false, false, CODE, null);
					}
					i = close + 1;
					continue;
				}
			}

			// Bold italic ***text***
			if (s.startsWith("***", i)) {
				int close = s.indexOf("***", i + 3);
				if (close > i + 3) {
					flushPlain(plain, out, headingBold);
					String inner = s.substring(i + 3, close);
					if (revealMarkers) {
						addSegment(out, "***", false, false, false, false, false, true, MUTED, null);
						addSegment(out, inner, true, true, false, false, false, false, WHITE, null);
						addSegment(out, "***", false, false, false, false, false, true, MUTED, null);
					} else {
						addSegment(out, inner, true, true, false, false, false, false, WHITE, null);
					}
					i = close + 3;
					continue;
				}
			}

			// Bold **text**
			if (s.startsWith("**", i)) {
				int close = s.indexOf("**", i + 2);
				if (close > i + 2) {
					flushPlain(plain, out, headingBold);
					String inner = s.substring(i + 2, close);
					if (revealMarkers) {
						addSegment(out, "**", false, false, false, false, false, true, MUTED, null);
						addSegment(out, inner, true, false, false, false, false, false, WHITE, null);
						addSegment(out, "**", false, false, false, false, false, true, MUTED, null);
					} else {
						addSegment(out, inner, true, false, false, false, false, false, WHITE, null);
					}
					i = close + 2;
					continue;
				}
			}

			// Strikethrough ~~text~~
			if (s.startsWith("~~", i)) {
				int close = s.indexOf("~~", i + 2);
				if (close > i + 2) {
					flushPlain(plain, out, headingBold);
					String inner = s.substring(i + 2, close);
					if (revealMarkers) {
						addSegment(out, "~~", headingBold, false, false, false, false, true, MUTED, null);
						addSegment(out, inner, headingBold, false, true, false, false, false, WHITE, null);
						addSegment(out, "~~", headingBold, false, false, false, false, true, MUTED, null);
					} else {
						addSegment(out, inner, headingBold, false, true, false, false, false, WHITE, null);
					}
					i = close + 2;
					continue;
				}
			}

			// Italic *text*
			if (s.charAt(i) == '*' && !s.startsWith("**", i)) {
				int close = findSingleStar(s, i + 1);
				if (close > i + 1) {
					flushPlain(plain, out, headingBold);
					String inner = s.substring(i + 1, close);
					if (revealMarkers) {
						addSegment(out, "*", headingBold, false, false, false, false, true, MUTED, null);
						addSegment(out, inner, headingBold, true, false, false, false, false, WHITE, null);
						addSegment(out, "*", headingBold, false, false, false, false, true, MUTED, null);
					} else {
						addSegment(out, inner, headingBold, true, false, false, false, false, WHITE, null);
					}
					i = close + 1;
					continue;
				}
			}

			plain.append(s.charAt(i));
			i++;
		}
		flushPlain(plain, out, headingBold);
	}

	private static int findSingleStar(String s, int from) {
		for (int i = from; i < s.length(); i++) {
			if (s.charAt(i) == '*') {
				if (i + 1 < s.length() && s.charAt(i + 1) == '*') {
					i++;
					continue;
				}
				return i;
			}
		}
		return -1;
	}

	private static void flushPlain(StringBuilder plain, List<StyledSegment> out, boolean bold) {
		if (!plain.isEmpty()) {
			addSegment(out, plain.toString(), bold, false, false, false, false, false, WHITE, null);
			plain.setLength(0);
		}
	}

	private static void addSegment(
			List<StyledSegment> out,
			String text,
			boolean bold,
			boolean italic,
			boolean strike,
			boolean code,
			boolean link,
			boolean muted,
			int color,
			String linkTarget) {
		if (!text.isEmpty()) {
			out.add(new StyledSegment(text, bold, italic, strike, code, link, muted, color, linkTarget));
		}
	}

	private static boolean isWordChar(int c) {
		return Character.isLetterOrDigit(c) || c == '_' || c == '\'' || c == '-';
	}

	/** Spaces, words and punctuation: moving by word steps over one run of them. */
	private static int charClass(int c) {
		if (Character.isWhitespace(c)) {
			return 0;
		}
		return isWordChar(c) ? 1 : 2;
	}

	private int previousWord(int p) {
		while (p > 0 && Character.isWhitespace(text.codePointBefore(p))) {
			p -= Character.charCount(text.codePointBefore(p));
		}
		if (p > 0) {
			int run = charClass(text.codePointBefore(p));
			while (p > 0 && charClass(text.codePointBefore(p)) == run) {
				p -= Character.charCount(text.codePointBefore(p));
			}
		}
		return p;
	}

	private int nextWord(int p) {
		while (p < text.length() && Character.isWhitespace(text.codePointAt(p))) {
			p += Character.charCount(text.codePointAt(p));
		}
		if (p < text.length()) {
			int run = charClass(text.codePointAt(p));
			while (p < text.length() && charClass(text.codePointAt(p)) == run) {
				p += Character.charCount(text.codePointAt(p));
			}
		}
		return p;
	}

	/** Keeps an offset from landing between the two halves of an emoji. */
	private int snap(int offset) {
		boolean inside = offset > 0 && offset < text.length() && Character.isLowSurrogate(text.charAt(offset))
				&& Character.isHighSurrogate(text.charAt(offset - 1));
		return inside ? offset - 1 : offset;
	}

	private void replaceSelection(String replacement, boolean merge) {
		int start = getSelectionStartOffset();
		int end = getSelectionEndOffset();
		int nextCaret = start + replacement.length();
		replace(start, end, replacement, nextCaret, nextCaret, merge);
	}

	private void replace(int a, int b, String replacement, int nextCaret, int nextAnchor) {
		replace(a, b, replacement, nextCaret, nextAnchor, false);
	}

	/** @param merge undo this together with the edit before it */
	private void replace(int a, int b, String replacement, int nextCaret, int nextAnchor, boolean merge) {
		if (merge) {
			redo.clear();
			lastEdit = EditKind.NONE;
		} else {
			push();
		}
		assignText(text.substring(0, a) + replacement + text.substring(b));
		caret = Math.max(0, Math.min(nextCaret, text.length()));
		anchor = Math.max(0, Math.min(nextAnchor, text.length()));
	}

	private boolean canMerge(EditKind kind) {
		return lastEdit == kind && !undo.isEmpty() && clock.getAsLong() - lastEditNanos <= MERGE_NANOS;
	}

	private void mark(EditKind kind) {
		lastEdit = kind;
		lastEditNanos = clock.getAsLong();
	}

	private void push() {
		pushTo(undo, snapshot());
		redo.clear();
		lastEdit = EditKind.NONE;
	}

	private static void pushTo(ArrayDeque<State> stack, State state) {
		if (stack.size() >= HISTORY_LIMIT) {
			stack.removeFirst();
		}
		stack.addLast(state);
	}

	private State snapshot() {
		return new State(text, caret, anchor);
	}

	private void restore(State state) {
		assignText(state.text);
		caret = state.caret;
		anchor = state.anchor;
	}

	private void assignText(String value) {
		text = value;
		cachedLines = null;
		cachedLineStarts = null;
		cachedLineKinds = null;
		cachedTableRanges = null;
	}

	private String[] lines() {
		if (cachedLines == null) {
			buildLineCache();
		}
		return cachedLines;
	}

	private void buildLineCache() {
		String[] ls = text.split("\n", -1);
		int[] starts = new int[ls.length];
		byte[] kinds = new byte[ls.length];
		int[][] tables = new int[ls.length][];
		int offset = 0;
		// The fence that opened the code block around a line, or null outside one
		String fence = null;
		for (int i = 0; i < ls.length; i++) {
			starts[i] = offset;
			offset += ls[i].length() + 1;
			Matcher m = FENCE.matcher(ls[i]);
			boolean marked = m.matches();
			if (fence == null) {
				// Backticks after the opening ones make it inline code
				if (marked && (m.group(1).charAt(0) != '`' || m.group(2).indexOf('`') < 0)) {
					fence = m.group(1);
					kinds[i] = FENCE_LINE;
				}
			} else if (marked && m.group(1).startsWith(fence) && m.group(2).isBlank()) {
				fence = null;
				kinds[i] = FENCE_LINE;
			} else {
				kinds[i] = CODE_LINE;
			}
		}
		for (int a = 0; a < ls.length; a++) {
			if (kinds[a] != TEXT_LINE || !isTable(ls[a])) {
				continue;
			}
			int z = a;
			while (z + 1 < ls.length && kinds[z + 1] == TEXT_LINE && isTable(ls[z + 1])) {
				z++;
			}
			if (z > a) {
				Arrays.fill(tables, a, z + 1, new int[] { a, z });
			}
			a = z;
		}
		cachedLines = ls;
		cachedLineStarts = starts;
		cachedLineKinds = kinds;
		cachedTableRanges = tables;
	}

	private boolean isCodeLine(int line) {
		int count = lines().length;
		return line >= 0 && line < count && cachedLineKinds[line] != TEXT_LINE;
	}

	private int lineAt(int offset) {
		lines();
		int found = Arrays.binarySearch(cachedLineStarts, Math.min(offset, text.length()));
		return found >= 0 ? found : -found - 2;
	}

	private int lineStart(int line) {
		if (line <= 0) {
			return 0;
		}
		return line < lines().length ? cachedLineStarts[line] : text.length();
	}

	private int[] tableRangeFor(int line) {
		return line >= 0 && line < lines().length ? cachedTableRanges[line] : null;
	}

	private static boolean isTable(String s) {
		return s.trim().startsWith("|");
	}

	private static int leadingIndent(String s) {
		int i = 0;
		while (i < s.length() && (s.charAt(i) == ' ' || s.charAt(i) == '\t')) {
			i++;
		}
		return i;
	}

	private static String normalize(String s) {
		return Objects.requireNonNullElse(s, "").replace("\r\n", "\n").replace('\r', '\n');
	}
}
