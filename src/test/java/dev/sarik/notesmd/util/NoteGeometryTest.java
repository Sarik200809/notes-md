package dev.sarik.notesmd.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import dev.sarik.notesmd.util.NoteGeometry.Corner;
import dev.sarik.notesmd.util.NoteGeometry.CornerResize;
import dev.sarik.notesmd.util.NoteGeometry.Handle;
import dev.sarik.notesmd.util.NoteGeometry.YAnchor;

class NoteGeometryTest {

	@Test
	void anchoredFallbackIsUsedForNegativePosition() {
		assertEquals(1500, NoteGeometry.resolvePosition(-1.0, 1920, 400, 5, 1500));
		assertEquals(30, NoteGeometry.resolvePosition(-1.0, 1080, 300, 5, 30));
	}

	@Test
	void customPositionIsClampedInsideScreen() {
		assertEquals(5, NoteGeometry.resolvePosition(0.0, 1920, 400, 5, 0));
		assertEquals(1515, NoteGeometry.resolvePosition(1.0, 1920, 400, 5, 0));
		assertEquals(960, NoteGeometry.resolvePosition(0.5, 1920, 400, 5, 0));
	}

	@Test
	void normalizeKeepsNoteFullyVisible() {
		double min = NoteGeometry.normalizePosition(-500, 1920, 400, 5);
		double max = NoteGeometry.normalizePosition(5000, 1920, 400, 5);
		double mid = NoteGeometry.normalizePosition(960, 1920, 400, 5);
		assertTrue(min >= 5.0 / 1920.0);
		assertTrue(min <= 1515.0 / 1920.0);
		assertEquals(1515.0 / 1920.0, max, 1e-9);
		assertEquals(0.5, mid, 1e-9);
	}

	@Test
	void diagramThumbWidthAndPosition() {
		assertEquals(16, NoteGeometry.thumbWidth(100, 1000, 16));
		assertEquals(100, NoteGeometry.thumbWidth(100, 20, 16));
		assertEquals(50, NoteGeometry.thumbWidth(200, 800, 16));
		assertEquals(100, NoteGeometry.thumbX(100, 200, 50, 0, 600));
		assertEquals(250, NoteGeometry.thumbX(100, 200, 50, 600, 600));
		assertEquals(175, NoteGeometry.thumbX(100, 200, 50, 300, 600));
	}

	@Test
	void diagramScrollFromDragIsClamped() {
		assertEquals(0, NoteGeometry.scrollFromDrag(80, 20, 100, 200, 50, 600));
		assertEquals(600, NoteGeometry.scrollFromDrag(400, 20, 100, 200, 50, 600));
		assertEquals(300, NoteGeometry.scrollFromDrag(195, 20, 100, 200, 50, 600));
	}

	@Test
	void cornerAtFindsAllFourGripZones() {
		int x1 = 100;
		int y1 = 100;
		int x2 = 300;
		int y2 = 300;
		assertEquals(Corner.TL, NoteGeometry.cornerAt(94, 94, x1, y1, x2, y2, 10, 6));
		assertEquals(Corner.TR, NoteGeometry.cornerAt(306, 94, x1, y1, x2, y2, 10, 6));
		assertEquals(Corner.BL, NoteGeometry.cornerAt(94, 306, x1, y1, x2, y2, 10, 6));
		assertEquals(Corner.BR, NoteGeometry.cornerAt(306, 306, x1, y1, x2, y2, 10, 6));
		assertEquals(Corner.TL, NoteGeometry.cornerAt(x1, y1, x1, y1, x2, y2, 10, 6));
		assertEquals(Corner.TR, NoteGeometry.cornerAt(x2, y1, x1, y1, x2, y2, 10, 6));
		assertEquals(Corner.BL, NoteGeometry.cornerAt(x1, y2, x1, y1, x2, y2, 10, 6));
		assertEquals(Corner.BR, NoteGeometry.cornerAt(x2, y2, x1, y1, x2, y2, 10, 6));
		assertNull(NoteGeometry.cornerAt(200, 200, x1, y1, x2, y2, 10, 6));
		assertNull(NoteGeometry.cornerAt(93, 93, x1, y1, x2, y2, 10, 6));
	}

