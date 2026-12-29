package com.chaosthedude.notes.util;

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

	private TextFiles() {
	}

	public static String read(Path path) throws IOException {
		return decode(Files.readAllBytes(path));
	}

	/** Decodes a whole file: UTF-16 with a byte order mark, then UTF-8, then the Windows/Latin-1 encodings. */
	public static String decode(byte[] bytes) {
		return decode(bytes, false);
	}

	/** Decodes the first bytes of a longer file, which may stop in the middle of a character. */
	public static String decodeStart(byte[] bytes) {
		return decode(bytes, true);
	}

	private static String decode(byte[] bytes, boolean mayBeCutOff) {
		if (hasUtf16Mark(bytes)) {
			return new String(bytes, StandardCharsets.UTF_16);
		}
		String utf8 = decodeStrict(bytes, StandardCharsets.UTF_8, mayBeCutOff);
		if (utf8 != null) {
			return utf8;
		}
		String windows = Charset.isSupported("windows-1252") ? decodeStrict(bytes, Charset.forName("windows-1252"), false) : null;
		// Latin-1 maps every byte to a character, so nothing is ever lost here
		return windows != null ? windows : new String(bytes, StandardCharsets.ISO_8859_1);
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
