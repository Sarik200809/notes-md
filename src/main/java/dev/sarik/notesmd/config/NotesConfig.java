package dev.sarik.notesmd.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DateTimeException;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;

import dev.sarik.notesmd.NotesMd;
import dev.sarik.notesmd.util.NoteGeometry;
import dev.sarik.notesmd.util.StoragePaths;

import net.fabricmc.loader.api.FabricLoader;

/**
 * Standalone JSON configuration manager for {@code config/notes_md.json}.
 * Validates every loaded field strictly and preserves broken user configs via backup before overwrite.
 */
public final class NotesConfig {

	private static final Set<String> VALID_POSITIONS = Set.of(
			"top_left", "top_right", "center_left", "center_right", "bottom_left", "bottom_right");
	private static final Set<String> VALID_FRONTMATTER = Set.of("hidden", "collapsed", "expanded");

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
	private static final AtomicLong CONFIG_REVISION = new AtomicLong(0L);

	private static Path configFilePath;
	private static boolean fileBroken;

	public static String dateFormat = "M/d/yy h:mm a";
	public static boolean useInGameEditor = true;
	public static boolean useInGameViewer = true;
	public static String pinnedNotePosition = "center_right";
	public static double pinnedNoteX = -1.0;
	public static double pinnedNoteY = -1.0;
	public static double pinnedWidthScale = 0.2;
	public static double pinnedHeightScale = 1.0;

	public static String vaultPath = "";
	public static String vaultSubfolder = "";
	public static String attachmentsPath = "";
	public static String newNoteFolder = "";
	public static String newNoteExtension = "md";
	public static boolean renderMarkdown = true;
	public static boolean markdownInPinnedNote = true;
	public static boolean renderImages = true;
	public static boolean imagesInPinnedNote = true;
	public static int maxImageSize = 256;
	public static int imageCacheMB = 16;
	public static boolean renderMermaid = true;
	public static boolean mermaidInPinnedNote = true;
	public static String frontmatterDisplay = "collapsed";
	public static boolean watchFiles = true;

	private NotesConfig() {
	}

	public static long getRevision() {
		return CONFIG_REVISION.get();
	}

	public static long bumpRevision() {
		return CONFIG_REVISION.incrementAndGet();
	}

	public static void load() {
		Path path = getFilePath();
		readFromPath(path);
		if (!fileBroken) {
			saveTo(path);
		}
		CONFIG_REVISION.incrementAndGet();
	}

	/** Loads and validates configuration from an explicit path without modifying unrelated global paths. */
	public static boolean loadFrom(Path path) {
		if (path == null) {
			return false;
		}
		boolean ok = readFromPath(path);
		if (!fileBroken) {
			saveTo(path);
		}
		if (ok) {
			CONFIG_REVISION.incrementAndGet();
		}
		return ok;
	}

	public static boolean reload() {
		boolean ok = readFromPath(getFilePath());
		if (ok) {
			CONFIG_REVISION.incrementAndGet();
		}
		return ok;
	}

	public static boolean isFileBroken() {
		return fileBroken;
	}

	public static void resetDefaults() {
		applyData(new Data());
	}

	public static void replaceWith(Data data) {
		applyData(validateData(data));
		save();
		bumpRevision();
	}

	/**
	 * Normalizes a persisted custom HUD coordinate:
	 * finite negative values become {@code -1.0} (anchored); finite values in {@code [0.0, 1.0]} are kept;
	 * null, non-finite, or values above {@code 1.0} return {@code fallback}.
	 */
	public static double normalizePosition(Double value, double fallback) {
		if (value == null || !Double.isFinite(value) || value > 1.0) {
			return fallback;
		}
		return value < 0.0 ? -1.0 : value;
	}

