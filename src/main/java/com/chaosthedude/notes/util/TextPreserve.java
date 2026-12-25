package com.chaosthedude.notes.util;

/**
 * Minecraft-free helpers for round-tripping a note's text through the plain-text
 * editor field without silently rewriting its line endings or tabs on save.
 */
public final class TextPreserve {

	public static final char[] FILTER_CHARS = new char[] { '\r', '\f' };

	private TextPreserve() {
	}

	/** True when the text uses Windows-style CRLF line endings. */
	public static boolean usesCrlf(String text) {
		return text != null && text.contains("\r\n");
	}

	/** Converts every bare LF into CRLF, leaving existing CRLF pairs alone. */
	public static String toCrlf(String text) {
		if (text == null) {
			return "";
		}
		return text.replace("\r\n", "\n").replace("\n", "\r\n");
	}

	/**
	 * The display filter applied by the editor field: tabs become four spaces,
	 * CR and form-feed are stripped. Lives here so the save-time comparison is
	 * unit-testable without Minecraft classes.
	 */
	public static String filter(String text) {
		if (text == null) {
			return "";
		}
		String filtered = text.replace("\t", "    ");
		for (char c : FILTER_CHARS) {
			filtered = filtered.replace(String.valueOf(c), "");
		}
		return filtered;
	}

	/** True when the editor buffer differs from the original only by display filtering. */
	public static boolean isUnchangedAfterFilter(String originalRaw, String editorText) {
		return filter(originalRaw).equals(editorText == null ? "" : editorText);
	}

	/**
	 * Re-applies an editor buffer to a note's raw text.
	 * An unchanged body keeps the original raw text byte-for-byte (CRLF and tabs intact).
	 * An edited body gets CRLF restored when the original used it; tabs stay converted
	 * to spaces because the text field cannot render tabs.
	 */
	public static String applyEditorText(String originalRaw, String editorText) {
		String original = originalRaw != null ? originalRaw : "";
		String edited = editorText != null ? editorText : "";
		if (isUnchangedAfterFilter(original, edited)) {
			return original;
		}
		return usesCrlf(original) ? toCrlf(edited) : edited;
	}

}
