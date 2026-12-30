package dev.sarik.notesmd.markdown;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import dev.sarik.notesmd.config.NotesConfig;
import dev.sarik.notesmd.markdown.RenderedDocument.*;
import dev.sarik.notesmd.markdown.mermaid.MermaidDiagram;
import dev.sarik.notesmd.markdown.mermaid.MermaidLayout;
import dev.sarik.notesmd.markdown.mermaid.MermaidParser;
import dev.sarik.notesmd.note.NoteIndex;
import dev.sarik.notesmd.util.TextFiles;

import net.minecraft.client.gui.Font;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;

/**
 * Lays out a ParsedDocument into an immutable flat RenderedDocument display list.
 * Performs its own styled-run word wrapping so inline code, highlight, tag backgrounds,
 * and wrapped link hit regions have exact x-bounds on every line.
 */
public final class MarkdownLayout {

	public static final int MAX_TRANSCLUSION_DEPTH = 2;
	private static final int TABLE_CELL_PAD = 4;
	private static final int MAX_EMBED_CACHE_ENTRIES = 64;
	private static final ConcurrentHashMap<Path, CachedEmbed> EMBED_CACHE = new ConcurrentHashMap<>();
	private static final Object EMBED_CACHE_LOCK = new Object();

	private record CachedEmbed(FileTime lastModified, long size, String content) {
	}

	public static void clearEmbedCache() {
		EMBED_CACHE.clear();
	}

	private static void cacheEmbed(Path path, CachedEmbed value) {
		synchronized (EMBED_CACHE_LOCK) {
			if (!EMBED_CACHE.containsKey(path) && EMBED_CACHE.size() >= MAX_EMBED_CACHE_ENTRIES) {
				Path first = EMBED_CACHE.keys().hasMoreElements() ? EMBED_CACHE.keys().nextElement() : null;
				if (first != null) EMBED_CACHE.remove(first);
			}
			EMBED_CACHE.put(path, value);
		}
	}

	/** Pure width allocator used by table layout and unit tests. Inputs are already measured. */
	static int[] computeTableColumnWidths(int[] minWordWidths, int[] desiredWidths, int availableWidth,
			int minColWidth, boolean allowStackFallback) {
		if (minWordWidths == null || desiredWidths == null || minWordWidths.length != desiredWidths.length
				|| minWordWidths.length == 0 || availableWidth <= 0) return null;
		int cols = minWordWidths.length;
		int[] minimums = new int[cols];
		int[] desired = new int[cols];
		long minSum = 0;
		long desiredSum = 0;
		for (int c = 0; c < cols; c++) {
			minimums[c] = Math.max(1, Math.max(minColWidth, minWordWidths[c]));
			desired[c] = Math.max(minimums[c], desiredWidths[c]);
			minSum += minimums[c];
			desiredSum += desired[c];
		}
		if (desiredSum <= availableWidth) return desired;
		if (minSum <= availableWidth) {
			int[] widths = minimums.clone();
			int remaining = (int) (availableWidth - minSum);
			long extraSum = 0;
			for (int c = 0; c < cols; c++) extraSum += desired[c] - minimums[c];
			if (extraSum == 0 || remaining == 0) return widths;
			int distributed = 0;
			int widestExtra = -1;
			for (int c = 0; c < cols; c++) {
				int extra = desired[c] - minimums[c];
				if (extra > 0 && (widestExtra < 0 || extra > desired[widestExtra] - minimums[widestExtra])) widestExtra = c;
				int share = (int) ((long) remaining * extra / extraSum);
				widths[c] += share;
				distributed += share;
			}
			if (widestExtra >= 0) widths[widestExtra] += remaining - distributed;
			return widths;
		}
		if (allowStackFallback || availableWidth < cols) return null;
		int[] widths = new int[cols];
		long total = 0;
		for (int value : desired) total += value;
		int used = 0;
		for (int c = 0; c < cols; c++) {
			widths[c] = Math.max(1, (int) ((long) desired[c] * availableWidth / total));
			used += widths[c];
		}
		while (used > availableWidth) {
			int widest = 0;
			for (int c = 1; c < cols; c++) if (widths[c] > widths[widest]) widest = c;
			if (widths[widest] <= 1) return null;
			widths[widest]--;
			used--;
		}
		int largest = 0;
		for (int c = 1; c < cols; c++) if (desired[c] > desired[largest]) largest = c;
		widths[largest] += availableWidth - used;
		return widths;
	}

	private static final int[] HEADING_COLORS = {
			0xFFFFD166, // H1 - warm gold
			0xFF8BE9FD, // H2 - cyan
			0xFF50FA7B, // H3 - mint
			0xFFD0D7DE, // H4 - cool silver
			0xFFFFB86C, // H5 - peach
			0xFFB0BEC5  // H6 - slate
	};

	private static final int COLOR_TEXT = 0xFFEAECEF;
	private static final int COLOR_MUTED = 0xFFAEB5C1;
	private static final int COLOR_CODE_TEXT = 0xFFF2CC8F;
	private static final int COLOR_CODE_BG = 0x66000000;
	private static final int COLOR_CODE_BLOCK_BG = 0x88000000;
	private static final int COLOR_CODE_BORDER = 0x2EFFFFFF;
	private static final int COLOR_HIGHLIGHT_TEXT = 0xFF1A1D24;
	private static final int COLOR_HIGHLIGHT_BG = 0xDDFFE066;
	private static final int COLOR_MATH_TEXT = 0xFF9CDCFE;
	private static final int COLOR_MATH_BG = 0x55000000;
	private static final int COLOR_LINK = 0xFF79C0FF;
	private static final int COLOR_WIKILINK = 0xFF79C0FF;
	private static final int COLOR_WIKILINK_MISSING = 0xFF6B85A3;
	private static final int COLOR_TAG_TEXT = 0xFF7DD3FC;
	private static final int COLOR_TAG_BG = 0x66000000;
	private static final int COLOR_FOOTNOTE = 0xFF93C5FD;
	private static final int COLOR_HR = 0x2EFFFFFF;
	private static final int COLOR_QUOTE_BAR = 0x66FFFFFF;
	private static final int COLOR_QUOTE_BG = 0x33000000;
	private static final int COLOR_TABLE_HEADER_BG = 0x66000000;
	private static final int COLOR_TABLE_ZEBRA_BG = 0x22000000;
	private static final int COLOR_TABLE_BORDER = 0x2EFFFFFF;

	public record Options(
			boolean renderMarkdown,
			boolean renderImages,
			boolean renderMermaid,
			boolean hudMode,
			String frontmatterDisplay,
			Path currentNotePath,
			long contentVersion,
			long configRevision) {

		public static Options forViewer(Path notePath, long contentVersion) {
			return new Options(
					NotesConfig.renderMarkdown,
					NotesConfig.renderImages,
					NotesConfig.renderMermaid,
					false,
					NotesConfig.frontmatterDisplay,
					notePath,
					contentVersion,
					NotesConfig.getRevision());
		}

		public static Options forHud(Path notePath, long contentVersion) {
			return new Options(
					NotesConfig.renderMarkdown && NotesConfig.markdownInPinnedNote,
					NotesConfig.renderImages && NotesConfig.imagesInPinnedNote,
					NotesConfig.renderMermaid && NotesConfig.mermaidInPinnedNote,
					true,
					"hidden",
					notePath,
					contentVersion,
					NotesConfig.getRevision());
		}
	}

	private record CalloutStyle(int accentColor, String icon) {
	}