	/**
	 * Validates and clamps all configuration fields into safe bounds, returning a sanitized copy.
	 */
	public static Data validateData(Data raw) {
		Data defaults = new Data();
		if (raw == null) {
			return defaults;
		}
		Data clean = new Data();

		String fmt = raw.dateFormat != null ? raw.dateFormat.trim() : "";
		clean.dateFormat = isValidDateFormat(fmt) ? fmt : defaults.dateFormat;

		clean.useInGameEditor = raw.useInGameEditor;
		clean.useInGameViewer = raw.useInGameViewer;

		String pos = raw.pinnedNotePosition != null ? raw.pinnedNotePosition.trim().toLowerCase(Locale.ROOT) : "";
		clean.pinnedNotePosition = VALID_POSITIONS.contains(pos) ? pos : defaults.pinnedNotePosition;

		clean.pinnedNoteX = normalizePosition(raw.pinnedNoteX, defaults.pinnedNoteX);
		clean.pinnedNoteY = normalizePosition(raw.pinnedNoteY, defaults.pinnedNoteY);

		clean.pinnedWidthScale = (Double.isFinite(raw.pinnedWidthScale) && raw.pinnedWidthScale > 0.0)
				? NoteGeometry.roundScale(clamp(raw.pinnedWidthScale, 0.08, 0.95))
				: defaults.pinnedWidthScale;
		clean.pinnedHeightScale = (Double.isFinite(raw.pinnedHeightScale) && raw.pinnedHeightScale > 0.0)
				? NoteGeometry.roundScale(clamp(raw.pinnedHeightScale, 0.10, 1.0))
				: defaults.pinnedHeightScale;

		clean.vaultPath = raw.vaultPath != null ? raw.vaultPath.trim() : defaults.vaultPath;
		clean.vaultSubfolder = normalizeSubfolder(raw.vaultSubfolder);
		clean.attachmentsPath = raw.attachmentsPath != null ? raw.attachmentsPath.trim() : defaults.attachmentsPath;
		clean.newNoteFolder = raw.newNoteFolder != null ? raw.newNoteFolder.trim() : defaults.newNoteFolder;

		String ext = raw.newNoteExtension != null ? raw.newNoteExtension.trim().toLowerCase(Locale.ROOT) : "";
		if (ext.startsWith(".")) {
			ext = ext.substring(1);
		}
		clean.newNoteExtension = ("md".equals(ext) || "txt".equals(ext)) ? ext : defaults.newNoteExtension;

		clean.renderMarkdown = raw.renderMarkdown;
		clean.markdownInPinnedNote = raw.markdownInPinnedNote;
		clean.renderImages = raw.renderImages;
		clean.imagesInPinnedNote = raw.imagesInPinnedNote;

		clean.maxImageSize = raw.maxImageSize > 0
				? clamp(raw.maxImageSize, 64, 2048)
				: defaults.maxImageSize;
		clean.imageCacheMB = raw.imageCacheMB > 0
				? clamp(raw.imageCacheMB, 4, 512)
				: defaults.imageCacheMB;

		clean.renderMermaid = raw.renderMermaid;
		clean.mermaidInPinnedNote = raw.mermaidInPinnedNote;

		String fm = raw.frontmatterDisplay != null ? raw.frontmatterDisplay.trim().toLowerCase(Locale.ROOT) : "";
		clean.frontmatterDisplay = VALID_FRONTMATTER.contains(fm) ? fm : defaults.frontmatterDisplay;

		clean.watchFiles = raw.watchFiles;
		return clean;
	}

	public static void save() {
		saveTo(getFilePath());
	}

	public static void saveTo(Path path) {
		if (path == null) {
			return;
		}
		try {
			if (fileBroken) {
				backUpBrokenFile(path);
				fileBroken = false;
			}
			String json = GSON.toJson(validateData(Data.fromCurrent()));
			Path canonicalPath = StoragePaths.writeStringAtomic(path, json);
			if (canonicalPath != null) {
				NotesMd.recordSelfWrite(
						canonicalPath,
						Files.getLastModifiedTime(canonicalPath).toMillis(),
						Files.size(canonicalPath));
			}
		} catch (IOException e) {
			NotesMd.LOGGER.error("Failed to save config {}", path, e);
		}
	}

	public static Path getFilePath() {
		if (configFilePath == null) {
			configFilePath = FabricLoader.getInstance().getConfigDir().resolve(NotesMd.MOD_ID + ".json");
		}
		return configFilePath;
	}

