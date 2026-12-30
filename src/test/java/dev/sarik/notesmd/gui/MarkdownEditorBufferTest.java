package dev.sarik.notesmd.gui;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

/**
 * Tests for the text model behind the Live Preview Editor. The buffer knows nothing about Minecraft,
 * so these run without a game. Lines and columns are 0-based.
 */
class MarkdownEditorBufferTest {

	/** Everything the line shows, with markers hidden or shown depending on the mode. */
	private static String visible(MarkdownEditorBuffer buf, int line, boolean sourceMode) {
		StringBuilder sb = new StringBuilder();
		for (var seg : buf.describeLine(line, sourceMode).segments()) {
			sb.append(seg.text());
		}
		return sb.toString();
	}

	/** Only the text drawn as muted (revealed markers). */
	private static String muted(MarkdownEditorBuffer buf, int line, boolean sourceMode) {
		StringBuilder sb = new StringBuilder();
		for (var seg : buf.describeLine(line, sourceMode).segments()) {
			if (seg.muted()) {
				sb.append(seg.text());
			}
		}
		return sb.toString();
	}

	// Folding: which lines show their markers

	@Test
	void caretLineIsUnfoldedAndOtherLinesStayFolded() {
		MarkdownEditorBuffer buf = new MarkdownEditorBuffer("# A\n\nplain\n- [ ] b\n\nafter");
		buf.setCaret(0, 0, false);
		assertTrue(buf.isLineUnfolded(0));
		assertFalse(buf.isLineUnfolded(2));
		assertFalse(buf.isLineUnfolded(3));
		assertFalse(buf.isLineUnfolded(5));
	}

	@Test
	void selectedLinesAreUnfoldedAndOthersStayFolded() {
		MarkdownEditorBuffer buf = new MarkdownEditorBuffer("one\ntwo\nthree\nfour\nfive\nsix");
		buf.setCaret(2, 0, false);
		buf.setCaret(4, 0, true);
		assertTrue(buf.hasSelection());
		assertTrue(buf.isLineUnfolded(2));
		assertTrue(buf.isLineUnfolded(3));
		assertTrue(buf.isLineUnfolded(4));
		assertFalse(buf.isLineUnfolded(0));
		assertFalse(buf.isLineUnfolded(5));
	}

	@Test
	void touchingAnyRowUnfoldsTheWholeTable() {
		MarkdownEditorBuffer buf = new MarkdownEditorBuffer("| a | b |\n| --- | --- |\n| 1 | 2 |\n\nafter");
		buf.setCaret(2, 3, false);
		assertTrue(buf.isLineUnfolded(0), "header row should unfold with the table");
		assertTrue(buf.isLineUnfolded(1), "separator row should unfold with the table");
		assertTrue(buf.isLineUnfolded(2));
		assertFalse(buf.isLineUnfolded(4), "text after the table should stay folded");

		buf.setCaret(0, 0, false);
		assertTrue(buf.isLineUnfolded(2), "caret on the header should unfold the whole block");
	}

	// Live Preview vs source mode

	@Test
	void foldedHeadingHidesItsHashes() {
		MarkdownEditorBuffer buf = new MarkdownEditorBuffer("# Title\n\nbody");
		buf.setCaret(2, 0, false);
		var info = buf.describeLine(0, false);
		assertTrue(info.heading());
		assertEquals(1, info.headingLevel());
		assertFalse(info.unfolded());
		assertEquals("Title", visible(buf, 0, false));
		assertEquals("", muted(buf, 0, false));
	}

	@Test
	void unfoldedHeadingRevealsHashesAsMutedSegments() {
		MarkdownEditorBuffer buf = new MarkdownEditorBuffer("# Title\n\nbody");
		buf.setCaret(0, 3, false);
		assertTrue(buf.describeLine(0, false).unfolded());
		assertTrue(muted(buf, 0, false).contains("# "), "the # marker should show as muted text");
	}

