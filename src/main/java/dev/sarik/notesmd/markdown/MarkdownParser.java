package dev.sarik.notesmd.markdown;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Hand-rolled, zero-dependency, pure-Java Obsidian-flavored Markdown parser.
 * Inputs over 256 KB fall back cleanly to plain text.
 */
public final class MarkdownParser {

	public static final int MAX_PARSE_BYTES = 256 * 1024;

	private static final Map<String, String> CALLOUT_ALIASES = Map.ofEntries(
			Map.entry("note", "note"),
			Map.entry("abstract", "abstract"),
			Map.entry("summary", "abstract"),
			Map.entry("tldr", "abstract"),
			Map.entry("info", "info"),
			Map.entry("todo", "todo"),
			Map.entry("tip", "tip"),
			Map.entry("hint", "tip"),
			Map.entry("important", "tip"),
			Map.entry("success", "success"),
			Map.entry("check", "success"),
			Map.entry("done", "success"),
			Map.entry("question", "question"),
			Map.entry("help", "question"),
			Map.entry("faq", "question"),
			Map.entry("warning", "warning"),
			Map.entry("caution", "warning"),
			Map.entry("attention", "warning"),
			Map.entry("failure", "failure"),
			Map.entry("fail", "failure"),
			Map.entry("missing", "failure"),
			Map.entry("danger", "danger"),
			Map.entry("error", "danger"),
			Map.entry("bug", "bug"),
			Map.entry("example", "example"),
			Map.entry("quote", "quote"),
			Map.entry("cite", "quote")
	);

	private MarkdownParser() {
	}

	public static ParsedDocument parse(String rawInput) {
		if (rawInput == null || rawInput.isEmpty()) {
			return new ParsedDocument(Collections.emptyList(), Collections.emptyMap(), Collections.emptyMap(), false, "", 0);
		}
		if (rawInput.length() > MAX_PARSE_BYTES) {
			return new ParsedDocument(Collections.emptyList(), Collections.emptyMap(), Collections.emptyMap(), true, rawInput, 0);
		}

		String normalized = normalizeNewlines(rawInput);
		String[] lines = splitLinesPreservingEmpty(normalized);

		ParseContext ctx = new ParseContext();
		List<MdBlock> blocks = new ArrayList<>();
		int startLine = 0;

		// 1. YAML Frontmatter at top of file
		if (lines.length >= 3 && lines[0].trim().equals("---")) {
			int fmEnd = -1;
			for (int i = 1; i < lines.length; i++) {
				String trimmed = lines[i].trim();
				if (trimmed.equals("---") || trimmed.equals("...")) {
					fmEnd = i;
					break;
				}
			}
			if (fmEnd > 0) {
				StringBuilder rawYaml = new StringBuilder();
				for (int i = 1; i < fmEnd; i++) {
					if (i > 1) rawYaml.append('\n');
					rawYaml.append(lines[i]);
				}
				Map<String, String> entries = parseTinyYaml(lines, 1, fmEnd);
				blocks.add(new MdBlock.Frontmatter(entries, rawYaml.toString(), ctx.nextFoldId()));
				startLine = fmEnd + 1;
			}
		}

		// 2. Pre-scan reference links [id]: url and footnote definitions [^id]: text (skipping code fences & %% comments)
		boolean[] consumed = new boolean[lines.length];
		preScanDefinitions(lines, startLine, consumed, ctx);

		// 3. Parse block structure
		parseBlocks(lines, startLine, lines.length, 0, consumed, ctx, blocks);

		// 4. Append footnote definitions in order if any
		for (Map.Entry<String, String> fn : ctx.footnotes.entrySet()) {
			List<InlineSpan> spans = InlineScanner.scan(fn.getValue(), ctx.refLinks);
			blocks.add(new MdBlock.FootnoteDef(fn.getKey(), spans));
		}

		return new ParsedDocument(blocks, ctx.refLinks, ctx.footnotes, false, null, ctx.foldCounter);
	}

	public static String slugifyHeading(String heading) {
		if (heading == null) {
			return "";
		}
		StringBuilder sb = new StringBuilder();
		boolean prevDash = false;
		String lower = heading.trim().toLowerCase(Locale.ROOT);
		for (int i = 0; i < lower.length(); i++) {
			char c = lower.charAt(i);
			if (Character.isLetterOrDigit(c)) {
				sb.append(c);
				prevDash = false;
			} else if (c == ' ' || c == '-' || c == '_') {
				if (sb.length() > 0 && !prevDash) {
					sb.append('-');
					prevDash = true;
				}
			}
		}
		while (sb.length() > 0 && sb.charAt(sb.length() - 1) == '-') {
			sb.setLength(sb.length() - 1);
		}
		return sb.toString();
	}

	private static final class ParseContext {
		final Map<String, String> refLinks = new HashMap<>();
		final Map<String, String> footnotes = new LinkedHashMap<>();
		final Map<String, Integer> slugCounts = new HashMap<>();
		int foldCounter = 0;

