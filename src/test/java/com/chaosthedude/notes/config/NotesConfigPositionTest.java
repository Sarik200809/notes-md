package com.chaosthedude.notes.config;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class NotesConfigPositionTest {

	private static final double DEFAULT = -1.0;

	@Test
	void negativeValuesBecomeTheAnchoredPosition() {
		assertEquals(-1.0, NotesConfig.normalizePosition(-0.01, DEFAULT));
		assertEquals(-1.0, NotesConfig.normalizePosition(-1.0, DEFAULT));
		assertEquals(-1.0, NotesConfig.normalizePosition(-5.0, DEFAULT));
		assertEquals(-1.0, NotesConfig.normalizePosition(Double.NEGATIVE_INFINITY, DEFAULT));
	}

	@Test
	void valuesInRangeAreKept() {
		assertEquals(0.0, NotesConfig.normalizePosition(0.0, DEFAULT));
		assertEquals(0.37, NotesConfig.normalizePosition(0.37, DEFAULT), 1e-9);
		assertEquals(1.0, NotesConfig.normalizePosition(1.0, DEFAULT));
	}

	@Test
	void invalidValuesFallBackToTheDefault() {
		assertEquals(-1.0, NotesConfig.normalizePosition(null, DEFAULT));
		assertEquals(-1.0, NotesConfig.normalizePosition(Double.NaN, DEFAULT));
		assertEquals(-1.0, NotesConfig.normalizePosition(1.0001, DEFAULT));
		assertEquals(-1.0, NotesConfig.normalizePosition(2.0, DEFAULT));
		assertEquals(-1.0, NotesConfig.normalizePosition(Double.POSITIVE_INFINITY, DEFAULT));
	}

	@Test
	void fallbackIsUsedOnlyForInvalidValues() {
		assertEquals(-0.75, NotesConfig.normalizePosition(null, -0.75));
		assertEquals(-0.75, NotesConfig.normalizePosition(1.5, -0.75));
		assertEquals(0.5, NotesConfig.normalizePosition(0.5, -0.75));
		// Negatives always mean "use pinnedNotePosition", regardless of fallback.
		assertEquals(-1.0, NotesConfig.normalizePosition(-0.2, -0.75));
	}

}