	@Test
	void sourceModeShowsEveryMarkerOnAFoldedLine() {
		MarkdownEditorBuffer buf = new MarkdownEditorBuffer("# Title\n\nbody");
		buf.setCaret(2, 0, false);
		assertTrue(visible(buf, 0, true).contains("# "), "source mode should show the # marker");
		assertFalse(visible(buf, 0, false).contains("# "), "Live Preview should hide it on a folded line");
	}

	@Test
	void foldedBoldHidesAsterisksAndUnfoldedRevealsThem() {
		MarkdownEditorBuffer buf = new MarkdownEditorBuffer("say **bold** and *it* now\n\nnext");
		buf.setCaret(2, 0, false);
		var folded = buf.describeLine(0, false);
		assertFalse(visible(buf, 0, false).contains("*"), "folded line should hide * markers");
		assertTrue(folded.segments().stream().anyMatch(s -> s.bold() && s.text().equals("bold")),
				"bold text should be styled bold");
		assertTrue(folded.segments().stream().anyMatch(s -> s.italic() && s.text().equals("it")),
				"italic text should be styled italic");

		buf.setCaret(0, 0, false);
		assertTrue(muted(buf, 0, false).contains("**"), "unfolded line should reveal ** as muted text");
		assertTrue(muted(buf, 0, false).contains("*"));
	}

	@Test
	void foldedWikiLinkHidesBracketsAndKeepsAlias() {
		MarkdownEditorBuffer buf = new MarkdownEditorBuffer("go to [[Farm|the farm]] now\n\nnext");
		buf.setCaret(2, 0, false);
		String folded = visible(buf, 0, false);
		assertFalse(folded.contains("[["), "folded line should hide [[");
		assertFalse(folded.contains("]]"), "folded line should hide ]]");
		assertTrue(folded.contains("the farm"), "the alias should still be shown");

		buf.setCaret(0, 0, false);
		assertTrue(muted(buf, 0, false).contains("[["), "unfolded line should reveal [[ as muted text");
		assertTrue(muted(buf, 0, false).contains("]]"), "unfolded line should reveal ]] as muted text");
	}

	@Test
	void foldedTaskHidesMarkerAndUnfoldedRevealsIt() {
		MarkdownEditorBuffer buf = new MarkdownEditorBuffer("- [ ] build farm\n\nnext");
		buf.setCaret(2, 0, false);
		var folded = buf.describeLine(0, false);
		assertTrue(folded.checkbox());
		assertFalse(folded.checked());
		assertFalse(visible(buf, 0, false).contains("[ ]"), "folded task should hide - [ ]");
		assertTrue(visible(buf, 0, false).contains("build farm"));

		buf.setCaret(0, 0, false);
		assertTrue(muted(buf, 0, false).contains("[ ]"), "unfolded task should reveal - [ ] as muted text");
	}

	@Test
	void tableRowsAreMarkedAsTableLines() {
		MarkdownEditorBuffer buf = new MarkdownEditorBuffer("| a | b |\n| --- | --- |\n| 1 | 2 |");
		buf.setCaret(0, 0, false);
		assertTrue(buf.describeLine(0, false).tableRow());
		assertTrue(buf.describeLine(0, false).tableHeader());
		assertTrue(buf.describeLine(1, false).tableSeparator());
		assertTrue(buf.describeLine(2, false).tableRow());
		assertFalse(buf.describeLine(2, false).tableHeader());
	}

	// Checkboxes

	@Test
	void toggleCheckboxFlipsStateWithoutMovingCaretOrUnfoldingTheLine() {
		MarkdownEditorBuffer buf = new MarkdownEditorBuffer("- [ ] a\nb");
		buf.setCaret(1, 0, false);

		buf.toggleCheckboxAtLine(0);
		assertEquals("- [x] a", buf.getLine(0));
		assertTrue(buf.describeLine(0, false).checked());
		assertEquals(1, buf.getCaretLine(), "caret line must not move");
		assertEquals(0, buf.getCaretCol(), "caret column must not move");
		assertFalse(buf.isLineUnfolded(0), "toggled line must stay folded");

		buf.toggleCheckboxAtLine(0);
		assertEquals("- [ ] a", buf.getLine(0));
		assertFalse(buf.describeLine(0, false).checked());
		assertEquals(1, buf.getCaretLine());
		assertEquals(0, buf.getCaretCol());
	}

