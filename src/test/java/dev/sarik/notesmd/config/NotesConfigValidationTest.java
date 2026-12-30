package dev.sarik.notesmd.config;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Values that cannot work must be replaced before the game uses them, and good values must survive a save. */
class NotesConfigValidationTest {

	@TempDir
	Path tmp;

	@BeforeEach
	void reset() {
		NotesConfig.resetDefaults();
	}

	@AfterEach
	void restore() {
		NotesConfig.resetDefaults();
	}

	/** Defaults as data, taken after a reset so no earlier test leaks in. */
	private static NotesConfig.Data defaults() {
		NotesConfig.resetDefaults();
		return NotesConfig.Data.fromCurrent();
	}

	@Test
	void resetDefaultsRestoresEveryField() {
		NotesConfig.dateFormat = "yyyy-MM-dd";
		NotesConfig.useInGameEditor = false;
		NotesConfig.useInGameViewer = false;
		NotesConfig.pinnedNotePosition = "top_left";
		NotesConfig.pinnedNoteX = 0.5;
		NotesConfig.pinnedNoteY = 0.5;
		NotesConfig.pinnedWidthScale = 0.7;
		NotesConfig.pinnedHeightScale = 0.8;
		NotesConfig.vaultPath = "/tmp/vault";
		NotesConfig.vaultSubfolder = "Minecraft";
		NotesConfig.attachmentsPath = "/tmp/attachments";
		NotesConfig.newNoteExtension = "txt";
		NotesConfig.renderMarkdown = false;
		NotesConfig.markdownInPinnedNote = false;
		NotesConfig.renderImages = false;
		NotesConfig.imagesInPinnedNote = false;
		NotesConfig.maxImageSize = 1024;
		NotesConfig.imageCacheMB = 64;
		NotesConfig.renderMermaid = false;
		NotesConfig.mermaidInPinnedNote = false;
		NotesConfig.frontmatterDisplay = "expanded";
		NotesConfig.watchFiles = false;

		try {
			NotesConfig.resetDefaults();

			assertEquals("M/d/yy h:mm a", NotesConfig.dateFormat);
			assertTrue(NotesConfig.useInGameEditor);
			assertTrue(NotesConfig.useInGameViewer);
			assertEquals("center_right", NotesConfig.pinnedNotePosition);
			assertEquals(-1.0, NotesConfig.pinnedNoteX, 1e-9);
			assertEquals(-1.0, NotesConfig.pinnedNoteY, 1e-9);
			assertEquals(0.2, NotesConfig.pinnedWidthScale, 1e-9);
			assertEquals(1.0, NotesConfig.pinnedHeightScale, 1e-9);
			assertEquals("", NotesConfig.vaultPath);
			assertEquals("", NotesConfig.vaultSubfolder);
			assertEquals("", NotesConfig.attachmentsPath);
			assertEquals("md", NotesConfig.newNoteExtension);
			assertTrue(NotesConfig.renderMarkdown);
			assertTrue(NotesConfig.markdownInPinnedNote);
			assertTrue(NotesConfig.renderImages);
			assertTrue(NotesConfig.imagesInPinnedNote);
			assertEquals(256, NotesConfig.maxImageSize);
			assertEquals(16, NotesConfig.imageCacheMB);
			assertTrue(NotesConfig.renderMermaid);
			assertTrue(NotesConfig.mermaidInPinnedNote);
			assertEquals("collapsed", NotesConfig.frontmatterDisplay);
			assertTrue(NotesConfig.watchFiles);
		} finally {
			NotesConfig.resetDefaults();
		}
	}

	@Test
	void unusableScalesFallBackToSafeValues() {
		for (double bad : List.of(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, -5.0, 1e9)) {
			NotesConfig.Data data = defaults();
			data.pinnedWidthScale = bad;
			data.pinnedHeightScale = bad;
			NotesConfig.Data valid = NotesConfig.validateData(data);

			assertTrue(Double.isFinite(valid.pinnedWidthScale) && valid.pinnedWidthScale > 0 && valid.pinnedWidthScale <= 1.0,
					"width from " + bad + " became " + valid.pinnedWidthScale);
			assertTrue(Double.isFinite(valid.pinnedHeightScale) && valid.pinnedHeightScale > 0 && valid.pinnedHeightScale <= 1.0,
					"height from " + bad + " became " + valid.pinnedHeightScale);
		}
	}

	@Test
	void usableScalesAreKept() {
		NotesConfig.Data data = defaults();
		data.pinnedWidthScale = 0.5;
		data.pinnedHeightScale = 0.75;
		NotesConfig.Data valid = NotesConfig.validateData(data);
		assertEquals(0.5, valid.pinnedWidthScale, 1e-9);
		assertEquals(0.75, valid.pinnedHeightScale, 1e-9);
	}

	@Test
	void unknownPinnedPositionUsesTheDefault() {
		String fallback = defaults().pinnedNotePosition;
		NotesConfig.Data data = defaults();
		data.pinnedNotePosition = "middle of nowhere";
		assertEquals(fallback, NotesConfig.validateData(data).pinnedNotePosition);
	}

	@Test
	void unknownFrontmatterDisplayUsesTheDefaultAndKnownOnesAreNormalised() {
		String fallback = defaults().frontmatterDisplay;
		NotesConfig.Data bad = defaults();
		bad.frontmatterDisplay = "sideways";
		assertEquals(fallback, NotesConfig.validateData(bad).frontmatterDisplay);

		NotesConfig.Data loud = defaults();
		loud.frontmatterDisplay = "  HIDDEN ";
		assertEquals("hidden", NotesConfig.validateData(loud).frontmatterDisplay);
	}

