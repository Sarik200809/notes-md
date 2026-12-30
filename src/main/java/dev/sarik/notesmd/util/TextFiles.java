package dev.sarik.notesmd.util;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

/**
 * Minecraft-free reading of note files. Notes are written as UTF-8, but files made by older
 * programs may use another encoding, and those must be shown rather than treated as unreadable.
 */
public final class TextFiles {

	private static final int MAX_UTF8_CHAR_BYTES = 4;

	/** Decoded text along with the detected source charset and BOM state for lossless re-encoding. */
	public record Decoded(String text, Charset charset, boolean hasBom) {
	}

	private TextFiles() {
	}

	public static String read(Path path) throws IOException {
		return decode(Files.readAllBytes(path));
	}

	/** Reads a file and remembers its original charset and BOM so targeted edits can preserve them. */
	public static Decoded readWithMeta(Path path) throws IOException {
		return decodeWithMeta(Files.readAllBytes(path));
	}

	/** Decodes a whole file: UTF-16 with a byte order mark, then UTF-8, then the Windows/Latin-1 encodings. */
	public static String decode(byte[] bytes) {
		return decode(bytes, false);
	}

	/** Decodes the first bytes of a longer file, which may stop in the middle of a character. */
	public static String decodeStart(byte[] bytes) {
		return decode(bytes, true);
	}

	public static Decoded decodeWithMeta(byte[] bytes) {
		if (bytes == null || bytes.length == 0) {
			return new Decoded("", StandardCharsets.UTF_8, false);
		}
		if (bytes.length >= 2 && bytes[0] == (byte) 0xFE && bytes[1] == (byte) 0xFF) {
			String text = new String(bytes, 2, bytes.length - 2, StandardCharsets.UTF_16BE);
			return new Decoded(text, StandardCharsets.UTF_16BE, true);
		}
		if (bytes.length >= 2 && bytes[0] == (byte) 0xFF && bytes[1] == (byte) 0xFE) {
			String text = new String(bytes, 2, bytes.length - 2, StandardCharsets.UTF_16LE);
			return new Decoded(text, StandardCharsets.UTF_16LE, true);
		}
		if (bytes.length >= 3
				&& bytes[0] == (byte) 0xEF && bytes[1] == (byte) 0xBB && bytes[2] == (byte) 0xBF) {
			String utf8 = decodeStrict(Arrays.copyOfRange(bytes, 3, bytes.length), StandardCharsets.UTF_8, false);
			if (utf8 != null) {
				return new Decoded(utf8, StandardCharsets.UTF_8, true);
			}
		}
		String utf8 = decodeStrict(bytes, StandardCharsets.UTF_8, false);
		if (utf8 != null) {
			return new Decoded(utf8, StandardCharsets.UTF_8, false);
		}
		if (Charset.isSupported("windows-1252")) {
			Charset cp1252 = Charset.forName("windows-1252");
			String windows = decodeStrict(bytes, cp1252, false);
			if (windows != null) {
				return new Decoded(windows, cp1252, false);
			}
		}
		return new Decoded(new String(bytes, StandardCharsets.ISO_8859_1), StandardCharsets.ISO_8859_1, false);
	}

	/** Encodes text back to bytes using the specified charset and BOM, falling back to UTF-8 if needed. */
	public static byte[] encode(String text, Charset charset, boolean hasBom) {
		String safeText = text != null ? text : "";
		Charset target = charset != null ? charset : StandardCharsets.UTF_8;
		if (!target.newEncoder().canEncode(safeText)) {
			target = StandardCharsets.UTF_8;
		}
		ByteArrayOutputStream out = new ByteArrayOutputStream(safeText.length() + 4);
		if (hasBom) {
			if (StandardCharsets.UTF_8.equals(target)) {
				out.write(0xEF);
				out.write(0xBB);
				out.write(0xBF);
			} else if (StandardCharsets.UTF_16BE.equals(target)) {
				out.write(0xFE);
				out.write(0xFF);
			} else if (StandardCharsets.UTF_16LE.equals(target)) {
				out.write(0xFF);
				out.write(0xFE);
			}
		}
		byte[] body = safeText.getBytes(target);
		out.write(body, 0, body.length);
		return out.toByteArray();
	}

	private static String decode(byte[] bytes, boolean mayBeCutOff) {
		if (bytes == null || bytes.length == 0) {
			return "";
		}
		if (hasUtf16Mark(bytes)) {
			int len = bytes.length;
			if (mayBeCutOff && (len - 2) % 2 != 0) {
				len--;
			}
			boolean be = bytes[0] == (byte) 0xFE && bytes[1] == (byte) 0xFF;
			return new String(bytes, 2, len - 2, be ? StandardCharsets.UTF_16BE : StandardCharsets.UTF_16LE);
		}
		byte[] effective = bytes;
		if (bytes.length >= 3
				&& bytes[0] == (byte) 0xEF && bytes[1] == (byte) 0xBB && bytes[2] == (byte) 0xBF) {
			effective = Arrays.copyOfRange(bytes, 3, bytes.length);
		}
		String utf8 = decodeStrict(effective, StandardCharsets.UTF_8, mayBeCutOff);
		if (utf8 != null) {
			return stripLeadingBom(utf8);
		}
		String windows = Charset.isSupported("windows-1252") ? decodeStrict(effective, Charset.forName("windows-1252"), false) : null;
		// Latin-1 maps every byte to a character, so nothing is ever lost here
		String fallback = windows != null ? windows : new String(effective, StandardCharsets.ISO_8859_1);
		return stripLeadingBom(fallback);
	}

	private static String stripLeadingBom(String text) {
		return text != null && text.startsWith("\uFEFF") ? text.substring(1) : text;
	}

	private static boolean hasUtf16Mark(byte[] bytes) {
		return bytes.length >= 2
				&& ((bytes[0] == (byte) 0xFE && bytes[1] == (byte) 0xFF) || (bytes[0] == (byte) 0xFF && bytes[1] == (byte) 0xFE));
	}

	private static String decodeStrict(byte[] bytes, Charset charset, boolean mayBeCutOff) {
		CharsetDecoder decoder = charset.newDecoder()
				.onMalformedInput(CodingErrorAction.REPORT)
				.onUnmappableCharacter(CodingErrorAction.REPORT);
		int minLength = mayBeCutOff ? Math.max(0, bytes.length - (MAX_UTF8_CHAR_BYTES - 1)) : bytes.length;
		for (int length = bytes.length; length >= minLength; length--) {
			try {
				CharBuffer decoded = decoder.reset().decode(ByteBuffer.wrap(length == bytes.length ? bytes : Arrays.copyOf(bytes, length)));
				return decoded.toString();
			} catch (CharacterCodingException e) {
				// Try again without the last byte, or give up on this charset
			}
		}
		return null;
	}

}