	// Enter key

	@Test
	void enterContinuesTaskList() {
		MarkdownEditorBuffer buf = new MarkdownEditorBuffer("- [ ] item");
		buf.setCaret(0, "- [ ] item".length(), false);
		buf.insertNewlineSmart();
		assertEquals("- [ ] item\n- [ ] ", buf.getText());
		assertEquals(1, buf.getCaretLine());
		assertEquals("- [ ] ".length(), buf.getCaretCol());
	}

	@Test
	void enterContinuesBulletList() {
		MarkdownEditorBuffer buf = new MarkdownEditorBuffer("- item");
		buf.setCaret(0, "- item".length(), false);
		buf.insertNewlineSmart();
		assertEquals("- item\n- ", buf.getText());
	}

	@Test
	void enterIncrementsNumberedList() {
		MarkdownEditorBuffer buf = new MarkdownEditorBuffer("1. first");
		buf.setCaret(0, "1. first".length(), false);
		buf.insertNewlineSmart();
		assertEquals("1. first\n2. ", buf.getText());
	}

	@Test
	void enterContinuesQuote() {
		MarkdownEditorBuffer buf = new MarkdownEditorBuffer("> quote");
		buf.setCaret(0, "> quote".length(), false);
		buf.insertNewlineSmart();
		assertEquals("> quote\n> ", buf.getText());
	}

	@Test
	void enterOnEmptyPrefixClearsIt() {
		for (String prefix : new String[] {"- ", "- [ ] ", "> "}) {
			MarkdownEditorBuffer buf = new MarkdownEditorBuffer(prefix);
			buf.setCaret(0, prefix.length(), false);
			buf.insertNewlineSmart();
			assertTrue(buf.getLine(0).isEmpty(), "Enter on an empty \"" + prefix + "\" should clear it, got <" + buf.getText() + ">");
			assertFalse(buf.getText().contains("- ") || buf.getText().contains("> "), "no prefix should remain for \"" + prefix + "\"");
		}
	}

	// Indent and unindent

	@Test
	void indentAndUnindentSingleLineRoundTrips() {
		MarkdownEditorBuffer buf = new MarkdownEditorBuffer("item\nnext");
		buf.setCaret(0, 2, false);
		String original = buf.getText();

		buf.indentLines(false);
		assertTrue(buf.getLine(0).length() > "item".length(), "line should gain indentation");
		assertEquals("next", buf.getLine(1), "other lines must not change");

		buf.indentLines(true);
		assertEquals(original, buf.getText(), "unindent should undo indent exactly");
	}

	@Test
	void indentAndUnindentMultiLineSelection() {
		MarkdownEditorBuffer buf = new MarkdownEditorBuffer("a\nb\nc");
		buf.setCaret(0, 0, false);
		buf.setCaret(1, 1, true);
		String original = buf.getText();

		buf.indentLines(false);
		String indentedA = buf.getLine(0);
		String indentedB = buf.getLine(1);
		assertTrue(indentedA.endsWith("a") && indentedA.length() > 1, "first selected line should be indented");
		assertTrue(indentedB.endsWith("b") && indentedB.length() > 1, "second selected line should be indented");
		assertEquals("c", buf.getLine(2), "line outside the selection must not change");
		assertEquals(indentedA.length() - 1, indentedB.length() - 1, "both lines should get the same indent");

		buf.indentLines(true);
		assertEquals(original, buf.getText());
	}

	// Wrapping and links

