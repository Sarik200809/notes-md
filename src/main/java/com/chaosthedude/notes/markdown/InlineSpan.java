package com.chaosthedude.notes.markdown;

public sealed interface InlineSpan permits
		InlineSpan.Text,
		InlineSpan.Link,
		InlineSpan.WikiLink,
		InlineSpan.Embed,
		InlineSpan.Image,
		InlineSpan.Tag,
		InlineSpan.FootnoteRef,
		InlineSpan.LineBreak {

	int STYLE_NONE = 0;
	int STYLE_BOLD = 1;
	int STYLE_ITALIC = 1 << 1;
	int STYLE_STRIKE = 1 << 2;
	int STYLE_HIGHLIGHT = 1 << 3;
	int STYLE_CODE = 1 << 4;
	int STYLE_MATH = 1 << 5;
	int STYLE_UNDERLINE = 1 << 6;

	record Text(String text, int styleBits) implements InlineSpan {
	}

	record Link(String label, String url, int styleBits) implements InlineSpan {
	}

	record WikiLink(String target, String anchor, String alias, boolean isBlockAnchor) implements InlineSpan {
		public String displayText() {
			if (alias != null && !alias.isEmpty()) {
				return alias;
			}
			if (target != null && !target.isEmpty()) {
				if (anchor != null && !anchor.isEmpty()) {
					return target + " > " + (isBlockAnchor ? "^" + anchor : anchor);
				}
				return target;
			}
			if (anchor != null && !anchor.isEmpty()) {
				return isBlockAnchor ? "^" + anchor : anchor;
			}
			return "";
		}
	}

	record Embed(String target, String anchor, boolean isBlockAnchor, int width, int height) implements InlineSpan {
	}

	record Image(String alt, String url, int width, int height) implements InlineSpan {
	}

	record Tag(String tag) implements InlineSpan {
	}

	record FootnoteRef(String id) implements InlineSpan {
	}

	record LineBreak(boolean hard) implements InlineSpan {
	}

	static String toPlainText(java.util.List<InlineSpan> spans) {
		if (spans == null || spans.isEmpty()) {
			return "";
		}
		StringBuilder sb = new StringBuilder();
		for (InlineSpan span : spans) {
			if (span instanceof Text t) {
				sb.append(t.text());
			} else if (span instanceof Link l) {
				sb.append(l.label());
			} else if (span instanceof WikiLink w) {
				sb.append(w.displayText());
			} else if (span instanceof Embed e) {
				sb.append(e.target());
			} else if (span instanceof Image img) {
				sb.append(img.alt().isEmpty() ? img.url() : img.alt());
			} else if (span instanceof Tag tag) {
				sb.append(tag.tag());
			} else if (span instanceof FootnoteRef fn) {
				sb.append('[').append(fn.id()).append(']');
			} else if (span instanceof LineBreak) {
				sb.append(' ');
			}
		}
		return sb.toString();
	}

}