	private static boolean readFromPath(Path path) {
		fileBroken = false;
		if (path == null || !Files.exists(path)) {
			return false;
		}
		try {
			String text = Files.readString(path, StandardCharsets.UTF_8);
			if (text.startsWith("\uFEFF")) {
				text = text.substring(1);
			}
			Data loaded = GSON.fromJson(text, Data.class);
			applyData(validateData(loaded));
			return true;
		} catch (IOException | JsonParseException e) {
			NotesMd.LOGGER.warn("Failed to read config {}, leaving the file untouched: {}", path, e.getMessage());
			fileBroken = true;
			return false;
		}
	}

	private static void applyData(Data data) {
		Data validated = validateData(data);
		dateFormat = validated.dateFormat;
		useInGameEditor = validated.useInGameEditor;
		useInGameViewer = validated.useInGameViewer;
		pinnedNotePosition = validated.pinnedNotePosition;
		pinnedNoteX = validated.pinnedNoteX;
		pinnedNoteY = validated.pinnedNoteY;
		pinnedWidthScale = validated.pinnedWidthScale;
		pinnedHeightScale = validated.pinnedHeightScale;

		vaultPath = validated.vaultPath;
		vaultSubfolder = validated.vaultSubfolder;
		attachmentsPath = validated.attachmentsPath;
		newNoteFolder = validated.newNoteFolder;
		newNoteExtension = validated.newNoteExtension;
		renderMarkdown = validated.renderMarkdown;
		markdownInPinnedNote = validated.markdownInPinnedNote;
		renderImages = validated.renderImages;
		imagesInPinnedNote = validated.imagesInPinnedNote;
		maxImageSize = validated.maxImageSize;
		imageCacheMB = validated.imageCacheMB;
		renderMermaid = validated.renderMermaid;
		mermaidInPinnedNote = validated.mermaidInPinnedNote;
		frontmatterDisplay = validated.frontmatterDisplay;
		watchFiles = validated.watchFiles;
	}

	private static void backUpBrokenFile(Path path) throws IOException {
		if (!Files.exists(path)) {
			return;
		}
		Path backup = path.resolveSibling(path.getFileName() + ".broken");
		for (int i = 2; Files.exists(backup); i++) {
			backup = path.resolveSibling(path.getFileName() + ".broken" + i);
		}
		Files.copy(path, backup);
		NotesMd.LOGGER.warn("Backed up unreadable config to {}", backup);
	}

	private static boolean isValidDateFormat(String pattern) {
		if (pattern == null || pattern.isBlank()) {
			return false;
		}
		try {
			DateTimeFormatter.ofPattern(pattern).format(ZonedDateTime.now());
			return true;
		} catch (IllegalArgumentException | DateTimeException e) {
			return false;
		}
	}

	private static String normalizeSubfolder(String value) {
		if (value == null) {
			return "";
		}
		return value.trim().replace('\\', '/').replaceAll("^/+|/+$", "");
	}

	private static double clamp(double value, double min, double max) {
		return Math.max(min, Math.min(max, value));
	}

	private static int clamp(int value, int min, int max) {
		return Math.max(min, Math.min(max, value));
	}

	/** Serializable snapshot of all Notes MD configuration values. */
	public static final class Data {
		private String dateFormatComment = "Date format used in timestamps (e.g. M/d/yy h:mm a).";
		public String dateFormat = "M/d/yy h:mm a";

		private String useInGameEditorComment = "Edit notes in the built-in editor instead of the system default program.";
		public boolean useInGameEditor = true;

		private String useInGameViewerComment = "View notes in the built-in viewer instead of the system default program.";
		public boolean useInGameViewer = true;

		private String pinnedNotePositionComment = "HUD anchor: top_left, top_right, center_left, center_right, bottom_left, bottom_right.";
		public String pinnedNotePosition = "center_right";

		private String pinnedNoteXComment = "Custom normalized HUD X position (0-1), or -1 to use pinnedNotePosition.";
		public Double pinnedNoteX = -1.0;

		private String pinnedNoteYComment = "Custom normalized HUD Y position (0-1), or -1 to use pinnedNotePosition.";
		public Double pinnedNoteY = -1.0;

		private String pinnedWidthScaleComment = "Pinned note width as a fraction of screen width (0.08-0.95).";
		public double pinnedWidthScale = 0.2;