		int nextFoldId() {
			return foldCounter++;
		}

		String uniqueSlug(String plainText) {
			String base = slugifyHeading(plainText);
			int count = slugCounts.getOrDefault(base, 0);
			slugCounts.put(base, count + 1);
			return count == 0 ? base : base + "-" + count;
		}
	}

	private static void preScanDefinitions(String[] lines, int startLine, boolean[] consumed, ParseContext ctx) {
		char inFenceChar = 0;
		int inFenceLen = 0;
		boolean inBlockComment = false;

		for (int i = startLine; i < lines.length; i++) {
			String line = lines[i];
			String trimmed = line.trim();

			if (inFenceChar != 0) {
				if (isFenceClose(trimmed, inFenceChar, inFenceLen)) {
					inFenceChar = 0;
					inFenceLen = 0;
				}
				continue;
			}

			if (inBlockComment) {
				consumed[i] = true;
				if (trimmed.contains("%%")) {
					inBlockComment = false;
				}
				continue;
			}

			FenceOpen fence = matchFenceOpen(trimmed);
			if (fence != null) {
				inFenceChar = fence.fenceChar;
				inFenceLen = fence.fenceLen;
				continue;
			}

			// Multi-line Obsidian %% comment block
			if (trimmed.startsWith("%%")) {
				int second = trimmed.indexOf("%%", 2);
				if (second < 0) {
					consumed[i] = true;
					inBlockComment = true;
					continue;
				} else if (second == trimmed.length() - 2) {
					consumed[i] = true;
					continue;
				}
			}

			// Footnote definition: [^id]: text
			if (trimmed.startsWith("[^")) {
				int close = trimmed.indexOf("]:");
				if (close > 2) {
					String id = trimmed.substring(2, close).trim();
					if (!id.isEmpty() && !id.contains(" ")) {
						StringBuilder body = new StringBuilder(trimmed.substring(close + 2).trim());
						consumed[i] = true;
						// Continuation indented lines
						while (i + 1 < lines.length && (lines[i + 1].startsWith("    ") || lines[i + 1].startsWith("\t"))) {
							i++;
							consumed[i] = true;
							if (body.length() > 0) body.append(' ');
							body.append(lines[i].trim());
						}
						ctx.footnotes.put(id, body.toString());
						continue;
					}
				}
			}

			// Reference link definition: [id]: url "optional title"
			if (trimmed.startsWith("[") && !trimmed.startsWith("[^") && !trimmed.startsWith("[[")) {
				int close = trimmed.indexOf("]:");
				if (close > 1) {
					String id = trimmed.substring(1, close).trim().toLowerCase(Locale.ROOT);
					String rest = trimmed.substring(close + 2).trim();
					if (!id.isEmpty() && !rest.isEmpty()) {
						String url = rest;
						if (url.startsWith("<")) {
							int gt = url.indexOf('>');
							if (gt > 1) {
								url = url.substring(1, gt);
							}
						} else {
							int sp = indexOfWhitespace(url);
							if (sp > 0) {
								url = url.substring(0, sp);
							}
						}
						if (!url.isEmpty()) {
							ctx.refLinks.putIfAbsent(id, url);
							consumed[i] = true;
						}
					}
				}
			}
		}
	}

	private static final int MAX_PARSE_DEPTH = 32;
	private static final ThreadLocal<Integer> PARSE_DEPTH = ThreadLocal.withInitial(() -> 0);

	private static void parseBlocks(String[] lines, int start, int end, int lineOffset, boolean[] consumed,
			ParseContext ctx, List<MdBlock> out) {
		int depth = PARSE_DEPTH.get();
		if (depth >= MAX_PARSE_DEPTH) {
			for (int i = start; i < end; i++) {
				if ((consumed == null || !consumed[i]) && !lines[i].trim().isEmpty()) out.add(new MdBlock.Paragraph(InlineScanner.scan(lines[i].trim(), ctx.refLinks), null));
			}
			return;
		}
		PARSE_DEPTH.set(depth + 1);
		try { parseBlocksBody(lines, start, end, lineOffset, consumed, ctx, out); }
		finally { PARSE_DEPTH.set(depth); }
	}

