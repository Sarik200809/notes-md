package com.chaosthedude.notes.markdown;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Width-independent parsed representation of a Markdown note.
 * Cached per contentVersion on Note so resizing or folding never re-parses.
 */
public class ParsedDocument {

	private final List<MdBlock> blocks;
	private final Map<String, String> referenceLinks;
	private final Map<String, String> footnotes;
	private final boolean plainTextFallback;
	private final String plainFallbackText;
	private final int foldCount;

	public ParsedDocument(
			List<MdBlock> blocks,
			Map<String, String> referenceLinks,
			Map<String, String> footnotes,
			boolean plainTextFallback,
			String plainFallbackText,
			int foldCount) {
		this.blocks = Collections.unmodifiableList(blocks);
		this.referenceLinks = Collections.unmodifiableMap(referenceLinks);
		this.footnotes = Collections.unmodifiableMap(footnotes);
		this.plainTextFallback = plainTextFallback;
		this.plainFallbackText = plainFallbackText;
		this.foldCount = foldCount;
	}

	public List<MdBlock> blocks() {
		return blocks;
	}

	public Map<String, String> referenceLinks() {
		return referenceLinks;
	}

	public Map<String, String> footnotes() {
		return footnotes;
	}

	public boolean isPlainTextFallback() {
		return plainTextFallback;
	}

	public String plainFallbackText() {
		return plainFallbackText;
	}

	public int foldCount() {
		return foldCount;
	}

}