	@Test
	void onlyMdAndTxtAreAcceptedAsNoteExtensions() {
		String fallback = defaults().newNoteExtension;
		NotesConfig.Data exe = defaults();
		exe.newNoteExtension = "exe";
		assertEquals(fallback, NotesConfig.validateData(exe).newNoteExtension);

		NotesConfig.Data mixedCase = defaults();
		mixedCase.newNoteExtension = "TXT ";
		assertEquals("txt", NotesConfig.validateData(mixedCase).newNoteExtension);
	}

	@Test
	void blankOrMissingDateFormatUsesTheDefault() {
		String fallback = defaults().dateFormat;
		NotesConfig.Data empty = defaults();
		empty.dateFormat = "";
		assertEquals(fallback, NotesConfig.validateData(empty).dateFormat);

		NotesConfig.Data missing = defaults();
		missing.dateFormat = null;
		assertEquals(fallback, NotesConfig.validateData(missing).dateFormat);
	}

	@Test
	void settingsSurviveASaveAndLoadUnchanged() throws Exception {
		NotesConfig.resetDefaults();
		NotesConfig.dateFormat = "d MMM yyyy";
		NotesConfig.maxImageSize = 384;
		NotesConfig.pinnedNotePosition = "bottom_left";
		NotesConfig.pinnedWidthScale = 0.5;
		NotesConfig.frontmatterDisplay = "expanded";
		NotesConfig.newNoteExtension = "txt";
		NotesConfig.watchFiles = false;
		NotesConfig.Data before = NotesConfig.Data.fromCurrent();

		Path file = tmp.resolve("notes_md.json");
		NotesConfig.saveTo(file);
		NotesConfig.resetDefaults();
		NotesConfig.loadFrom(file);

		assertTrue(NotesConfig.Data.fromCurrent().sameAs(before), "a saved and reloaded config must match what was saved");
		assertEquals(384, NotesConfig.maxImageSize);
		assertFalse(NotesConfig.watchFiles);
	}

	@Test
	void invalidValuesInTheFileAreReplacedWhenLoaded() throws Exception {
		Path file = tmp.resolve("notes_md.json");
		Files.writeString(file, """
				{
				  "newNoteExtension": "exe",
				  "frontmatterDisplay": "sideways",
				  "pinnedNotePosition": "nowhere",
				  "pinnedWidthScale": 1e9
				}
				""", StandardCharsets.UTF_8);

		NotesConfig.Data defaults = defaults();
		NotesConfig.loadFrom(file);

		assertEquals(defaults.newNoteExtension, NotesConfig.newNoteExtension);
		assertEquals(defaults.frontmatterDisplay, NotesConfig.frontmatterDisplay);
		assertEquals(defaults.pinnedNotePosition, NotesConfig.pinnedNotePosition);
		assertTrue(NotesConfig.pinnedWidthScale > 0 && NotesConfig.pinnedWidthScale <= 1.0);
	}

	@Test
	void imageCacheMBClampsTo512() {
		NotesConfig.Data data = defaults();
		data.imageCacheMB = 512;
		assertEquals(512, NotesConfig.validateData(data).imageCacheMB);
		data.imageCacheMB = 513;
		assertEquals(512, NotesConfig.validateData(data).imageCacheMB);
		data.imageCacheMB = 100_000;
		assertEquals(512, NotesConfig.validateData(data).imageCacheMB);
		data.imageCacheMB = 256;
		assertEquals(256, NotesConfig.validateData(data).imageCacheMB);
	}

	@Test
	void cldrDateFormatPatternsAreAccepted() {
		NotesConfig.Data data = defaults();
		data.dateFormat = "Q yyyy";
		assertEquals("Q yyyy", NotesConfig.validateData(data).dateFormat);
		data.dateFormat = "EEEE, d MMMM yyyy";
		assertEquals("EEEE, d MMMM yyyy", NotesConfig.validateData(data).dateFormat);
	}

	@Test
	void utf8BomConfigFileLoadsCleanly() throws Exception {
		Path file = tmp.resolve("notes_md.json");
		byte[] json = "{\"maxImageSize\": 384, \"imageCacheMB\": 512, \"watchFiles\": false}"
				.getBytes(StandardCharsets.UTF_8);
		byte[] withBom = new byte[json.length + 3];
		withBom[0] = (byte) 0xEF;
		withBom[1] = (byte) 0xBB;
		withBom[2] = (byte) 0xBF;
		System.arraycopy(json, 0, withBom, 3, json.length);
		Files.write(file, withBom);

		assertTrue(NotesConfig.loadFrom(file));
		assertFalse(NotesConfig.isFileBroken());
		assertEquals(384, NotesConfig.maxImageSize);
		assertEquals(512, NotesConfig.imageCacheMB);
		assertFalse(NotesConfig.watchFiles);
	}

	@Test
	void vaultSubfolderIsNormalizedAndRoundTripsThroughJson() throws Exception {
		NotesConfig.Data data = defaults();
		data.vaultSubfolder = " \\Minecraft\\ ";
		assertEquals("Minecraft", NotesConfig.validateData(data).vaultSubfolder);

		data.vaultSubfolder = " /Games\\Survival/ ";
		assertEquals("Games/Survival", NotesConfig.validateData(data).vaultSubfolder);

		data.vaultSubfolder = null;
		assertEquals("", NotesConfig.validateData(data).vaultSubfolder);

		NotesConfig.resetDefaults();
		NotesConfig.vaultSubfolder = "\\Minecraft\\";

		Path file = tmp.resolve("notes_md_subfolder.json");
		NotesConfig.saveTo(file);
		NotesConfig.resetDefaults();
		assertEquals("", NotesConfig.vaultSubfolder);
		NotesConfig.loadFrom(file);
		assertEquals("Minecraft", NotesConfig.vaultSubfolder);
	}

}
