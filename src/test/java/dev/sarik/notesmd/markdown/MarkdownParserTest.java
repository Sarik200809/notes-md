package dev.sarik.notesmd.markdown;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class MarkdownParserTest {

	@Test
	void parsesFrontmatterAndTinyYaml() {
		String md = """
				---
				title: "Base Coordinates"
				tags: [minecraft, survival]
				items:
				  - iron
				  - diamond
				---
				# Main Title
				""";
		ParsedDocument doc = MarkdownParser.parse(md);
		assertFalse(doc.isPlainTextFallback());
		assertEquals(2, doc.blocks().size());
		MdBlock.Frontmatter fm = assertInstanceOf(MdBlock.Frontmatter.class, doc.blocks().get(0));
		assertEquals("Base Coordinates", fm.entries().get("title"));
		assertEquals("minecraft, survival", fm.entries().get("tags"));
		assertEquals("iron, diamond", fm.entries().get("items"));
		MdBlock.Heading h = assertInstanceOf(MdBlock.Heading.class, doc.blocks().get(1));
		assertEquals(1, h.level());
		assertEquals("Main Title", h.plainText());
		assertEquals("main-title", h.anchorSlug());
	}

	@Test
	void parsesAtxAndSetextHeadingsAndUniqueSlugs() {
		String md = """
				# Heading One
				## Heading Two ###
				Setext H1
				=========
				Setext H2
				---------
				# Heading One ^my-block
				""";
		ParsedDocument doc = MarkdownParser.parse(md);
		assertEquals(5, doc.blocks().size());
		MdBlock.Heading h1 = assertInstanceOf(MdBlock.Heading.class, doc.blocks().get(0));
		MdBlock.Heading h2 = assertInstanceOf(MdBlock.Heading.class, doc.blocks().get(1));
		MdBlock.Heading sh1 = assertInstanceOf(MdBlock.Heading.class, doc.blocks().get(2));
		MdBlock.Heading sh2 = assertInstanceOf(MdBlock.Heading.class, doc.blocks().get(3));
		MdBlock.Heading dup = assertInstanceOf(MdBlock.Heading.class, doc.blocks().get(4));

		assertEquals(1, h1.level());
		assertEquals("heading-one", h1.anchorSlug());
		assertEquals(2, h2.level());
		assertEquals("Heading Two", h2.plainText());
		assertEquals(1, sh1.level());
		assertEquals("Setext H1", sh1.plainText());
		assertEquals(2, sh2.level());
		assertEquals("Setext H2", sh2.plainText());
		assertEquals("heading-one-1", dup.anchorSlug());
		assertEquals("my-block", dup.blockId());
	}

	@Test
	void stripsObsidianCommentsInlineAndMultiline() {
		String md = """
				Visible %%hidden inline%% text.

				%%
				multi-line
				secret comment
				%%

				After comment.
				""";
		ParsedDocument doc = MarkdownParser.parse(md);
		assertEquals(2, doc.blocks().size());
		MdBlock.Paragraph p1 = assertInstanceOf(MdBlock.Paragraph.class, doc.blocks().get(0));
		assertEquals("Visible  text.", InlineSpan.toPlainText(p1.inlines()));
		MdBlock.Paragraph p2 = assertInstanceOf(MdBlock.Paragraph.class, doc.blocks().get(1));
		assertEquals("After comment.", InlineSpan.toPlainText(p2.inlines()));
	}

	@Test
	void parsesCodeBlocksAndMermaid() {
		String md = """
				```java
				System.out.println("hi");
				```

				```mermaid
				flowchart TD
				  A --> B
				```

				    indented code
				    line 2
				""";
		ParsedDocument doc = MarkdownParser.parse(md);
		assertEquals(3, doc.blocks().size());
		MdBlock.CodeBlock javaBlock = assertInstanceOf(MdBlock.CodeBlock.class, doc.blocks().get(0));
		assertEquals("java", javaBlock.language());
		assertFalse(javaBlock.isMermaid());
		assertEquals("System.out.println(\"hi\");", javaBlock.code());

		MdBlock.CodeBlock mermaid = assertInstanceOf(MdBlock.CodeBlock.class, doc.blocks().get(1));
		assertTrue(mermaid.isMermaid());

		MdBlock.CodeBlock indented = assertInstanceOf(MdBlock.CodeBlock.class, doc.blocks().get(2));
		assertEquals("indented code\nline 2", indented.code());
	}

	@Test
	void parsesMathAndLatexUnicode() {
		assertEquals("α + β = γ", LatexUnicode.convert("\\alpha + \\beta = \\gamma"));
		assertEquals("x² + y₁ = √(a+b)", LatexUnicode.convert("x^2 + y_1 = \\sqrt{a+b}"));
		assertEquals("(a+b)/c ∈ ℝ", LatexUnicode.convert("\\frac{a+b}{c} \\in \\mathbb{R}"));

		String md = """
				Inline $E = mc^2$ and currency $5 and $10 stay plain.

				$$
				\\sum_{i=1}^n i = \\frac{n(n+1)}{2}
				$$
				""";
		ParsedDocument doc = MarkdownParser.parse(md);
		assertEquals(2, doc.blocks().size());
		MdBlock.Paragraph p = assertInstanceOf(MdBlock.Paragraph.class, doc.blocks().get(0));
		boolean hasMath = p.inlines().stream().anyMatch(s -> s instanceof InlineSpan.Text t
				&& (t.styleBits() & InlineSpan.STYLE_MATH) != 0 && t.text().contains("mc²"));
		assertTrue(hasMath);
		assertTrue(InlineSpan.toPlainText(p.inlines()).contains("$5 and $10"));

		MdBlock.MathBlock mb = assertInstanceOf(MdBlock.MathBlock.class, doc.blocks().get(1));
		assertTrue(mb.unicode().contains("∑"));
		assertTrue(mb.unicode().contains("ⁿ"));
	}

	@Test
	void parsesTablesWithAlignments() {
		String md = """
				| Left | Center | Right |
				| :--- | :---: | ---: |
				| a | b \\| c | 10 |
				| x | y | 20 |
				""";
		ParsedDocument doc = MarkdownParser.parse(md);
		assertEquals(1, doc.blocks().size());
		MdBlock.Table t = assertInstanceOf(MdBlock.Table.class, doc.blocks().get(0));
		assertEquals(3, t.headers().size());
		assertEquals(List.of(MdBlock.Alignment.LEFT, MdBlock.Alignment.CENTER, MdBlock.Alignment.RIGHT), t.alignments());
		assertEquals(2, t.rows().size());
		assertEquals("b | c", InlineSpan.toPlainText(t.rows().get(0).get(1)));
	}

	@Test
	void parsesTasksCalloutsDetailsFootnotesAndReferences() {
		String md = """
				- [ ] Todo item
				- [x] Done item
				- [/] In progress
				- [-] Cancelled
				- [>] Forwarded

				> [!warning]- Careful Now
				> Don't dig straight down.

				<details open>
				<summary>Coords</summary>
				X: 100, Z: -200
				</details>

				See [Fabric][fab] and footnote[^1].

				[fab]: https://fabricmc.net
				[^1]: Footnote explanation text.
				""";
		ParsedDocument doc = MarkdownParser.parse(md);

		MdBlock.ListBlock list = assertInstanceOf(MdBlock.ListBlock.class, doc.blocks().get(0));
		assertEquals(5, list.items().size());
		assertEquals(' ', list.items().get(0).taskState());
		assertEquals(0, list.items().get(0).sourceLineIndex());
		assertEquals('x', list.items().get(1).taskState());
		assertEquals(1, list.items().get(1).sourceLineIndex());
		assertEquals('/', list.items().get(2).taskState());
		assertEquals('-', list.items().get(3).taskState());
		assertEquals('>', list.items().get(4).taskState());

		MdBlock.Callout co = assertInstanceOf(MdBlock.Callout.class, doc.blocks().get(1));
		assertEquals("warning", co.canonicalType());
		assertEquals("Careful Now", co.title());
		assertEquals(-1, co.foldMode());
		assertEquals(1, co.children().size());

		MdBlock.Details det = assertInstanceOf(MdBlock.Details.class, doc.blocks().get(2));
		assertTrue(det.openByDefault());
		assertEquals("Coords", det.summary());
		assertEquals(1, det.children().size());

		MdBlock.Paragraph p = assertInstanceOf(MdBlock.Paragraph.class, doc.blocks().get(3));
		assertTrue(p.inlines().stream().anyMatch(s -> s instanceof InlineSpan.Link l && l.url().equals("https://fabricmc.net")));
		assertTrue(p.inlines().stream().anyMatch(s -> s instanceof InlineSpan.FootnoteRef fn && fn.id().equals("1")));
		assertEquals("Footnote explanation text.", doc.footnotes().get("1"));
	}

	@Test
	void parsesInlineConstructsWikilinksEmbedsTagsAndEntities() {
		List<InlineSpan> spans = InlineScanner.scan(
				"**bold** *em* foo_bar_baz ~~del~~ ==mark== `code` [[Base#Storage|My Base]] [[Page#^blk1]] #mc/farms #123 &mdash; <b>html</b> <unknown>kept</unknown> https://example.com/a",
				Map.of());

		assertTrue(spans.stream().anyMatch(s -> s instanceof InlineSpan.Text t && t.text().equals("bold") && (t.styleBits() & InlineSpan.STYLE_BOLD) != 0));
		assertTrue(spans.stream().anyMatch(s -> s instanceof InlineSpan.Text t && t.text().contains("foo_bar_baz") && t.styleBits() == InlineSpan.STYLE_NONE));
		assertTrue(spans.stream().anyMatch(s -> s instanceof InlineSpan.Text t && t.text().equals("del") && (t.styleBits() & InlineSpan.STYLE_STRIKE) != 0));
		assertTrue(spans.stream().anyMatch(s -> s instanceof InlineSpan.Text t && t.text().equals("mark") && (t.styleBits() & InlineSpan.STYLE_HIGHLIGHT) != 0));
		assertTrue(spans.stream().anyMatch(s -> s instanceof InlineSpan.Text t && t.text().equals("code") && (t.styleBits() & InlineSpan.STYLE_CODE) != 0));
		assertTrue(spans.stream().anyMatch(s -> s instanceof InlineSpan.WikiLink w
				&& w.target().equals("Base") && w.anchor().equals("Storage") && w.alias().equals("My Base") && !w.isBlockAnchor()));
		assertTrue(spans.stream().anyMatch(s -> s instanceof InlineSpan.WikiLink w
				&& w.target().equals("Page") && w.anchor().equals("blk1") && w.isBlockAnchor()));
		assertTrue(spans.stream().anyMatch(s -> s instanceof InlineSpan.Tag tg && tg.tag().equals("#mc/farms")));
		assertFalse(spans.stream().anyMatch(s -> s instanceof InlineSpan.Tag tg && tg.tag().equals("#123")));
		assertTrue(InlineSpan.toPlainText(spans).contains("—"));
		assertTrue(InlineSpan.toPlainText(spans).contains("kept"));
		assertFalse(InlineSpan.toPlainText(spans).contains("<unknown>"));
		assertTrue(spans.stream().anyMatch(s -> s instanceof InlineSpan.Link l && l.url().equals("https://example.com/a")));

		ParsedDocument embDoc = MarkdownParser.parse("![[map.png|200x120]]\n\n![Nether Hub|180](hub.jpg)");
		assertEquals(2, embDoc.blocks().size());
		MdBlock.EmbedBlock e1 = assertInstanceOf(MdBlock.EmbedBlock.class, embDoc.blocks().get(0));
		assertEquals("map.png", e1.target());
		assertEquals(200, e1.width());
		assertEquals(120, e1.height());
		MdBlock.EmbedBlock e2 = assertInstanceOf(MdBlock.EmbedBlock.class, embDoc.blocks().get(1));
		assertTrue(e2.isMarkdownImage());
		assertEquals("Nether Hub", e2.alt());
		assertEquals("hub.jpg", e2.target());
		assertEquals(180, e2.width());
	}

	@Test
	void fallsBackToPlainTextOver256KB() {
		String huge = "a".repeat(MarkdownParser.MAX_PARSE_BYTES + 10);
		ParsedDocument doc = MarkdownParser.parse(huge);
		assertTrue(doc.isPlainTextFallback());
		assertEquals(huge, doc.plainFallbackText());
	}

	@Test
	void parsesTabIndentedNestedTaskLists() {
		String md = "- [ ] Parent\n\t- [x] Child\n\t\t- [ ] Grandchild\n\t- [ ] Sibling\n";
		ParsedDocument doc = MarkdownParser.parse(md);
		assertEquals(1, doc.blocks().size());
		MdBlock.ListBlock top = assertInstanceOf(MdBlock.ListBlock.class, doc.blocks().get(0));
		assertEquals(1, top.items().size());
		MdBlock.ListItem parent = top.items().get(0);
		assertEquals(List.of(new InlineSpan.Text("Parent", 0)), parent.inlines());
		MdBlock.ListBlock kids = assertInstanceOf(MdBlock.ListBlock.class, parent.children().get(0));
		assertEquals(2, kids.items().size());
		MdBlock.ListItem child = kids.items().get(0);
		assertEquals('x', child.taskState());
		assertEquals(1, child.sourceLineIndex());
		MdBlock.ListBlock grand = assertInstanceOf(MdBlock.ListBlock.class, child.children().get(0));
		assertEquals(2, grand.items().get(0).sourceLineIndex());
		assertEquals(3, kids.items().get(1).sourceLineIndex());
	}

	// Regression tests

	/** Two trailing spaces end a line with a real line break, the way Obsidian and GitHub do. */
	@Test
	void twoSpacesAtTheEndOfALineMakeAHardBreak() {
		ParsedDocument doc = MarkdownParser.parse("first line  \nsecond line\nthird line");
		assertEquals(1, doc.blocks().size());
		MdBlock.Paragraph p = assertInstanceOf(MdBlock.Paragraph.class, doc.blocks().get(0));
		assertTrue(p.inlines().stream().anyMatch(s -> s instanceof InlineSpan.LineBreak lb && lb.hard()),
				"two trailing spaces should make a hard line break");
		String plain = InlineSpan.toPlainText(p.inlines());
		assertTrue(plain.contains("first line") && plain.contains("second line") && plain.contains("third line"), plain);
	}

	/** Checkbox positions must point at the real source line, even inside a collapsible block. */
	@Test
	void taskCheckboxesInsideDetailsKeepTheirSourceLine() {
		String md = "<details>\n<summary>Build list</summary>\n\n- [ ] Furnace\n- [x] Chest\n</details>\n";
		ParsedDocument doc = MarkdownParser.parse(md);
		MdBlock.Details det = assertInstanceOf(MdBlock.Details.class, doc.blocks().get(0));
		MdBlock.ListBlock list = assertInstanceOf(MdBlock.ListBlock.class, det.children().get(0));
		assertEquals(' ', list.items().get(0).taskState());
		assertEquals(3, list.items().get(0).sourceLineIndex());
		assertEquals('x', list.items().get(1).taskState());
		assertEquals(4, list.items().get(1).sourceLineIndex());
	}

	@Test
	void taskCheckboxesInNestedContinuationListsKeepTheirSourceLine() {
		String md = "- [ ] Parent\n  continued text\n  - [x] Child\n    - [ ] Grandchild\n";
		ParsedDocument doc = MarkdownParser.parse(md);
		MdBlock.ListBlock top = assertInstanceOf(MdBlock.ListBlock.class, doc.blocks().get(0));
		MdBlock.ListItem parent = top.items().get(0);
		MdBlock.ListBlock kids = assertInstanceOf(MdBlock.ListBlock.class, parent.children().get(0));
		MdBlock.ListItem child = kids.items().get(0);
		assertEquals('x', child.taskState());
		assertEquals(2, child.sourceLineIndex());
		MdBlock.ListBlock grand = assertInstanceOf(MdBlock.ListBlock.class, child.children().get(0));
		assertEquals(3, grand.items().get(0).sourceLineIndex());
	}

	/** "Vec<u8>" and "a <b && c> d" are text, not HTML, so they must survive; real unknown tags still get stripped. */
	@Test
	void genericsAndComparisonsSurviveWhileUnknownTagsAreStripped() {
		List<InlineSpan> spans = InlineScanner.scan("Vec<u8> and List<String> and a <b && c> d, plus <unknown>kept</unknown>", Map.of());
		String plain = InlineSpan.toPlainText(spans);
		assertTrue(plain.contains("Vec<u8>"), plain);
		assertTrue(plain.contains("List<String>"), plain);
		assertTrue(plain.contains("a <b && c> d"), plain);
		assertTrue(plain.contains("kept"), plain);
		assertFalse(plain.contains("<unknown>"), plain);
	}

	@Test
	void boldInsideItalicKeepsBothStyles() {
		List<InlineSpan> spans = InlineScanner.scan("*a **b** c*", Map.of());
		assertTrue(spans.stream().anyMatch(s -> s instanceof InlineSpan.Text t && t.text().equals("b")
				&& (t.styleBits() & InlineSpan.STYLE_BOLD) != 0 && (t.styleBits() & InlineSpan.STYLE_ITALIC) != 0),
				"the word inside ** ** should be bold and italic");
		assertTrue(spans.stream().anyMatch(s -> s instanceof InlineSpan.Text t && t.text().equals("a ")
				&& (t.styleBits() & InlineSpan.STYLE_ITALIC) != 0 && (t.styleBits() & InlineSpan.STYLE_BOLD) == 0),
				"the italic text before the bold word should not be bold");
		assertEquals("a b c", InlineSpan.toPlainText(spans));
	}

	/** Hostile input must degrade gracefully instead of throwing StackOverflowError on the render thread. */
	@Test
	void deeplyNestedInputDoesNotOverflowTheStack() {
		String quotes = "> ".repeat(2000) + "deep";
		assertDoesNotThrow(() -> MarkdownParser.parse(quotes));

		StringBuilder lists = new StringBuilder();
		for (int i = 0; i < 200; i++) {
			lists.append("  ".repeat(i)).append("- item ").append(i).append('\n');
		}
		assertDoesNotThrow(() -> MarkdownParser.parse(lists.toString()));

		assertDoesNotThrow(() -> InlineScanner.scan("*".repeat(2000) + "x" + "*".repeat(2000), Map.of()));
	}

	@Test
	void latexQuadKeepsTheSpaceBetweenWords() {
		String out = LatexUnicode.convert("a \\quad b");
		assertTrue(out.matches("(?U)a[\\s\\u2002\\u2003]+b"), "got <" + out + ">");
		assertTrue(out.contains("\u2003"), "expected wide em-space for \\quad, got <" + out + ">");
	}

	@Test
	void fencedCodeBlockWithBlankLineInsideListDoesNotSwallowLaterBlocks() {
		String md = """
				- First item
				  ```java
				  int a = 1;

				  int b = 2;
				  ```

				## After List

				Normal paragraph.
				""";
		ParsedDocument doc = MarkdownParser.parse(md);
		assertEquals(3, doc.blocks().size());
		MdBlock.ListBlock list = assertInstanceOf(MdBlock.ListBlock.class, doc.blocks().get(0));
		assertEquals(1, list.items().size());
		MdBlock.CodeBlock code = assertInstanceOf(MdBlock.CodeBlock.class, list.items().get(0).children().get(0));
		assertEquals("java", code.language());
		assertEquals("int a = 1;\n\nint b = 2;", code.code());
		MdBlock.Heading heading = assertInstanceOf(MdBlock.Heading.class, doc.blocks().get(1));
		assertEquals("After List", heading.plainText());
		MdBlock.Paragraph para = assertInstanceOf(MdBlock.Paragraph.class, doc.blocks().get(2));
		assertEquals("Normal paragraph.", InlineSpan.toPlainText(para.inlines()));
	}

	@Test
	void detailsPreservesInlineBodyAfterSummaryAndHandlesNesting() {
		String single = "<details><summary>Title</summary>Inline body</details>";
		ParsedDocument singleDoc = MarkdownParser.parse(single);
		assertEquals(1, singleDoc.blocks().size());
		MdBlock.Details sd = assertInstanceOf(MdBlock.Details.class, singleDoc.blocks().get(0));
		assertEquals("Title", sd.summary());
		assertEquals(1, sd.children().size());
		MdBlock.Paragraph sp = assertInstanceOf(MdBlock.Paragraph.class, sd.children().get(0));
		assertEquals("Inline body", InlineSpan.toPlainText(sp.inlines()));

		String nested = """
				<details>
				<summary>Outer</summary>
				<details>
				<summary>Inner</summary>
				Inner body
				</details>
				Outer tail
				</details>
				""";
		ParsedDocument nestedDoc = MarkdownParser.parse(nested);
		assertEquals(1, nestedDoc.blocks().size());
		MdBlock.Details outer = assertInstanceOf(MdBlock.Details.class, nestedDoc.blocks().get(0));
		assertEquals("Outer", outer.summary());
		assertEquals(2, outer.children().size());
		MdBlock.Details inner = assertInstanceOf(MdBlock.Details.class, outer.children().get(0));
		assertEquals("Inner", inner.summary());
		assertEquals("Inner body", InlineSpan.toPlainText(assertInstanceOf(MdBlock.Paragraph.class, inner.children().get(0)).inlines()));
		assertEquals("Outer tail", InlineSpan.toPlainText(assertInstanceOf(MdBlock.Paragraph.class, outer.children().get(1)).inlines()));
	}

	@Test
	void longUnpunctuatedRunAfterAngleBracketDoesNotOverflowStack() {
		String withoutClose = "<word" + " a".repeat(2500);
		assertDoesNotThrow(() -> MarkdownParser.parse(withoutClose));
		assertDoesNotThrow(() -> InlineScanner.scan(withoutClose, Map.of()));

		String withClose = withoutClose + ">";
		assertDoesNotThrow(() -> MarkdownParser.parse(withClose));
		assertDoesNotThrow(() -> InlineScanner.scan(withClose, Map.of()));
	}

	@Test
	void manyUnclosedEmphasisMarkersParseQuickly() {
		String input = "*a ".repeat(20_000);
		long start = System.nanoTime();
		List<InlineSpan> spans = InlineScanner.scan(input, Map.of());
		long elapsedMs = (System.nanoTime() - start) / 1_000_000L;
		assertEquals(input, InlineSpan.toPlainText(spans));
		assertTrue(elapsedMs < 2000L, "unclosed markers took too long: " + elapsedMs + " ms");
	}

}