	private static void parseBlocksBody(String[] lines, int start, int end, int lineOffset, boolean[] consumed,
			ParseContext ctx, List<MdBlock> out) {
		int i = start;
		while (i < end) {
			if (consumed != null && consumed[i]) {
				i++;
				continue;
			}
			String line = lines[i];
			String trimmed = line.trim();

			if (trimmed.isEmpty()) {
				i++;
				continue;
			}

			// 1. Fenced code block (``` or ~~~)
			FenceOpen fence = matchFenceOpen(trimmed);
			if (fence != null) {
				StringBuilder code = new StringBuilder();
				int j = i + 1;
				while (j < end) {
					if (isFenceClose(lines[j].trim(), fence.fenceChar, fence.fenceLen)) {
						j++;
						break;
					}
					if (code.length() > 0) code.append('\n');
					code.append(lines[j]);
					j++;
				}
				String blockId = null;
				if (j < end && lines[j].trim().startsWith("^") && isStandaloneBlockId(lines[j].trim())) {
					blockId = lines[j].trim().substring(1);
					j++;
				}
				String lang = fence.info.toLowerCase(Locale.ROOT);
				out.add(new MdBlock.CodeBlock(fence.info, code.toString(), lang.equals("mermaid"), blockId));
				i = j;
				continue;
			}

			// 2. Display math $$ ... $$
			if (trimmed.startsWith("$$")) {
				String afterOpen = trimmed.substring(2);
				int closeSame = afterOpen.indexOf("$$");
				if (closeSame >= 0 && afterOpen.substring(closeSame + 2).trim().isEmpty()) {
					String latex = afterOpen.substring(0, closeSame).trim();
					out.add(new MdBlock.MathBlock(latex, LatexUnicode.convert(latex), null));
					i++;
					continue;
				}
				StringBuilder math = new StringBuilder();
				if (!afterOpen.isBlank()) {
					math.append(afterOpen);
				}
				int j = i + 1;
				while (j < end) {
					String jt = lines[j].trim();
					if (jt.endsWith("$$")) {
						String before = jt.substring(0, jt.length() - 2);
						if (!before.isEmpty()) {
							if (math.length() > 0) math.append('\n');
							math.append(before);
						}
						j++;
						break;
					}
					if (math.length() > 0) math.append('\n');
					math.append(lines[j]);
					j++;
				}
				String latex = math.toString().trim();
				out.add(new MdBlock.MathBlock(latex, LatexUnicode.convert(latex), null));
				i = j;
				continue;
			}

			// 3. ATX Heading (# ... ######)
			int hLevel = matchAtxHeading(trimmed);
			if (hLevel > 0) {
				String content = trimmed.substring(hLevel).trim();
				// Strip optional closing ###
				content = stripClosingHashes(content);
				BlockIdSplit split = extractTrailingBlockId(content);
				List<InlineSpan> spans = InlineScanner.scan(split.text, ctx.refLinks);
				String plain = InlineSpan.toPlainText(spans);
				out.add(new MdBlock.Heading(hLevel, spans, plain, ctx.uniqueSlug(plain), split.blockId));
				i++;
				continue;
			}

			// 4. Horizontal rule (---, ***, ___)
			if (isHorizontalRule(trimmed)) {
				out.add(new MdBlock.HorizontalRule());
				i++;
				continue;
			}

			// 5. Blockquote / Obsidian Callout (> ...)
			if (trimmed.startsWith(">")) {
				List<String> quoteLines = new ArrayList<>();
				int j = i;
				while (j < end && (consumed == null || !consumed[j])) {
					String jt = lines[j].trim();
					if (jt.startsWith(">")) {
						String stripped = jt.substring(1);
						if (stripped.startsWith(" ")) {
							stripped = stripped.substring(1);
						}
						quoteLines.add(stripped);
						j++;
					} else {
						break;
					}
				}
				out.add(parseQuoteOrCallout(quoteLines, i + lineOffset, ctx));
				i = j;
				continue;
			}

			// 6. <details> block
			if (trimmed.toLowerCase(Locale.ROOT).startsWith("<details")) {
				int closeTagIdx = trimmed.indexOf('>');
				if (closeTagIdx > 0) {
					boolean openByDefault = trimmed.substring(0, closeTagIdx).toLowerCase(Locale.ROOT).contains("open");
					int j = i + 1;
					String summary = "Details";
					List<String> inner = new ArrayList<>();
					int innerStartLine = -1;
					int[] depth = { 1 };
					boolean closedOnSameLine = false;
					String remainder = trimmed.substring(closeTagIdx + 1).trim();
					if (!remainder.isEmpty()) {
						SummarySplit split = splitSummaryLine(remainder);
						String bodyCandidate;
						if (split != null) {
							summary = split.summary;
							bodyCandidate = split.after;
						} else {
							bodyCandidate = remainder;
						}
						if (!bodyCandidate.isEmpty()) {
							int closeAt = scanDetailsTags(bodyCandidate, depth);
							if (closeAt >= 0) {
								closedOnSameLine = true;
								String beforeClose = bodyCandidate.substring(0, closeAt).trim();
								if (!beforeClose.isEmpty()) {
									innerStartLine = i;
									inner.add(beforeClose);
								}
							} else {
								innerStartLine = i;
								inner.add(bodyCandidate);
							}
						}
					}
					if (!closedOnSameLine) {
						while (j < end) {
							String jl = lines[j];
							String jt = jl.trim();
							if (inner.isEmpty() && depth[0] == 1) {
								SummarySplit split = splitSummaryLine(jt);
								if (split != null) {
									summary = split.summary;
									if (!split.after.isEmpty()) {
										int closeAt = scanDetailsTags(split.after, depth);
										if (closeAt >= 0) {
											String beforeClose = split.after.substring(0, closeAt).trim();
											if (!beforeClose.isEmpty()) {
												innerStartLine = j;
												inner.add(beforeClose);
											}
											j++;
											break;
										}
										innerStartLine = j;
										inner.add(split.after);
									}
									j++;
									continue;
								}
							}
							int closeAt = scanDetailsTags(jl, depth);
							if (closeAt >= 0) {
								String beforeClose = jl.substring(0, closeAt).trim();
								if (!beforeClose.isEmpty()) {
									if (innerStartLine < 0) {
										innerStartLine = j;
									}
									inner.add(beforeClose);
								}
								j++;
								break;
							}
							if (innerStartLine < 0) {
								innerStartLine = j;
							}
							inner.add(jl);
							j++;
						}
					}
					List<MdBlock> children = new ArrayList<>();
					int childOffset = (innerStartLine >= 0 ? innerStartLine : i + 1) + lineOffset;
					parseBlocks(inner.toArray(new String[0]), 0, inner.size(), childOffset, null, ctx, children);
					out.add(new MdBlock.Details(summary, InlineScanner.scan(summary, ctx.refLinks), openByDefault, children, ctx.nextFoldId()));
					i = j;
					continue;
				}
			}

			// 7. GFM Pipe Table
			if (i + 1 < end && (consumed == null || !consumed[i + 1]) && isTableDelimiterRow(lines[i + 1].trim()) && lines[i].contains("|")) {
				TableParseResult tr = parseTable(lines, i, end, consumed, ctx);
				if (tr != null) {
					out.add(tr.table);
					i = tr.nextLine;
					continue;
				}
			}

			// 8. Indented code block (4 spaces or 1 tab, and not a list item)
			if ((line.startsWith("    ") || line.startsWith("\t")) && matchListMarker(trimmed) == null) {
				StringBuilder code = new StringBuilder();
				int j = i;
				while (j < end && (consumed == null || !consumed[j])) {
					String jl = lines[j];
					if (jl.trim().isEmpty()) {
						// Include blank lines only if followed by more indented code
						if (j + 1 < end && (lines[j + 1].startsWith("    ") || lines[j + 1].startsWith("\t"))) {
							code.append('\n');
							j++;
							continue;
						}
						break;
					}
					if (jl.startsWith("    ")) {
						if (code.length() > 0) code.append('\n');
						code.append(jl.substring(4));
						j++;
					} else if (jl.startsWith("\t")) {
						if (code.length() > 0) code.append('\n');
						code.append(jl.substring(1));
						j++;
					} else {
						break;
					}
				}
				out.add(new MdBlock.CodeBlock("", code.toString(), false, null));
				i = j;
				continue;
			}

			// 9. List block (ordered or unordered, including tasks)
			ListMarker marker = matchListMarker(line);
			if (marker != null) {
				ListParseResult lr = parseList(lines, i, end, lineOffset, marker.indent, marker.ordered, consumed, ctx);
				out.add(lr.listBlock);
				i = lr.nextLine;
				continue;
			}

			// 10. Setext heading or Paragraph (or standalone embed/image)
			List<String> paraLines = new ArrayList<>();
			int j = i;
			int setextLevel = 0;
			while (j < end && (consumed == null || !consumed[j])) {
				String jl = lines[j];
				String jt = jl.trim();
				if (jt.isEmpty()) {
					break;
				}
				if (!paraLines.isEmpty()) {
					int sl = matchSetextUnderline(jt);
					if (sl > 0) {
						setextLevel = sl;
						j++;
						break;
					}
					if (matchFenceOpen(jt) != null || jt.startsWith("$$") || matchAtxHeading(jt) > 0
							|| isHorizontalRule(jt) || jt.startsWith(">") || matchListMarker(jl) != null
							|| jt.toLowerCase(Locale.ROOT).startsWith("<details")) {
						break;
					}
					if (j + 1 < end && isTableDelimiterRow(lines[j + 1].trim()) && jl.contains("|")) {
						break;
					}
				}
				paraLines.add(jl.stripLeading());
				j++;
			}

			String joined = String.join("\n", paraLines);
			BlockIdSplit split = extractTrailingBlockId(joined);
			List<InlineSpan> spans = InlineScanner.scan(split.text, ctx.refLinks);

			if (setextLevel > 0) {
				String plain = InlineSpan.toPlainText(spans);
				out.add(new MdBlock.Heading(setextLevel, spans, plain, ctx.uniqueSlug(plain), split.blockId));
			} else if (spans.size() == 1 && spans.get(0) instanceof InlineSpan.Embed emb) {
				out.add(new MdBlock.EmbedBlock(emb.target(), "", emb.anchor(), emb.isBlockAnchor(), false, emb.width(), emb.height(), split.blockId));
			} else if (spans.size() == 1 && spans.get(0) instanceof InlineSpan.Image img) {
				out.add(new MdBlock.EmbedBlock(img.url(), img.alt(), null, false, true, img.width(), img.height(), split.blockId));
			} else if (!spans.isEmpty()) {
				out.add(new MdBlock.Paragraph(spans, split.blockId));
			}
			i = j;
		}
	}

