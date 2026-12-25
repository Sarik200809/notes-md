package com.chaosthedude.notes.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class TextPreserveTest {

	@Test
	void lfFileRoundTripKeepsOriginalBytes() {
		String raw = "line one\nline two\n";
		String buffer = TextPreserve.filter(raw);

		assertEquals("line one\nline two\n", buffer);
		assertFalse(TextPreserve.usesCrlf(buffer));

		String result = TextPreserve.applyEditorText(raw, buffer);
		assertEquals(raw, result);
		assertFalse(result.contains("\r"));
	}

	@Test
	void crlfFileRoundTripUnchangedKeepsCrlfBytes() {
		String raw = "line one\r\nline two\r\n";
		String buffer = TextPreserve.filter(raw);

		assertEquals("line one\nline two\n", buffer);
		assertTrue(TextPreserve.isUnchangedAfterFilter(raw, buffer));

		String result = TextPreserve.applyEditorText(raw, buffer);
		assertEquals(raw, result);
	}

	@Test
	void crlfFileEditedKeepsCrlfWithoutDoubling() {
		String raw = "line one\r\nline two\r\n";
		String buffer = "line one\r\nedited two\nadded line\n";

		String result = TextPreserve.applyEditorText(raw, buffer);
		assertEquals("line one\r\nedited two\r\nadded line\r\n", result);
		assertFalse(result.contains("\n\n"));
		assertFalse(result.contains("\r\r"));
	}

	@Test
	void tabFileRoundTripUnchangedKeepsTabs() {
		String raw = "\talpha\n\tbeta";
		String buffer = TextPreserve.filter(raw);

		assertEquals("    alpha\n    beta", buffer);
		assertTrue(TextPreserve.isUnchangedAfterFilter(raw, buffer));

		String result = TextPreserve.applyEditorText(raw, buffer);
		assertEquals(raw, result);
		assertTrue(result.contains("\t"));
	}

	@Test
	void tabFileEditedKeepsTabsConvertedToSpaces() {
		String raw = "\talpha\n\tbeta";
		String buffer = "    alpha\n    beta edited";
		assertFalse(TextPreserve.isUnchangedAfterFilter(raw, buffer));

		String result = TextPreserve.applyEditorText(raw, buffer);
		assertEquals("    alpha\n    beta edited", result);
		assertFalse(result.contains("\t"));
	}

	@Test
	void emptyTextIsStable() {
		assertEquals("", TextPreserve.filter(""));
		assertEquals("", TextPreserve.applyEditorText("", ""));
		assertEquals("", TextPreserve.applyEditorText("", TextPreserve.filter("")));
		assertEquals("", TextPreserve.applyEditorText(null, null));
		assertFalse(TextPreserve.usesCrlf(""));
	}

	@Test
	void crlfDetectionAndConversionDoNotDoubleExistingPairs() {
		assertTrue(TextPreserve.usesCrlf("a\r\nb"));
		assertFalse(TextPreserve.usesCrlf("a\nb"));
		assertFalse(TextPreserve.usesCrlf(null));

		assertEquals("a\r\nb\r\n", TextPreserve.toCrlf("a\nb\n"));
		assertEquals("a\r\nb\r\n", TextPreserve.toCrlf("a\r\nb\r\n"));
		assertEquals("a\r\nb\r\nc", TextPreserve.toCrlf("a\nb\r\nc"));
		assertEquals("", TextPreserve.toCrlf(""));
	}

}
