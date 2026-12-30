package dev.sarik.notesmd.markdown;

import java.nio.file.Path;
import java.util.Collections;
import java.util.Map;

import dev.sarik.notesmd.markdown.mermaid.MermaidDiagram;

import net.minecraft.util.FormattedCharSequence;

/**
 * Immutable flat display list produced by MarkdownLayout.
 * Rendered in O(log N + visible) with zero per-frame allocations.
 */
public final class RenderedDocument {

	public static final RenderedDocument EMPTY = new RenderedDocument(
			new TextRow[0], new Deco[0], new ImageOp[0], new DiagramOp[0], new HitRegion[0],
			Collections.emptyMap(), 0, 0, 0, 0, 0, 0);

	/** One rendered line of styled text at (x, y). */
	public record TextRow(int x, int y, int width, int height, FormattedCharSequence text, int defaultColor) {
	}

	/**
	 * Background/border/rule decoration rectangle sorted by y for binary search.
	 * If outline is true, draws a 1px outline; otherwise fills.
	 */
	public record Deco(int x, int y, int width, int height, int argb, boolean outline) {
	}

	/** Embedded local image op. */
	public record ImageOp(int x, int y, int width, int height, Path imagePath, String alt) {
	}

	/** Embedded Mermaid diagram op (supports horizontal scrolling when diagramWidth > clipWidth). */
	public record DiagramOp(int id, int x, int y, int clipWidth, int height, MermaidDiagram.LayoutResult layout) {
	}

	public enum HitKind {
		EXTERNAL_LINK,
		WIKILINK,
		TASK_TOGGLE,
		FOLD_TOGGLE,
		FOOTNOTE
	}

	/**
	 * Interactive region in document coordinates.
	 * - EXTERNAL_LINK: target = url
	 * - WIKILINK: target = note target, anchor = heading/block anchor, flag = isBlockAnchor
	 * - TASK_TOGGLE: intValue = sourceLineIndex (0-based in raw text), charValue = current task state
	 * - FOLD_TOGGLE: intValue = foldId
	 * - FOOTNOTE: target = footnote id, tooltip = footnote body
	 */
	public record HitRegion(
			int x, int y, int width, int height,
			HitKind kind,
			String target,
			String anchor,
			boolean flag,
			int intValue,
			char charValue,
			String tooltip) {

		public boolean contains(double docX, double docY) {
			return docX >= x && docX <= x + width && docY >= y && docY <= y + height;
		}
	}

	/** Stable position within the rendered block/row anchor sequence. */
	public record ScrollAnchor(int anchorIndex, int offsetInBlock) {
	}

	private final TextRow[] textRows;
	private final Deco[] decos;
	private final ImageOp[] images;
	private final DiagramOp[] diagrams;
	private final HitRegion[] hitRegions;
	private final Map<String, Integer> anchorY;
	private final int contentWidth;
	private final int contentHeight;
	private final long contentVersion;
	private final int layoutWidth;
	private final long foldStateHash;
	private final long configRevision;
	private final int[] rowAnchors;

	public RenderedDocument(
			TextRow[] textRows,
			Deco[] decos,
			ImageOp[] images,
			DiagramOp[] diagrams,
			HitRegion[] hitRegions,
			Map<String, Integer> anchorY,
			int contentWidth,
			int contentHeight,
			long contentVersion,
			int layoutWidth,
			long foldStateHash,
			long configRevision) {
		this(textRows, decos, images, diagrams, hitRegions, anchorY, contentWidth, contentHeight,
				contentVersion, layoutWidth, foldStateHash, configRevision, new int[0]);
	}

	public RenderedDocument(
			TextRow[] textRows,
			Deco[] decos,
			ImageOp[] images,
			DiagramOp[] diagrams,
			HitRegion[] hitRegions,
			Map<String, Integer> anchorY,
			int contentWidth,
			int contentHeight,
			long contentVersion,
			int layoutWidth,
			long foldStateHash,
			long configRevision,
			int[] rowAnchors) {
		this.textRows = textRows;
		this.decos = decos;
		this.images = images;
		this.diagrams = diagrams;
		this.hitRegions = hitRegions;
		this.anchorY = anchorY;
		this.contentWidth = contentWidth;
		this.contentHeight = contentHeight;
		this.contentVersion = contentVersion;
		this.layoutWidth = layoutWidth;
		this.foldStateHash = foldStateHash;
		this.configRevision = configRevision;
		this.rowAnchors = rowAnchors != null ? rowAnchors : new int[0];
	}

	public int[] rowAnchors() {
		return rowAnchors;
	}

	public ScrollAnchor captureScrollAnchor(int scrollY) {
		if (rowAnchors.length == 0) {
			return new ScrollAnchor(0, Math.max(0, scrollY));
		}
		int lo = 0;
		int hi = rowAnchors.length;
		while (lo < hi) {
			int mid = (lo + hi) >>> 1;
			if (rowAnchors[mid] <= scrollY) lo = mid + 1;
			else hi = mid;
		}
		int idx = Math.max(0, lo - 1);
		return new ScrollAnchor(idx, Math.max(0, scrollY - rowAnchors[idx]));
	}

	public int resolveScrollAnchor(ScrollAnchor anchor) {
		if (anchor == null || rowAnchors.length == 0) return 0;
		int idx = Math.max(0, Math.min(anchor.anchorIndex(), rowAnchors.length - 1));
		return Math.max(0, rowAnchors[idx] + anchor.offsetInBlock());
	}

	public TextRow[] textRows() {
		return textRows;
	}

	public Deco[] decos() {
		return decos;
	}

	public ImageOp[] images() {
		return images;
	}

	public DiagramOp[] diagrams() {
		return diagrams;
	}

	public HitRegion[] hitRegions() {
		return hitRegions;
	}

	public Map<String, Integer> anchorY() {
		return anchorY;
	}

	public Integer getAnchorY(String anchor, boolean isBlock) {
		if (anchor == null || anchor.isEmpty()) {
			return null;
		}
		if (isBlock) {
			return anchorY.get("^" + anchor);
		}
		Integer y = anchorY.get(anchor.toLowerCase(java.util.Locale.ROOT));
		if (y != null) {
			return y;
		}
		return anchorY.get(MarkdownParser.slugifyHeading(anchor));
	}

	public int contentWidth() {
		return contentWidth;
	}

	public int contentHeight() {
		return contentHeight;
	}

	public long contentVersion() {
		return contentVersion;
	}

	public int layoutWidth() {
		return layoutWidth;
	}

	public long foldStateHash() {
		return foldStateHash;
	}

	public long configRevision() {
		return configRevision;
	}

	public HitRegion hitTest(double docX, double docY) {
		for (HitRegion hr : hitRegions) {
			if (hr.contains(docX, docY)) {
				return hr;
			}
		}
		return null;
	}

	public DiagramOp diagramAt(double docX, double docY) {
		for (DiagramOp d : diagrams) {
			if (docX >= d.x() && docX <= d.x() + d.clipWidth() && docY >= d.y() && docY <= d.y() + d.height()) {
				return d;
			}
		}
		return null;
	}

}