	private static MdBlock parseQuoteOrCallout(List<String> quoteLines, int startSourceLine, ParseContext ctx) {
		if (!quoteLines.isEmpty()) {
			String first = quoteLines.get(0).trim();
			if (first.startsWith("[!")) {
				int close = first.indexOf(']');
				if (close > 2) {
					String rawType = first.substring(2, close).trim();
					String lowerType = rawType.toLowerCase(Locale.ROOT);
					int pos = close + 1;
					int foldMode = 0;
					if (pos < first.length() && (first.charAt(pos) == '+' || first.charAt(pos) == '-')) {
						foldMode = first.charAt(pos) == '+' ? 1 : -1;
						pos++;
					}
					String customTitle = first.substring(pos).trim();
					String canonical = CALLOUT_ALIASES.getOrDefault(lowerType, "note");
					String displayTitle = customTitle.isEmpty() ? capitalize(rawType) : customTitle;
					List<InlineSpan> titleInlines = InlineScanner.scan(displayTitle, ctx.refLinks);

					List<String> bodyLines = quoteLines.subList(1, quoteLines.size());
					List<MdBlock> children = new ArrayList<>();
					parseBlocks(bodyLines.toArray(new String[0]), 0, bodyLines.size(), startSourceLine + 1, null, ctx, children);

					return new MdBlock.Callout(rawType, canonical, displayTitle, titleInlines, foldMode, children, ctx.nextFoldId(), null);
				}
			}
		}

		List<MdBlock> children = new ArrayList<>();
		parseBlocks(quoteLines.toArray(new String[0]), 0, quoteLines.size(), startSourceLine, null, ctx, children);
		return new MdBlock.BlockQuote(children, null);
	}