	@Test
	void cornerResizeKeepsOppositeCornerForAllFourCorners() {
		// Outer size 200x200 in a 1000x1000 screen: content width 190, drawn height 190.
		assertResize(resize(Corner.TL, 400, 500, 200, 300), 0.19, 0.20, 0.205, 0.305);
		assertResize(resize(Corner.TR, 100, 500, 300, 300), 0.19, 0.20, 0.105, 0.305);
		assertResize(resize(Corner.BL, 400, 100, 200, 300), 0.19, 0.20, 0.205, 0.105);
		assertResize(resize(Corner.BR, 100, 100, 300, 300), 0.19, 0.20, 0.105, 0.105);
	}

	@Test
	void cornerResizeClampsToMinAndMaxScales() {
		CornerResize min = resize(Corner.TL, 400, 500, 395, 495);
		assertEquals(0.08, min.widthScale(), 1e-9);
		assertEquals(0.10, min.heightScale(), 1e-9);

		CornerResize max = resize(Corner.BR, 100, 100, 2000, 2000);
		assertEquals(0.95, max.widthScale(), 1e-9);
		assertEquals(1.0, max.heightScale(), 1e-9);
	}

	@Test
	void contentLimitedCornerDragKeepsFixedCornerStable() {
		CornerResize growing = resize(Corner.TL, 400, 500, 200, 50);
		CornerResize beyondContent = resize(Corner.TL, 400, 500, 200, 10);
		assertTrue(beyondContent.heightScale() > growing.heightScale());
		assertEquals(growing.normalizedY(), beyondContent.normalizedY(), 1e-9);
		// Fixed bottom edge: renderY + drawnHeight + PAD == 500.
		assertEquals(500.0, growing.normalizedY() * 1000 + 400 + 5, 1e-6);
	}

	@Test
	void anchoredCornerResizeConvertsOnlyAxesThatWouldMove() {
		// Right-anchored TL: the anchored right edge stays put, the bottom edge does not.
		assertTrue(NoteGeometry.anchoredKeepsFixedX(true, Corner.TL));
		assertFalse(NoteGeometry.anchoredKeepsFixedY(YAnchor.TOP, Corner.TL));
		// Right-anchored TR: neither fixed edge (left, bottom) is kept by the anchor.
		assertFalse(NoteGeometry.anchoredKeepsFixedX(true, Corner.TR));
		assertFalse(NoteGeometry.anchoredKeepsFixedY(YAnchor.TOP, Corner.TR));
		// Bottom-anchored TL: both fixed edges (right, bottom) are kept by the anchor.
		assertTrue(NoteGeometry.anchoredKeepsFixedX(true, Corner.TL));
		assertTrue(NoteGeometry.anchoredKeepsFixedY(YAnchor.BOTTOM, Corner.TL));
		// Left-anchored BR keeps the left edge (fixed corner is on the left); BL does not.
		assertTrue(NoteGeometry.anchoredKeepsFixedX(false, Corner.BR));
		assertFalse(NoteGeometry.anchoredKeepsFixedX(false, Corner.BL));
		// Centre anchoring keeps no edge fixed.
		assertFalse(NoteGeometry.anchoredKeepsFixedY(YAnchor.CENTER, Corner.TL));
		assertFalse(NoteGeometry.anchoredKeepsFixedY(YAnchor.CENTER, Corner.BR));

		// The converted top-left is derived from the fixed corner, not the old anchored position.
		CornerResize tr = resize(Corner.TR, 100, 500, 300, 300);
		assertEquals(0.105, tr.normalizedX(), 1e-9);
		assertEquals(100.0, tr.normalizedX() * 1000 - 5, 1e-6);
	}

	@Test
	void grabbingAnEdgeDoesNotChangeTheSize() {
		// Box from 100 to 300, grabbed a few pixels off either edge.
		for (double off : new double[] { -5.5, -1.0, 0.0, 3.25, 5.0 }) {
			assertEquals(200.0, NoteGeometry.draggedSize(1, 100, 300 + off, off), 1e-9);
			assertEquals(200.0, NoteGeometry.draggedSize(-1, 300, 100 + off, off), 1e-9);
		}
		// Afterwards the edge follows the mouse one to one.
		assertEquals(207.0, NoteGeometry.draggedSize(1, 100, 310, 3), 1e-9);
		assertEquals(207.0, NoteGeometry.draggedSize(-1, 300, 96, 3), 1e-9);
	}

