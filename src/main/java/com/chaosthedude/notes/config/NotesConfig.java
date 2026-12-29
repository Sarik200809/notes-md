package com.chaosthedude.notes.config;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

import com.chaosthedude.notes.Notes;
import com.chaosthedude.notes.util.FileUtils;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;

import net.fabricmc.loader.api.FabricLoader;

public class NotesConfig {

	private static Path configFilePath;
	// The file on disk has a mistake in it and must not be replaced without a backup
	private static boolean fileBroken;
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
	private static final AtomicLong CONFIG_REVISION = new AtomicLong(0);

	public static String dateFormat = "M/d/yy h:mm a";
	public static boolean useInGameEditor = true;
	public static boolean useInGameViewer = true;
	public static String pinnedNotePosition = "center_right";
	// Normalized position of the note's top-left corner; -1 means "use pinnedNotePosition".
	public static double pinnedNoteX = -1.0;
	public static double pinnedNoteY = -1.0;
	public static double pinnedWidthScale = 0.2;
	public static double pinnedHeightScale = 1.0;

	public static String vaultPath = "";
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

	public static long getRevision() {
		return CONFIG_REVISION.get();
	}

	public static long bumpRevision() {
		return CONFIG_REVISION.incrementAndGet();
	}

	public static void load() {
		Path path = getFilePath();
		migrateLegacyIfNeeded(path, path.resolveSibling("notes.json"));
		readFromDisk();
		if (!fileBroken) {
			// Adds options that are missing from the file
			save();
		}
		CONFIG_REVISION.incrementAndGet();
	}

	/**
	 * Copies the legacy upstream {@code notes.json} to the fork's config path when the new
	 * config does not exist yet. The legacy file is left untouched so users can switch back.
	 *
	 * @return true if a migration copy was written
	 */
	public static boolean migrateLegacyIfNeeded(Path newPath, Path legacyPath) {
		if (newPath == null || legacyPath == null) {
			return false;
		}
		if (newPath.toAbsolutePath().normalize().equals(legacyPath.toAbsolutePath().normalize())) {
			return false;
		}
		if (Files.exists(newPath)) {
			return false;
		}
		if (!Files.isRegularFile(legacyPath)) {
			return false;
		}
		try {
			String json = Files.readString(legacyPath, StandardCharsets.UTF_8);
			FileUtils.writeStringAtomic(newPath, json);
			Notes.LOGGER.info("Migrated legacy config {} to {}", legacyPath, newPath);
			return true;
		} catch (IOException e) {
			Notes.LOGGER.warn("Failed to migrate legacy config {} to {}: {}", legacyPath, newPath, e.getMessage());
			return false;
		}
	}

	public static boolean reload() {
		boolean ok = readFromDisk();
		if (ok) {
			CONFIG_REVISION.incrementAndGet();
		}
		return ok;
	}

	/** True when the settings file could not be read; the settings in memory are then not the player's own. */
	public static boolean isFileBroken() {
		return fileBroken;
	}