	private record ListParseResult(MdBlock.ListBlock listBlock, int nextLine) {
	}

	private static ListParseResult parseList(String[] lines, int start, int end, int lineOffset,
			int baseIndent, boolean ordered, boolean[] consumed, ParseContext ctx) {
		List<MdBlock.ListItem> items = new ArrayList<>();
		int startNumber = 1;
		int i = start;

		while (i < end && (consumed == null || !consumed[i])) {
			String line = lines[i];
			if (line.trim().isEmpty()) {
				// Look ahead to see if the list continues at same indent
				if (i + 1 < end) {
					ListMarker nextM = matchListMarker(lines[i + 1]);
					if (nextM != null && nextM.indent == baseIndent && nextM.ordered == ordered) {
						i++;
						continue;
					}
				}
				break;
			}
			ListMarker m = matchListMarker(line);
			if (m == null || m.indent != baseIndent || m.ordered != ordered) {
				break;
			}
			if (items.isEmpty() && ordered) {
				startNumber = m.number;
			}

			int itemSourceLine = i + lineOffset;
			String rest = m.rest;
			boolean isTask = false;
			char taskState = ' ';
			if (rest.length() >= 3 && rest.charAt(0) == '[' && rest.charAt(2) == ']'
					&& (rest.length() == 3 || rest.charAt(3) == ' ')) {
				char stateChar = rest.charAt(1);
				if (stateChar == ' ' || stateChar == 'x' || stateChar == 'X' || stateChar == '/' || stateChar == '-' || stateChar == '>') {
					isTask = true;
					taskState = stateChar == 'X' ? 'x' : stateChar;
					rest = rest.length() > 3 ? rest.substring(4) : "";
				}
			}

			StringBuilder itemText = new StringBuilder(rest);
			List<String> nestedLines = new ArrayList<>();
			char inFenceChar = 0;
			int inFenceLen = 0;
			int j = i + 1;
			while (j < end && (consumed == null || !consumed[j])) {
				String jl = lines[j];
				String jt = jl.trim();
				if (inFenceChar != 0) {
					nestedLines.add(stripIndent(jl, baseIndent + 2));
					if (isFenceClose(jt, inFenceChar, inFenceLen)) {
						inFenceChar = 0;
						inFenceLen = 0;
					}
					j++;
					continue;
				}
				if (jt.isEmpty()) {
					break;
				}
				int ind = leadingSpaces(jl);
				ListMarker jm = matchListMarker(jl);
				if (jm != null) {
					if (jm.indent <= baseIndent) {
						break;
					}
					// Nested list line: preserve relative indent
					nestedLines.add(stripIndent(jl, baseIndent + 2));
					j++;
				} else if (ind >= baseIndent + 2) {
					FenceOpen fence = matchFenceOpen(jt);
					if (fence != null) {
						inFenceChar = fence.fenceChar;
						inFenceLen = fence.fenceLen;
						nestedLines.add(stripIndent(jl, baseIndent + 2));
					} else if (!nestedLines.isEmpty() || jt.startsWith(">")) {
						nestedLines.add(stripIndent(jl, baseIndent + 2));
					} else {
						itemText.append(' ').append(jt);
						nestedLines.add(""); // preserve offsets for any later nested task lines
					}
					j++;
				} else {
					break;
				}
			}

			BlockIdSplit split = extractTrailingBlockId(itemText.toString());
			List<InlineSpan> spans = InlineScanner.scan(split.text, ctx.refLinks);
			List<MdBlock> children = new ArrayList<>();
			if (!nestedLines.isEmpty()) {
				parseBlocks(nestedLines.toArray(new String[0]), 0, nestedLines.size(), i + lineOffset + 1, null, ctx, children);
			}
			items.add(new MdBlock.ListItem(isTask, taskState, itemSourceLine, spans, children, split.blockId));
			i = j;
		}

		return new ListParseResult(new MdBlock.ListBlock(ordered, startNumber, items), i);
	}