	private static final Map<String, CalloutStyle> CALLOUT_STYLES = Map.ofEntries(
			Map.entry("note", new CalloutStyle(0xFF448AFF, "✎")),
			Map.entry("abstract", new CalloutStyle(0xFF00B0FF, "☰")),
			Map.entry("info", new CalloutStyle(0xFF29B6F6, "ℹ")),
			Map.entry("todo", new CalloutStyle(0xFF26C6DA, "☑")),
			Map.entry("tip", new CalloutStyle(0xFF00E5FF, "✦")),
			Map.entry("success", new CalloutStyle(0xFF66BB6A, "✔")),
			Map.entry("question", new CalloutStyle(0xFFFFCA28, "?")),
			Map.entry("warning", new CalloutStyle(0xFFFFA726, "⚠")),
			Map.entry("failure", new CalloutStyle(0xFFEF5350, "✘")),
			Map.entry("danger", new CalloutStyle(0xFFFF5252, "⚡")),
			Map.entry("bug", new CalloutStyle(0xFFF06292, "✦")),
			Map.entry("example", new CalloutStyle(0xFF56B6C2, "❖")),
			Map.entry("quote", new CalloutStyle(0xFF9E9E9E, "❝"))
	);

	private MarkdownLayout() {
	}

	public static RenderedDocument layout(ParsedDocument doc, Font font, int width, BitSet foldOverrides, Options options) {
		if (doc == null || font == null) {
			return RenderedDocument.EMPTY;
		}
		int safeWidth = Math.max(40, width);
		long foldHash = computeFoldHash(foldOverrides);

		if (doc.isPlainTextFallback() || !options.renderMarkdown()) {
			String text = doc.isPlainTextFallback() ? doc.plainFallbackText() : null;
			if (text == null) {
				text = flattenToPlain(doc);
			}
			return layoutPlainText(text, font, safeWidth, options, foldHash);
		}

		Builder b = new Builder(font, safeWidth, foldOverrides, options, doc.footnotes(), doc.foldCount());
		if (options.currentNotePath() != null) {
			b.visitedTransclusions.add(options.currentNotePath().toAbsolutePath().normalize());
		}
		b.layoutBlocks(doc.blocks(), 0, safeWidth, 0);
		return b.build(foldHash);
	}

	public static RenderedDocument layoutPlainText(String rawText, Font font, int width, Options options) {
		return layoutPlainText(rawText, font, Math.max(40, width), options, 0L);
	}

	private static RenderedDocument layoutPlainText(String rawText, Font font, int width, Options options, long foldHash) {
		if (rawText == null || rawText.isEmpty()) {
			return RenderedDocument.EMPTY;
		}
		List<TextRow> rows = new ArrayList<>();
		int lh = font.lineHeight;
		int y = 0;
		int maxW = 0;
		String normalized = rawText.replace("\r\n", "\n").replace('\r', '\n').replace("\t", "    ");
		String[] rawLines = normalized.split("\n", -1);
		for (String line : rawLines) {
			if (line.isEmpty()) {
				rows.add(new TextRow(0, y, 0, lh, FormattedCharSequence.EMPTY, COLOR_TEXT));
				y += lh;
				continue;
			}
			List<String> wrapped = wrapPlainLine(line, font, width);
			for (String wl : wrapped) {
				int w = font.width(wl);
				if (w > maxW) maxW = w;
				rows.add(new TextRow(0, y, w, lh, FormattedCharSequence.forward(wl, Style.EMPTY), COLOR_TEXT));
				y += lh;
			}
		}
		return new RenderedDocument(
				rows.toArray(new TextRow[0]),
				new Deco[0],
				new ImageOp[0],
				new DiagramOp[0],
				new HitRegion[0],
				Map.of(),
				maxW,
				y,
				options.contentVersion(),
				width,
				foldHash,
				options.configRevision());
	}

	public static long computeFoldHash(BitSet bits) {
		if (bits == null || bits.isEmpty()) {
			return 0L;
		}
		long[] longs = bits.toLongArray();
		long h = 1125899906842597L;
		for (long v : longs) {
			h = h * 31L + v;
		}
		return h;
	}

	private static final class Builder {
		final Font font;
		final int lh;
		final int lineStep;
		final int rootWidth;
		final BitSet foldOverrides;
		final Options options;
		final Path currentNoteDir;
		Map<String, String> footnotes;
		final Set<Path> visitedTransclusions = new HashSet<>();

		final List<TextRow> textRows = new ArrayList<>();
		final List<Deco> decos = new ArrayList<>();
		final List<ImageOp> images = new ArrayList<>();
		final List<DiagramOp> diagrams = new ArrayList<>();
		final List<HitRegion> hitRegions = new ArrayList<>();
		final Map<String, Integer> anchorY = new HashMap<>();
		final List<Integer> rowAnchors = new ArrayList<>();

		int curY = 0;
		int maxContentWidth = 0;
		int diagramIdSeq = 0;
		int transclusionDepth = 0;
		int foldIdBase = 0;
		int nextEmbedFoldBase;

		final MermaidDiagram.TextMeasurer mermaidMeasurer;

		Builder(Font font, int rootWidth, BitSet foldOverrides, Options options, Map<String, String> footnotes, int hostFoldCount) {
			this.font = font;
			this.lh = font.lineHeight;
			this.lineStep = lh + 2;
			this.rootWidth = rootWidth;
			this.foldOverrides = foldOverrides;
			this.options = options;
			this.currentNoteDir = options.currentNotePath() != null ? options.currentNotePath().getParent() : null;
			this.footnotes = footnotes != null ? footnotes : Map.of();
			this.nextEmbedFoldBase = Math.max(0, hostFoldCount);
			this.mermaidMeasurer = new MermaidDiagram.TextMeasurer() {
				@Override
				public int width(String text) {
					return font.width(text);
				}

				@Override
				public int lineHeight() {
					return font.lineHeight;
				}
			};
		}

		int styledWidth(String text, Style style) {
			if (text == null || text.isEmpty()) {
				return 0;
			}
			if (style == null || style == Style.EMPTY) {
				return font.width(text);
			}
			return font.width(FormattedCharSequence.forward(text, style));
		}

		String styledSubstrByWidth(String text, Style style, int maxW) {
			if (text.isEmpty() || maxW <= 0) {
				return "";
			}
			if (style == null || (!style.isBold() && style.getFont() == null)) {
				return font.plainSubstrByWidth(text, maxW);
			}
			int lo = 0;
			int hi = text.length();
			while (lo < hi) {
				int mid = (lo + hi + 1) >>> 1;
				if (styledWidth(text.substring(0, mid), style) <= maxW) {
					lo = mid;
				} else {
					hi = mid - 1;
				}
			}
			return text.substring(0, lo);
		}

		int effectiveFoldId(int foldId) {
			return foldId < 0 ? -1 : foldIdBase + foldId;
		}

		boolean isCollapsed(int foldId, boolean defaultCollapsed) {
			if (foldOverrides == null || foldId < 0) {
				return defaultCollapsed;
			}
			// foldOverrides bit means "toggled from default"
			return foldOverrides.get(foldId) ? !defaultCollapsed : defaultCollapsed;
		}

		void trackWidth(int rightX) {
			if (rightX > maxContentWidth) {
				maxContentWidth = rightX;
			}
		}

		void recordBlockAnchor(String blockId, int y) {
			if (blockId != null && !blockId.isEmpty()) {
				anchorY.putIfAbsent("^" + blockId, y);
			}
		}

		void layoutBlocks(List<MdBlock> blocks, int x, int availW, int listDepth) {
			boolean first = true;
			for (MdBlock block : blocks) {
				if (!first) {
					curY += options.hudMode() ? 2 : 4;
				}
				first = false;
				layoutBlock(block, x, Math.max(30, availW), listDepth);
			}
		}

