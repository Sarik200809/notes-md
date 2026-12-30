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

	/** A resize handle: an edge (one direction is 0) or a corner of the note's outer box. */
	public enum Handle {
		LEFT(-1, 0), RIGHT(1, 0), TOP(0, -1), BOTTOM(0, 1),
		TOP_LEFT(-1, -1), TOP_RIGHT(1, -1), BOTTOM_LEFT(-1, 1), BOTTOM_RIGHT(1, 1);

		/** -1 moves the left edge, 1 the right edge, 0 leaves the width alone. */
		public final int dirX;
		/** -1 moves the top edge, 1 the bottom edge, 0 leaves the height alone. */
		public final int dirY;

		Handle(int dirX, int dirY) {
			this.dirX = dirX;
			this.dirY = dirY;
		}

		public boolean isCorner() {
			return dirX != 0 && dirY != 0;
		}
	}

	/** How far a resize hit zone reaches outside the outer box. */
	public static final int GRAB_OUTSIDE = 6;
	/** How far a resize hit zone reaches inside the outer box (the content padding). */
	public static final int GRAB_INSIDE = 5;
	/** How far a corner's L-shaped hit zone runs along each edge. */
	public static final int CORNER_REACH = 12;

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
		return resolvePosition(normalized, screenSize, boxSize, padding, padding, anchoredFallback);
	}

	/** Like {@link #resolvePosition(double, int, int, int, int)} with different room before and after the box. */
	public static int resolvePosition(double normalized, int screenSize, int boxSize, int nearPadding, int farPadding,
			int anchoredFallback) {
		if (normalized < 0.0) {
			return anchoredFallback;
		}
		return clamp((int) Math.round(normalized * screenSize), nearPadding,
				Math.max(nearPadding, screenSize - boxSize - farPadding));
	}

	/** Converts a dragged pixel position to a normalized position within the allowed screen area. */
	public static double normalizePosition(double pixel, int screenSize, int boxSize, int padding) {
		return normalizePosition(pixel, screenSize, boxSize, padding, padding);
	}

	/** Like {@link #normalizePosition(double, int, int, int)} with different room before and after the box. */
	public static double normalizePosition(double pixel, int screenSize, int boxSize, int nearPadding, int farPadding) {
		double min = nearPadding / (double) screenSize;
		double max = Math.max(min, (screenSize - boxSize - farPadding) / (double) screenSize);
		return clamp(pixel / screenSize, min, max);
	}

	/** Whether the point is on the L-shaped hit zone of a corner handle. */
	public static boolean onCorner(Handle corner, double mx, double my, int x1, int y1, int x2, int y2) {
		if (!corner.isCorner()) {
			return false;
		}
		// Distance from the corner's two edges, positive towards the inside of the box
		double u = corner.dirX < 0 ? mx - x1 : x2 - mx;
		double v = corner.dirY < 0 ? my - y1 : y2 - my;
		if (u < -GRAB_OUTSIDE || v < -GRAB_OUTSIDE) {
			return false;
		}
		return (u <= CORNER_REACH && v <= GRAB_INSIDE) || (u <= GRAB_INSIDE && v <= CORNER_REACH);
	}

	/** The resize handle under the point, or null. Corners take priority over edges. */
	public static Handle handleAt(double mx, double my, int x1, int y1, int x2, int y2) {
		if (mx < x1 - GRAB_OUTSIDE || mx > x2 + GRAB_OUTSIDE || my < y1 - GRAB_OUTSIDE || my > y2 + GRAB_OUTSIDE) {
			return null;
		}
		for (Handle handle : Handle.values()) {
			if (onCorner(handle, mx, my, x1, y1, x2, y2)) {
				return handle;
			}
		}
		if (mx <= x1 + GRAB_INSIDE) {
			return Handle.LEFT;
		}
		if (mx >= x2 - GRAB_INSIDE) {
			return Handle.RIGHT;
		}
		if (my <= y1 + GRAB_INSIDE) {
			return Handle.TOP;
		}
		if (my >= y2 - GRAB_INSIDE) {
			return Handle.BOTTOM;
		}
		return null;
	}

	/**
	 * Size along one axis while an edge is dragged. grabOffset is (mouse - edge) at mouse-down, so the
	 * result equals the current size until the mouse actually moves. dir is the handle's dirX or dirY.
	 */
	public static double draggedSize(int dir, double fixedEdge, double mouse, double grabOffset) {
		return dir * (mouse - grabOffset - fixedEdge);
	}

	/** Turns a dragged pixel size into a screen fraction that renders as a whole number of pixels. */
	public static double dragScale(double pixels, int screenSize, int minPixels, int maxPixels) {
		return clamp((int) Math.round(pixels), minPixels, Math.max(minPixels, maxPixels)) / (double) screenSize;
	}

	/** Pixel size drawn for a saved scale, never below the minimum. */
	public static int scaledSize(int screenSize, double scale, int minPixels) {
		return Math.max(minPixels, (int) Math.round(screenSize * scale));
	}

	/** Precision saved scales are kept at; fine enough to round-trip any pixel size. */
	public static double roundScale(double scale) {
		return Math.round(scale * 100000.0) / 100000.0;
	}

	/** Smallest content width in pixels, so the corner hit zones cannot overlap at any GUI scale. */
	public static int minWidthPx(int screenW) {
		return Math.min(80, Math.max(40, screenW / 2));
	}

	/** Smallest outer box height in pixels. */
	public static int minHeightPx(int screenH) {
		return Math.min(40, Math.max(24, screenH / 2));
	}

	/**
	 * Index of the dock position within distance of the pixel, or -1. Positions past the outermost docks
	 * count as touching them, because the note cannot be drawn further out.
	 */
	public static int snapIndex(double pixel, int distance, int... docks) {
		int low = docks[0];
		int high = docks[0];
		for (int dock : docks) {
			low = Math.min(low, dock);
			high = Math.max(high, dock);
		}
		double p = clamp(pixel, low, high);
		int best = -1;
		double bestGap = Double.MAX_VALUE;
		for (int i = 0; i < docks.length; i++) {
			double gap = Math.abs(p - docks[i]);
			if (gap <= distance && gap < bestGap) {
				best = i;
				bestGap = gap;
			}
		}
		return best;
	}

	/** Vertical scrollbar inset that keeps its ends clear of the corner hit zones. */
	public static int scrollbarInset(int viewHeight) {
		return viewHeight >= 32 ? 8 : 0;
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

	/** Same as {@link #anchoredKeepsFixedX(boolean, Corner)} for a handle direction. */
	public static boolean anchoredKeepsFixedX(boolean rightAnchored, int dirX) {
		return rightAnchored ? dirX < 0 : dirX > 0;
	}

	/** Same as {@link #anchoredKeepsFixedY(YAnchor, Corner)} for a handle direction. */
	public static boolean anchoredKeepsFixedY(YAnchor anchor, int dirY) {
		return switch (anchor) {
			case TOP -> dirY > 0;
			case BOTTOM -> dirY < 0;
			case CENTER -> false;
		};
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
