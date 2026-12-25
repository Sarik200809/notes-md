package com.chaosthedude.notes.markdown;

import java.util.List;
import java.util.Map;

public sealed interface MdBlock permits
		MdBlock.Frontmatter,
		MdBlock.Heading,
		MdBlock.Paragraph,
		MdBlock.CodeBlock,
		MdBlock.MathBlock,
		MdBlock.HorizontalRule,
		MdBlock.BlockQuote,
		MdBlock.Callout,
		MdBlock.ListBlock,
		MdBlock.Table,
		MdBlock.Details,
		MdBlock.FootnoteDef,
		MdBlock.EmbedBlock {

	enum Alignment {
		LEFT,
		CENTER,
		RIGHT
	}

	record Frontmatter(Map<String, String> entries, String rawYaml, int foldId) implements MdBlock {
	}

	record Heading(int level, List<InlineSpan> inlines, String plainText, String anchorSlug, String blockId) implements MdBlock {
	}

	record Paragraph(List<InlineSpan> inlines, String blockId) implements MdBlock {
	}

	record CodeBlock(String language, String code, boolean isMermaid, String blockId) implements MdBlock {
	}

	record MathBlock(String latex, String unicode, String blockId) implements MdBlock {
	}

	record HorizontalRule() implements MdBlock {
	}

	record BlockQuote(List<MdBlock> children, String blockId) implements MdBlock {
	}

	/**
	 * Obsidian callout: {@code > [!type] Title} with optional fold marker (+ open, - collapsed).
	 * foldMode: 0 = not foldable, +1 = foldable (default expanded), -1 = foldable (default collapsed).
	 */
	record Callout(String type, String canonicalType, String title, List<InlineSpan> titleInlines,
			int foldMode, List<MdBlock> children, int foldId, String blockId) implements MdBlock {
	}

	record ListItem(boolean isTask, char taskState, int sourceLineIndex, List<InlineSpan> inlines,
			List<MdBlock> children, String blockId) {
	}

	record ListBlock(boolean ordered, int startNumber, List<ListItem> items) implements MdBlock {
	}

	record Table(List<List<InlineSpan>> headers, List<Alignment> alignments,
			List<List<List<InlineSpan>>> rows, String blockId) implements MdBlock {
	}

	record Details(String summary, List<InlineSpan> summaryInlines, boolean openByDefault,
			List<MdBlock> children, int foldId) implements MdBlock {
	}

	record FootnoteDef(String id, List<InlineSpan> inlines) implements MdBlock {
	}

	record EmbedBlock(String target, String alt, String anchor, boolean isBlockAnchor,
			boolean isMarkdownImage, int width, int height, String blockId) implements MdBlock {
	}

}