		void addRowAnchor(int y) {
			if (rowAnchors.isEmpty() || rowAnchors.get(rowAnchors.size() - 1) != y) {
				rowAnchors.add(y);
			}
		}

		void layoutBlock(MdBlock block, int x, int availW, int listDepth) {
			addRowAnchor(curY);
			if (block instanceof MdBlock.Frontmatter fm) {
				layoutFrontmatter(fm, x, availW);
			} else if (block instanceof MdBlock.Heading h) {
				layoutHeading(h, x, availW);
			} else if (block instanceof MdBlock.Paragraph p) {
				recordBlockAnchor(p.blockId(), curY);
				layoutInlines(p.inlines(), x, availW, Style.EMPTY.withColor(COLOR_TEXT), COLOR_TEXT);
			} else if (block instanceof MdBlock.CodeBlock cb) {
				layoutCodeBlock(cb, x, availW);
			} else if (block instanceof MdBlock.MathBlock mb) {
				layoutMathBlock(mb, x, availW);
			} else if (block instanceof MdBlock.HorizontalRule) {
				curY += 3;
				decos.add(new Deco(x, curY, availW, 1, COLOR_HR, false));
				trackWidth(x + availW);
				curY += 5;
			} else if (block instanceof MdBlock.BlockQuote bq) {
				layoutBlockQuote(bq, x, availW, listDepth);
			} else if (block instanceof MdBlock.Callout co) {
				layoutCallout(co, x, availW, listDepth);
			} else if (block instanceof MdBlock.ListBlock lb) {
				layoutList(lb, x, availW, listDepth);
			} else if (block instanceof MdBlock.Table tbl) {
				layoutTable(tbl, x, availW);
			} else if (block instanceof MdBlock.Details det) {
				layoutDetails(det, x, availW, listDepth);
			} else if (block instanceof MdBlock.FootnoteDef fn) {
				layoutFootnoteDef(fn, x, availW);
			} else if (block instanceof MdBlock.EmbedBlock emb) {
				layoutEmbedBlock(emb, x, availW);
			}
		}

		private void layoutFrontmatter(MdBlock.Frontmatter fm, int x, int availW) {
			String mode = options.frontmatterDisplay();
			if ("hidden".equals(mode) || fm.entries().isEmpty()) {
				return;
			}
			int foldId = effectiveFoldId(fm.foldId());
			boolean defaultCollapsed = !"expanded".equals(mode);
			boolean collapsed = isCollapsed(foldId, defaultCollapsed);

			int startY = curY;
			int pad = 5;
			String headerText = (collapsed ? "▸ " : "▾ ") + tr("notes_md.md.properties", "Properties") + " (" + fm.entries().size() + ")";
			Style headerStyle = Style.EMPTY.withColor(COLOR_MUTED).withBold(true);
			int hw = styledWidth(headerText, headerStyle);
			textRows.add(new TextRow(x + pad, curY + 3, hw, lh, FormattedCharSequence.forward(headerText, headerStyle), COLOR_MUTED));
			hitRegions.add(new HitRegion(x, curY, availW, lh + 6, HitKind.FOLD_TOGGLE, null, null, false, foldId, '\0', null));
			curY += lh + 6;

			if (!collapsed) {
				for (Map.Entry<String, String> entry : fm.entries().entrySet()) {
					List<InlineSpan> spans = List.of(
							new InlineSpan.Text(entry.getKey() + ": ", InlineSpan.STYLE_BOLD),
							new InlineSpan.Text(entry.getValue(), InlineSpan.STYLE_NONE));
					layoutInlines(spans, x + pad + 4, availW - pad * 2 - 4, Style.EMPTY.withColor(COLOR_MUTED), COLOR_MUTED);
				}
				curY += 3;
			}

			int boxH = Math.max(lh + 6, curY - startY);
			decos.add(new Deco(x, startY, availW, boxH, 0x55000000, false));
			decos.add(new Deco(x, startY, availW, boxH, 0x2EFFFFFF, true));
			trackWidth(x + availW);
		}

		private void layoutHeading(MdBlock.Heading h, int x, int availW) {
			int level = Math.max(1, Math.min(6, h.level()));
			if (curY > 0) {
				curY += (level <= 2 ? 4 : 2);
			}
			int startY = curY;
			if (h.anchorSlug() != null && !h.anchorSlug().isEmpty()) {
				anchorY.putIfAbsent(h.anchorSlug(), startY);
			}
			if (h.plainText() != null && !h.plainText().isEmpty()) {
				anchorY.putIfAbsent(h.plainText().toLowerCase(Locale.ROOT), startY);
			}
			recordBlockAnchor(h.blockId(), startY);

			int color = HEADING_COLORS[level - 1];
			Style base = Style.EMPTY.withColor(color).withBold(true);
			layoutInlines(h.inlines(), x, availW, base, color);

			// H1 and H2 get a crisp divider rule (no font scaling!)
			if (level <= 2) {
				curY += 1;
				int ruleColor = level == 1 ? 0xAAFFD166 : 0x778BE9FD;
				decos.add(new Deco(x, curY, availW, 1, ruleColor, false));
				trackWidth(x + availW);
				curY += 3;
			}
		}

		private void layoutCodeBlock(MdBlock.CodeBlock cb, int x, int availW) {
			recordBlockAnchor(cb.blockId(), curY);

			// Mermaid diagram rendering (with automatic fallback to labelled code block)
			if (cb.isMermaid() && options.renderMermaid()) {
				MermaidDiagram.Parsed parsed = MermaidParser.parse(cb.code());
				if (parsed != null) {
					MermaidDiagram.LayoutResult lr = MermaidLayout.layout(parsed, mermaidMeasurer, availW - 4);
					if (lr != null) {
						int boxH = lr.height() + 4;
						decos.add(new Deco(x, curY, availW, boxH, 0x88000000, false));
						decos.add(new Deco(x, curY, availW, boxH, COLOR_CODE_BORDER, true));
						diagrams.add(new DiagramOp(diagramIdSeq++, x + 2, curY + 2, Math.max(20, availW - 4), lr.height(), lr));
						trackWidth(x + availW);
						curY += boxH + 2;
						return;
					}
				}
			}

			int startY = curY;
			int pad = 6;
			int innerW = Math.max(30, availW - pad * 2);
			curY += 4;

			String langLabel = cb.isMermaid() ? "mermaid (code)" : cb.language();
			if (langLabel != null && !langLabel.isEmpty()) {
				int lw = font.width(langLabel);
				Style langStyle = Style.EMPTY.withColor(COLOR_MUTED).withItalic(true);
				textRows.add(new TextRow(x + availW - pad - lw, startY + 3, lw, lh,
						FormattedCharSequence.forward(langLabel, langStyle), COLOR_MUTED));
				curY += lh + 1;
			}

			Style codeStyle = Style.EMPTY.withColor(COLOR_CODE_TEXT);
			String[] lines = cb.code().replace("\t", "    ").split("\n", -1);
			for (String line : lines) {
				if (line.isEmpty()) {
					curY += lh + 1;
					continue;
				}
				for (String wl : wrapPlainLine(line, font, innerW)) {
					int w = font.width(wl);
					textRows.add(new TextRow(x + pad, curY, w, lh, FormattedCharSequence.forward(wl, codeStyle), COLOR_CODE_TEXT));
					curY += lh + 1;
				}
			}
			curY += 4;

			int boxH = Math.max(lh + 8, curY - startY);
			decos.add(new Deco(x, startY, availW, boxH, COLOR_CODE_BLOCK_BG, false));
			decos.add(new Deco(x, startY, availW, boxH, COLOR_CODE_BORDER, true));
			trackWidth(x + availW);
		}

