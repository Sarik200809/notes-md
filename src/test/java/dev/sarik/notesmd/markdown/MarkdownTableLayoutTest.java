package dev.sarik.notesmd.markdown;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Map;

import org.junit.jupiter.api.Test;

class MarkdownTableLayoutTest {

	@Test
	void preservesMinimumWordWidthsForNarrowFourColumnTable() {
		// Approximate measured widths for # | Stacks | Box | Contents at 292px.
		int[] minimums = { 20, 28, 62, 30 };
		int[] desired = { 20, 70, 160, 300 };
		int[] widths = MarkdownLayout.computeTableColumnWidths(minimums, desired, 292, 16, true);

		assertNotNull(widths);
		assertEquals(292, sum(widths));
		assertTrue(widths[2] >= minimums[2], "Box column must fit blackstone/deepslate intact");
		assertTrue(widths[2] > 34, "Box column must not collapse to the old rigid 34px minimum");
		assertTrue(widths[3] > widths[0] + widths[1] + widths[2] - minimums[2],
				"Contents should receive the largest share of remaining width");
	}

	@Test
	void returnsNullForHudWhenMinimumsCannotFit() {
		assertNull(MarkdownLayout.computeTableColumnWidths(new int[] { 50, 60, 70 },
				new int[] { 100, 120, 140 }, 150, 16, true));
	}

	@Test
	void scalesFullViewerColumnsAsLastResort() {
		int[] widths = MarkdownLayout.computeTableColumnWidths(new int[] { 50, 60, 70 },
				new int[] { 100, 120, 140 }, 150, 16, false);
		assertNotNull(widths);
		assertTrue(widths[0] > 0 && widths[1] > 0 && widths[2] > 0);
		assertTrue(sum(widths) <= 150);
	}

	@Test
	void scrollAnchorsSurviveReflowAndClampOutOfBounds() {
		RenderedDocument before = document(new int[] { 0, 40, 100 });
		RenderedDocument.ScrollAnchor captured = before.captureScrollAnchor(117);
		assertEquals(new RenderedDocument.ScrollAnchor(2, 17), captured);

		RenderedDocument after = document(new int[] { 0, 55, 130, 200 });
		assertEquals(147, after.resolveScrollAnchor(captured));
		assertEquals(200, after.resolveScrollAnchor(new RenderedDocument.ScrollAnchor(99, 0)));
		assertEquals(0, after.resolveScrollAnchor(new RenderedDocument.ScrollAnchor(-5, -9)));
	}

	@Test
	void emptyDocumentAnchorsUseScrollOffsetAndResolveToZero() {
		RenderedDocument empty = document(new int[0]);
		assertEquals(new RenderedDocument.ScrollAnchor(0, 23), empty.captureScrollAnchor(23));
		assertEquals(new RenderedDocument.ScrollAnchor(0, 0), empty.captureScrollAnchor(-4));
		assertEquals(0, empty.resolveScrollAnchor(new RenderedDocument.ScrollAnchor(0, 23)));
		assertEquals(0, empty.resolveScrollAnchor(null));
	}

	private static RenderedDocument document(int[] rowAnchors) {
		return new RenderedDocument(null, null, null, null, null, Map.of(), 0, 0,
				0L, 0, 0L, 0L, rowAnchors);
	}

	private static int sum(int[] values) {
		int total = 0;
		for (int value : values) total += value;
		return total;
	}
}