	@Test
	void cornerHitZonesAreLShaped() {
		int x1 = 100;
		int y1 = 100;
		int x2 = 300;
		int y2 = 300;
		// Outside the corner, on the corner and along both arms
		assertEquals(Handle.TOP_LEFT, NoteGeometry.handleAt(94, 94, x1, y1, x2, y2));
		assertEquals(Handle.TOP_LEFT, NoteGeometry.handleAt(111, 103, x1, y1, x2, y2));
		assertEquals(Handle.TOP_LEFT, NoteGeometry.handleAt(103, 111, x1, y1, x2, y2));
		assertEquals(Handle.TOP_RIGHT, NoteGeometry.handleAt(289, 103, x1, y1, x2, y2));
		assertEquals(Handle.BOTTOM_LEFT, NoteGeometry.handleAt(103, 289, x1, y1, x2, y2));
		assertEquals(Handle.BOTTOM_RIGHT, NoteGeometry.handleAt(297, 289, x1, y1, x2, y2));
		// 10px inward is where checkboxes and the scrollbar ends sit
		assertNull(NoteGeometry.handleAt(110, 110, x1, y1, x2, y2));
		assertNull(NoteGeometry.handleAt(290, 110, x1, y1, x2, y2));
		assertNull(NoteGeometry.handleAt(110, 290, x1, y1, x2, y2));
		assertNull(NoteGeometry.handleAt(290, 290, x1, y1, x2, y2));
		assertNull(NoteGeometry.handleAt(93, 93, x1, y1, x2, y2));
	}

	@Test
	void allFourEdgesAreHandles() {
		assertEquals(Handle.LEFT, NoteGeometry.handleAt(96, 200, 100, 100, 300, 300));
		assertEquals(Handle.RIGHT, NoteGeometry.handleAt(304, 200, 100, 100, 300, 300));
		assertEquals(Handle.TOP, NoteGeometry.handleAt(200, 103, 100, 100, 300, 300));
		assertEquals(Handle.BOTTOM, NoteGeometry.handleAt(200, 297, 100, 100, 300, 300));
		assertNull(NoteGeometry.handleAt(200, 200, 100, 100, 300, 300));
	}

	@Test
	void minimumSizeKeepsCornerHitZonesApart() {
		int width = NoteGeometry.minWidthPx(480);
		int height = NoteGeometry.minHeightPx(270);
		assertEquals(80, width);
		assertEquals(40, height);
		for (double x = -6; x <= width + 6; x += 0.5) {
			for (double y = -6; y <= height + 6; y += 0.5) {
				int hits = 0;
				for (Handle handle : Handle.values()) {
					if (NoteGeometry.onCorner(handle, x, y, 0, 0, width, height)) {
						hits++;
					}
				}
				assertTrue(hits <= 1, "overlapping corners at " + x + ", " + y);
			}
		}
	}

	@Test
	void savedScalesRenderAtTheExactPixelSize() {
		for (int screen : new int[] { 320, 427, 480, 640, 854, 960, 1280, 1920 }) {
			for (int px = NoteGeometry.minWidthPx(screen); px <= screen; px++) {
				double saved = NoteGeometry.roundScale(NoteGeometry.dragScale(px, screen, 1, screen));
				assertEquals(px, NoteGeometry.scaledSize(screen, saved, 1), screen + " wide");
			}
		}
	}

	@Test
	void movingSnapsToDocksOnlyWhenClose() {
		assertEquals(0, NoteGeometry.snapIndex(11, 6, 5, 200, 400));
		assertEquals(1, NoteGeometry.snapIndex(195, 6, 5, 200, 400));
		assertEquals(2, NoteGeometry.snapIndex(900, 6, 5, 200, 400));
		assertEquals(0, NoteGeometry.snapIndex(-50, 6, 5, 200, 400));
		assertEquals(-1, NoteGeometry.snapIndex(12, 6, 5, 200, 400));
	}

	private static CornerResize resize(Corner corner, double fixedX, double fixedY, double mouseX, double mouseY) {
		return NoteGeometry.resizeFromCorner(corner, fixedX, fixedY, mouseX, mouseY,
				1000, 1000, 5, 400, 0.08, 0.95, 0.10, 1.0);
	}

	private static void assertResize(CornerResize actual, double width, double height, double x, double y) {
		assertEquals(width, actual.widthScale(), 1e-9);
		assertEquals(height, actual.heightScale(), 1e-9);
		assertEquals(x, actual.normalizedX(), 1e-9);
		assertEquals(y, actual.normalizedY(), 1e-9);
	}

}
