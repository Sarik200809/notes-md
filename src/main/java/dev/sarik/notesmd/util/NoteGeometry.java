package dev.sarik.notesmd.util;

/**
 * Pure geometry helpers for the pinned note sidebar and diagram scrollbars.
 * No Minecraft classes are used so this can be unit tested directly.
 */
public final class NoteGeometry {

	/** A grip corner of the note's outer box (content box plus padding). */
	public enum Corner {
		TL(false, false), TR(true, false), BL(false, true), BR(true, true);

		/** True when this corner lies on the right edge of the box. */
		public final boolean right;
		/** True when this corner lies on the bottom edge of the box. */
		public final boolean bottom;

		Corner(boolean right, boolean bottom) {
			this.right = right;
			this.bottom = bottom;
		}
	}

	/** Vertical anchor used when the note has no custom Y position. */
	public enum YAnchor {
		TOP, CENTER, BOTTOM
	}

	/** Result of resizing from a corner: scales to save and the top-left that keeps the opposite corner fixed. */
	public record CornerResize(double widthScale, double heightScale, double normalizedX, double normalizedY) {
	}

	private NoteGeometry() {
	}

	/** Converts a normalized note position to a pixel position, clamped so the box stays on screen. */
	public static int resolvePosition(double normalized, int screenSize, int boxSize, int padding, int anchoredFallback) {
		if (normalized < 0.0) {
			return anchoredFallback;
		}
		return clamp((int) Math.round(normalized * screenSize), padding, Math.max(padding, screenSize - boxSize - padding));
	}

	/** Converts a dragged pixel position to a normalized position within the allowed screen area. */
	public static double normalizePosition(double pixel, int screenSize, int boxSize, int padding) {
		double min = padding / (double) screenSize;
		double max = Math.max(min, (screenSize - boxSize - padding) / (double) screenSize);
		return clamp(pixel / screenSize, min, max);
	}

	/**
	 * Computes the normalized start coordinate after resizing along a single axis so that
	 * {@code fixedEdge} remains pinned (either the far edge when {@code anchorFarEdge} is true,
	 * or the near edge when false).
	 */
	public static double adjustedPositionForEdgeResize(double fixedEdge, int newBoxSize, boolean anchorFarEdge, int screenSize, int padding) {
		int fixed = (int) Math.round(fixedEdge);
		int renderStart = anchorFarEdge ? fixed - newBoxSize - padding : fixed + padding;
		return normalizePosition(renderStart, screenSize, newBoxSize, padding);
	}

	/** Width of a diagram scrollbar thumb, never wider than its track. */
	public static int thumbWidth(int trackWidth, int contentWidth, int minThumb) {
		return Math.max(minThumb, Math.min(trackWidth, (int) ((long) trackWidth * trackWidth / Math.max(1, contentWidth))));
	}

	/** X position of a diagram scrollbar thumb for the given horizontal scroll offset. */
	public static int thumbX(int trackX, int trackWidth, int thumbWidth, int scroll, int maxScroll) {
		int span = Math.max(1, maxScroll);
		return trackX + (int) ((long) (trackWidth - thumbWidth) * clamp(scroll, 0, span) / span);
	}

	/** Scroll offset produced by dragging a thumb by mouseX with the original grab offset. */
	public static int scrollFromDrag(double mouseX, double grabOffset, int trackX, int trackWidth, int thumbWidth, int maxScroll) {
		double frac = (mouseX - grabOffset - trackX) / Math.max(1, trackWidth - thumbWidth);
		return clamp((int) Math.round(frac * maxScroll), 0, maxScroll);
	}

	/**
	 * Returns the corner whose grip zone contains the point, or null. Each zone is the GRIP-sized
	 * square just inside the outer box corner, expanded by EDGE_GRAB on every side.
	 */
	public static Corner cornerAt(double mx, double my, int x1, int y1, int x2, int y2, int grip, int edgeGrab) {
		Corner[] corners = { Corner.TL, Corner.TR, Corner.BL, Corner.BR };
		for (Corner corner : corners) {
			int gx = corner.right ? x2 - grip : x1;
			int gy = corner.bottom ? y2 - grip : y1;
			if (mx >= gx - edgeGrab && mx <= gx + grip + edgeGrab
					&& my >= gy - edgeGrab && my <= gy + grip + edgeGrab) {
				return corner;
			}
		}
		return null;
	}

	/** Whether an anchored layout keeps the fixed (opposite) X edge in place for this corner. */
	public static boolean anchoredKeepsFixedX(boolean rightAnchored, Corner corner) {
		return rightAnchored != corner.right;
	}

	/** Whether an anchored layout keeps the fixed (opposite) Y edge in place for this corner. */
	public static boolean anchoredKeepsFixedY(YAnchor anchor, Corner corner) {
		return switch (anchor) {
			case TOP -> corner.bottom;
			case BOTTOM -> !corner.bottom;
			case CENTER -> false;
		};
	}

	/**
	 * Resizes from a corner while keeping the opposite outer corner at (fixedX, fixedY).
	 * Width subtracts both padding strips (the scale covers the content box); height does not,
	 * because pinnedHeightScale covers the whole box including padding in render(). The returned
	 * top-left uses the drawn height, so dragging past the content height cannot move the fixed corner.
	 */
	public static CornerResize resizeFromCorner(Corner corner, double fixedX, double fixedY, double mouseX, double mouseY,
			int screenW, int screenH, int padding, int contentHeight,
			double minWidthScale, double maxWidthScale, double minHeightScale, double maxHeightScale) {
		double outerWidth = corner.right ? mouseX - fixedX : fixedX - mouseX;
		double width = Math.max(0.0, outerWidth - padding * 2.0);
		double widthScale = clamp(width / screenW, minWidthScale, maxWidthScale);

		double outerHeight = corner.bottom ? mouseY - fixedY : fixedY - mouseY;
		double heightScale = clamp(Math.max(0.0, outerHeight) / screenH, minHeightScale, maxHeightScale);

		int contentWidth = (int) Math.floor(screenW * widthScale);
		int drawnHeight = Math.max(0, Math.min((int) Math.floor(screenH * heightScale) - padding * 2, contentHeight));
		int fx = (int) Math.round(fixedX);
		int fy = (int) Math.round(fixedY);
		int renderX = corner.right ? fx + padding : fx - contentWidth - padding;
		int renderY = corner.bottom ? fy + padding : fy - drawnHeight - padding;
		return new CornerResize(widthScale, heightScale,
				normalizePosition(renderX, screenW, contentWidth, padding),
				normalizePosition(renderY, screenH, drawnHeight, padding));
	}

	public static int clamp(int value, int min, int max) {
		return Math.max(min, Math.min(max, value));
	}

	public static double clamp(double value, double min, double max) {
		return Math.max(min, Math.min(max, value));
	}

}
