package com.chaosthedude.notes.util;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import org.junit.jupiter.api.Test;

class TextFilesTest {

	private static final String TEXT = "Caf\u00e9 \u00a35 \u4f60\u597d \ud83d\ude00";

	@Test
	void readsUtf8Unchanged() {
		assertEquals(TEXT, TextFiles.decode(TEXT.getBytes(StandardCharsets.UTF_8)));
		assertEquals("", TextFiles.decode(new byte[0]));
	}

	@Test
	void readsUtf16WithByteOrderMark() {
		assertEquals(TEXT, TextFiles.decode(("\ufeff" + TEXT).getBytes(StandardCharsets.UTF_16LE)));
		assertEquals(TEXT, TextFiles.decode(("\ufeff" + TEXT).getBytes(StandardCharsets.UTF_16BE)));
	}

	@Test
	void readsWindowsText() {
		// 0x93 and 0x94 are curly quotes in windows-1252
		assertEquals("\u201ccaf\u00e9\u201d", TextFiles.decode(new byte[] { (byte) 0x93, 'c', 'a', 'f', (byte) 0xE9, (byte) 0x94 }));
	}

	@Test
	void neverLosesBytesOfUnknownText() {
		byte[] everyByte = new byte[256];
		for (int i = 0; i < everyByte.length; i++) {
			everyByte[i] = (byte) i;
		}
		assertArrayEquals(everyByte, TextFiles.decode(everyByte).getBytes(StandardCharsets.ISO_8859_1));
	}

	@Test
	void startOfAFileMayStopInsideACharacter() {
		byte[] full = "ab\ud83d\ude00".getBytes(StandardCharsets.UTF_8);
		assertEquals("ab", TextFiles.decodeStart(Arrays.copyOf(full, 3)));
		assertEquals("ab", TextFiles.decodeStart(Arrays.copyOf(full, 5)));
		assertEquals("ab\ud83d\ude00", TextFiles.decodeStart(full));
	}

}