	private record TableParseResult(MdBlock.Table table, int nextLine) {
	}

	private static TableParseResult parseTable(String[] lines, int start, int end, boolean[] consumed, ParseContext ctx) {
		List<String> headerCells = splitTableRow(lines[start]);
		List<String> delimCells = splitTableRow(lines[start + 1]);
		if (headerCells.isEmpty() || delimCells.isEmpty()) {
			return null;
		}
		int colCount = Math.max(headerCells.size(), delimCells.size());
		List<MdBlock.Alignment> alignments = new ArrayList<>(colCount);
		for (int c = 0; c < colCount; c++) {
			String cell = c < delimCells.size() ? delimCells.get(c).trim() : "---";
			boolean left = cell.startsWith(":");
			boolean right = cell.endsWith(":");
			if (left && right) {
				alignments.add(MdBlock.Alignment.CENTER);
			} else if (right) {
				alignments.add(MdBlock.Alignment.RIGHT);
			} else {
				alignments.add(MdBlock.Alignment.LEFT);
			}
		}

		List<List<InlineSpan>> headers = new ArrayList<>(colCount);
		for (int c = 0; c < colCount; c++) {
			String cell = c < headerCells.size() ? headerCells.get(c) : "";
			headers.add(InlineScanner.scan(cell, ctx.refLinks));
		}

		List<List<List<InlineSpan>>> rows = new ArrayList<>();
		int j = start + 2;
		while (j < end && (consumed == null || !consumed[j])) {
			String jt = lines[j].trim();
			if (jt.isEmpty() || !jt.contains("|")) {
				break;
			}
			List<String> rawCells = splitTableRow(lines[j]);
			List<List<InlineSpan>> row = new ArrayList<>(colCount);
			for (int c = 0; c < colCount; c++) {
				String cell = c < rawCells.size() ? rawCells.get(c) : "";
				row.add(InlineScanner.scan(cell, ctx.refLinks));
			}
			rows.add(row);
			j++;
		}

		String blockId = null;
		if (j < end && isStandaloneBlockId(lines[j].trim())) {
			blockId = lines[j].trim().substring(1);
			j++;
		}

		return new TableParseResult(new MdBlock.Table(headers, alignments, rows, blockId), j);
	}

	private static List<String> splitTableRow(String line) {
		String t = line.trim();
		if (t.startsWith("|")) {
			t = t.substring(1);
		}
		if (t.endsWith("|") && !t.endsWith("\\|")) {
			t = t.substring(0, t.length() - 1);
		}
		List<String> cells = new ArrayList<>();
		StringBuilder cur = new StringBuilder();
		boolean inCode = false;
		for (int i = 0; i < t.length(); i++) {
			char c = t.charAt(i);
			if (c == '\\' && i + 1 < t.length() && t.charAt(i + 1) == '|') {
				cur.append('|');
				i++;
				continue;
			}
			if (c == '`') {
				inCode = !inCode;
			}
			if (c == '|' && !inCode) {
				cells.add(cur.toString().trim());
				cur.setLength(0);
			} else {
				cur.append(c);
			}
		}
		cells.add(cur.toString().trim());
		return cells;
	}

	private static boolean isTableDelimiterRow(String trimmed) {
		if (!trimmed.contains("-") || !trimmed.contains("|")) {
			return false;
		}
		List<String> cells = splitTableRow(trimmed);
		if (cells.isEmpty()) {
			return false;
		}
		for (String cell : cells) {
			String c = cell.trim();
			if (c.isEmpty()) {
				return false;
			}
			int start = c.startsWith(":") ? 1 : 0;
			int end = c.endsWith(":") ? c.length() - 1 : c.length();
			if (end <= start) {
				return false;
			}
			for (int i = start; i < end; i++) {
				if (c.charAt(i) != '-') {
					return false;
				}
			}
		}
		return true;
	}

