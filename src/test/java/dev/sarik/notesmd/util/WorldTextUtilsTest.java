package dev.sarik.notesmd.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Path-segment sanitization for world/server folder names. */
class WorldTextUtilsTest {

	@Test
	void traversalAndEmptySegmentsBecomeUnnamed() {
		assertEquals("unnamed", WorldTextUtils.sanitizePathSegment(".."));
		assertEquals("unnamed", WorldTextUtils.sanitizePathSegment("."));
		assertEquals("unnamed", WorldTextUtils.sanitizePathSegment("..."));
		assertEquals("unnamed", WorldTextUtils.sanitizePathSegment(""));
		assertEquals("unnamed", WorldTextUtils.sanitizePathSegment(null));
		assertEquals("unnamed", WorldTextUtils.sanitizePathSegment("  ..  "));
		assertEquals("unnamed", WorldTextUtils.sanitizePathSegment("   "));
	}

	@Test
	void traversalWithSeparatorsCannotEscape() {
		String evil = WorldTextUtils.sanitizePathSegment("../evil");
		assertFalse(evil.contains("/"));
		assertFalse(evil.contains("\\"));
		assertFalse(evil.equals(".."));
		assertFalse(evil.startsWith(".."));
		assertEquals("~evil", evil);

		assertEquals("a~b", WorldTextUtils.sanitizePathSegment("a/b"));
		assertEquals("a~b", WorldTextUtils.sanitizePathSegment("a\\b"));
		assertEquals("a~b~c~d", WorldTextUtils.sanitizePathSegment("a:b*c?d".replace("d", "d")));
	}

	@Test
	void illegalAndControlCharactersAreNeutralised() {
		assertEquals("~", WorldTextUtils.sanitizePathSegment("\"").substring(0, 1));
		String cleaned = WorldTextUtils.sanitizePathSegment("a:b*c?d\"e<f>g|h");
		assertFalse(cleaned.contains(":"));
		assertFalse(cleaned.contains("*"));
		assertFalse(cleaned.contains("?"));
		assertFalse(cleaned.contains("\""));
		assertFalse(cleaned.contains("<"));
		assertFalse(cleaned.contains(">"));
		assertFalse(cleaned.contains("|"));
		assertEquals("abc", WorldTextUtils.sanitizePathSegment("a\u0001b\u007Fc"));
		assertEquals("ab", WorldTextUtils.sanitizePathSegment("\u0000ab\t"));
	}

	@Test
	void leadingAndTrailingDotsAndSpacesAreTrimmed() {
		assertEquals("Farms", WorldTextUtils.sanitizePathSegment("Farms."));
		assertEquals("Farms", WorldTextUtils.sanitizePathSegment("Farms "));
		assertEquals("Farms", WorldTextUtils.sanitizePathSegment("  Farms  "));
		assertEquals("hidden", WorldTextUtils.sanitizePathSegment(".hidden"));
		assertEquals("My World", WorldTextUtils.sanitizePathSegment("My World "));
	}

	@Test
	void windowsReservedNamesArePrefixed() {
		assertEquals("_CON", WorldTextUtils.sanitizePathSegment("CON"));
		assertEquals("_con", WorldTextUtils.sanitizePathSegment("con"));
		assertEquals("_NUL", WorldTextUtils.sanitizePathSegment("NUL"));
		assertEquals("_NUL.txt", WorldTextUtils.sanitizePathSegment("NUL.txt"));
		assertEquals("_COM1", WorldTextUtils.sanitizePathSegment("COM1"));
		assertEquals("_lpt9", WorldTextUtils.sanitizePathSegment("lpt9"));
		assertEquals("_AUX", WorldTextUtils.sanitizePathSegment("AUX"));
		assertEquals("_PRN", WorldTextUtils.sanitizePathSegment("PRN"));
		// Not reserved: stem is longer than the device name.
		assertEquals("CONsole", WorldTextUtils.sanitizePathSegment("CONsole"));
		assertEquals("COM10", WorldTextUtils.sanitizePathSegment("COM10"));
	}

	@Test
	void normalNamesIpsAndWorldsAreUnchanged() {
		assertEquals("192.168.1.1", WorldTextUtils.sanitizePathSegment("192.168.1.1"));
		assertEquals("play.example.com~25565", WorldTextUtils.sanitizePathSegment("play.example.com:25565"));
		assertEquals("New World", WorldTextUtils.sanitizePathSegment("New World"));
		assertEquals("my-server_1", WorldTextUtils.sanitizePathSegment("my-server_1"));
		assertTrue(WorldTextUtils.sanitizePathSegment("Survival (1)").contains("Survival"));
		assertFalse(WorldTextUtils.sanitizePathSegment("..").contains("/"));
	}

}