		private void layoutMathBlock(MdBlock.MathBlock mb, int x, int availW) {
			recordBlockAnchor(mb.blockId(), curY);
			int startY = curY;
			int pad = 8;
			int innerW = Math.max(30, availW - pad * 2);
			curY += 5;

			Style mathStyle = Style.EMPTY.withColor(COLOR_MATH_TEXT);
			String[] lines = mb.unicode().split("\n", -1);
			for (String line : lines) {
				for (String wl : wrapPlainLine(line, font, innerW)) {
					int w = font.width(wl);
					int tx = x + pad + Math.max(0, (innerW - w) / 2);
					textRows.add(new TextRow(tx, curY, w, lh, FormattedCharSequence.forward(wl, mathStyle), COLOR_MATH_TEXT));
					curY += lineStep;
				}
			}
			curY += 3;

			int boxH = Math.max(lh + 10, curY - startY);
			decos.add(new Deco(x, startY, availW, boxH, COLOR_MATH_BG, false));
			decos.add(new Deco(x, startY, 2, boxH, 0xFF79C0FF, false));
			trackWidth(x + availW);
		}

		private void layoutBlockQuote(MdBlock.BlockQuote bq, int x, int availW, int listDepth) {
			recordBlockAnchor(bq.blockId(), curY);
			int startY = curY;
			int indent = 10;
			curY += 3;
			layoutBlocks(bq.children(), x + indent, Math.max(30, availW - indent - 4), listDepth);
			curY += 3;
			int boxH = Math.max(lh + 4, curY - startY);
			decos.add(new Deco(x, startY, availW, boxH, COLOR_QUOTE_BG, false));
			decos.add(new Deco(x, startY, 2, boxH, COLOR_QUOTE_BAR, false));
			trackWidth(x + availW);
		}

		private void layoutCallout(MdBlock.Callout co, int x, int availW, int listDepth) {
			recordBlockAnchor(co.blockId(), curY);
			CalloutStyle cs = CALLOUT_STYLES.getOrDefault(co.canonicalType(), CALLOUT_STYLES.get("note"));
			int foldId = effectiveFoldId(co.foldId());
			boolean foldable = co.foldMode() != 0;
			boolean collapsed = foldable && isCollapsed(foldId, co.foldMode() < 0);

			int startY = curY;
			int padX = 8;
			int headerH = lh + 6;

			String prefix = (foldable ? (collapsed ? "▸ " : "▾ ") : "") + cs.icon + " ";
			List<InlineSpan> headerSpans = new ArrayList<>();
			headerSpans.add(new InlineSpan.Text(prefix, InlineSpan.STYLE_BOLD));
			headerSpans.addAll(co.titleInlines());

			curY += 3;
			layoutInlines(headerSpans, x + padX, Math.max(30, availW - padX - 4),
					Style.EMPTY.withColor(cs.accentColor).withBold(true), cs.accentColor);
			int headerBottom = curY + 2;

			if (foldable) {
				hitRegions.add(new HitRegion(x, startY, availW, Math.max(headerH, headerBottom - startY),
						HitKind.FOLD_TOGGLE, null, null, false, foldId, '\0', null));
			}

			if (!collapsed && !co.children().isEmpty()) {
				curY = headerBottom + 2;
				layoutBlocks(co.children(), x + padX, Math.max(30, availW - padX - 6), listDepth);
				curY += 4;
			} else {
				curY = headerBottom;
			}

			int boxH = Math.max(headerH, curY - startY);
			int tintBg = (0x33 << 24) | (cs.accentColor & 0x00FFFFFF);
			decos.add(new Deco(x, startY, availW, boxH, tintBg, false));
			decos.add(new Deco(x, startY, 3, boxH, cs.accentColor, false));
			trackWidth(x + availW);
		}

		private void layoutDetails(MdBlock.Details det, int x, int availW, int listDepth) {
			int foldId = effectiveFoldId(det.foldId());
			boolean collapsed = isCollapsed(foldId, !det.openByDefault());
			int startY = curY;
			int padX = 6;
			String prefix = collapsed ? "▸ " : "▾ ";
			List<InlineSpan> headerSpans = new ArrayList<>();
			headerSpans.add(new InlineSpan.Text(prefix, InlineSpan.STYLE_BOLD));
			headerSpans.addAll(det.summaryInlines());

			curY += 2;
			layoutInlines(headerSpans, x + padX, Math.max(30, availW - padX - 4),
					Style.EMPTY.withColor(COLOR_TEXT).withBold(true), COLOR_TEXT);
			int headerBottom = curY + 2;

			hitRegions.add(new HitRegion(x, startY, availW, headerBottom - startY,
					HitKind.FOLD_TOGGLE, null, null, false, foldId, '\0', null));

			if (!collapsed && !det.children().isEmpty()) {
				curY = headerBottom + 2;
				layoutBlocks(det.children(), x + padX + 4, Math.max(30, availW - padX - 8), listDepth);
				curY += 3;
			} else {
				curY = headerBottom;
			}

			int boxH = Math.max(lh + 4, curY - startY);
			decos.add(new Deco(x, startY, availW, boxH, 0x33000000, false));
			decos.add(new Deco(x, startY, availW, boxH, 0x2EFFFFFF, true));
			trackWidth(x + availW);
		}

		private void layoutList(MdBlock.ListBlock lb, int x, int availW, int listDepth) {
			int num = lb.startNumber();
			String[] bullets = { "•", "◦", "▪" };

			for (MdBlock.ListItem item : lb.items()) {
				int itemY = curY;
				recordBlockAnchor(item.blockId(), itemY);

				String marker;
				int markerColor = COLOR_MUTED;
				if (item.isTask()) {
					switch (item.taskState()) {
						case 'x', 'X' -> { marker = "[✔]"; markerColor = 0xFF7EE787; }
						case '/' -> { marker = "[◐]"; markerColor = 0xFFF2CC60; }
						case '-' -> { marker = "[✘]"; markerColor = 0xFF9E9E9E; }
						case '>' -> { marker = "[▸]"; markerColor = 0xFF79C0FF; }
						default -> { marker = "[ ]"; markerColor = 0xFFCBD5E1; }
					}
				} else if (lb.ordered()) {
					marker = (num++) + ".";
				} else {
					marker = bullets[Math.min(listDepth, bullets.length - 1)];
				}

				int markerW = styledWidth(marker, Style.EMPTY.withBold(item.isTask()));
				int indent = Math.max(12, markerW + 5);
				Style markerStyle = Style.EMPTY.withColor(markerColor).withBold(item.isTask());
				textRows.add(new TextRow(x, itemY, markerW, lh, FormattedCharSequence.forward(marker, markerStyle), markerColor));

				if (transclusionDepth == 0 && item.isTask() && item.sourceLineIndex() >= 0) {
					hitRegions.add(new HitRegion(x - 1, itemY - 1, markerW + 2, lh + 2,
							HitKind.TASK_TOGGLE, null, null, false, item.sourceLineIndex(), item.taskState(), tr("notes_md.md.toggleTask", "Toggle task")));
				}

				Style itemStyle = Style.EMPTY.withColor(COLOR_TEXT);
				int itemColor = COLOR_TEXT;
				if (item.isTask() && (item.taskState() == 'x' || item.taskState() == 'X' || item.taskState() == '-')) {
					itemStyle = Style.EMPTY.withColor(COLOR_MUTED).withStrikethrough(true);
					itemColor = COLOR_MUTED;
				}
				layoutInlines(item.inlines(), x + indent, Math.max(30, availW - indent), itemStyle, itemColor);

				if (!item.children().isEmpty()) {
					curY += 1;
					layoutBlocks(item.children(), x + indent, Math.max(30, availW - indent), listDepth + 1);
				}
				curY += 1;
			}
		}