	@Test
	void toggleWrapWrapsWordUnderCaretAndUnwrapsOnSecondCall() {
		MarkdownEditorBuffer buf = new MarkdownEditorBuffer("hello world");
		buf.setCaret(0, 1, false);
		buf.toggleWrap("**");
		assertEquals("**hello** world", buf.getText());

		buf.setCaret(0, 2, false);
		buf.setCaret(0, 7, true);
		assertEquals("hello", buf.getSelectedText());
		buf.toggleWrap("**");
		assertEquals("hello world", buf.getText());
	}

	@Test
	void toggleWrapWrapsSelection() {
		MarkdownEditorBuffer buf = new MarkdownEditorBuffer("one two three");
		buf.setCaret(0, 4, false);
		buf.setCaret(0, 7, true);
		buf.toggleWrap("`");
		assertEquals("one `two` three", buf.getText());
	}

	@Test
	void insertWikiLinkWrapsSelection() {
		MarkdownEditorBuffer buf = new MarkdownEditorBuffer("see Farm");
		buf.setCaret(0, 4, false);
		buf.setCaret(0, 8, true);
		buf.insertWikiLink();
		assertEquals("see [[Farm]]", buf.getText());
	}

	@Test
	void insertWikiLinkWithoutSelectionLeavesCaretInside() {
		MarkdownEditorBuffer buf = new MarkdownEditorBuffer("");
		buf.insertWikiLink();
		assertEquals("[[]]", buf.getText());
		assertEquals(2, buf.getCaretOffset(), "caret should sit between the brackets");

		buf.insertText("Creeper");
		assertEquals("[[Creeper]]", buf.getText());
	}

	// Undo and redo

	@Test
	void undoAndRedoRestoreTextAndCaret() {
		MarkdownEditorBuffer buf = new MarkdownEditorBuffer("abc");
		assertFalse(buf.canUndo());
		assertFalse(buf.canRedo());

		buf.setCaretOffset(3, false);
		buf.insertText("def");
		assertEquals("abcdef", buf.getText());
		assertEquals(6, buf.getCaretOffset());

		buf.setCaretOffset(0, false);
		buf.insertText("Z");
		assertEquals("Zabcdef", buf.getText());
		assertEquals(1, buf.getCaretOffset());

		buf.undo();
		assertEquals("abcdef", buf.getText());
		assertEquals(0, buf.getCaretOffset(), "undo should put the caret back where the edit started");
		assertTrue(buf.canRedo());

		buf.undo();
		assertEquals("abc", buf.getText());
		assertEquals(3, buf.getCaretOffset());
		assertFalse(buf.canUndo());

		// Redo returns to the state it was undone from (the caret was at 0 then)
		buf.redo();
		assertEquals("abcdef", buf.getText());
		assertEquals(0, buf.getCaretOffset());

		buf.redo();
		assertEquals("Zabcdef", buf.getText());
		assertEquals(1, buf.getCaretOffset());
		assertFalse(buf.canRedo());
	}

	@Test
	void newEditDropsRedoHistory() {
		MarkdownEditorBuffer buf = new MarkdownEditorBuffer("abc");
		buf.setCaretOffset(3, false);
		buf.insertText("d");
		buf.undo();
		assertTrue(buf.canRedo());

		buf.insertText("e");
		assertEquals("abce", buf.getText());
		assertFalse(buf.canRedo(), "typing after an undo should clear the redo history");
	}

	// Cached lines

	@Test
	void lineOffsetsFollowEveryKindOfEdit() {
		MarkdownEditorBuffer buf = new MarkdownEditorBuffer("ab\ncd\nef");
		assertEquals(6, buf.getLineStartOffset(2));

		buf.setCaret(0, 2, false);
		buf.insertText("X\nY");
		assertLineCacheMatchesText(buf);
		buf.backspace(false);
		assertLineCacheMatchesText(buf);
		buf.undo();
		assertLineCacheMatchesText(buf);
		buf.redo();
		assertLineCacheMatchesText(buf);
		buf.setText("one\n\nthree\n");
		assertLineCacheMatchesText(buf);
		assertEquals(4, buf.getLineCount());
	}

