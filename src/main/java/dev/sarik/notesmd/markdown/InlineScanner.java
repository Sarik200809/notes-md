package dev.sarik.notesmd.markdown;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Pure-Java inline Markdown + Obsidian scanner.
 * Supports: bold, italic, strikethrough, ==highlight==, `code`, $math$,
 * [links](url), reference links [text][ref], [[wikilinks#heading|alias]],
 * ![[embeds|size]], ![alt|WxH](img), #tags, [^footnotes], autolinks,
 * %%comments%%, escapes, HTML entities, and basic inline HTML.
 */
public final class InlineScanner {

	private static final Map<String, String> HTML_ENTITIES = Map.ofEntries(
			Map.entry("amp", "&"),
			Map.entry("lt", "<"),
			Map.entry("gt", ">"),
			Map.entry("quot", "\""),
			Map.entry("apos", "'"),
			Map.entry("nbsp", "\u00A0"),
			Map.entry("mdash", "—"),
			Map.entry("ndash", "–"),
			Map.entry("hellip", "…"),
			Map.entry("copy", "©"),
			Map.entry("reg", "®"),
			Map.entry("trade", "™"),
			Map.entry("rarr", "→"),
			Map.entry("larr", "←"),
			Map.entry("uarr", "↑"),
			Map.entry("darr", "↓"),
			Map.entry("harr", "↔"),
			Map.entry("times", "×"),
			Map.entry("divide", "÷"),
			Map.entry("plusmn", "±"),
			Map.entry("deg", "°"),
			Map.entry("bull", "•"),
			Map.entry("middot", "·")
	);

	private InlineScanner() {
	}

	public static List<InlineSpan> scan(String input, Map<String, String> refLinks) {
		if (input == null || input.isEmpty()) {
			return Collections.emptyList();
		}
		List<InlineSpan> out = new ArrayList<>();
		scanRange(input, 0, input.length(), InlineSpan.STYLE_NONE, refLinks != null ? refLinks : Collections.emptyMap(), out);
		return mergeAdjacentText(out);
	}

	private static final int MAX_SCAN_DEPTH = 32;
	private static final ThreadLocal<Integer> SCAN_DEPTH = ThreadLocal.withInitial(() -> 0);
	private static void scanRange(String s, int start, int end, int styleBits, Map<String, String> refLinks, List<InlineSpan> out) {
		int depth = SCAN_DEPTH.get();
		if (depth >= MAX_SCAN_DEPTH) { out.add(new InlineSpan.Text(s.substring(start, end), styleBits)); return; }
		SCAN_DEPTH.set(depth + 1);
		try { scanRangeBody(s, start, end, styleBits, refLinks, out); } finally { SCAN_DEPTH.set(depth); }
	}
	private static final int FAIL_STAR_1 = 1 << 0;
	private static final int FAIL_UNDER_1 = 1 << 3;
	private static final int FAIL_TILDE = 1 << 6;
	private static final int FAIL_EQUAL = 1 << 7;
	private static final int FAIL_TICK_1 = 1 << 8;
	private static final int FAIL_COMMENT = 1 << 11;
	private static final int FAIL_WIKI_CLOSE = 1 << 12;
	private static final int MAX_HTML_ATTR_TAIL = 512;

	private static void scanRangeBody(String s, int start, int end, int styleBits, Map<String, String> refLinks, List<InlineSpan> out) {
		StringBuilder textBuf = new StringBuilder();
		// failState[0]: bitmask of delimiters with no closing match in [current, end)
		// failState[1]: index up to which inline math '$' has no valid closing match on the current line
		int[] failState = { 0, -1 };
		int i = start;

		while (i < end) {
			char c = s.charAt(i);

			// Line breaks
			if (c == '\n') {
				boolean hard = textBuf.length() >= 2
						&& textBuf.charAt(textBuf.length() - 1) == ' '
						&& textBuf.charAt(textBuf.length() - 2) == ' ';
				if (hard) {
					while (textBuf.length() > 0 && textBuf.charAt(textBuf.length() - 1) == ' ') {
						textBuf.setLength(textBuf.length() - 1);
					}
				}
				flushText(textBuf, styleBits, out);
				out.add(new InlineSpan.LineBreak(hard));
				i++;
				continue;
			}

			// Backslash escape or hard break (\ + \n)
			if (c == '\\' && i + 1 < end) {
				char next = s.charAt(i + 1);
				if (next == '\n') {
					flushText(textBuf, styleBits, out);
					out.add(new InlineSpan.LineBreak(true));
					i += 2;
					continue;
				}
				if (isAsciiPunctuation(next)) {
					textBuf.append(next);
					i += 2;
					continue;
				}
			}

			// Obsidian inline comment %% ... %%
			if (c == '%' && i + 1 < end && s.charAt(i + 1) == '%') {
				if ((failState[0] & FAIL_COMMENT) == 0) {
					int close = s.indexOf("%%", i + 2);
					if (close >= 0 && close < end) {
						i = close + 2;
						continue;
					}
					failState[0] |= FAIL_COMMENT;
				}
			}

			// Inline code `...`
			if (c == '`') {
				int ticks = 0;
				while (i + ticks < end && s.charAt(i + ticks) == '`') {
					ticks++;
				}
				int tickBit = ticks <= 3 ? (FAIL_TICK_1 << (ticks - 1)) : 0;
				int close = (tickBit != 0 && (failState[0] & tickBit) != 0) ? -1 : findClosingTicks(s, i + ticks, end, ticks);
				if (close >= 0) {
					flushText(textBuf, styleBits, out);
					String code = s.substring(i + ticks, close);
					if (code.length() >= 2 && code.charAt(0) == ' ' && code.charAt(code.length() - 1) == ' ' && !code.isBlank()) {
						code = code.substring(1, code.length() - 1);
					}
					out.add(new InlineSpan.Text(code, styleBits | InlineSpan.STYLE_CODE));
					i = close + ticks;
					continue;
				}
				if (tickBit != 0) {
					failState[0] |= tickBit;
				}
				textBuf.append(s, i, i + ticks);
				i += ticks;
				continue;
			}

			// Inline math $...$ (skip $$ display or currency like "$5 ")
			if (c == '$' && (i + 1 >= end || s.charAt(i + 1) != '$')) {
				if (i >= failState[1]) {
					int close = findClosingInlineMath(s, i + 1, end, failState);
					if (close > i + 1) {
						flushText(textBuf, styleBits, out);
						String latex = s.substring(i + 1, close);
						out.add(new InlineSpan.Text(LatexUnicode.convert(latex), styleBits | InlineSpan.STYLE_MATH));
						i = close + 1;
						continue;
					}
				}
			}

			// Embed ![[...]] or Image ![alt](url)
			if (c == '!' && i + 1 < end && s.charAt(i + 1) == '[') {
				if (i + 2 < end && s.charAt(i + 2) == '[') {
					if ((failState[0] & FAIL_WIKI_CLOSE) == 0) {
						int close = s.indexOf("]]", i + 3);
						if (close >= 0 && close < end) {
							flushText(textBuf, styleBits, out);
							out.add(parseEmbed(s.substring(i + 3, close)));
							i = close + 2;
							continue;
						}
						failState[0] |= FAIL_WIKI_CLOSE;
					}
				} else {
					ParsedMdLink img = tryParseMdLink(s, i + 1, end, refLinks);
					if (img != null) {
						flushText(textBuf, styleBits, out);
						AltAndSize as = parseAltSize(img.label);
						out.add(new InlineSpan.Image(as.alt, img.url, as.width, as.height));
						i = img.nextPos;
						continue;
					}
				}
			}

			// Wikilink [[...]]
			if (c == '[' && i + 1 < end && s.charAt(i + 1) == '[') {
				if ((failState[0] & FAIL_WIKI_CLOSE) == 0) {
					int close = s.indexOf("]]", i + 2);
					if (close >= 0 && close < end) {
						flushText(textBuf, styleBits, out);
						out.add(parseWikiLink(s.substring(i + 2, close)));
						i = close + 2;
						continue;
					}
					failState[0] |= FAIL_WIKI_CLOSE;
				}
			}

			// Footnote ref [^id]
			if (c == '[' && i + 1 < end && s.charAt(i + 1) == '^') {
				int close = s.indexOf(']', i + 2);
				if (close > i + 2 && close < end) {
					String fnId = s.substring(i + 2, close);
					if (isValidFootnoteId(fnId)) {
						flushText(textBuf, styleBits, out);
						out.add(new InlineSpan.FootnoteRef(fnId));
						i = close + 1;
						continue;
					}
				}
			}

			// Markdown link [label](url) or reference link [label][ref]
			if (c == '[') {
				ParsedMdLink link = tryParseMdLink(s, i, end, refLinks);
				if (link != null) {
					flushText(textBuf, styleBits, out);
					// Render label text (strip inner markers cleanly)
					String labelText = InlineSpan.toPlainText(scan(link.label, refLinks));
					out.add(new InlineSpan.Link(labelText.isEmpty() ? link.url : labelText, link.url, styleBits));
					i = link.nextPos;
					continue;
				}
			}

			// Formatting delimiters: ***, **, *, ___, __, _, ~~, ==
			if (c == '*' || c == '_' || c == '~' || c == '=') {
				int consumed = tryParseDelimited(s, i, end, styleBits, refLinks, textBuf, out, failState);
				if (consumed > i) {
					i = consumed;
					continue;
				}
			}

			// Obsidian #tag
			if (c == '#' && isTagBoundaryBefore(s, i, start)) {
				int tagEnd = scanTagEnd(s, i + 1, end);
				if (tagEnd > i + 1) {
					String body = s.substring(i + 1, tagEnd);
					if (hasNonDigit(body)) {
						flushText(textBuf, styleBits, out);
						out.add(new InlineSpan.Tag("#" + body));
						i = tagEnd;
						continue;
					}
				}
			}

			// Autolink <https://...> or inline HTML
			if (c == '<') {
				int angleClose = s.indexOf('>', i + 1);
				if (angleClose > i + 1 && angleClose < end) {
					String inside = s.substring(i + 1, angleClose);
					if (isAutolinkUrl(inside)) {
						flushText(textBuf, styleBits, out);
						String url = inside.contains("@") && !inside.startsWith("mailto:") ? "mailto:" + inside : inside;
						out.add(new InlineSpan.Link(inside, url, styleBits));
						i = angleClose + 1;
						continue;
					}
					int htmlNext = tryParseInlineHtml(s, i, angleClose, end, styleBits, refLinks, textBuf, out);
					if (htmlNext > i) {
						i = htmlNext;
						continue;
					}
				}
			}

			// Bare URL autolink http:// or https://
			if ((c == 'h' || c == 'H') && isUrlBoundaryBefore(s, i, start)) {
				String tail = s.substring(i, Math.min(end, i + 8)).toLowerCase(Locale.ROOT);
				if (tail.startsWith("https://") || tail.startsWith("http://")) {
					int urlEnd = scanBareUrlEnd(s, i, end);
					if (urlEnd > i + 8) {
						flushText(textBuf, styleBits, out);
						String url = s.substring(i, urlEnd);
						out.add(new InlineSpan.Link(url, url, styleBits));
						i = urlEnd;
						continue;
					}
				}
			}

			// HTML entity &...;
			if (c == '&') {
				int semi = s.indexOf(';', i + 1);
				if (semi > i + 1 && semi < end && semi - i <= 12) {
					String decoded = decodeEntity(s.substring(i + 1, semi));
					if (decoded != null) {
						textBuf.append(decoded);
						i = semi + 1;
						continue;
					}
				}
			}

			textBuf.append(c);
			i++;
		}

		flushText(textBuf, styleBits, out);
	}

	private static int tryParseDelimited(String s, int i, int end, int styleBits, Map<String, String> refLinks,
			StringBuilder textBuf, List<InlineSpan> out, int[] failState) {
		char c = s.charAt(i);
		if (c == '~' || c == '=') {
			if (i + 1 >= end || s.charAt(i + 1) != c) {
				return -1;
			}
			int bit = c == '~' ? FAIL_TILDE : FAIL_EQUAL;
			if ((failState[0] & bit) != 0) {
				return -1;
			}
			String delim = c == '~' ? "~~" : "==";
			int addStyle = c == '~' ? InlineSpan.STYLE_STRIKE : InlineSpan.STYLE_HIGHLIGHT;
			int close = findClosingDelim(s, i + 2, end, delim, false);
			if (close > i + 2) {
				flushText(textBuf, styleBits, out);
				scanRange(s, i + 2, close, styleBits | addStyle, refLinks, out);
				return close + 2;
			}
			failState[0] |= bit;
			return -1;
		}

		// * or _
		boolean intrawordRestricted = (c == '_');
		if (intrawordRestricted && i > 0 && Character.isLetterOrDigit(s.charAt(i - 1))) {
			return -1;
		}
		int run = 0;
		while (i + run < end && s.charAt(i + run) == c && run < 3) {
			run++;
		}
		// Must not be followed immediately by whitespace for opening delimiter
		if (i + run >= end || Character.isWhitespace(s.charAt(i + run))) {
			return -1;
		}

		int baseBit = intrawordRestricted ? FAIL_UNDER_1 : FAIL_STAR_1;
		for (int len = run; len >= 1; len--) {
			int bit = baseBit << (len - 1);
			if ((failState[0] & bit) != 0) {
				continue;
			}
			String delim = String.valueOf(c).repeat(len);
			int close = findClosingDelim(s, i + len, end, delim, intrawordRestricted);
			if (close > i + len) {
				int addStyle = switch (len) {
					case 3 -> InlineSpan.STYLE_BOLD | InlineSpan.STYLE_ITALIC;
					case 2 -> InlineSpan.STYLE_BOLD;
					default -> InlineSpan.STYLE_ITALIC;
				};
				flushText(textBuf, styleBits, out);
				scanRange(s, i + len, close, styleBits | addStyle, refLinks, out);
				return close + len;
			}
			failState[0] |= bit;
		}
		return -1;
	}

	private static int findClosingDelim(String s, int from, int end, String delim, boolean intrawordRestricted) {
		int len = delim.length();
		char d = delim.charAt(0);
		int i = from;
		while (i <= end - len) {
			char ch = s.charAt(i);
			if (ch == '\\') {
				i += 2;
				continue;
			}
			if (ch == '`') {
				int ticks = 0;
				while (i + ticks < end && s.charAt(i + ticks) == '`') ticks++;
				int close = findClosingTicks(s, i + ticks, end, ticks);
				if (close >= 0) {
					i = close + ticks;
					continue;
				}
			}
			if (ch == d && s.startsWith(delim, i)) {
				if (len == 1 && ((i > 0 && s.charAt(i - 1) == d) || (i + 1 < end && s.charAt(i + 1) == d))) { i++; continue; }
				// Preceding char must not be whitespace
				if (i > from && !Character.isWhitespace(s.charAt(i - 1))) {
					// If single * or _, avoid matching inside ** or __ unless exact run
					boolean rightOk = !intrawordRestricted || (i + len >= end || !Character.isLetterOrDigit(s.charAt(i + len)));
					if (rightOk) {
						return i;
					}
				}
			}
			i++;
		}
		return -1;
	}

	private static int findClosingTicks(String s, int from, int end, int count) {
		int i = from;
		while (i < end) {
			if (s.charAt(i) == '`') {
				int run = 0;
				while (i + run < end && s.charAt(i + run) == '`') {
					run++;
				}
				if (run == count) {
					return i;
				}
				i += run;
			} else {
				i++;
			}
		}
		return -1;
	}

	private static int findClosingInlineMath(String s, int from, int end, int[] failState) {
		if (from >= end || Character.isWhitespace(s.charAt(from))) {
			return -1;
		}
		for (int i = from; i < end; i++) {
			char c = s.charAt(i);
			if (c == '\\') {
				i++;
				continue;
			}
			if (c == '\n') {
				failState[1] = i;
				return -1;
			}
			if (c == '$') {
				if (i > from && !Character.isWhitespace(s.charAt(i - 1))) {
					// Avoid closing on "$10" currency follow-up when next char is a digit
					if (i + 1 < end && Character.isDigit(s.charAt(i + 1))) {
						continue;
					}
					return i;
				}
			}
		}
		failState[1] = end;
		return -1;
	}

	private record ParsedMdLink(String label, String url, int nextPos) {
	}

	private static ParsedMdLink tryParseMdLink(String s, int openBracket, int end, Map<String, String> refLinks) {
		int depth = 0;
		int closeBracket = -1;
		for (int i = openBracket; i < end; i++) {
			char c = s.charAt(i);
			if (c == '\\') {
				i++;
				continue;
			}
			if (c == '[') {
				depth++;
			} else if (c == ']') {
				depth--;
				if (depth == 0) {
					closeBracket = i;
					break;
				}
			}
		}
		if (closeBracket < 0) {
			return null;
		}
		String label = s.substring(openBracket + 1, closeBracket);

		// Inline link [label](url "title")
		if (closeBracket + 1 < end && s.charAt(closeBracket + 1) == '(') {
			int pDepth = 0;
			int closeParen = -1;
			for (int i = closeBracket + 1; i < end; i++) {
				char c = s.charAt(i);
				if (c == '\\') {
					i++;
					continue;
				}
				if (c == '(') {
					pDepth++;
				} else if (c == ')') {
					pDepth--;
					if (pDepth == 0) {
						closeParen = i;
						break;
					}
				}
			}
			if (closeParen > closeBracket + 1) {
				String inside = s.substring(closeBracket + 2, closeParen).trim();
				String url = extractLinkDestination(inside);
				return new ParsedMdLink(label, url, closeParen + 1);
			}
		}

		// Reference link [label][ref] or [label][]
		if (closeBracket + 1 < end && s.charAt(closeBracket + 1) == '[') {
			int refClose = s.indexOf(']', closeBracket + 2);
			if (refClose >= closeBracket + 2 && refClose < end) {
				String refKey = s.substring(closeBracket + 2, refClose).trim();
				if (refKey.isEmpty()) {
					refKey = label.trim();
				}
				String url = refLinks.get(refKey.toLowerCase(Locale.ROOT));
				if (url != null) {
					return new ParsedMdLink(label, url, refClose + 1);
				}
			}
		} else {
			// Shortcut reference link [ref]
			String url = refLinks.get(label.trim().toLowerCase(Locale.ROOT));
			if (url != null) {
				return new ParsedMdLink(label, url, closeBracket + 1);
			}
		}

		return null;
	}

	private static String extractLinkDestination(String inside) {
		if (inside.isEmpty()) {
			return "";
		}
		if (inside.startsWith("<")) {
			int gt = inside.indexOf('>');
			if (gt > 0) {
				return inside.substring(1, gt).trim();
			}
		}
		// Strip optional title after whitespace ("title" or 'title')
		int space = -1;
		for (int i = 0; i < inside.length(); i++) {
			if (Character.isWhitespace(inside.charAt(i))) {
				String rest = inside.substring(i).trim();
				if (rest.startsWith("\"") || rest.startsWith("'") || rest.startsWith("(")) {
					space = i;
					break;
				}
			}
		}
		return (space >= 0 ? inside.substring(0, space) : inside).trim();
	}

	public static InlineSpan.WikiLink parseWikiLink(String raw) {
		String alias = null;
		String main = raw;
		int pipe = raw.indexOf('|');
		if (pipe >= 0) {
			main = raw.substring(0, pipe).trim();
			alias = raw.substring(pipe + 1).trim();
		} else {
			main = main.trim();
		}

		String target = main;
		String anchor = null;
		boolean isBlockAnchor = false;
		int hash = main.indexOf('#');
		if (hash >= 0) {
			target = main.substring(0, hash).trim();
			anchor = main.substring(hash + 1).trim();
			if (anchor.startsWith("^")) {
				isBlockAnchor = true;
				anchor = anchor.substring(1).trim();
			}
		}
		return new InlineSpan.WikiLink(target, anchor, alias, isBlockAnchor);
	}

	public static InlineSpan.Embed parseEmbed(String raw) {
		String main = raw;
		int width = 0;
		int height = 0;
		int pipe = raw.indexOf('|');
		if (pipe >= 0) {
			main = raw.substring(0, pipe).trim();
			String sizeStr = raw.substring(pipe + 1).trim();
			int[] dims = parseDimensions(sizeStr);
			width = dims[0];
			height = dims[1];
		} else {
			main = main.trim();
		}

		String target = main;
		String anchor = null;
		boolean isBlockAnchor = false;
		int hash = main.indexOf('#');
		if (hash >= 0) {
			target = main.substring(0, hash).trim();
			anchor = main.substring(hash + 1).trim();
			if (anchor.startsWith("^")) {
				isBlockAnchor = true;
				anchor = anchor.substring(1).trim();
			}
		}
		return new InlineSpan.Embed(target, anchor, isBlockAnchor, width, height);
	}

	public record AltAndSize(String alt, int width, int height) {
	}

	public static AltAndSize parseAltSize(String rawAlt) {
		if (rawAlt == null || rawAlt.isEmpty()) {
			return new AltAndSize("", 0, 0);
		}
		int pipe = rawAlt.lastIndexOf('|');
		if (pipe >= 0) {
			String sizePart = rawAlt.substring(pipe + 1).trim();
			int[] dims = parseDimensions(sizePart);
			if (dims[0] > 0 || dims[1] > 0) {
				return new AltAndSize(rawAlt.substring(0, pipe).trim(), dims[0], dims[1]);
			}
		}
		return new AltAndSize(rawAlt, 0, 0);
	}

	private static int[] parseDimensions(String sizeStr) {
		if (sizeStr == null || sizeStr.isEmpty()) {
			return new int[] { 0, 0 };
		}
		String lower = sizeStr.toLowerCase(Locale.ROOT);
		int x = lower.indexOf('x');
		try {
			if (x > 0) {
				int w = Integer.parseInt(lower.substring(0, x).trim());
				int h = Integer.parseInt(lower.substring(x + 1).trim());
				return new int[] { Math.max(0, w), Math.max(0, h) };
			}
			int w = Integer.parseInt(lower.trim());
			return new int[] { Math.max(0, w), 0 };
		} catch (NumberFormatException e) {
			return new int[] { 0, 0 };
		}
	}

	private static int tryParseInlineHtml(String s, int openIdx, int closeIdx, int end, int styleBits,
			Map<String, String> refLinks, StringBuilder textBuf, List<InlineSpan> out) {
		String inside = s.substring(openIdx + 1, closeIdx).trim();
		if (inside.isEmpty()) {
			return -1;
		}
		// HTML comment <!-- ... -->
		if (inside.startsWith("!--")) {
			int commentEnd = s.indexOf("-->", openIdx + 4);
			if (commentEnd >= 0 && commentEnd < end) {
				return commentEnd + 3;
			}
			return -1;
		}

		// Must look like an HTML tag name (letter or '/')
		char first = inside.charAt(0);
		if (!Character.isLetter(first) && first != '/') {
			return -1;
		}

		boolean isClosing = first == '/';
		int nameStart = isClosing ? 1 : 0;
		int nameEnd = nameStart;
		while (nameEnd < inside.length() && (Character.isLetterOrDigit(inside.charAt(nameEnd)) || inside.charAt(nameEnd) == '-')) {
			nameEnd++;
		}
		if (nameEnd == nameStart) {
			return -1;
		}
		String tag = inside.substring(nameStart, nameEnd).toLowerCase(Locale.ROOT);
		String tail = inside.substring(nameEnd).trim();
		if (!tail.isEmpty() && !isValidHtmlAttrTail(tail)) return -1;

		if (tag.equals("br")) {
			flushText(textBuf, styleBits, out);
			out.add(new InlineSpan.LineBreak(true));
			return closeIdx + 1;
		}

		if (isClosing) {
			boolean known = Set.of("b", "strong", "i", "em", "s", "del", "strike", "mark", "code", "kbd", "u", "ins", "a", "sup", "sub", "br").contains(tag);
			if (known || hasOpeningHtmlTag(s, openIdx, tag)) return closeIdx + 1;
			return -1;
		}

		boolean selfClosing = inside.endsWith("/");
		if (selfClosing) {
			return closeIdx + 1;
		}

		// Paired inline HTML tags
		int addStyle = switch (tag) {
			case "b", "strong" -> InlineSpan.STYLE_BOLD;
			case "i", "em" -> InlineSpan.STYLE_ITALIC;
			case "s", "del", "strike" -> InlineSpan.STYLE_STRIKE;
			case "mark" -> InlineSpan.STYLE_HIGHLIGHT;
			case "code", "kbd" -> InlineSpan.STYLE_CODE;
			case "u", "ins" -> InlineSpan.STYLE_UNDERLINE;
			default -> -1;
		};

		if (addStyle >= 0) {
			int closeTag = findClosingHtmlTag(s, closeIdx + 1, end, tag);
			if (closeTag >= 0) {
				flushText(textBuf, styleBits, out);
				scanRange(s, closeIdx + 1, closeTag, styleBits | addStyle, refLinks, out);
				int endBracket = s.indexOf('>', closeTag);
				return endBracket >= 0 ? endBracket + 1 : closeIdx + 1;
			}
			return closeIdx + 1;
		}

		if (tag.equals("a")) {
			String href = extractHtmlAttr(inside, "href");
			int closeTag = findClosingHtmlTag(s, closeIdx + 1, end, "a");
			if (href != null && closeTag >= 0) {
				flushText(textBuf, styleBits, out);
				String label = InlineSpan.toPlainText(scan(s.substring(closeIdx + 1, closeTag), refLinks));
				out.add(new InlineSpan.Link(label.isEmpty() ? href : label, href, styleBits));
				int endBracket = s.indexOf('>', closeTag);
				return endBracket >= 0 ? endBracket + 1 : closeIdx + 1;
			}
			return closeIdx + 1;
		}

		if (tag.equals("sup") || tag.equals("sub")) {
			int closeTag = findClosingHtmlTag(s, closeIdx + 1, end, tag);
			if (closeTag >= 0) {
				String inner = s.substring(closeIdx + 1, closeTag);
				String converted = LatexUnicode.convert((tag.equals("sup") ? "^{" : "_{") + inner + "}");
				textBuf.append(converted);
				int endBracket = s.indexOf('>', closeTag);
				return endBracket >= 0 ? endBracket + 1 : closeIdx + 1;
			}
			return closeIdx + 1;
		}

		// Unknown tags are stripped only as a matched pair.
		int unknownClose = findClosingHtmlTag(s, closeIdx + 1, end, tag);
		return unknownClose >= 0 ? closeIdx + 1 : -1;
	}

	private static boolean isValidHtmlAttrTail(String tail) {
		int len = tail.length();
		if (len > MAX_HTML_ATTR_TAIL) {
			return false;
		}
		int pos = 0;
		if (pos < len && tail.charAt(pos) == '/') {
			pos++;
			while (pos < len && Character.isWhitespace(tail.charAt(pos))) pos++;
		}
		while (pos < len) {
			if (tail.charAt(pos) == '/' && pos == len - 1) {
				return true;
			}
			if (!isHtmlAttrNameStart(tail.charAt(pos))) {
				return false;
			}
			pos++;
			while (pos < len && isHtmlAttrNameChar(tail.charAt(pos))) pos++;
			while (pos < len && Character.isWhitespace(tail.charAt(pos))) pos++;
			if (pos < len && tail.charAt(pos) == '=') {
				pos++;
				while (pos < len && Character.isWhitespace(tail.charAt(pos))) pos++;
				if (pos >= len) {
					return false;
				}
				char q = tail.charAt(pos);
				if (q == '"' || q == '\'') {
					int close = tail.indexOf(q, pos + 1);
					if (close < 0) {
						return false;
					}
					pos = close + 1;
				} else {
					int vStart = pos;
					while (pos < len && !Character.isWhitespace(tail.charAt(pos)) && tail.charAt(pos) != '>') {
						pos++;
					}
					if (pos == vStart) {
						return false;
					}
				}
				while (pos < len && Character.isWhitespace(tail.charAt(pos))) pos++;
			}
		}
		return true;
	}

	private static boolean isHtmlAttrNameStart(char c) {
		return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || c == '_' || c == ':';
	}

	private static boolean isHtmlAttrNameChar(char c) {
		return isHtmlAttrNameStart(c) || (c >= '0' && c <= '9') || c == '.' || c == '-';
	}

	private static boolean hasOpeningHtmlTag(String s, int before, String tag) {
		String needle = "<" + tag;
		int pos = indexOfIgnoreCase(s, needle, 0, before);
		while (pos >= 0) {
			int after = pos + needle.length();
			if (after < before && (Character.isWhitespace(s.charAt(after)) || s.charAt(after) == '>')) return true;
			int next = indexOfIgnoreCase(s, needle, after, before);
			if (next < 0) break; pos = next;
		}
		return false;
	}

	private static int findClosingHtmlTag(String s, int from, int end, String tag) {
		String needle = "</" + tag;
		int idx = from;
		while (idx < end) {
			int pos = indexOfIgnoreCase(s, needle, idx, end);
			if (pos < 0) {
				return -1;
			}
			int after = pos + needle.length();
			while (after < end && Character.isWhitespace(s.charAt(after))) {
				after++;
			}
			if (after < end && s.charAt(after) == '>') {
				return pos;
			}
			idx = pos + 2;
		}
		return -1;
	}

	private static int indexOfIgnoreCase(String s, String needle, int from, int end) {
		int nLen = needle.length();
		for (int i = from; i <= end - nLen; i++) {
			if (s.regionMatches(true, i, needle, 0, nLen)) {
				return i;
			}
		}
		return -1;
	}

	private static String extractHtmlAttr(String tagInside, String attrName) {
		int idx = indexOfIgnoreCase(tagInside, attrName + "=", 0, tagInside.length());
		if (idx < 0) {
			return null;
		}
		int vStart = idx + attrName.length() + 1;
		if (vStart >= tagInside.length()) {
			return null;
		}
		char q = tagInside.charAt(vStart);
		if (q == '"' || q == '\'') {
			int vEnd = tagInside.indexOf(q, vStart + 1);
			return vEnd > vStart ? tagInside.substring(vStart + 1, vEnd) : null;
		}
		int vEnd = vStart;
		while (vEnd < tagInside.length() && !Character.isWhitespace(tagInside.charAt(vEnd))) {
			vEnd++;
		}
		return tagInside.substring(vStart, vEnd);
	}

	private static boolean isAutolinkUrl(String inside) {
		String lower = inside.toLowerCase(Locale.ROOT);
		if (lower.startsWith("http://") || lower.startsWith("https://") || lower.startsWith("mailto:")) {
			return !inside.contains(" ");
		}
		return inside.contains("@") && !inside.contains(" ") && inside.indexOf('.') > inside.indexOf('@');
	}

	private static boolean isUrlBoundaryBefore(String s, int i, int start) {
		if (i <= start) {
			return true;
		}
		char prev = s.charAt(i - 1);
		return Character.isWhitespace(prev) || prev == '(' || prev == '[' || prev == '<';
	}

	private static int scanBareUrlEnd(String s, int start, int end) {
		int i = start;
		while (i < end) {
			char c = s.charAt(i);
			if (Character.isWhitespace(c) || c == '<' || c == '>' || c == '"' || c == '\'') {
				break;
			}
			i++;
		}
		// Trim trailing sentence punctuation
		while (i > start) {
			char last = s.charAt(i - 1);
			if (last == '.' || last == ',' || last == ';' || last == ':' || last == '!' || last == '?' || last == ')') {
				if (last == ')' && countChar(s, start, i, '(') == countChar(s, start, i, ')')) {
					break;
				}
				i--;
			} else {
				break;
			}
		}
		return i;
	}

	private static int countChar(String s, int start, int end, char target) {
		int count = 0;
		for (int i = start; i < end; i++) {
			if (s.charAt(i) == target) count++;
		}
		return count;
	}

	private static boolean isTagBoundaryBefore(String s, int i, int start) {
		if (i <= start) {
			return true;
		}
		char prev = s.charAt(i - 1);
		return Character.isWhitespace(prev) || prev == '(' || prev == '[' || prev == ',' || prev == ';';
	}

	private static int scanTagEnd(String s, int start, int end) {
		int i = start;
		while (i < end) {
			char c = s.charAt(i);
			if (Character.isLetterOrDigit(c) || c == '_' || c == '-' || c == '/') {
				i++;
			} else {
				break;
			}
		}
		while (i > start && s.charAt(i - 1) == '/') {
			i--;
		}
		return i;
	}

	private static boolean hasNonDigit(String s) {
		for (int i = 0; i < s.length(); i++) {
			char c = s.charAt(i);
			if (Character.isLetter(c) || c == '_' || c == '-' || c == '/') {
				return true;
			}
		}
		return false;
	}

	private static boolean isValidFootnoteId(String id) {
		if (id.isEmpty() || id.length() > 64) {
			return false;
		}
		for (int i = 0; i < id.length(); i++) {
			char c = id.charAt(i);
			if (Character.isWhitespace(c) || c == '[' || c == ']') {
				return false;
			}
		}
		return true;
	}

	private static String decodeEntity(String entity) {
		if (entity.isEmpty()) {
			return null;
		}
		if (entity.charAt(0) == '#') {
			try {
				int cp;
				if (entity.length() > 1 && (entity.charAt(1) == 'x' || entity.charAt(1) == 'X')) {
					cp = Integer.parseInt(entity.substring(2), 16);
				} else {
					cp = Integer.parseInt(entity.substring(1));
				}
				if (Character.isValidCodePoint(cp) && cp > 0) {
					return new String(Character.toChars(cp));
				}
			} catch (NumberFormatException ignored) {
			}
			return null;
		}
		return HTML_ENTITIES.get(entity.toLowerCase(Locale.ROOT));
	}

	private static boolean isAsciiPunctuation(char c) {
		return "!\"#$%&'()*+,-./:;<=>?@[\\]^_`{|}~".indexOf(c) >= 0;
	}

	private static void flushText(StringBuilder buf, int styleBits, List<InlineSpan> out) {
		if (buf.length() > 0) {
			out.add(new InlineSpan.Text(buf.toString(), styleBits));
			buf.setLength(0);
		}
	}

	private static List<InlineSpan> mergeAdjacentText(List<InlineSpan> spans) {
		if (spans.size() <= 1) {
			return spans;
		}
		List<InlineSpan> merged = new ArrayList<>(spans.size());
		for (InlineSpan span : spans) {
			if (span instanceof InlineSpan.Text t && !merged.isEmpty()
					&& merged.get(merged.size() - 1) instanceof InlineSpan.Text prev
					&& prev.styleBits() == t.styleBits()) {
				merged.set(merged.size() - 1, new InlineSpan.Text(prev.text() + t.text(), prev.styleBits()));
			} else {
				merged.add(span);
			}
		}
		return merged;
	}

}
