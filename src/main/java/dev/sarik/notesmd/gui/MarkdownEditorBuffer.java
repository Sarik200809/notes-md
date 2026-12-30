package dev.sarik.notesmd.gui;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Pure-Java editable Markdown text and live-preview presentation model. */
public final class MarkdownEditorBuffer {

	private static final int HISTORY_LIMIT = 200;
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

	private String text;
	private int caret;
	private int anchor;
	private final ArrayDeque<State> undo = new ArrayDeque<>();
	private final ArrayDeque<State> redo = new ArrayDeque<>();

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
			List<StyledSegment> segments) {
	}

	public MarkdownEditorBuffer(String initialText) {
		setText(initialText);
	}

	public String getText() {
		return text;
	}

	public void setText(String value) {
		text = normalize(value);
		caret = Math.min(caret, text.length());
		anchor = caret;
		undo.clear();
		redo.clear();
	}

	public int getLineCount() {
		return lines().length;
	}

	public String getLine(int index) {
		String[] ls = lines();
		return index < 0 || index >= ls.length ? "" : ls[index];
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
		caret = Math.max(0, Math.min(offset, text.length()));
		if (!extendSelection) {
			anchor = caret;
		}
	}

	public void selectAll() {
		anchor = 0;
		caret = text.length();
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
			for (int i = selStartLine; i <= selEndLine; i++) {
				int[] range = tableRangeFor(i);
				if (range != null && lineIndex >= range[0] && lineIndex <= range[1]) {
					return true;
				}
			}
		}
		return false;
	}

	public void insertText(String value) {
		replaceSelection(normalize(value));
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
		Matcher quote = Pattern.compile("^(\\s*> )").matcher(line);

		String continuation = null;
		String marker = null;
		if (task.find()) {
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
			replaceSelection("");
			return;
		}
		if (caret == 0) {
			return;
		}
		int a = byWord ? previousWord(caret) : caret - 1;
		replace(a, caret, "", a, a);
	}

	public void deleteForward(boolean byWord) {
		if (hasSelection()) {
			replaceSelection("");
			return;
		}
		if (caret >= text.length()) {
			return;
		}
		int b = byWord ? nextWord(caret) : caret + 1;
		replace(caret, b, "", caret, caret);
	}

	public void moveHorizontal(int delta, boolean byWord, boolean extendSelection) {
		if (!extendSelection && hasSelection() && delta != 0) {
			int p = delta < 0 ? getSelectionStartOffset() : getSelectionEndOffset();
			setCaretOffset(p, false);
			return;
		}
		int p = byWord
				? (delta < 0 ? previousWord(caret) : nextWord(caret))
				: Math.max(0, Math.min(text.length(), caret + Integer.signum(delta)));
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
		if (a >= dLen && text.startsWith(delimiter, a - dLen) && text.startsWith(delimiter, b)) {
			int left = a - dLen;
			int right = b + dLen;
			String inner = text.substring(a, b);
			replace(left, right, inner, left + inner.length(), left);
		} else {
			String inner = text.substring(a, b);
			replace(a, b, delimiter + inner + delimiter, b + dLen, a + dLen);
		}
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
		text = text.substring(0, p) + (c == ' ' ? 'x' : ' ') + text.substring(p + 1);
		return true;
	}

	public boolean undo() {
		if (undo.isEmpty()) {
			return false;
		}
		pushTo(redo, snapshot());
		restore(undo.removeLast());
		return true;
	}

	public boolean redo() {
		if (redo.isEmpty()) {
			return false;
		}
		pushTo(undo, snapshot());
		restore(redo.removeLast());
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
			return new VisualLineInfo(lineIndex, false, false, 0, true, false, false, false, false, false, false, List.of());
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
				tableRow, tableHeader, tableSeparator, List.copyOf(out));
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

	private static boolean isWordChar(char c) {
		return Character.isLetterOrDigit(c) || c == '_' || c == '\'' || c == '-';
	}

	private int previousWord(int p) {
		while (p > 0 && Character.isWhitespace(text.charAt(p - 1))) {
			p--;
		}
		while (p > 0 && isWordChar(text.charAt(p - 1))) {
			p--;
		}
		return p;
	}

	private int nextWord(int p) {
		while (p < text.length() && Character.isWhitespace(text.charAt(p))) {
			p++;
		}
		while (p < text.length() && isWordChar(text.charAt(p))) {
			p++;
		}
		return p;
	}

	private void replaceSelection(String replacement) {
		int start = getSelectionStartOffset();
		int end = getSelectionEndOffset();
		int nextCaret = start + replacement.length();
		replace(start, end, replacement, nextCaret, nextCaret);
	}

	private void replace(int a, int b, String replacement, int nextCaret, int nextAnchor) {
		push();
		text = text.substring(0, a) + replacement + text.substring(b);
		caret = Math.max(0, Math.min(nextCaret, text.length()));
		anchor = Math.max(0, Math.min(nextAnchor, text.length()));
	}

	private void push() {
		pushTo(undo, snapshot());
		redo.clear();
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
		text = state.text;
		caret = state.caret;
		anchor = state.anchor;
	}

	private String[] lines() {
		return text.split("\n", -1);
	}

	private int lineAt(int offset) {
		int line = 0;
		int limit = Math.min(offset, text.length());
		for (int i = 0; i < limit; i++) {
			if (text.charAt(i) == '\n') {
				line++;
			}
		}
		return line;
	}

	private int lineStart(int line) {
		int pos = 0;
		for (int i = 0; i < line && pos < text.length(); i++) {
			int nl = text.indexOf('\n', pos);
			if (nl < 0) {
				return text.length();
			}
			pos = nl + 1;
		}
		return pos;
	}

	private int[] tableRangeFor(int line) {
		if (line < 0) {
			return null;
		}
		String[] ls = lines();
		if (line >= ls.length || !isTable(ls[line])) {
			return null;
		}
		int a = line;
		int z = line;
		while (a > 0 && isTable(ls[a - 1])) {
			a--;
		}
		while (z + 1 < ls.length && isTable(ls[z + 1])) {
			z++;
		}
		return z - a >= 1 ? new int[] { a, z } : null;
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