	private static boolean readFromDisk() {
		Path path = getFilePath();
		fileBroken = false;
		if (!Files.exists(path)) {
			return false;
		}
		try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
			Data data = GSON.fromJson(reader, Data.class);
			if (data == null) {
				data = new Data();
			}
			applyData(data);
			return true;
		} catch (IOException | JsonParseException e) {
			Notes.LOGGER.warn("Failed to read config {}, leaving the file as it is: {}", path, e.getMessage());
			fileBroken = true;
			return false;
		}
	}

	/** Resets every config field to the same defaults as a fresh {@link Data} instance. */
	public static void resetDefaults() {
		applyData(new Data());
	}

	/** Uses the given settings from now on and saves them. */
	public static void replaceWith(Data data) {
		applyData(data);
		save();
		bumpRevision();
	}

	/**
	 * Pure normalisation of a persisted custom HUD position. Any negative value
	 * means "use pinnedNotePosition" and becomes exactly -1.0; values in [0, 1]
	 * are kept; null, NaN and anything above 1 fall back to {@code fallback}.
	 */
	public static double normalizePosition(Double value, double fallback) {
		if (value == null || Double.isNaN(value) || value > 1.0) {
			return fallback;
		}
		return value < 0.0 ? -1.0 : value;
	}

	private static void applyData(Data data) {
		Data defaults = new Data();
		dateFormat = data.dateFormat != null && !data.dateFormat.isEmpty() ? data.dateFormat : defaults.dateFormat;
		useInGameEditor = data.useInGameEditor;
		useInGameViewer = data.useInGameViewer;
		pinnedNotePosition = data.pinnedNotePosition != null ? data.pinnedNotePosition : defaults.pinnedNotePosition;
		pinnedNoteX = normalizePosition(data.pinnedNoteX, defaults.pinnedNoteX);
		pinnedNoteY = normalizePosition(data.pinnedNoteY, defaults.pinnedNoteY);
		pinnedWidthScale = data.pinnedWidthScale > 0.0 ? data.pinnedWidthScale : defaults.pinnedWidthScale;
		pinnedHeightScale = data.pinnedHeightScale > 0.0 ? data.pinnedHeightScale : defaults.pinnedHeightScale;

		vaultPath = data.vaultPath != null ? data.vaultPath.trim() : defaults.vaultPath;
		attachmentsPath = data.attachmentsPath != null ? data.attachmentsPath.trim() : defaults.attachmentsPath;
		newNoteFolder = data.newNoteFolder != null ? data.newNoteFolder.trim() : defaults.newNoteFolder;
		String ext = data.newNoteExtension != null ? data.newNoteExtension.trim().toLowerCase(Locale.ROOT) : defaults.newNoteExtension;
		if (ext.startsWith(".")) {
			ext = ext.substring(1);
		}
		newNoteExtension = ("md".equals(ext) || "txt".equals(ext)) ? ext : defaults.newNoteExtension;

		renderMarkdown = data.renderMarkdown;
		markdownInPinnedNote = data.markdownInPinnedNote;
		renderImages = data.renderImages;
		imagesInPinnedNote = data.imagesInPinnedNote;
		maxImageSize = data.maxImageSize >= 16 ? Math.min(data.maxImageSize, 2048) : defaults.maxImageSize;
		imageCacheMB = data.imageCacheMB >= 1 ? Math.min(data.imageCacheMB, 512) : defaults.imageCacheMB;
		renderMermaid = data.renderMermaid;
		mermaidInPinnedNote = data.mermaidInPinnedNote;

		String fm = data.frontmatterDisplay != null ? data.frontmatterDisplay.trim().toLowerCase(Locale.ROOT) : defaults.frontmatterDisplay;
		frontmatterDisplay = ("hidden".equals(fm) || "collapsed".equals(fm) || "expanded".equals(fm)) ? fm : defaults.frontmatterDisplay;
		watchFiles = data.watchFiles;
	}

	public static void save() {
		Path path = getFilePath();
		try {
			if (fileBroken) {
				backUpBrokenFile(path);
				fileBroken = false;
			}
			String json = GSON.toJson(Data.fromCurrent());
			Path canonicalPath = FileUtils.writeStringAtomic(path, json);
			if (canonicalPath != null) {
				// Self-write suppression prevents the watcher from reloading the config
				// and invalidating caches after every pinned-note drag/resize.
				Notes.recordSelfWrite(canonicalPath, Files.getLastModifiedTime(canonicalPath).toMillis(), Files.size(canonicalPath));
			}
		} catch (IOException e) {
			Notes.LOGGER.error("Failed to save config {}", path, e);
		}
	}

	/** Copies the file to the first free name of the form notes_md.json.broken, notes_md.json.broken2, ... */
	private static void backUpBrokenFile(Path path) throws IOException {
		if (!Files.exists(path)) {
			return;
		}
		Path backup = path.resolveSibling(path.getFileName() + ".broken");
		for (int i = 2; Files.exists(backup); i++) {
			backup = path.resolveSibling(path.getFileName() + ".broken" + i);
		}
		Files.copy(path, backup);
		Notes.LOGGER.warn("Saved the unreadable config as {}", backup);
	}

	public static Path getFilePath() {
		if (configFilePath == null) {
			configFilePath = FabricLoader.getInstance().getConfigDir().resolve(Notes.MODID + ".json");
		}
		return configFilePath;
	}

	/** The settings as they are written to the file. */
	public static final class Data {
		private String dateFormatComment = "The date format used in timestamps. Uses Unicode CLDR syntax.";
		public String dateFormat = "M/d/yy h:mm a";

		private String useInGameEditorComment = "Determines whether the in-game editor or the system's default program for the file type will be used to edit notes.";
		public boolean useInGameEditor = true;

		private String useInGameViewerComment = "Determines whether the in-game viewer or the system's default program for the file type will be used to view notes.";
		public boolean useInGameViewer = true;

		private String pinnedNotePositionComment = "The HUD position of a pinned note. Values: top_left, top_right, center_left, center_right, bottom_left, bottom_right";
		public String pinnedNotePosition = "center_right";

		private String pinnedNoteXComment = "Custom X position of the pinned note as a fraction of the screen width (0-1, or -1 to use pinnedNotePosition). Drag the note while chat is open to change it.";
		public Double pinnedNoteX = -1.0;

		private String pinnedNoteYComment = "Custom Y position of the pinned note as a fraction of the screen height (0-1, or -1 to use pinnedNotePosition). Drag the note while chat is open to change it.";
		public Double pinnedNoteY = -1.0;

		private String pinnedWidthScaleComment = "The exact width of a pinned note as a fraction of the screen's width. Can also be changed by dragging the sidebar edge while chat is open.";
		public double pinnedWidthScale = 0.2;

		private String pinnedHeightScaleComment = "The maximum percentage of the screen's display height that a pinned note can take up. Can also be changed by dragging the sidebar edge while chat is open.";
		public double pinnedHeightScale = 1.0;

		private String vaultPathComment = "Absolute path to an Obsidian vault (or Markdown folder). When set and valid, replaces the Global scope recursively.";
		public String vaultPath = "";

		private String attachmentsPathComment = "Optional absolute path to an Obsidian attachments folder. Leave empty to auto-detect from .obsidian/app.json when vaultPath is inside an Obsidian vault.";
		public String attachmentsPath = "";

		private String newNoteFolderComment = "Folder for new Global notes, relative to vaultPath. Leave empty to use the vault's own 'Default location for new notes' setting.";
		public String newNoteFolder = "";

		private String newNoteExtensionComment = "File extension for newly created notes ('md' or 'txt').";
		public String newNoteExtension = "md";

		private String renderMarkdownComment = "Render Obsidian-flavored Markdown in the note viewer and editor preview.";
		public boolean renderMarkdown = true;

		private String markdownInPinnedNoteComment = "Render Markdown formatting in the pinned HUD note.";
		public boolean markdownInPinnedNote = true;

		private String renderImagesComment = "Render embedded local images in the note viewer.";
		public boolean renderImages = true;

		private String imagesInPinnedNoteComment = "Render embedded local images in the pinned HUD note.";
		public boolean imagesInPinnedNote = true;

		private String maxImageSizeComment = "Maximum pixel dimension (width or height) to downscale loaded note images to.";
		public int maxImageSize = 256;

		private String imageCacheMBComment = "Maximum texture cache memory budget in megabytes for rendered note images.";
		public int imageCacheMB = 16;

		private String renderMermaidComment = "Render Mermaid diagrams (flowchart, sequenceDiagram, stateDiagram, erDiagram, journey, mindmap, architecture, pie) in the note viewer.";
		public boolean renderMermaid = true;

		private String mermaidInPinnedNoteComment = "Render Mermaid diagrams in the pinned HUD note.";
		public boolean mermaidInPinnedNote = true;

		private String frontmatterDisplayComment = "How YAML frontmatter is displayed: 'hidden', 'collapsed', or 'expanded'.";
		public String frontmatterDisplay = "collapsed";

		private String watchFilesComment = "Watch note directories, the Obsidian vault, and notes_md.json for live hot-reload.";
		public boolean watchFiles = true;

		public Data() {
		}

		public boolean sameAs(Data other) {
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
