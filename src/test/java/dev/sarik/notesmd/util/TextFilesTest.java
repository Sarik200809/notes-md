package dev.sarik.notesmd.util;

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

	private static byte[] utf8WithBom(String text) {
		byte[] body = text.getBytes(StandardCharsets.UTF_8);
		byte[] bytes = new byte[body.length + 3];
		bytes[0] = (byte) 0xEF;
		bytes[1] = (byte) 0xBB;
		bytes[2] = (byte) 0xBF;
		System.arraycopy(body, 0, bytes, 3, body.length);
		return bytes;
	}

	@Test
	void utf8BomIsStrippedByEveryDecoder() {
		byte[] bom = utf8WithBom(TEXT);
		assertEquals(TEXT, TextFiles.decode(bom));
		assertEquals(TEXT, TextFiles.decodeStart(bom));
		TextFiles.Decoded meta = TextFiles.decodeWithMeta(bom);
		assertEquals(TEXT, meta.text());
		assertTrue(meta.hasBom());
		assertEquals(StandardCharsets.UTF_8, meta.charset());
		assertFalse(TextFiles.decode(bom).startsWith("\uFEFF"));
	}

	@Test
	void utf8BomRoundTripsThroughEncode() {
		byte[] encoded = TextFiles.encode(TEXT, StandardCharsets.UTF_8, true);
		assertEquals((byte) 0xEF, encoded[0]);
		assertEquals((byte) 0xBB, encoded[1]);
		assertEquals((byte) 0xBF, encoded[2]);
		assertEquals(TEXT, TextFiles.decode(encoded));
		assertEquals(TEXT, TextFiles.decodeStart(encoded));
		assertEquals(TEXT, TextFiles.decodeWithMeta(encoded).text());
	}

	@Test
	void decodeStartWithUtf8BomMayStopInsideACharacter() {
		byte[] full = utf8WithBom("ab\ud83d\ude00");
		assertEquals("ab", TextFiles.decodeStart(Arrays.copyOf(full, 3 + 3)));
		assertEquals("ab\ud83d\ude00", TextFiles.decodeStart(full));
	}

	@Test
	void decodeStartTrimsOddTrailingUtf16Byte() {
		for (java.nio.charset.Charset cs : new java.nio.charset.Charset[] { StandardCharsets.UTF_16LE, StandardCharsets.UTF_16BE }) {
			byte[] full = ("\uFEFF" + TEXT).getBytes(cs);
			byte[] odd = Arrays.copyOf(full, full.length + 1);
			String decoded = TextFiles.decodeStart(odd);
			assertEquals(TEXT, decoded, cs.name());
			assertFalse(decoded.contains("\uFFFD"), cs.name());
		}
	}

	@Test
	void startOfAFileMayStopInsideACharacter() {
		byte[] full = "ab\ud83d\ude00".getBytes(StandardCharsets.UTF_8);
		assertEquals("ab", TextFiles.decodeStart(Arrays.copyOf(full, 3)));
		assertEquals("ab", TextFiles.decodeStart(Arrays.copyOf(full, 5)));
		assertEquals("ab\ud83d\ude00", TextFiles.decodeStart(full));
	}

}