	private static void assertLineCacheMatchesText(MarkdownEditorBuffer buf) {
		String[] lines = buf.getText().split("\n", -1);
		assertEquals(lines.length, buf.getLineCount());
		int offset = 0;
		for (int i = 0; i < lines.length; i++) {
			assertEquals(lines[i], buf.getLine(i));
			assertEquals(offset, buf.getLineStartOffset(i));
			offset += lines[i].length() + 1;
		}
	}

	// Surrogate pairs

	@Test
	void backspaceAndDeleteRemoveAWholeEmoji() {
		MarkdownEditorBuffer buf = new MarkdownEditorBuffer("a\uD83D\uDE00b");
		buf.setCaretOffset(3, false);
		buf.backspace(false);
		assertEquals("ab", buf.getText());

		buf.setText("a\uD83D\uDE00b");
		buf.setCaretOffset(1, false);
		buf.deleteForward(false);
		assertEquals("ab", buf.getText());
	}

	@Test
	void theCaretNeverStopsInsideAnEmoji() {
		MarkdownEditorBuffer buf = new MarkdownEditorBuffer("a\uD83D\uDE00b");
		buf.setCaretOffset(1, false);
		buf.moveHorizontal(1, false, false);
		assertEquals(3, buf.getCaretOffset());
		buf.moveHorizontal(-1, false, false);
		assertEquals(1, buf.getCaretOffset());
		buf.setCaretOffset(2, false);
		assertNotEquals(2, buf.getCaretOffset());
	}

	// Words and punctuation

	@Test
	void wordMovementGetsPastPunctuation() {
		MarkdownEditorBuffer buf = new MarkdownEditorBuffer("hello. world");
		buf.setCaretOffset(0, false);
		int previous = 0;
		while (previous < 12) {
			buf.moveHorizontal(1, true, false);
			assertTrue(buf.getCaretOffset() > previous, "stuck going right at " + previous);
			previous = buf.getCaretOffset();
		}
		while (previous > 0) {
			buf.moveHorizontal(-1, true, false);
			assertTrue(buf.getCaretOffset() < previous, "stuck going left at " + previous);
			previous = buf.getCaretOffset();
		}
	}

	// Lists, emphasis and code

	@Test
	void enterInFrontOfAListMarkerDoesNotAddAnotherOne() {
		MarkdownEditorBuffer buf = new MarkdownEditorBuffer("- [ ] item");
		buf.setCaret(0, 0, false);
		buf.insertNewlineSmart();
		assertEquals("\n- [ ] item", buf.getText());
	}

	@Test
	void italicOnBoldTextKeepsItBold() {
		MarkdownEditorBuffer buf = new MarkdownEditorBuffer("**bold**");
		buf.setCaretOffset(2, false);
		buf.setCaretOffset(6, true);
		buf.toggleWrap("*");
		assertEquals("***bold***", buf.getText());
		buf.toggleWrap("*");
		assertEquals("**bold**", buf.getText());
	}

	@Test
	void headingSyntaxInsideACodeFenceIsPlainCode() {
		MarkdownEditorBuffer buf = new MarkdownEditorBuffer("```\n# heading\n```\n# real");
		var code = buf.describeLine(1, false);
		assertTrue(code.codeBlock());
		assertEquals("# heading", visible(buf, 1, false));
		var heading = buf.describeLine(3, false);
		assertFalse(heading.codeBlock());
		assertEquals("real", visible(buf, 3, false));
	}

	// Undo grouping

	@Test
	void typingWithoutAPauseIsUndoneInOneStep() {
		MarkdownEditorBuffer buf = new MarkdownEditorBuffer("");
		long[] now = new long[1];
		buf.clock = () -> now[0];

		buf.insertText("a");
		buf.insertText("b");
		now[0] += 2_000_000_000L;
		buf.insertText("c");
		buf.undo();
		assertEquals("ab", buf.getText());
		buf.undo();
		assertEquals("", buf.getText());
		assertFalse(buf.canUndo());
	}
}