	private static Map<String, String> parseTinyYaml(String[] lines, int start, int end) {
		Map<String, String> map = new LinkedHashMap<>();
		String currentListKey = null;
		StringBuilder listValues = new StringBuilder();

		for (int i = start; i < end; i++) {
			String line = lines[i];
			String trimmed = line.trim();
			if (trimmed.isEmpty() || trimmed.startsWith("#")) {
				continue;
			}
			if ((line.startsWith(" ") || line.startsWith("\t")) && trimmed.startsWith("- ") && currentListKey != null) {
				if (listValues.length() > 0) listValues.append(", ");
				listValues.append(unquoteYaml(trimmed.substring(2).trim()));
				map.put(currentListKey, listValues.toString());
				continue;
			}
			int colon = line.indexOf(':');
			if (colon > 0) {
				String key = line.substring(0, colon).trim();
				String val = line.substring(colon + 1).trim();
				if (val.isEmpty()) {
					currentListKey = key;
					listValues.setLength(0);
					map.put(key, "");
				} else {
					currentListKey = null;
					if (val.startsWith("[") && val.endsWith("]")) {
						val = val.substring(1, val.length() - 1).trim();
					}
					map.put(key, unquoteYaml(val));
				}
			}
		}
		return map;
	}

	private static String unquoteYaml(String v) {
		if (v.length() >= 2 && ((v.startsWith("\"") && v.endsWith("\"")) || (v.startsWith("'") && v.endsWith("'")))) {
			return v.substring(1, v.length() - 1);
		}
		return v;
	}

	private record FenceOpen(char fenceChar, int fenceLen, String info) {
	}

	private static FenceOpen matchFenceOpen(String trimmed) {
		if (trimmed.length() < 3) {
			return null;
		}
		char c = trimmed.charAt(0);
		if (c != '`' && c != '~') {
			return null;
		}
		int len = 0;
		while (len < trimmed.length() && trimmed.charAt(len) == c) {
			len++;
		}
		if (len < 3) {
			return null;
		}
		String info = trimmed.substring(len).trim();
		if (c == '`' && info.indexOf('`') >= 0) {
			return null; // inline code on single line
		}
		// Take first word as language
		int sp = indexOfWhitespace(info);
		if (sp > 0) {
			info = info.substring(0, sp);
		}
		return new FenceOpen(c, len, info);
	}

	private static boolean isFenceClose(String trimmed, char fenceChar, int minLen) {
		if (trimmed.length() < minLen) {
			return false;
		}
		for (int i = 0; i < trimmed.length(); i++) {
			if (trimmed.charAt(i) != fenceChar) {
				return false;
			}
		}
		return true;
	}

	private static int matchAtxHeading(String trimmed) {
		int len = 0;
		while (len < trimmed.length() && len < 6 && trimmed.charAt(len) == '#') {
			len++;
		}
		if (len == 0) {
			return 0;
		}
		if (len == trimmed.length() || trimmed.charAt(len) == ' ' || trimmed.charAt(len) == '\t') {
			return len;
		}
		return 0;
	}

	private static String stripClosingHashes(String s) {
		int end = s.length();
		while (end > 0 && s.charAt(end - 1) == '#') {
			end--;
		}
		if (end < s.length() && (end == 0 || Character.isWhitespace(s.charAt(end - 1)))) {
			return s.substring(0, end).trim();
		}
		return s;
	}

	private static int matchSetextUnderline(String trimmed) {
		if (trimmed.length() < 2) {
			return 0;
		}
		char c = trimmed.charAt(0);
		if (c != '=' && c != '-') {
			return 0;
		}
		for (int i = 1; i < trimmed.length(); i++) {
			if (trimmed.charAt(i) != c) {
				return 0;
			}
		}
		return c == '=' ? 1 : 2;
	}

	private static boolean isHorizontalRule(String trimmed) {
		if (trimmed.length() < 3) {
			return false;
		}
		char marker = 0;
		int count = 0;
		for (int i = 0; i < trimmed.length(); i++) {
			char c = trimmed.charAt(i);
			if (c == ' ' || c == '\t') {
				continue;
			}
			if (c == '-' || c == '*' || c == '_') {
				if (marker == 0) {
					marker = c;
				} else if (marker != c) {
					return false;
				}
				count++;
			} else {
				return false;
			}
		}
		return count >= 3;
	}

	private record ListMarker(int indent, boolean ordered, int number, String rest) {
	}

	private static ListMarker matchListMarker(String line) {
		// indent is measured in columns (a tab counts as 4), but substring needs the
		// character offset of the first non-whitespace char.
		int indent = leadingSpaces(line);
		int start = 0;
		while (start < line.length() && (line.charAt(start) == ' ' || line.charAt(start) == '\t')) {
			start++;
		}
		if (start >= line.length()) {
			return null;
		}
		String s = line.substring(start);
		if (s.length() >= 2 && (s.charAt(0) == '-' || s.charAt(0) == '*' || s.charAt(0) == '+')
				&& (s.charAt(1) == ' ' || s.charAt(1) == '\t')) {
			return new ListMarker(indent, false, 0, s.substring(2).trim());
		}
		int digits = 0;
		while (digits < s.length() && digits < 9 && Character.isDigit(s.charAt(digits))) {
			digits++;
		}
		if (digits > 0 && digits + 1 < s.length()
				&& (s.charAt(digits) == '.' || s.charAt(digits) == ')')
				&& (s.charAt(digits + 1) == ' ' || s.charAt(digits + 1) == '\t')) {
			int num = Integer.parseInt(s.substring(0, digits));
			return new ListMarker(indent, true, num, s.substring(digits + 2).trim());
		}
		return null;
	}