		private void layoutTable(MdBlock.Table tbl, int x, int availW) {
			recordBlockAnchor(tbl.blockId(), curY);
			int cols = tbl.headers().size();
			if (cols == 0) return;

			int cellPadX = TABLE_CELL_PAD;
			int cellPadY = 3;

			int[] minWordW = new int[cols];
			int[] desiredW = new int[cols];
			Style headerMeasureStyle = Style.EMPTY.withBold(true);
			for (int c = 0; c < cols; c++) {
				String value = InlineSpan.toPlainText(tbl.headers().get(c));
				int width = styledWidth(value, headerMeasureStyle) + cellPadX * 2;
				desiredW[c] = Math.max(desiredW[c], width);
				minWordW[c] = Math.max(minWordW[c], longestWordWidth(value, headerMeasureStyle) + cellPadX * 2);
			}
			for (List<List<InlineSpan>> row : tbl.rows()) {
				for (int c = 0; c < Math.min(cols, row.size()); c++) {
					String value = InlineSpan.toPlainText(row.get(c));
					int width = styledWidth(value, Style.EMPTY) + cellPadX * 2;
					desiredW[c] = Math.max(desiredW[c], width);
					minWordW[c] = Math.max(minWordW[c], longestWordWidth(value, Style.EMPTY) + cellPadX * 2);
				}
			}
			int minColWidth = 16;
			for (int c = 0; c < cols; c++) minWordW[c] = Math.max(minColWidth, minWordW[c]);
			int[] colW = computeTableColumnWidths(minWordW, desiredW, availW, minColWidth, options.hudMode());
			if (colW == null) {
				layoutTableStacked(tbl, x, availW);
				return;
			}
			int tableW;
			tableW = 0;
			for (int w : colW) tableW += w;

			int tableTop = curY;
			// Header row
			addRowAnchor(curY);
			int headerH = layoutTableRow(tbl.headers(), tbl.alignments(), colW, x, curY, cellPadX, cellPadY, true);
			decos.add(new Deco(x, curY, tableW, headerH, COLOR_TABLE_HEADER_BG, false));
			curY += headerH;
			decos.add(new Deco(x, curY, tableW, 1, COLOR_TABLE_BORDER, false));

			// Body rows
			for (int r = 0; r < tbl.rows().size(); r++) {
				int rowY = curY;
				addRowAnchor(rowY);
				int rowH = layoutTableRow(tbl.rows().get(r), tbl.alignments(), colW, x, rowY, cellPadX, cellPadY, false);
				if (r % 2 == 1) {
					decos.add(new Deco(x, rowY, tableW, rowH, COLOR_TABLE_ZEBRA_BG, false));
				}
				curY += rowH;
				if (r < tbl.rows().size() - 1) {
					decos.add(new Deco(x, curY, tableW, 1, 0x24FFFFFF, false));
				}
			}

			int totalH = curY - tableTop;
			// Vertical column dividers + outer border
			int cx = x;
			for (int c = 0; c < cols - 1; c++) {
				cx += colW[c];
				decos.add(new Deco(cx, tableTop, 1, totalH, 0x24FFFFFF, false));
			}
			decos.add(new Deco(x, tableTop, tableW, totalH, COLOR_TABLE_BORDER, true));
			trackWidth(x + tableW);
		}

		private int layoutTableRow(List<List<InlineSpan>> cells, List<MdBlock.Alignment> aligns,
				int[] colW, int x, int rowTop, int padX, int padY, boolean header) {
			int savedY = curY;
			int maxBottom = rowTop + lh + padY * 2;
			int cx = x;
			Style base = header ? Style.EMPTY.withColor(0xFFFFFFFF).withBold(true) : Style.EMPTY.withColor(COLOR_TEXT);
			int defaultColor = header ? 0xFFFFFFFF : COLOR_TEXT;

			for (int c = 0; c < colW.length; c++) {
				List<InlineSpan> cell = c < cells.size() ? cells.get(c) : List.of();
				MdBlock.Alignment align = c < aligns.size() ? aligns.get(c) : MdBlock.Alignment.LEFT;
				int innerW = Math.max(10, colW[c] - padX * 2);
				curY = rowTop + padY;
				int rowStartIdx = textRows.size();
				int decoStartIdx = decos.size();
				int hitStartIdx = hitRegions.size();
				layoutInlines(cell, cx + padX, innerW, base, defaultColor);
				if (align != MdBlock.Alignment.LEFT) {
					Map<Integer, int[]> lineBounds = new HashMap<>();
					for (int ri = rowStartIdx; ri < textRows.size(); ri++) { TextRow tr = textRows.get(ri); int[] bounds = lineBounds.computeIfAbsent(tr.y(), k -> new int[] { tr.x(), tr.x() + tr.width() }); bounds[0] = Math.min(bounds[0], tr.x()); bounds[1] = Math.max(bounds[1], tr.x() + tr.width()); }
					Map<Integer, Integer> shifts = new HashMap<>();
					for (var entry : lineBounds.entrySet()) { int lineWidth = entry.getValue()[1] - entry.getValue()[0]; shifts.put(entry.getKey(), align == MdBlock.Alignment.CENTER ? Math.max(0, (innerW - lineWidth) / 2) : Math.max(0, innerW - lineWidth)); }
					for (int ri = rowStartIdx; ri < textRows.size(); ri++) { TextRow tr = textRows.get(ri); int shift = shifts.getOrDefault(tr.y(), 0); if (shift != 0) textRows.set(ri, new TextRow(tr.x() + shift, tr.y(), tr.width(), tr.height(), tr.text(), tr.defaultColor())); }
					for (int di = decoStartIdx; di < decos.size(); di++) { Deco d = decos.get(di); int shift = shifts.getOrDefault(d.y() + 1, 0); if (shift != 0) decos.set(di, new Deco(d.x() + shift, d.y(), d.width(), d.height(), d.argb(), d.outline())); }
					for (int hi = hitStartIdx; hi < hitRegions.size(); hi++) { HitRegion h = hitRegions.get(hi); int shift = shifts.getOrDefault(h.y(), 0); if (shift != 0) hitRegions.set(hi, new HitRegion(h.x() + shift, h.y(), h.width(), h.height(), h.kind(), h.target(), h.anchor(), h.flag(), h.intValue(), h.charValue(), h.tooltip())); }
				}
				if (curY + padY > maxBottom) {
					maxBottom = curY + padY;
				}
				cx += colW[c];
			}
			curY = savedY;
			return maxBottom - rowTop;
		}

		private int longestWordWidth(String value, Style style) {
			int widest = 0;
			for (String word : value.split("\\s+")) {
				if (!word.isEmpty()) widest = Math.max(widest, styledWidth(word, style));
			}
			return widest;
		}

		private void layoutTableStacked(MdBlock.Table tbl, int x, int availW) {
			int cols = tbl.headers().size();
			for (int r = 0; r < tbl.rows().size(); r++) {
				List<List<InlineSpan>> row = tbl.rows().get(r);
				int blockTop = curY;
				addRowAnchor(blockTop);
				curY += 2;
				for (int c = 0; c < cols; c++) {
					String hText = InlineSpan.toPlainText(tbl.headers().get(c));
					List<InlineSpan> combined = new ArrayList<>();
					combined.add(new InlineSpan.Text(hText + ": ", InlineSpan.STYLE_BOLD));
					if (c < row.size()) {
						combined.addAll(row.get(c));
					}
					layoutInlines(combined, x + 4, Math.max(30, availW - 8), Style.EMPTY.withColor(COLOR_TEXT), COLOR_TEXT);
				}
				curY += 2;
				decos.add(new Deco(x, blockTop, availW, curY - blockTop, r % 2 == 0 ? 0x44000000 : 0x22000000, false));
				curY += 2;
			}
			trackWidth(x + availW);
		}