		private String pinnedHeightScaleComment = "Maximum pinned note height as a fraction of screen height (0.10-1.0).";
		public double pinnedHeightScale = 1.0;

		private String vaultPathComment = "Path to an Obsidian vault or Markdown folder that backs Global notes.";
		public String vaultPath = "";

		private String vaultSubfolderComment = "Optional subfolder inside vaultPath to scope Global notes to (e.g. Minecraft).";
		public String vaultSubfolder = "";

		private String attachmentsPathComment = "Optional path to an attachments folder. Leave empty to auto-detect from Obsidian.";
		public String attachmentsPath = "";

		private String newNoteFolderComment = "Folder relative to vaultPath for newly created Global notes.";
		public String newNoteFolder = "";

		private String newNoteExtensionComment = "Extension for newly created notes ('md' or 'txt').";
		public String newNoteExtension = "md";

		private String renderMarkdownComment = "Render Obsidian-flavored Markdown in the viewer and preview.";
		public boolean renderMarkdown = true;

		private String markdownInPinnedNoteComment = "Render Markdown formatting in the pinned HUD note.";
		public boolean markdownInPinnedNote = true;

		private String renderImagesComment = "Render embedded local images in the note viewer.";
		public boolean renderImages = true;

		private String imagesInPinnedNoteComment = "Render embedded local images in the pinned HUD note.";
		public boolean imagesInPinnedNote = true;

		private String maxImageSizeComment = "Maximum pixel dimension (64-2048) to downscale loaded images to.";
		public int maxImageSize = 256;

		private String imageCacheMBComment = "Image texture cache memory budget in megabytes (4-512).";
		public int imageCacheMB = 16;

		private String renderMermaidComment = "Render Mermaid diagrams in the note viewer.";
		public boolean renderMermaid = true;

		private String mermaidInPinnedNoteComment = "Render Mermaid diagrams in the pinned HUD note.";
		public boolean mermaidInPinnedNote = true;

		private String frontmatterDisplayComment = "How YAML frontmatter is shown: 'hidden', 'collapsed', or 'expanded'.";
		public String frontmatterDisplay = "collapsed";

		private String watchFilesComment = "Watch note folders, Obsidian vault, and notes_md.json for live updates.";
		public boolean watchFiles = true;

		public Data() {
		}

		public boolean sameAs(Data other) {
			if (other == null) {
				return false;
			}
			return GSON.toJson(this).equals(GSON.toJson(other));
		}

		public static Data fromCurrent() {
			Data data = new Data();
			data.dateFormat = NotesConfig.dateFormat;
			data.useInGameEditor = NotesConfig.useInGameEditor;
			data.useInGameViewer = NotesConfig.useInGameViewer;
			data.pinnedNotePosition = NotesConfig.pinnedNotePosition;
			data.pinnedNoteX = NotesConfig.pinnedNoteX;
			data.pinnedNoteY = NotesConfig.pinnedNoteY;
			data.pinnedWidthScale = NotesConfig.pinnedWidthScale;
			data.pinnedHeightScale = NotesConfig.pinnedHeightScale;
			data.vaultPath = NotesConfig.vaultPath;
			data.vaultSubfolder = NotesConfig.vaultSubfolder;
			data.attachmentsPath = NotesConfig.attachmentsPath;
			data.newNoteFolder = NotesConfig.newNoteFolder;
			data.newNoteExtension = NotesConfig.newNoteExtension;
			data.renderMarkdown = NotesConfig.renderMarkdown;
			data.markdownInPinnedNote = NotesConfig.markdownInPinnedNote;
			data.renderImages = NotesConfig.renderImages;
			data.imagesInPinnedNote = NotesConfig.imagesInPinnedNote;
			data.maxImageSize = NotesConfig.maxImageSize;
			data.imageCacheMB = NotesConfig.imageCacheMB;
			data.renderMermaid = NotesConfig.renderMermaid;
			data.mermaidInPinnedNote = NotesConfig.mermaidInPinnedNote;
			data.frontmatterDisplay = NotesConfig.frontmatterDisplay;
			data.watchFiles = NotesConfig.watchFiles;
			return data;
		}
	}

}