	private record BlockIdSplit(String text, String blockId) {
	}

	private static BlockIdSplit extractTrailingBlockId(String text) {
		if (text == null || text.isEmpty()) {
			return new BlockIdSplit("", null);
		}
		int idx = text.lastIndexOf(" ^");
		if (idx >= 0 && idx + 2 < text.length()) {
			String candidate = text.substring(idx + 2).trim();
			if (isValidBlockId(candidate)) {
				return new BlockIdSplit(text.substring(0, idx).trim(), candidate);
			}
		}
		return new BlockIdSplit(text, null);
	}

	private static boolean isStandaloneBlockId(String trimmed) {
		return trimmed.startsWith("^") && trimmed.length() > 1 && isValidBlockId(trimmed.substring(1));
	}

	private static boolean isValidBlockId(String id) {
		if (id.isEmpty() || id.length() > 64) {
			return false;
		}
		for (int i = 0; i < id.length(); i++) {
			char c = id.charAt(i);
			if (!Character.isLetterOrDigit(c) && c != '-') {
				return false;
			}
		}
		return true;
	}

	private record SummarySplit(String summary, String after) {
	}

	private static SummarySplit splitSummaryLine(String trimmed) {
		String lower = trimmed.toLowerCase(Locale.ROOT);
		int open = lower.indexOf("<summary>");
		if (open < 0) {
			return null;
		}
		int close = lower.indexOf("</summary>", open + 9);
		if (close >= open + 9) {
			return new SummarySplit(trimmed.substring(open + 9, close).trim(), trimmed.substring(close + 10).trim());
		}
		return new SummarySplit(trimmed.substring(open + 9).trim(), "");
	}

	/** Scans <details> open/close tags on a line, updating depth[0]. Returns the index of the closing </details if depth reaches 0. */
	private static int scanDetailsTags(String line, int[] depth) {
		String lower = line.toLowerCase(Locale.ROOT);
		int pos = 0;
		while (pos < lower.length()) {
			int open = findDetailsTag(lower, "<details", pos);
			int close = findDetailsTag(lower, "</details", pos);
			if (open < 0 && close < 0) {
				return -1;
			}
			if (open >= 0 && (close < 0 || open < close)) {
				depth[0]++;
				int gt = lower.indexOf('>', open + 8);
				pos = gt >= 0 ? gt + 1 : open + 8;
			} else {
				depth[0]--;
				if (depth[0] == 0) {
					return close;
				}
				int gt = lower.indexOf('>', close + 9);
				pos = gt >= 0 ? gt + 1 : close + 9;
			}
		}
		return -1;
	}

	private static int findDetailsTag(String lower, String tag, int from) {
		int idx = from;
		int len = tag.length();
		while (idx < lower.length()) {
			int pos = lower.indexOf(tag, idx);
			if (pos < 0) {
				return -1;
			}
			int after = pos + len;
			if (after >= lower.length() || lower.charAt(after) == '>' || Character.isWhitespace(lower.charAt(after))) {
				return pos;
			}
			idx = pos + 1;
		}
		return -1;
	}

	private static int leadingSpaces(String line) {
		int count = 0;
		for (int i = 0; i < line.length(); i++) {
			char c = line.charAt(i);
			if (c == ' ') count++;
			else if (c == '\t') count += 4;
			else break;
		}
		return count;
	}

	private static String stripIndent(String line, int spacesToStrip) {
		int stripped = 0;
		int idx = 0;
		while (idx < line.length() && stripped < spacesToStrip) {
			char c = line.charAt(idx);
			if (c == ' ') {
				stripped++;
				idx++;
			} else if (c == '\t') {
				stripped += 4;
				idx++;
			} else {
				break;
			}
		}
		return line.substring(idx);
	}

	private static String capitalize(String s) {
		if (s == null || s.isEmpty()) {
			return "Note";
		}
		return Character.toUpperCase(s.charAt(0)) + s.substring(1).toLowerCase(Locale.ROOT);
	}

	private static int indexOfWhitespace(String s) {
		for (int i = 0; i < s.length(); i++) {
			if (Character.isWhitespace(s.charAt(i))) {
				return i;
			}
		}
		return -1;
	}

	private static String normalizeNewlines(String s) {
		if (s.indexOf('\r') < 0) {
			return s;
		}
		return s.replace("\r\n", "\n").replace('\r', '\n');
	}

	private static String[] splitLinesPreservingEmpty(String s) {
		return s.split("\n", -1);
	}

}