		private void layoutFootnoteDef(MdBlock.FootnoteDef fn, int x, int availW) {
			List<InlineSpan> spans = new ArrayList<>();
			spans.add(new InlineSpan.Text("[" + fn.id() + "] ", InlineSpan.STYLE_BOLD));
			spans.addAll(fn.inlines());
			layoutInlines(spans, x + 4, Math.max(30, availW - 4), Style.EMPTY.withColor(COLOR_MUTED), COLOR_MUTED);
		}

		private void layoutEmbedBlock(MdBlock.EmbedBlock emb, int x, int availW) {
			recordBlockAnchor(emb.blockId(), curY);

			// 1. Try image resolution
			Path imgPath = NoteIndex.INSTANCE.resolveImage(emb.target(), currentNoteDir);
			if (imgPath != null || emb.isMarkdownImage()) {
				layoutImageEmbed(emb, imgPath, x, availW);
				return;
			}

			// 2. Try note transclusion (depth <= 2, cycle guard)
			Path notePath = NoteIndex.INSTANCE.resolveNote(emb.target(), currentNoteDir);
			if (notePath != null && transclusionDepth < MAX_TRANSCLUSION_DEPTH) {
				Path norm = notePath.toAbsolutePath().normalize();
				if (!visitedTransclusions.contains(norm) && Files.isRegularFile(norm)) {
					if (layoutNoteTransclusion(emb, norm, x, availW)) {
						return;
					}
				}
			}

			// 3. Fallback badge
			String label = emb.isMarkdownImage()
					? tr("notes_md.md.imageNotFound", "[Image not found: %s]", emb.alt().isEmpty() ? emb.target() : emb.alt())
					: tr("notes_md.md.embedNotFound", "[Embed not found: %s]", emb.target());
			Style st = Style.EMPTY.withColor(COLOR_WIKILINK_MISSING).withItalic(true);
			int w = font.width(label);
			textRows.add(new TextRow(x, curY, w, lh, FormattedCharSequence.forward(label, st), COLOR_WIKILINK_MISSING));
			trackWidth(x + w);
			curY += lineStep;
		}

		private void layoutImageEmbed(MdBlock.EmbedBlock emb, Path imgPath, int x, int availW) {
			if (!options.renderImages() || imgPath == null) {
				String label = tr("notes_md.md.imagePlaceholder", "[Image: %s]", emb.alt().isEmpty() ? emb.target() : emb.alt());
				Style st = Style.EMPTY.withColor(COLOR_MUTED).withItalic(true);
				int w = font.width(label);
				textRows.add(new TextRow(x, curY, w, lh, FormattedCharSequence.forward(label, st), COLOR_MUTED));
				trackWidth(x + w);
				curY += lineStep;
				return;
			}

			MdImages.ImageEntry entry = MdImages.INSTANCE.getOrRequest(imgPath);
			int drawW;
			int drawH;
			if (entry != null && entry.width() > 0 && entry.height() > 0) {
				int natW = entry.width();
				int natH = entry.height();
				if (emb.width() > 0 && emb.height() > 0) {
					drawW = emb.width();
					drawH = emb.height();
				} else if (emb.width() > 0) {
					drawW = emb.width();
					drawH = Math.max(8, (int) Math.round((double) natH * drawW / natW));
				} else {
					drawW = natW;
					drawH = natH;
				}
				if (drawW > availW) {
					drawH = Math.max(8, (int) Math.round((double) drawH * availW / drawW));
					drawW = availW;
				}
				int maxH = Math.max(64, NotesConfig.maxImageSize);
				if (drawH > maxH) {
					drawW = Math.max(8, (int) Math.round((double) drawW * maxH / drawH));
					drawH = maxH;
				}
			} else {
				// Placeholder box while loading or if failed
				drawW = Math.min(availW, emb.width() > 0 ? emb.width() : 140);
				drawH = emb.height() > 0 ? Math.min(emb.height(), 96) : 36;
			}

			images.add(new ImageOp(x, curY, drawW, drawH, imgPath, emb.alt()));
			trackWidth(x + drawW);
			curY += drawH + 4;
		}

		private boolean layoutNoteTransclusion(MdBlock.EmbedBlock emb, Path targetPath, int x, int availW) {
			String text;
			try {
				FileTime modified = Files.getLastModifiedTime(targetPath);
				long size = Files.size(targetPath);
				if (size > MarkdownParser.MAX_PARSE_BYTES) {
					return false;
				}
				CachedEmbed cached = EMBED_CACHE.get(targetPath);
				if (cached != null && cached.size() == size && cached.lastModified().equals(modified)) {
					text = cached.content();
				} else {
					text = TextFiles.read(targetPath);
					cacheEmbed(targetPath, new CachedEmbed(modified, size, text));
				}
			} catch (IOException e) {
				return false;
			}

			ParsedDocument subDoc = MarkdownParser.parse(text);
			List<MdBlock> subBlocks = filterTranscludedBlocks(subDoc.blocks(), emb.anchor(), emb.isBlockAnchor());
			if (subBlocks.isEmpty()) {
				return true;
			}

			int startY = curY;
			int padX = 8;
			curY += 3;

			// Header linking to transcluded note
			String title = emb.target() + (emb.anchor() != null && !emb.anchor().isEmpty()
					? " > " + (emb.isBlockAnchor() ? "^" + emb.anchor() : emb.anchor())
					: "");
			Style titleStyle = Style.EMPTY.withColor(COLOR_WIKILINK).withBold(true).withUnderlined(true);
			int tw = styledWidth(title, titleStyle);
			textRows.add(new TextRow(x + padX, curY, tw, lh, FormattedCharSequence.forward(title, titleStyle), COLOR_WIKILINK));
			if (!options.hudMode()) {
				hitRegions.add(new HitRegion(x + padX, curY, tw, lh, HitKind.WIKILINK, emb.target(), emb.anchor(), emb.isBlockAnchor(), 0, '\0', null));
			}
			curY += lineStep + 1;

			int prevFoldBase = foldIdBase;
			Map<String, String> prevFootnotes = footnotes;
			foldIdBase = nextEmbedFoldBase;
			nextEmbedFoldBase += Math.max(0, subDoc.foldCount());
			footnotes = subDoc.footnotes() != null ? subDoc.footnotes() : Map.of();
			visitedTransclusions.add(targetPath);
			transclusionDepth++;
			try {
				layoutBlocks(subBlocks, x + padX, Math.max(30, availW - padX - 6), 0);
			} finally {
				transclusionDepth--;
				visitedTransclusions.remove(targetPath);
				foldIdBase = prevFoldBase;
				footnotes = prevFootnotes;
			}
			curY += 4;

			int boxH = Math.max(lh + 8, curY - startY);
			decos.add(new Deco(x, startY, availW, boxH, 0x44000000, false));
			decos.add(new Deco(x, startY, 2, boxH, COLOR_WIKILINK, false));
			trackWidth(x + availW);
			return true;
		}

		private List<MdBlock> filterTranscludedBlocks(List<MdBlock> blocks, String anchor, boolean isBlockAnchor) {
			List<MdBlock> filtered = new ArrayList<>();
			for (MdBlock b : blocks) {
				if (b instanceof MdBlock.Frontmatter) continue;
				filtered.add(b);
			}
			if (anchor == null || anchor.isEmpty()) {
				return filtered;
			}
			if (isBlockAnchor) {
				for (MdBlock b : filtered) {
					if (anchor.equals(getBlockId(b))) {
						return List.of(b);
					}
				}
				return filtered;
			}
			String slug = MarkdownParser.slugifyHeading(anchor);
			String lower = anchor.toLowerCase(Locale.ROOT);
			List<MdBlock> section = new ArrayList<>();
			int captureLevel = 0;
			for (MdBlock b : filtered) {
				if (b instanceof MdBlock.Heading h) {
					if (captureLevel == 0) {
						if (slug.equals(h.anchorSlug()) || lower.equals(h.plainText().toLowerCase(Locale.ROOT))) {
							captureLevel = h.level();
							section.add(b);
						}
					} else if (h.level() <= captureLevel) {
						break;
					} else {
						section.add(b);
					}
				} else if (captureLevel > 0) {
					section.add(b);
				}
			}
			return section.isEmpty() ? filtered : section;
		}

		private static String getBlockId(MdBlock b) {
			if (b instanceof MdBlock.Paragraph p) return p.blockId();
			if (b instanceof MdBlock.Heading h) return h.blockId();
			if (b instanceof MdBlock.CodeBlock cb) return cb.blockId();
			if (b instanceof MdBlock.MathBlock mb) return mb.blockId();
			if (b instanceof MdBlock.BlockQuote bq) return bq.blockId();
			if (b instanceof MdBlock.Callout co) return co.blockId();
			if (b instanceof MdBlock.Table t) return t.blockId();
			if (b instanceof MdBlock.EmbedBlock e) return e.blockId();
			return null;
		}

		// =====================================================================
		// Styled-run word-wrapper (exact per-wrap background & hit-region x-bounds)
		// =====================================================================

		private record HitSpec(HitKind kind, String target, String anchor, boolean flag, String tooltip) {
		}

		private record StyledPiece(String text, Style style, int bgColor, HitSpec hit, boolean atomic, boolean hardBreak) {
		}

		private void layoutInlines(List<InlineSpan> spans, int startX, int availW, Style baseStyle, int defaultColor) {
			if (spans == null || spans.isEmpty()) {
				return;
			}
			List<StyledPiece> pieces = buildPieces(spans, baseStyle);
			if (pieces.isEmpty()) {
				return;
			}

			int maxX = startX + Math.max(20, availW);
			int cursorX = startX;
			List<FormattedCharSequence> lineSeqs = new ArrayList<>();

			for (StyledPiece piece : pieces) {
				if (piece.hardBreak()) {
					flushLine(lineSeqs, startX, cursorX, defaultColor);
					cursorX = startX;
					continue;
				}
				String text = piece.text();
				if (text.isEmpty()) continue;

				if (piece.atomic()) {
					int pw = styledWidth(text, piece.style());
					int padBg = piece.bgColor() != 0 ? 2 : 0;
					if (cursorX > startX && cursorX + pw + padBg * 2 > maxX) {
						flushLine(lineSeqs, startX, cursorX, defaultColor);
						cursorX = startX;
					}
					emitPieceFragment(text, piece, cursorX, pw, padBg, lineSeqs);
					cursorX += pw + padBg * 2;
					continue;
				}

				// Split into words preserving spaces so links/highlights wrap cleanly with exact x-bounds
				int idx = 0;
				int len = text.length();
				while (idx < len) {
					int tokenStart = idx;
					boolean isSpace = text.charAt(idx) == ' ';
					if (isSpace) {
						while (idx < len && text.charAt(idx) == ' ') idx++;
					} else {
						while (idx < len && text.charAt(idx) != ' ') idx++;
					}
					String token = text.substring(tokenStart, idx);

					// Skip leading spaces at start of wrapped line
					if (isSpace && cursorX == startX) {
						continue;
					}

					int tw = styledWidth(token, piece.style());
					int padBg = piece.bgColor() != 0 ? 1 : 0;
					if (cursorX > startX && cursorX + tw + padBg * 2 > maxX) {
						flushLine(lineSeqs, startX, cursorX, defaultColor);
						cursorX = startX;
						if (isSpace) {
							continue;
						}
					}

					// If a single word still exceeds availW, break it by characters
					if (cursorX == startX && tw > availW) {
						int pos = 0;
						while (pos < token.length()) {
							String sub = styledSubstrByWidth(token.substring(pos), piece.style(), Math.max(8, availW - padBg * 2));
							if (sub.isEmpty()) {
								sub = token.substring(pos, pos + 1);
							}
							int sw = styledWidth(sub, piece.style());
							emitPieceFragment(sub, piece, cursorX, sw, padBg, lineSeqs);
							cursorX += sw + padBg * 2;
							pos += sub.length();
							if (pos < token.length()) {
								flushLine(lineSeqs, startX, cursorX, defaultColor);
								cursorX = startX;
							}
						}
					} else {
						emitPieceFragment(token, piece, cursorX, tw, padBg, lineSeqs);
						cursorX += tw + padBg * 2;
					}
				}
			}

			if (!lineSeqs.isEmpty()) {
				flushLine(lineSeqs, startX, cursorX, defaultColor);
			}
		}

		private void emitPieceFragment(String frag, StyledPiece piece, int x, int w, int padBg, List<FormattedCharSequence> lineSeqs) {
			if (piece.bgColor() != 0) {
				decos.add(new Deco(x, curY - 1, w + padBg * 2, lh + 1, piece.bgColor(), false));
			}
			if (piece.hit() != null && !options.hudMode()) {
				HitSpec h = piece.hit();
				hitRegions.add(new HitRegion(x, curY, w + padBg * 2, lh, h.kind(), h.target(), h.anchor(), h.flag(), 0, '\0', h.tooltip()));
			}
			textRows.add(new TextRow(x + padBg, curY, w, lh, FormattedCharSequence.forward(frag, piece.style()), COLOR_TEXT));
			lineSeqs.add(FormattedCharSequence.EMPTY);
			trackWidth(x + w + padBg * 2);
		}

		private void flushLine(List<FormattedCharSequence> lineSeqs, int startX, int endX, int defaultColor) {
			lineSeqs.clear();
			curY += lineStep;
			trackWidth(endX);
		}

		private List<StyledPiece> buildPieces(List<InlineSpan> spans, Style baseStyle) {
			List<StyledPiece> pieces = new ArrayList<>(spans.size());
			for (InlineSpan span : spans) {
				if (span instanceof InlineSpan.Text t) {
					Style st = applyBits(baseStyle, t.styleBits());
					int bg = 0;
					boolean atomic = false;
					if ((t.styleBits() & InlineSpan.STYLE_CODE) != 0) {
						st = st.withColor(COLOR_CODE_TEXT);
						bg = COLOR_CODE_BG;
					} else if ((t.styleBits() & InlineSpan.STYLE_HIGHLIGHT) != 0) {
						st = st.withColor(COLOR_HIGHLIGHT_TEXT);
						bg = COLOR_HIGHLIGHT_BG;
					} else if ((t.styleBits() & InlineSpan.STYLE_MATH) != 0) {
						st = st.withColor(COLOR_MATH_TEXT);
						bg = COLOR_MATH_BG;
					}
					pieces.add(new StyledPiece(t.text(), st, bg, null, atomic, false));
				} else if (span instanceof InlineSpan.Link l) {
					Style st = applyBits(baseStyle, l.styleBits()).withColor(COLOR_LINK).withUnderlined(true);
					pieces.add(new StyledPiece(l.label(), st, 0,
							new HitSpec(HitKind.EXTERNAL_LINK, l.url(), null, false, l.url()), false, false));
				} else if (span instanceof InlineSpan.WikiLink w) {
					boolean sameNote = w.target() == null || w.target().isEmpty();
					boolean exists = sameNote || NoteIndex.INSTANCE.resolveNote(w.target(), currentNoteDir) != null;
					int color = exists ? COLOR_WIKILINK : COLOR_WIKILINK_MISSING;
					Style st = baseStyle.withColor(color).withUnderlined(true);
					String tip = exists ? null : tr("notes_md.md.createNote", "Create note: %s", w.target());
					pieces.add(new StyledPiece(w.displayText(), st, 0,
							new HitSpec(HitKind.WIKILINK, w.target(), w.anchor(), w.isBlockAnchor(), tip), false, false));
				} else if (span instanceof InlineSpan.Tag tag) {
					Style st = Style.EMPTY.withColor(COLOR_TAG_TEXT);
					pieces.add(new StyledPiece(tag.tag(), st, COLOR_TAG_BG, null, true, false));
				} else if (span instanceof InlineSpan.FootnoteRef fn) {
					String body = footnotes.getOrDefault(fn.id(), tr("notes_md.md.footnote", "Footnote %s", fn.id()));
					Style st = Style.EMPTY.withColor(COLOR_FOOTNOTE).withBold(true);
					pieces.add(new StyledPiece("[" + fn.id() + "]", st, 0,
							new HitSpec(HitKind.FOOTNOTE, fn.id(), null, false, body), true, false));
				} else if (span instanceof InlineSpan.Image img) {
					String lbl = "[" + (img.alt().isEmpty() ? img.url() : img.alt()) + "]";
					pieces.add(new StyledPiece(lbl, Style.EMPTY.withColor(COLOR_MUTED).withItalic(true), 0, null, true, false));
				} else if (span instanceof InlineSpan.Embed emb) {
					String lbl = "[" + emb.target() + "]";
					pieces.add(new StyledPiece(lbl, Style.EMPTY.withColor(COLOR_WIKILINK).withItalic(true), 0,
							new HitSpec(HitKind.WIKILINK, emb.target(), emb.anchor(), emb.isBlockAnchor(), null), true, false));
				} else if (span instanceof InlineSpan.LineBreak lb) {
					if (lb.hard()) {
						pieces.add(new StyledPiece("", baseStyle, 0, null, false, true));
					} else {
						pieces.add(new StyledPiece(" ", baseStyle, 0, null, false, false));
					}
				}
			}
			return pieces;
		}

		private static Style applyBits(Style base, int bits) {
			Style st = base;
			if ((bits & InlineSpan.STYLE_BOLD) != 0) st = st.withBold(true);
			if ((bits & InlineSpan.STYLE_ITALIC) != 0) st = st.withItalic(true);
			if ((bits & InlineSpan.STYLE_STRIKE) != 0) st = st.withStrikethrough(true);
			if ((bits & InlineSpan.STYLE_UNDERLINE) != 0) st = st.withUnderlined(true);
			return st;
		}


		RenderedDocument build(long foldHash) {
			// Sort decos by y (stable) so MarkdownRenderer can binary search to visible Y range
			decos.sort(Comparator.comparingInt(Deco::y));
			// Sort textRows by y as well (tables & multi-column rows may emit out of y order)
			textRows.sort(Comparator.comparingInt(TextRow::y).thenComparingInt(TextRow::x));

			return new RenderedDocument(
					textRows.toArray(new TextRow[0]),
					decos.toArray(new Deco[0]),
					images.toArray(new ImageOp[0]),
					diagrams.toArray(new DiagramOp[0]),
					hitRegions.toArray(new HitRegion[0]),
					anchorY,
					maxContentWidth,
					curY,
					options.contentVersion(),
					rootWidth,
					foldHash,
					options.configRevision(),
					rowAnchors.stream().mapToInt(Integer::intValue).toArray());
		}
	}

	private static List<String> wrapPlainLine(String line, Font font, int maxWidth) {
		List<String> out = new ArrayList<>();
		int safeW = Math.max(16, maxWidth);
		String remaining = line;
		while (!remaining.isEmpty()) {
			String fit = font.plainSubstrByWidth(remaining, safeW);
			if (fit.length() == remaining.length()) {
				out.add(fit);
				break;
			}
			if (fit.isEmpty()) {
				out.add(remaining.substring(0, 1));
				remaining = remaining.substring(1);
				continue;
			}
			int lastSpace = fit.lastIndexOf(' ');
			if (lastSpace > 0) {
				out.add(fit.substring(0, lastSpace));
				remaining = remaining.substring(lastSpace + 1);
			} else {
				out.add(fit);
				remaining = remaining.substring(fit.length());
			}
		}
		return out;
	}

	private static String flattenToPlain(ParsedDocument doc) {
		StringBuilder sb = new StringBuilder();
		appendBlocksPlain(sb, doc.blocks());
		return sb.toString();
	}

	private static void appendBlocksPlain(StringBuilder sb, List<MdBlock> blocks) {
		for (MdBlock b : blocks) {
			if (b instanceof MdBlock.Heading h) line(sb, h.plainText());
			else if (b instanceof MdBlock.Paragraph p) line(sb, InlineSpan.toPlainText(p.inlines()));
			else if (b instanceof MdBlock.CodeBlock c) line(sb, c.code());
			else if (b instanceof MdBlock.MathBlock m) line(sb, m.unicode());
			else if (b instanceof MdBlock.HorizontalRule) line(sb, "—");
			else if (b instanceof MdBlock.Frontmatter f) { for (var e : f.entries().entrySet()) line(sb, e.getKey() + ": " + e.getValue()); }
			else if (b instanceof MdBlock.BlockQuote q) appendBlocksPlain(sb, q.children());
			else if (b instanceof MdBlock.Callout c) { line(sb, InlineSpan.toPlainText(c.titleInlines())); appendBlocksPlain(sb, c.children()); }
			else if (b instanceof MdBlock.Details d) { line(sb, InlineSpan.toPlainText(d.summaryInlines())); appendBlocksPlain(sb, d.children()); }
			else if (b instanceof MdBlock.ListBlock l) for (MdBlock.ListItem i : l.items()) { line(sb, (i.isTask() ? "[" + i.taskState() + "] " : "") + InlineSpan.toPlainText(i.inlines())); appendBlocksPlain(sb, i.children()); }
			else if (b instanceof MdBlock.Table t) { for (List<InlineSpan> cell : t.headers()) line(sb, InlineSpan.toPlainText(cell)); for (var row : t.rows()) for (List<InlineSpan> cell : row) line(sb, InlineSpan.toPlainText(cell)); }
			else if (b instanceof MdBlock.EmbedBlock e) line(sb, e.alt().isBlank() ? e.target() : e.alt());
			else if (b instanceof MdBlock.FootnoteDef f) line(sb, "Footnote " + f.id() + ": " + InlineSpan.toPlainText(f.inlines()));
		}
	}

	private static void line(StringBuilder sb, String value) { if (value != null && !value.isBlank()) sb.append(value).append('\n'); }

	private static String tr(String key, String fallback, Object... args) {
		try {
			String localized = net.minecraft.client.resources.language.I18n.get(key, args);
			if (localized != null && !localized.equals(key)) {
				return localized;
			}
		} catch (Exception ignored) {
		}
		return String.format(fallback, args);
	}

}
