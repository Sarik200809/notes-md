package dev.sarik.notesmd.note;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitOption;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import dev.sarik.notesmd.NotesMd;
import dev.sarik.notesmd.config.NotesConfig;
import dev.sarik.notesmd.markdown.MarkdownLayout;
import dev.sarik.notesmd.markdown.MarkdownParser;
import dev.sarik.notesmd.markdown.ParsedDocument;
import dev.sarik.notesmd.markdown.RenderedDocument;
import dev.sarik.notesmd.util.NotesToast;
import dev.sarik.notesmd.util.StoragePaths;
import dev.sarik.notesmd.util.TextFiles;
import dev.sarik.notesmd.util.TextPreserve;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.resources.language.I18n;

/**
 * Represents a single Markdown or plain-text note with lazy loading, atomic persistence,
 * Obsidian vault integration, Markdown/HUD render caches, and encoding-safe task toggling.
 */
public class Note {

	private static final int PREVIEW_READ_BYTES = 2048;
	private static final int MAX_WALK_DEPTH = 16;

	private static final Set<String> WINDOWS_RESERVED_NAMES = Set.of(
			"CON", "PRN", "AUX", "NUL",
			"COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
			"LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9");

	private static DateTimeFormatter cachedDateFormatter;
	private static long cachedDateFormatterRev = -1L;

	private String title;
	private String rawText;
	private boolean bodyLoaded;
	private boolean loadFailed;
	private Charset sourceCharset;
	private boolean sourceHasBom;

	private NoteScope scope;
	private File diskFile;
	private NoteScope diskScope;
	private Path diskPath;

	private File saveFile;
	private File saveDir;
	private String extension;
	private String relativeFolder = "";

	private Path canonicalPath;
	private long lastModified;
	private long fileSize;

	private String cachedLastModifiedStr;
	private long cachedLastModifiedRev = -1L;
	private String cachedLastModifiedLang;

	private String previewSource;
	private boolean previewLoaded;
	private String cachedPreviewLine;
	private int cachedPreviewWidth = -1;

	private long contentVersion = 1L;
	private String cachedContentHash;
	private long cachedContentHashVersion = -1L;

	private ParsedDocument parsedDoc;
	private long parsedDocVersion = -1L;

	private RenderedDocument viewerDoc;
	private boolean viewerDocRenderMd;
	private RenderedDocument hudDoc;
	private boolean hudDocRenderMd;
	private boolean hudDocRenderImg;
	private boolean hudDocRenderMermaid;

	public Note(String title, String text, NoteScope scope) {
		this(title, text, scope, null, NotesConfig.newNoteExtension);
	}

	public Note(String title, String text, NoteScope scope, File customSaveDir, String extension) {
		this.title = title != null ? title : "New Note";
		this.rawText = text != null ? text : "";
		this.bodyLoaded = true;
		this.sourceCharset = StandardCharsets.UTF_8;
		this.sourceHasBom = false;
		this.scope = scope != null ? scope : NoteScope.GLOBAL;
		this.saveDir = customSaveDir != null ? customSaveDir : this.scope.newNoteDirectory(null);
		this.extension = normalizeExtension(extension);
		this.previewSource = extractPreviewSnippet(this.rawText);
		this.previewLoaded = true;
		this.lastModified = System.currentTimeMillis();
		this.relativeFolder = computeRelativeFolder(this.saveDir, this.scope);

		updateSaveFile();
	}

	public Note(File file) {
		pointAt(file);
		reloadFromDisk();
	}

	private Note(File file, NoteScope scope, String relativeFolder, long lastModified, long fileSize) {
		NoteScope resolvedScope = scope != null ? scope : NoteScope.fromParentDirectory(file.getParentFile());
		setDiskFile(file, resolvedScope);
		this.saveFile = file;
		this.saveDir = file.getParentFile();
		this.scope = this.diskScope;
		this.title = StoragePaths.baseName(file);
		this.extension = normalizeExtension(StoragePaths.extensionOf(file));
		this.relativeFolder = relativeFolder != null ? relativeFolder : "";
		this.canonicalPath = this.diskPath;
		this.lastModified = lastModified;
		this.fileSize = fileSize;
		this.bodyLoaded = false;
		this.rawText = null;
		this.previewSource = null;
		this.previewLoaded = false;
	}

	/**
	 * Constructs a lazily-loaded note from directory metadata only (zero file reads until
	 * the preview or full body is actually requested).
	 */
	public static Note fromDiskLazy(File file, NoteScope scope, String relativeFolder, long lastModified, long fileSize) {
		return new Note(file, scope, relativeFolder, lastModified, fileSize);
	}

	public static Note fromPath(Path path) {
		return new Note(path.toFile());
	}

	public void ensureLoaded() {
		if (!bodyLoaded) {
			reloadFromDisk();
		}
	}

	public boolean isBodyLoaded() {
		return bodyLoaded;
	}

	public void reloadFromDisk() {
		Path p = diskFile != null ? diskFile.toPath() : null;
		if (p != null && Files.isRegularFile(p)) {
			try {
				lastModified = Files.getLastModifiedTime(p).toMillis();
				fileSize = Files.size(p);
				TextFiles.Decoded decoded = TextFiles.readWithMeta(p);
				rawText = decoded.text();
				sourceCharset = decoded.charset();
				sourceHasBom = decoded.hasBom();
				loadFailed = false;
			} catch (IOException e) {
				NotesMd.LOGGER.warn("Failed to read note {}", p, e);
				loadFailed = true;
			}
		}
		if (rawText == null) {
			rawText = "";
		}
		bodyLoaded = true;
		previewSource = extractPreviewSnippet(rawText);
		previewLoaded = true;
		cachedPreviewLine = null;
		cachedPreviewWidth = -1;
		cachedLastModifiedStr = null;
		bumpContentVersion();
	}

	public void repointPath(Path newPath) {
		pointAt(newPath.toFile());
		reloadFromDisk();
	}

	/** Restores unsaved title and scope changes back to the file currently on disk. */
	public void revertToDiskFile() {
		if (diskFile != null) {
			pointAt(diskFile, diskScope);
		}
	}

	private void pointAt(File file) {
		pointAt(file, NoteScope.fromParentDirectory(file.getParentFile()));
	}

	private void pointAt(File file, NoteScope fileScope) {
		setDiskFile(file, fileScope);
		this.saveFile = file;
		this.saveDir = file.getParentFile();
		this.title = StoragePaths.baseName(file);
		this.extension = normalizeExtension(StoragePaths.extensionOf(file));
		this.scope = fileScope;
		this.relativeFolder = computeRelativeFolder(this.saveDir, this.scope);
		this.canonicalPath = this.diskPath;
	}

	private void setDiskFile(File file, NoteScope fileScope) {
		this.diskFile = file;
		this.diskScope = fileScope;
		this.diskPath = StoragePaths.canonicalize(file.toPath());
	}

	public Note setTitle(String newTitle) {
		this.title = newTitle != null ? newTitle : "";
		updateSaveFile();
		return this;
	}

	public Note setText(String text) {
		this.rawText = text != null ? text : "";
		this.bodyLoaded = true;
		this.previewSource = extractPreviewSnippet(this.rawText);
		this.previewLoaded = true;
		this.cachedPreviewLine = null;
		this.cachedPreviewWidth = -1;
		bumpContentVersion();
		return this;
	}

	public Note setScope(NoteScope newScope) {
		if (newScope != null && newScope != this.scope) {
			this.scope = newScope;
			this.saveDir = diskFile != null && diskScope == newScope
					? diskFile.getParentFile()
					: this.scope.newNoteDirectory(null);
			this.relativeFolder = computeRelativeFolder(this.saveDir, this.scope);
			updateSaveFile();
		} else if (this.scope == null) {
			catchNullScope();
			updateSaveFile();
		}
		return this;
	}

	public String getTitle() {
		return title;
	}

	public String getRawText() {
		ensureLoaded();
		return rawText;
	}

	public String getFilteredText() {
		return TextPreserve.filter(getRawText());
	}

	/** Path of the note's file on disk, ignoring unsaved title/scope edits. Null if never saved. */
	public Path getDiskPath() {
		return diskPath;
	}

	public boolean isLoadFailed() {
		return loadFailed;
	}

	public boolean isChangedOnDisk() {
		return diskFile != null
				&& (!diskFile.isFile() || diskFile.lastModified() != lastModified || diskFile.length() != fileSize);
	}

	public File getSaveFile() {
		return saveFile;
	}

	public Path getCanonicalPath() {
		if (canonicalPath == null && saveFile != null) {
			canonicalPath = StoragePaths.canonicalize(saveFile.toPath());
		}
		return canonicalPath;
	}

	public NoteScope getScope() {
		return scope;
	}

	public String getExtension() {
		return extension;
	}

	public String getRelativeFolder() {
		return relativeFolder;
	}

	public long getContentVersion() {
		return contentVersion;
	}

	public void invalidateRenderCaches() {
		viewerDoc = null;
		hudDoc = null;
	}

	public void invalidateAllCaches() {
		parsedDoc = null;
		parsedDocVersion = -1L;
		viewerDoc = null;
		hudDoc = null;
	}

	private void bumpContentVersion() {
		contentVersion++;
		parsedDoc = null;
		parsedDocVersion = -1L;
		viewerDoc = null;
		hudDoc = null;
		cachedContentHash = null;
		cachedContentHashVersion = -1L;
	}

	public ParsedDocument getOrParseDocument() {
		ensureLoaded();
		if (parsedDoc != null && parsedDocVersion == contentVersion) {
			return parsedDoc;
		}
		parsedDoc = MarkdownParser.parse(rawText);
		parsedDocVersion = contentVersion;
		return parsedDoc;
	}

	public RenderedDocument getOrBuildViewerDocument(Font font, int width, BitSet foldOverrides) {
		ensureLoaded();
		long foldHash = MarkdownLayout.computeFoldHash(foldOverrides);
		long cfgRev = NotesConfig.getRevision();
		boolean renderMd = NotesConfig.renderMarkdown;
		if (viewerDoc != null
				&& viewerDoc.contentVersion() == contentVersion
				&& viewerDoc.layoutWidth() == width
				&& viewerDoc.foldStateHash() == foldHash
				&& viewerDoc.configRevision() == cfgRev
				&& viewerDocRenderMd == renderMd) {
			return viewerDoc;
		}
		MarkdownLayout.Options opts = MarkdownLayout.Options.forViewer(getCanonicalPath(), contentVersion);
		if (!renderMd) {
			viewerDoc = MarkdownLayout.layoutPlainText(getFilteredText(), font, width, opts);
		} else {
			ParsedDocument parsed = getOrParseDocument();
			viewerDoc = MarkdownLayout.layout(parsed, font, width, foldOverrides, opts);
		}
		viewerDocRenderMd = renderMd;
		return viewerDoc;
	}

	public RenderedDocument getOrBuildHudDocument(Font font, int width) {
		ensureLoaded();
		long cfgRev = NotesConfig.getRevision();
		boolean md = NotesConfig.renderMarkdown && NotesConfig.markdownInPinnedNote;
		boolean img = NotesConfig.renderImages && NotesConfig.imagesInPinnedNote;
		boolean mmd = NotesConfig.renderMermaid && NotesConfig.mermaidInPinnedNote;
		if (hudDoc != null
				&& hudDoc.contentVersion() == contentVersion
				&& hudDoc.layoutWidth() == width
				&& hudDoc.configRevision() == cfgRev
				&& hudDocRenderMd == md
				&& hudDocRenderImg == img
				&& hudDocRenderMermaid == mmd) {
			return hudDoc;
		}
		MarkdownLayout.Options opts = MarkdownLayout.Options.forHud(getCanonicalPath(), contentVersion);
		if (md) {
			ParsedDocument parsed = getOrParseDocument();
			hudDoc = MarkdownLayout.layout(parsed, font, width, null, opts);
		} else {
			hudDoc = MarkdownLayout.layoutPlainText(getFilteredText(), font, width, opts);
		}
		hudDocRenderMd = md;
		hudDocRenderImg = img;
		hudDocRenderMermaid = mmd;
		return hudDoc;
	}

	public void updateSaveFile() {
		if (saveDir == null) {
			updateSaveDir();
		}
		saveFile = pointsAtDiskFile(saveDir, title)
				? diskFile
				: new File(saveDir, uncollidingSaveName(saveDir, title, diskPath) + "." + extension);
		canonicalPath = StoragePaths.canonicalize(saveFile.toPath());
	}

	private boolean pointsAtDiskFile(File targetDir, String targetTitle) {
		if (diskFile == null || targetDir == null || targetTitle == null) {
			return false;
		}
		Path dirCanon = StoragePaths.canonicalize(targetDir.toPath());
		Path diskParentCanon = diskFile.getParentFile() != null
				? StoragePaths.canonicalize(diskFile.getParentFile().toPath())
				: null;
		return targetTitle.equals(StoragePaths.baseName(diskFile))
				&& extension.equals(StoragePaths.extensionOf(diskFile))
				&& dirCanon != null && dirCanon.equals(diskParentCanon);
	}

	public void updateSaveDir() {
		if (scope != null) {
			saveDir = scope.newNoteDirectory(null);
		} else {
			catchNullScope();
		}
	}

	/**
	 * Returns a single-line preview truncated to {@code width} pixels.
	 * For lazily-loaded disk notes, reads only the first 2 KB on demand the first time a row is drawn.
	 */
	public String getPreview(int width) {
		if (cachedPreviewLine != null && cachedPreviewWidth == width) {
			return cachedPreviewLine;
		}
		if (!previewLoaded) {
			previewSource = diskFile != null ? readPreviewSnippet(diskFile.toPath()) : "";
			previewLoaded = true;
		}
		String preview = previewSource != null ? previewSource : "";
		Minecraft mc = Minecraft.getInstance();
		Font font = mc != null ? mc.font : null;
		if (font != null && width > 0 && font.width(preview) > width) {
			preview = ellipsize(font, preview, width);
		}
		cachedPreviewLine = preview;
		cachedPreviewWidth = width;
		return preview;
	}

	public long getLastModified() {
		return lastModified;
	}

	public long getFileSize() {
		return fileSize;
	}

	public String getLastModifiedString() {
		long rev = NotesConfig.getRevision();
		String langCode = currentLanguageCode();
		if (cachedLastModifiedStr != null
				&& cachedLastModifiedRev == rev
				&& langCode.equals(cachedLastModifiedLang)) {
			return cachedLastModifiedStr;
		}
		ZonedDateTime zdt = ZonedDateTime.ofInstant(Instant.ofEpochMilli(lastModified), ZoneId.systemDefault());
		cachedLastModifiedStr = I18n.get("notes_md.lastModified") + ": " + getDateFormatter().format(zdt);
		cachedLastModifiedRev = rev;
		cachedLastModifiedLang = langCode;
		return cachedLastModifiedStr;
	}

	private static String currentLanguageCode() {
		try {
			Minecraft mc = Minecraft.getInstance();
			if (mc != null && mc.getLanguageManager() != null) {
				String selected = mc.getLanguageManager().getSelected();
				return selected != null ? selected : "";
			}
		} catch (Exception ignored) {
		}
		return "";
	}

	private static DateTimeFormatter getDateFormatter() {
		long rev = NotesConfig.getRevision();
		if (cachedDateFormatter == null || cachedDateFormatterRev != rev) {
			try {
				cachedDateFormatter = DateTimeFormatter.ofPattern(NotesConfig.dateFormat);
			} catch (IllegalArgumentException e) {
				cachedDateFormatter = DateTimeFormatter.ofPattern("M/d/yy h:mm a");
			}
			cachedDateFormatterRev = rev;
		}
		return cachedDateFormatter;
	}

	public String getUncollidingSaveName(String name) {
		if (saveDir == null) {
			updateSaveDir();
		}
		return uncollidingSaveName(saveDir, name, diskPath);
	}

	private static String uncollidingSaveName(File dir, String name, Path ownPrevCanon) {
		String clean = sanitizeFileName(name);
		int dashes = 0;
		String candidate = clean;
		while (collidesInDir(dir, candidate, ownPrevCanon)) {
			dashes++;
			candidate = truncateUtf8(clean, Math.max(1, MAX_UTF8_STEM_BYTES - dashes)) + "-".repeat(dashes);
		}
		return candidate;
	}

	/** Truncates {@code text} to at most {@code maxBytes} UTF-8 bytes on code-point boundaries. */
	static String truncateUtf8(String text, int maxBytes) {
		if (text == null || maxBytes <= 0) {
			return "";
		}
		int bytes = 0;
		int offset = 0;
		while (offset < text.length()) {
			int cp = text.codePointAt(offset);
			int cpBytes = cp < 0x80 ? 1 : cp < 0x800 ? 2 : cp < 0x10000 ? 3 : 4;
			if (bytes + cpBytes > maxBytes) {
				break;
			}
			bytes += cpBytes;
			offset += Character.charCount(cp);
		}
		return text.substring(0, offset);
	}

	private static final int MAX_UTF8_STEM_BYTES = 220;

	private static String trimTrailingDotsAndSpaces(String s) {
		int end = s.length();
		while (end > 0 && (s.charAt(end - 1) == ' ' || s.charAt(end - 1) == '.')) {
			end--;
		}
		return s.substring(0, end);
	}

	private static boolean collidesInDir(File dir, String baseName, Path ownPrevCanon) {
		if (dir == null) {
			return false;
		}
		for (String ext : StoragePaths.NOTE_EXTENSIONS) {
			File f = new File(dir, baseName + "." + ext);
			if (f.exists()) {
				Path fCanon = StoragePaths.canonicalize(f.toPath());
				if (ownPrevCanon == null || !ownPrevCanon.equals(fCanon)) {
					return true;
				}
			}
		}
		return false;
	}

	public String getSaveName() {
		return addFileExtension(getUncollidingSaveName(title));
	}

	public String addFileExtension(String name) {
		return name + "." + extension;
	}

	/**
	 * Atomic UTF-8 save: writes via temp file, moves atomically, updates {@code title} to match
	 * the final sanitized/deduplicated filename stem, removes old file on rename/move,
	 * updates {@link NoteIndex}, and notifies {@link NotesMd#onNoteSaved(Note)}.
	 */
	public boolean save() {
		ensureLoaded();
		if (loadFailed) {
			NotesMd.LOGGER.error("Not saving {}: it could not be read, so saving would overwrite its content", diskFile);
			return false;
		}
		updateSaveFile();
		Path target = saveFile.toPath();
		try {
			Path newCanon = StoragePaths.writeStringAtomic(target, rawText);
			Path oldCanon = diskFile != null ? StoragePaths.canonicalize(diskFile.toPath()) : null;

			if (oldCanon != null && !oldCanon.equals(newCanon) && Files.exists(oldCanon)) {
				try {
					Files.deleteIfExists(oldCanon);
					NoteIndex.INSTANCE.removeFile(oldCanon);
				} catch (IOException e) {
					NotesMd.LOGGER.warn("Failed to delete previous note file {}: {}", oldCanon, e.getMessage());
				}
			}

			setDiskFile(saveFile, scope);
			this.title = StoragePaths.baseName(saveFile);
			this.canonicalPath = newCanon;
			this.sourceCharset = StandardCharsets.UTF_8;
			this.sourceHasBom = false;
			this.lastModified = Files.getLastModifiedTime(target).toMillis();
			this.fileSize = Files.size(target);
			this.cachedLastModifiedStr = null;
			this.previewSource = extractPreviewSnippet(rawText);
			this.previewLoaded = true;
			this.cachedPreviewLine = null;
			this.cachedPreviewWidth = -1;

			NotesMd.recordSelfWrite(newCanon, this.lastModified, this.fileSize);
			NoteIndex.INSTANCE.indexFile(newCanon, scopeRootForIndex(this.scope));
			NotesMd.onNoteSaved(this);
			return true;
		} catch (Exception e) {
			NotesMd.LOGGER.error("Failed to save note {}", target, e);
			return false;
		}
	}

	/**
	 * Saves draft edits (title, body, scope) without mutating this Note in-place unless the disk
	 * write succeeds. Prevents live HUD/viewer corruption if saving fails or is cancelled.
	 */
	public boolean saveDraft(String newTitle, String newText, NoteScope newScope) {
		return saveDraft(newTitle, newText, newScope, null);
	}

	/**
	 * Saves draft edits (title, body, scope, and optional target folder) without mutating this Note
	 * in-place unless the disk write succeeds. Prevents live HUD/viewer corruption if saving fails
	 * or is cancelled.
	 *
	 * @param targetRelativeFolder folder relative to the resolved scope root (empty for root),
	 *                             or {@code null} to preserve the note's existing folder on the same scope
	 */
	public boolean saveDraft(String newTitle, String newText, NoteScope newScope, String targetRelativeFolder) {
		ensureLoaded();
		if (loadFailed) {
			NotesMd.LOGGER.error("Not saving draft for {}: original file failed to load", diskFile);
			return false;
		}

		NoteScope targetScope = newScope != null ? newScope : (this.scope != null ? this.scope : NoteScope.GLOBAL);
		File targetDir;
		if (targetRelativeFolder != null) {
			targetDir = NoteScope.folderInScope(targetScope, targetRelativeFolder);
			if (targetDir == null) {
				NotesMd.LOGGER.warn("Refusing to save draft for {}: invalid target folder '{}'", diskFile, targetRelativeFolder);
				return false;
			}
		} else if (diskFile != null && diskScope == targetScope) {
			targetDir = diskFile.getParentFile();
		} else if (targetScope == this.scope && this.saveDir != null) {
			targetDir = this.saveDir;
		} else {
			targetDir = targetScope.newNoteDirectory(null);
		}
		if (targetDir == null) {
			targetDir = targetScope.newNoteDirectory(null);
		}

		String candidateTitle = newTitle != null ? newTitle : "";
		String candidateText = TextPreserve.applyEditorText(this.rawText, newText);
		File targetFile = pointsAtDiskFile(targetDir, candidateTitle)
				? diskFile
				: new File(targetDir, uncollidingSaveName(targetDir, candidateTitle, diskPath) + "." + extension);

		Path targetPath = targetFile.toPath();
		try {
			if (!Files.exists(targetDir.toPath())) {
				Files.createDirectories(targetDir.toPath());
			}
			Path newCanon = StoragePaths.writeStringAtomic(targetPath, candidateText);
			Path oldCanon = diskFile != null ? StoragePaths.canonicalize(diskFile.toPath()) : null;

			if (oldCanon != null && !oldCanon.equals(newCanon) && Files.exists(oldCanon)) {
				try {
					Files.deleteIfExists(oldCanon);
					NoteIndex.INSTANCE.removeFile(oldCanon);
				} catch (IOException e) {
					NotesMd.LOGGER.warn("Failed to delete previous note file {}: {}", oldCanon, e.getMessage());
				}
			}

			// Commit to in-memory state only after the write succeeded
			this.scope = targetScope;
			this.saveDir = targetDir;
			this.saveFile = targetFile;
			this.relativeFolder = computeRelativeFolder(targetDir, targetScope);
			setDiskFile(targetFile, targetScope);
			this.title = StoragePaths.baseName(targetFile);
			this.rawText = candidateText;
			this.bodyLoaded = true;
			this.sourceCharset = StandardCharsets.UTF_8;
			this.sourceHasBom = false;
			this.canonicalPath = newCanon;
			this.lastModified = Files.getLastModifiedTime(targetPath).toMillis();
			this.fileSize = Files.size(targetPath);
			this.cachedLastModifiedStr = null;
			this.previewSource = extractPreviewSnippet(candidateText);
			this.previewLoaded = true;
			this.cachedPreviewLine = null;
			this.cachedPreviewWidth = -1;
			bumpContentVersion();

			NotesMd.recordSelfWrite(newCanon, this.lastModified, this.fileSize);
			NoteIndex.INSTANCE.indexFile(newCanon, scopeRootForIndex(this.scope));
			NotesMd.onNoteSaved(this);
			return true;
		} catch (Exception e) {
			NotesMd.LOGGER.error("Failed to save draft for note {}", targetPath, e);
			return false;
		}
	}

	/**
	 * Toggles a Markdown task checkbox on the given 0-based source line, preserving the file's
	 * original line endings (CRLF/LF), charset, and BOM via {@link TextPreserve#replaceLinePreserving}
	 * and {@link TextFiles}.
	 */
	public boolean toggleTaskLine(int sourceLineIndex, char expectedState) {
		ensureLoaded();
		if (loadFailed || rawText == null || sourceLineIndex < 0) {
			return false;
		}
		String line = extractLineAt(rawText, sourceLineIndex);
		if (line == null) {
			return false;
		}
		int bracketIdx = findTaskBracketIndex(line);
		if (bracketIdx < 0 || bracketIdx + 2 >= line.length()) {
			return false;
		}
		char actual = line.charAt(bracketIdx + 1);
		char actualNorm = (actual == 'X') ? 'x' : actual;
		char expectedNorm = (expectedState == 'X') ? 'x' : expectedState;
		if (actualNorm != expectedNorm) {
			return false;
		}
		char nextState = (actualNorm == 'x') ? ' ' : 'x';
		String updatedLine = line.substring(0, bracketIdx + 1) + nextState + line.substring(bracketIdx + 2);
		String rebuilt = TextPreserve.replaceLinePreserving(rawText, sourceLineIndex, updatedLine);
		if (rebuilt == null) {
			return false;
		}

		String before = rawText;
		setText(rebuilt);
		if (!writePreservingEncoding()) {
			setText(before);
			NotesToast.saveFailed(saveFile != null ? saveFile.getName() : title);
			return false;
		}
		return true;
	}

	private boolean writePreservingEncoding() {
		if (diskFile == null || sourceCharset == null) {
			return save();
		}
		Path target = diskFile.toPath();
		try {
			byte[] encoded = TextFiles.encode(rawText, sourceCharset, sourceHasBom);
			Path newCanon = StoragePaths.writeBytesAtomic(target, encoded);
			this.canonicalPath = newCanon;
			this.lastModified = Files.getLastModifiedTime(target).toMillis();
			this.fileSize = Files.size(target);
			this.cachedLastModifiedStr = null;
			this.previewSource = extractPreviewSnippet(rawText);
			this.previewLoaded = true;
			this.cachedPreviewLine = null;
			this.cachedPreviewWidth = -1;

			NotesMd.recordSelfWrite(newCanon, this.lastModified, this.fileSize);
			NoteIndex.INSTANCE.indexFile(newCanon, scopeRootForIndex(this.scope));
			NotesMd.onNoteSaved(this);
			return true;
		} catch (Exception e) {
			NotesMd.LOGGER.error("Failed to write task toggle for {}", target, e);
			return false;
		}
	}

	private static String extractLineAt(String text, int targetLine) {
		int len = text.length();
		int currentLine = 0;
		int lineStart = 0;
		int i = 0;
		while (i <= len) {
			boolean atEnd = i == len;
			boolean isNewline = !atEnd && (text.charAt(i) == '\n' || text.charAt(i) == '\r');
			if (atEnd || isNewline) {
				if (currentLine == targetLine) {
					return text.substring(lineStart, i);
				}
				if (atEnd) {
					return null;
				}
				if (text.charAt(i) == '\r' && i + 1 < len && text.charAt(i + 1) == '\n') {
					i += 2;
				} else {
					i++;
				}
				lineStart = i;
				currentLine++;
				continue;
			}
			i++;
		}
		return null;
	}

	private static int findTaskBracketIndex(String line) {
		int i = 0;
		int n = line.length();
		while (i < n && (line.charAt(i) == ' ' || line.charAt(i) == '\t' || line.charAt(i) == '>')) {
			i++;
		}
		if (i >= n) return -1;
		char c = line.charAt(i);
		if ((c == '-' || c == '*' || c == '+') && i + 1 < n && (line.charAt(i + 1) == ' ' || line.charAt(i + 1) == '\t')) {
			i += 2;
		} else if (Character.isDigit(c)) {
			while (i < n && Character.isDigit(line.charAt(i))) i++;
			if (i + 1 < n && (line.charAt(i) == '.' || line.charAt(i) == ')') && (line.charAt(i + 1) == ' ' || line.charAt(i + 1) == '\t')) {
				i += 2;
			} else {
				return -1;
			}
		} else {
			return -1;
		}
		while (i < n && (line.charAt(i) == ' ' || line.charAt(i) == '\t')) i++;
		if (i + 2 < n && line.charAt(i) == '[' && line.charAt(i + 2) == ']') {
			return i;
		}
		return -1;
	}

	public boolean tryOpenExternal() {
		if (diskFile == null || !diskFile.isFile()) {
			return false;
		}
		StoragePaths.openExternally(diskFile);
		return true;
	}

	public boolean copy() {
		ensureLoaded();
		if (loadFailed) {
			return false;
		}
		return new Note(title + " Copy", rawText, scope, saveDir, extension).save();
	}

	public boolean delete() {
		if (diskFile != null && !deleteFile()) {
			return false;
		}
		NoteIndex.INSTANCE.removeFile(diskPath);
		NotesMd.onNoteDeleted(this);
		return true;
	}

	private boolean deleteFile() {
		Path vault = trashVault();
		if (vault == null) {
			return diskFile.delete();
		}
		try {
			Obsidian.moveToTrash(vault, diskFile.toPath());
			return true;
		} catch (IOException e) {
			NotesMd.LOGGER.error("Failed to move {} to the vault's trash folder", diskFile, e);
			return false;
		}
	}

	public boolean isDeletedToTrash() {
		return trashVault() != null;
	}

	private Path trashVault() {
		Path vault = NoteScope.obsidianVaultFor(diskPath);
		return Obsidian.keepsDeletedNotes(vault) ? vault : null;
	}

	public void openInObsidian() {
		if (NoteScope.obsidianVaultFor(diskPath) != null) {
			StoragePaths.openUri(Obsidian.openUri(diskPath));
		}
	}

	/**
	 * Creates an unsaved note titled "New Note" with empty text in {@code scope}, targeting
	 * {@code relativeFolder} (or {@code scope.newNoteDirectory(null)} when null or blank).
	 */
	public static Note forNewNoteInFolder(NoteScope scope, String relativeFolder) {
		NoteScope resolvedScope = scope != null ? scope : NoteScope.GLOBAL;
		File dir = (relativeFolder == null || relativeFolder.isBlank())
				? resolvedScope.newNoteDirectory(null)
				: NoteScope.folderInScope(resolvedScope, relativeFolder);
		if (dir == null) {
			dir = resolvedScope.newNoteDirectory(null);
		}
		return new Note("New Note", "", resolvedScope, dir, NotesConfig.newNoteExtension);
	}

	public static Note forMissingLink(String link, Note from) {
		NoteScope scope = from.scope != null ? from.scope : NoteScope.GLOBAL;
		Path current = from.diskPath != null ? from.diskPath.getParent() : null;
		Path newNotes = scope.newNoteDirectory(current).toPath();
		File rootFile = scope.currentSaveDirectory();
		Path root = rootFile != null ? StoragePaths.canonicalize(rootFile.toPath()) : null;
		if (root == null) {
			root = newNotes;
		}
		Obsidian.LinkTarget target = Obsidian.linkTarget(link, root, current, newNotes);
		Path folderPath = target.folder() != null ? target.folder() : newNotes;
		File folder = folderPath.toFile();
		return new Note(target.title(), "", scope, folder, NotesConfig.newNoteExtension);
	}

	public void catchNullScope() {
		scope = NoteScope.GLOBAL;
		saveDir = scope.currentSaveDirectory();
		NotesMd.LOGGER.error("No scope found for note '{}'. Falling back to Global scope.", getTitle());
	}

	public String getContentHash() {
		ensureLoaded();
		if (cachedContentHash != null && cachedContentHashVersion == contentVersion) {
			return cachedContentHash;
		}
		cachedContentHash = sha256Text(rawText != null ? rawText : "");
		cachedContentHashVersion = contentVersion;
		return cachedContentHash;
	}

	/** Computes the SHA-256 hex digest of a file's decoded text (matching {@link #getContentHash()} across encodings). */
	public static String sha256File(Path path) {
		if (path == null) {
			return null;
		}
		try {
			String decoded = TextFiles.read(path);
			return sha256Text(decoded);
		} catch (Exception e) {
			return null;
		}
	}

	public static String sha256Text(String text) {
		try {
			MessageDigest md = MessageDigest.getInstance("SHA-256");
			byte[] bytes = (text != null ? text : "").getBytes(StandardCharsets.UTF_8);
			return HexFormat.of().formatHex(md.digest(bytes));
		} catch (Exception e) {
			return "";
		}
	}

	/**
	 * Cross-platform safe filename sanitizer:
	 * strips invalid path chars ({@code /\:*?"<>|} and control characters),
	 * trims leading/trailing dots and whitespace, and prefixes {@code _} if the stem
	 * matches a Windows reserved device name (CON, PRN, AUX, NUL, COM1-9, LPT1-9).
	 */
	public static String sanitizeFileName(String rawName) {
		if (rawName == null) {
			return "New Note";
		}
		StringBuilder sb = new StringBuilder(rawName.length());
		for (int i = 0; i < rawName.length(); i++) {
			char c = rawName.charAt(i);
			if (c < 0x20 || c == 0x7F || isForbiddenFileChar(c)) {
				continue;
			}
			sb.append(c);
		}
		int start = 0;
		int end = sb.length();
		while (start < end && (sb.charAt(start) == ' ' || sb.charAt(start) == '.')) {
			start++;
		}
		while (end > start && (sb.charAt(end - 1) == ' ' || sb.charAt(end - 1) == '.')) {
			end--;
		}
		String cleaned = sb.substring(start, end);
		if (cleaned.isEmpty()) {
			return "New Note";
		}
		int firstDot = cleaned.indexOf('.');
		String stem = (firstDot >= 0 ? cleaned.substring(0, firstDot) : cleaned).toUpperCase(Locale.ROOT);
		if (WINDOWS_RESERVED_NAMES.contains(stem)) {
			cleaned = "_" + cleaned;
		}
		cleaned = trimTrailingDotsAndSpaces(truncateUtf8(cleaned, MAX_UTF8_STEM_BYTES));
		if (cleaned.isEmpty()) {
			return "New Note";
		}
		return cleaned;
	}

	private static boolean isForbiddenFileChar(char c) {
		return switch (c) {
			case '/', '\\', ':', '*', '?', '"', '<', '>', '|' -> true;
			default -> false;
		};
	}

	public boolean equals(Note note) {
		if (note == null) {
			return false;
		}
		if (this == note) {
			return true;
		}
		Path mine = getCanonicalPath();
		Path theirs = note.getCanonicalPath();
		return mine != null && mine.equals(theirs);
	}

	@Override
	public boolean equals(Object obj) {
		return obj instanceof Note other && equals(other);
	}

	@Override
	public int hashCode() {
		Path p = getCanonicalPath();
		return p != null ? p.hashCode() : 0;
	}

	public boolean isPinned() {
		Note pinned = NotesMd.pinnedNote;
		return pinned != null && equals(pinned);
	}

	public boolean isValidScope() {
		return scope == NoteScope.currentWorldScope() || scope == NoteScope.GLOBAL;
	}

	/**
	 * Lists notes recursively for both the active world/server scope and Global scope (vault or native).
	 * Uses purely lazy metadata loading (no file contents read on list construction) and refreshes {@link NoteIndex}.
	 */
	public static List<Note> listCurrentNotes() {
		List<Note> notes = new ArrayList<>();
		NoteIndex newIndex = new NoteIndex();
		NoteScope activeScope = NoteScope.hasValidWorldScope() ? NoteScope.currentWorldScope() : null;

		walkRoots(currentIndexWalkRoots(), (root, file, lastModified, size, relativeFolder) -> {
			Path fileName = file.getFileName();
			if (fileName != null && StoragePaths.isNoteFileName(fileName.toString())) {
				NoteScope noteScope = root.globalScope() ? NoteScope.GLOBAL : activeScope;
				notes.add(fromDiskLazy(file.toFile(), noteScope, relativeFolder, lastModified, size));
			}
			newIndex.indexFile(file, root.path());
		});

		NoteIndex.INSTANCE.replaceFrom(newIndex);
		notes.sort(Comparator.comparingLong(Note::getLastModified).reversed());
		return notes;
	}

	/** Alias for {@link #listCurrentNotes()}. */
	public static List<Note> getCurrentNotes() {
		return listCurrentNotes();
	}

	/** One existing folder (empty or not) below a scope root; {@code relativePath} uses {@code /} separators. */
	public record FolderEntry(NoteScope scope, String relativePath) {
	}

	/**
	 * Pure-Java folder-path validation. Normalizes {@code \} to {@code /}, collapses repeated
	 * {@code /}, and strips leading/trailing {@code /} and whitespace, then requires every
	 * segment to be a usable folder name (no {@code .}/{@code ..}, no hidden dot folders, no
	 * trailing dot/space, no control or forbidden characters, no Windows reserved names).
	 */
	public static boolean isValidFolderPath(String relativePath) {
		String normalized = normalizeFolderPath(relativePath);
		if (normalized.isEmpty()) {
			return false;
		}
		for (String segment : normalized.split("/", -1)) {
			if (segment.isEmpty() || segment.equals(".") || segment.equals("..")) {
				return false;
			}
			if (segment.startsWith(".") || segment.endsWith(".") || segment.endsWith(" ")) {
				return false;
			}
			for (int i = 0; i < segment.length(); i++) {
				char c = segment.charAt(i);
				if (c < 0x20 || c == 0x7F || ":*?\"<>|".indexOf(c) >= 0) {
					return false;
				}
			}
			int dot = segment.indexOf('.');
			String stem = (dot >= 0 ? segment.substring(0, dot) : segment).toUpperCase(Locale.ROOT);
			if (WINDOWS_RESERVED_NAMES.contains(stem)) {
				return false;
			}
		}
		return true;
	}

	static String normalizeFolderPath(String relativePath) {
		if (relativePath == null) {
			return "";
		}
		String path = relativePath.replace('\\', '/').replaceAll("/{2,}", "/");
		int start = 0;
		int end = path.length();
		while (start < end && (path.charAt(start) == '/' || Character.isWhitespace(path.charAt(start)))) {
			start++;
		}
		while (end > start && (path.charAt(end - 1) == '/' || Character.isWhitespace(path.charAt(end - 1)))) {
			end--;
		}
		return path.substring(start, end);
	}

	private static Path resolveFolderUnder(Path root, String normalized) {
		if (root == null || normalized == null || normalized.isEmpty()) {
			return null;
		}
		Path rootCanon = StoragePaths.canonicalize(root.toAbsolutePath().normalize());
		if (rootCanon == null) {
			return null;
		}
		Path resolved = rootCanon.resolve(normalized).normalize();
		return resolved.startsWith(rootCanon) && !resolved.equals(rootCanon) ? resolved : null;
	}

	/** Every subdirectory below {@code root} (empty or not), sorted, {@code /} separated, hidden dirs skipped. */
	static List<String> listFoldersUnder(Path root) {
		if (root == null || !Files.isDirectory(root)) {
			return List.of();
		}
		Path rootCanon = StoragePaths.canonicalize(root);
		if (rootCanon == null) {
			rootCanon = root.toAbsolutePath().normalize();
		}
		Path rootPath = rootCanon;
		List<String> folders = new ArrayList<>();
		try {
			Files.walkFileTree(rootPath, EnumSet.noneOf(FileVisitOption.class), MAX_WALK_DEPTH, new SimpleFileVisitor<>() {
				@Override
				public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
					if (!dir.equals(rootPath)) {
						Path fn = dir.getFileName();
						if (fn != null && StoragePaths.isHiddenOrSystemDir(fn.toString())) {
							return FileVisitResult.SKIP_SUBTREE;
						}
						folders.add(rootPath.relativize(dir).toString().replace('\\', '/'));
					}
					return FileVisitResult.CONTINUE;
				}

				@Override
				public FileVisitResult visitFileFailed(Path file, IOException exc) {
					return FileVisitResult.CONTINUE;
				}
			});
		} catch (IOException ignored) {
		}
		return folders.stream().distinct()
				.sorted(String.CASE_INSENSITIVE_ORDER.thenComparing(Comparator.naturalOrder()))
				.toList();
	}

	static boolean createFolderUnder(Path root, String relativePath) {
		if (root == null || !isValidFolderPath(relativePath)) {
			return false;
		}
		Path target = resolveFolderUnder(root, normalizeFolderPath(relativePath));
		if (target == null) {
			return false;
		}
		try {
			Files.createDirectories(target);
			return Files.isDirectory(target);
		} catch (IOException e) {
			return false;
		}
	}

	/**
	 * Moves {@code src} to {@code dst}; for a case-only rename on a case-insensitive filesystem
	 * ({@code sameFile} but a different name) goes via a temporary sibling so the new case sticks,
	 * rolling back to the original name if the second move fails.
	 */
	static void moveFolder(Path src, Path dst, boolean sameFile, String oldNorm, String newNorm) throws IOException {
		if (dst.getParent() != null) {
			Files.createDirectories(dst.getParent());
		}
		if (sameFile && oldNorm != null && newNorm != null && !oldNorm.equals(newNorm)) {
			Path parent = dst.getParent() != null ? dst.getParent() : src.getParent();
			Path tmp = parent.resolve(".notes-md-rename-" + UUID.randomUUID());
			int guard = 0;
			while (Files.exists(tmp, LinkOption.NOFOLLOW_LINKS) && guard++ < 100) {
				tmp = parent.resolve(".notes-md-rename-" + UUID.randomUUID());
			}
			Files.move(src, tmp);
			try {
				Files.move(tmp, dst);
			} catch (IOException e) {
				try {
					Files.move(tmp, src);
				} catch (IOException ignored) {
				}
				throw e;
			}
		} else {
			Files.move(src, dst);
		}
	}

	static boolean renameFolderUnder(Path root, String oldRel, String newRel) {
		if (root == null || !isValidFolderPath(oldRel) || !isValidFolderPath(newRel)) {
			return false;
		}
		String oldNorm = normalizeFolderPath(oldRel);
		String newNorm = normalizeFolderPath(newRel);
		if (oldNorm.equals(newNorm)) {
			return true;
		}
		Path src = resolveFolderUnder(root, oldNorm);
		Path dst = resolveFolderUnder(root, newNorm);
		if (src == null || dst == null || !Files.isDirectory(src)) {
			return false;
		}
		boolean sameFile = false;
		try {
			sameFile = Files.isSameFile(src, dst);
		} catch (IOException ignored) {
		}
		Path srcCanon = StoragePaths.canonicalize(src);
		Path dstCanon = StoragePaths.canonicalize(dst);
		if (!sameFile && srcCanon != null && dstCanon != null && dstCanon.startsWith(srcCanon)) {
			return false;
		}
		if (Files.exists(dst) && !sameFile) {
			return false;
		}
		try {
			moveFolder(src, dst, sameFile, oldNorm, newNorm);
			return true;
		} catch (IOException e) {
			return false;
		}
	}

	static boolean deleteFolderUnder(Path root, String rel, Path trashVault) {
		if (root == null || !isValidFolderPath(rel)) {
			return false;
		}
		Path target = resolveFolderUnder(root, normalizeFolderPath(rel));
		if (target == null) {
			return false;
		}
		if (Files.isSymbolicLink(target)) {
			try {
				Files.deleteIfExists(target);
				return !Files.exists(target, LinkOption.NOFOLLOW_LINKS);
			} catch (IOException e) {
				return false;
			}
		}
		if (!Files.isDirectory(target)) {
			return false;
		}
		if (trashVault != null) {
			List<Path> files = new ArrayList<>();
			List<Path> symlinks = new ArrayList<>();
			List<Path> dirs = new ArrayList<>();
			try {
				Files.walkFileTree(target, new SimpleFileVisitor<>() {
					@Override
					public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
						if (attrs.isSymbolicLink()) {
							symlinks.add(dir);
							return FileVisitResult.SKIP_SUBTREE;
						}
						dirs.add(dir);
						return FileVisitResult.CONTINUE;
					}

					@Override
					public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
						if (attrs.isSymbolicLink()) {
							symlinks.add(file);
						} else if (attrs.isRegularFile()) {
							files.add(file);
						}
						return FileVisitResult.CONTINUE;
					}

					@Override
					public FileVisitResult visitFileFailed(Path file, IOException exc) {
						return FileVisitResult.CONTINUE;
					}
				});
			} catch (IOException e) {
				return false;
			}
			try {
				for (Path file : files) {
					Obsidian.moveToTrash(trashVault, file);
				}
				for (Path link : symlinks) {
					Files.deleteIfExists(link);
				}
			} catch (IOException e) {
				return false;
			}
			dirs.sort(Comparator.comparingInt(Path::getNameCount).reversed());
			for (Path dir : dirs) {
				try {
					Files.deleteIfExists(dir);
				} catch (IOException e) {
					return false;
				}
			}
			return !Files.exists(target);
		}
		List<Path> all = new ArrayList<>();
		try {
			Files.walkFileTree(target, new SimpleFileVisitor<>() {
				@Override
				public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
					all.add(dir);
					return FileVisitResult.CONTINUE;
				}

				@Override
				public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
					all.add(file);
					return FileVisitResult.CONTINUE;
				}

				@Override
				public FileVisitResult visitFileFailed(Path file, IOException exc) {
					return FileVisitResult.CONTINUE;
				}
			});
		} catch (IOException e) {
			return false;
		}
		all.sort(Comparator.comparingInt(Path::getNameCount).reversed());
		for (Path path : all) {
			try {
				Files.deleteIfExists(path);
			} catch (IOException e) {
				return false;
			}
		}
		return !Files.exists(target);
	}

	/** Every folder (empty or not) in the active world/server scope and in Global scope. */
	public static List<FolderEntry> listCurrentFolders() {
		List<FolderEntry> folders = new ArrayList<>();
		if (NoteScope.hasValidWorldScope()) {
			NoteScope activeScope = NoteScope.currentWorldScope();
			for (String rel : listFoldersInScope(activeScope)) {
				folders.add(new FolderEntry(activeScope, rel));
			}
		}
		for (String rel : listFoldersInScope(NoteScope.GLOBAL)) {
			folders.add(new FolderEntry(NoteScope.GLOBAL, rel));
		}
		return folders;
	}

	public static List<String> listFoldersInScope(NoteScope scope) {
		NoteScope resolvedScope = scope != null ? scope : NoteScope.GLOBAL;
		File dir = resolvedScope.currentSaveDirectory();
		if (dir == null) {
			return List.of();
		}
		return listFoldersUnder(dir.toPath());
	}

	public static boolean createFolder(NoteScope scope, String relativePath) {
		if (!isValidFolderPath(relativePath)) {
			return false;
		}
		String normalized = normalizeFolderPath(relativePath);
		NoteScope resolvedScope = scope != null ? scope : NoteScope.GLOBAL;
		File target = NoteScope.folderInScope(resolvedScope, normalized);
		if (target == null) {
			return false;
		}
		try {
			Files.createDirectories(target.toPath());
		} catch (IOException e) {
			return false;
		}
		NotesMd.syncWatcherRoots();
		return true;
	}

	public static boolean renameFolder(NoteScope scope, String oldRelativePath, String newRelativePath) {
		if (!isValidFolderPath(oldRelativePath) || !isValidFolderPath(newRelativePath)) {
			return false;
		}
		String oldNorm = normalizeFolderPath(oldRelativePath);
		String newNorm = normalizeFolderPath(newRelativePath);
		if (oldNorm.equals(newNorm)) {
			return true;
		}
		NoteScope resolvedScope = scope != null ? scope : NoteScope.GLOBAL;
		File srcFile = NoteScope.folderInScope(resolvedScope, oldNorm);
		File dstFile = NoteScope.folderInScope(resolvedScope, newNorm);
		if (srcFile == null || dstFile == null) {
			return false;
		}
		Path src = srcFile.toPath();
		Path dst = dstFile.toPath();
		NotesMd.unregisterWatchedSubtree(src);
		try {
			if (!Files.isDirectory(src)) {
				return false;
			}
			Path srcCanon = StoragePaths.canonicalize(src);
			Path dstCanon = StoragePaths.canonicalize(dst);
			boolean sameFile = false;
			try {
				sameFile = Files.isSameFile(src, dst);
			} catch (IOException ignored) {
			}
			if (!sameFile && srcCanon != null && dstCanon != null && dstCanon.startsWith(srcCanon)) {
				return false;
			}
			if (Files.exists(dst) && !sameFile) {
				return false;
			}
			try {
				moveFolder(src, dst, sameFile, oldNorm, newNorm);
			} catch (IOException e) {
				return false;
			}
			if (NotesMd.pinnedNote != null) {
				Path pinnedPath = NotesMd.pinnedNote.getDiskPath();
				if (pinnedPath != null && srcCanon != null) {
					Path pinnedCanon = StoragePaths.canonicalize(pinnedPath);
					if (pinnedCanon != null && pinnedCanon.startsWith(srcCanon)) {
						NotesMd.pinnedNote.repointPath(dst.resolve(srcCanon.relativize(pinnedCanon)));
					}
				}
			}
			rebuildIndexOnly();
			return true;
		} finally {
			NotesMd.syncWatcherRoots();
		}
	}

	public static boolean deleteFolder(NoteScope scope, String relativePath) {
		if (!isValidFolderPath(relativePath)) {
			return false;
		}
		String normalized = normalizeFolderPath(relativePath);
		NoteScope resolvedScope = scope != null ? scope : NoteScope.GLOBAL;
		File targetFile = NoteScope.folderInScope(resolvedScope, normalized);
		File rootFile = resolvedScope.currentSaveDirectory();
		if (targetFile == null || rootFile == null) {
			return false;
		}
		Path target = targetFile.toPath();
		NotesMd.unregisterWatchedSubtree(target);
		try {
			Path rootCanon = StoragePaths.canonicalize(rootFile.toPath());
			Path targetCanon = StoragePaths.canonicalize(target);
			boolean isSymlink = Files.isSymbolicLink(target);
			boolean targetOk;
			if (isSymlink) {
				Path parent = target.getParent();
				Path parentCanon = parent != null ? StoragePaths.canonicalize(parent) : null;
				targetOk = parentCanon != null && rootCanon != null && parentCanon.startsWith(rootCanon);
			} else {
				targetOk = Files.isDirectory(target) && targetCanon != null && rootCanon != null
						&& targetCanon.startsWith(rootCanon) && !targetCanon.equals(rootCanon);
			}
			if (!targetOk) {
				return false;
			}
			Path trashVault = null;
			if (resolvedScope == NoteScope.GLOBAL) {
				Path vault = NoteScope.obsidianVaultFor(target);
				if (vault != null && Obsidian.keepsDeletedNotes(vault)) {
					trashVault = vault;
				}
			}
			if (!deleteFolderUnder(rootCanon, normalized, trashVault)) {
				return false;
			}
			return true;
		} finally {
			Note pinned = NotesMd.pinnedNote;
			if (pinned != null) {
				Path pinnedPath = pinned.getDiskPath();
				Path targetCanon2 = StoragePaths.canonicalize(target);
				boolean underTarget = false;
				if (pinnedPath != null) {
					Path pinnedCanon = StoragePaths.canonicalize(pinnedPath);
					underTarget = (targetCanon2 != null && pinnedCanon != null
							&& pinnedCanon.startsWith(targetCanon2))
							|| pinnedPath.startsWith(target);
				}
				if (pinnedPath != null && (underTarget || !Files.exists(pinnedPath))) {
					NotesMd.pinnedNote = null;
					dev.sarik.notesmd.gui.PinnedNoteHud.clearCachedState();
				}
			}
			rebuildIndexOnly();
			NotesMd.syncWatcherRoots();
		}
	}

	/**
	 * Moves this note's file into {@code targetRelativeFolder} (null/blank means the scope root)
	 * within {@code this.scope}, preserving its exact bytes/encoding.
	 */
	public boolean moveToFolder(String targetRelativeFolder) {
		if (diskFile == null || !diskFile.isFile()) {
			return false;
		}
		String normalized = "";
		if (targetRelativeFolder != null && !targetRelativeFolder.isBlank()) {
			normalized = normalizeFolderPath(targetRelativeFolder);
			if (!normalized.isEmpty() && !isValidFolderPath(normalized)) {
				return false;
			}
		}
		File targetDir = NoteScope.folderInScope(this.scope, normalized);
		if (targetDir == null) {
			return false;
		}
		Path oldCanon = StoragePaths.canonicalize(diskFile.toPath());
		Path targetDirCanon = StoragePaths.canonicalize(targetDir.toPath());
		Path parentCanon = diskFile.getParentFile() != null
				? StoragePaths.canonicalize(diskFile.getParentFile().toPath())
				: null;
		if (targetDirCanon != null && targetDirCanon.equals(parentCanon)) {
			return true;
		}
		try {
			Files.createDirectories(targetDir.toPath());
			File targetFile = new File(targetDir, uncollidingSaveName(targetDir, title, diskPath) + "." + extension);
			Files.move(diskFile.toPath(), targetFile.toPath());
			Path newCanon = StoragePaths.canonicalize(targetFile.toPath());
			if (oldCanon != null) {
				NoteIndex.INSTANCE.removeFile(oldCanon);
			}
			this.saveDir = targetDir;
			this.saveFile = targetFile;
			this.relativeFolder = computeRelativeFolder(targetDir, this.scope);
			setDiskFile(targetFile, this.scope);
			this.title = StoragePaths.baseName(targetFile);
			this.canonicalPath = newCanon;
			this.lastModified = Files.getLastModifiedTime(targetFile.toPath()).toMillis();
			this.fileSize = Files.size(targetFile.toPath());
			this.cachedLastModifiedStr = null;
			NotesMd.recordSelfWrite(newCanon, this.lastModified, this.fileSize);
			NoteIndex.INSTANCE.indexFile(newCanon, scopeRootForIndex(this.scope));
			NotesMd.onNoteSaved(this);
			if (NotesMd.pinnedNote != null && NotesMd.pinnedNote != this && oldCanon != null
					&& oldCanon.equals(NotesMd.pinnedNote.getDiskPath())) {
				NotesMd.pinnedNote.repointPath(newCanon);
			}
			return true;
		} catch (Exception e) {
			NotesMd.LOGGER.warn("Failed to move note {} to folder '{}'", diskFile, targetRelativeFolder, e);
			return false;
		}
	}

	/** Rebuilds {@link NoteIndex} from directory metadata only (never reads file contents). */
	public static void rebuildIndexOnly() {
		NoteScope.clearAttachmentsCache();
		NoteIndex.INSTANCE.replaceFrom(indexFromRoots(currentIndexWalkRoots()));
	}

	private static List<IndexWalkRoot> currentIndexWalkRoots() {
		Path currentRoot = null;
		NoteScope activeScope = NoteScope.hasValidWorldScope() ? NoteScope.currentWorldScope() : null;
		if (activeScope != null) {
			File dir = activeScope.currentSaveDirectory();
			if (dir != null && dir.isDirectory()) {
				currentRoot = StoragePaths.canonicalize(dir.toPath());
			}
		}

		File globalDir = NoteScope.GLOBAL.currentSaveDirectory();
		Path globalRoot = null;
		if (globalDir != null && globalDir.isDirectory()) {
			globalRoot = StoragePaths.canonicalize(globalDir.toPath());
		}

		return rootsFromPaths(currentRoot, globalRoot, NoteScope.attachmentsRoot(), NoteScope.isVaultActive());
	}

	private static List<IndexWalkRoot> rootsFromPaths(Path currentRoot, Path globalRoot, Path attachmentsRoot, boolean vault) {
		List<IndexWalkRoot> roots = new ArrayList<>(3);
		if (currentRoot != null && Files.isDirectory(currentRoot)) {
			roots.add(new IndexWalkRoot(currentRoot, MAX_WALK_DEPTH, false, false));
		}
		if (globalRoot != null && Files.isDirectory(globalRoot)) {
			roots.add(new IndexWalkRoot(globalRoot, MAX_WALK_DEPTH, false, true));
		}
		if (attachmentsRoot != null && Files.isDirectory(attachmentsRoot)
				&& (globalRoot == null || !attachmentsRoot.startsWith(globalRoot))) {
			roots.add(new IndexWalkRoot(attachmentsRoot, 8, true, false));
		}
		return roots;
	}

	/** Minecraft-free index-only walk entry point for unit tests. */
	static NoteIndex buildIndexFromRoots(Path currentRoot, Path globalRoot, Path attachmentsRoot, boolean vault) {
		return indexFromRoots(rootsFromPaths(currentRoot, globalRoot, attachmentsRoot, vault));
	}

	private static NoteIndex indexFromRoots(List<IndexWalkRoot> roots) {
		NoteIndex index = new NoteIndex();
		walkRoots(roots, (root, file, lastModified, size, relativeFolder) -> index.indexFile(file, root.path()));
		return index;
	}

	private record IndexWalkRoot(Path path, int maxDepth, boolean imagesOnly, boolean globalScope) {
	}

	@FunctionalInterface
	private interface IndexFileConsumer {
		void accept(IndexWalkRoot root, Path file, long lastModified, long size, String relativeFolder);
	}

	private static void walkRoots(List<IndexWalkRoot> roots, IndexFileConsumer consumer) {
		for (IndexWalkRoot root : roots) {
			if (root.maxDepth() > 1) {
				walkRecursive(root, consumer);
			} else {
				walkFlat(root, consumer);
			}
		}
	}

	private static void walkFlat(IndexWalkRoot root, IndexFileConsumer consumer) {
		File[] files = root.path().toFile().listFiles();
		if (files == null) {
			return;
		}
		for (File file : files) {
			Path path = file.toPath();
			if (!StoragePaths.isNoteFile(file) && !StoragePaths.isImageFile(path)) {
				continue;
			}
			acceptIndexedFile(root, path, file.lastModified(), file.length(), false, consumer);
		}
	}

	private static void walkRecursive(IndexWalkRoot root, IndexFileConsumer consumer) {
		try {
			Files.walkFileTree(root.path(), EnumSet.noneOf(FileVisitOption.class), root.maxDepth(), new SimpleFileVisitor<>() {
				@Override
				public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
					if (!dir.equals(root.path())) {
						Path fn = dir.getFileName();
						if (fn != null && StoragePaths.isHiddenOrSystemDir(fn.toString())) {
							return FileVisitResult.SKIP_SUBTREE;
						}
					}
					return FileVisitResult.CONTINUE;
				}

				@Override
				public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
					if (attrs.isRegularFile()) {
						acceptIndexedFile(root, file, attrs.lastModifiedTime().toMillis(), attrs.size(), true, consumer);
					}
					return FileVisitResult.CONTINUE;
				}

				@Override
				public FileVisitResult visitFileFailed(Path file, IOException exc) {
					return FileVisitResult.CONTINUE;
				}
			});
		} catch (IOException ignored) {
		}
	}

	private static void acceptIndexedFile(IndexWalkRoot root, Path file, long lastModified, long size,
			boolean computeRelativeFolder, IndexFileConsumer consumer) {
		Path fn = file.getFileName();
		if (fn == null) {
			return;
		}
		String name = fn.toString();
		if (root.imagesOnly()) {
			if (StoragePaths.isImageFileName(name)) {
				consumer.accept(root, file, lastModified, size, "");
			}
			return;
		}
		if (!StoragePaths.isNoteFileName(name) && !StoragePaths.isImageFileName(name)) {
			return;
		}
		String relative = computeRelativeFolder ? relativeFolderFrom(root.path(), file.getParent()) : "";
		consumer.accept(root, file, lastModified, size, relative);
	}

	private static String readPreviewSnippet(Path path) {
		try (InputStream in = Files.newInputStream(path)) {
			byte[] buf = new byte[PREVIEW_READ_BYTES];
			int total = 0;
			while (total < buf.length) {
				int read = in.read(buf, total, buf.length - total);
				if (read < 0) {
					break;
				}
				total += read;
			}
			if (total <= 0) {
				return "";
			}
			return extractPreviewSnippet(TextFiles.decodeStart(Arrays.copyOf(buf, total)));
		} catch (IOException e) {
			return "";
		}
	}

	private static String extractPreviewSnippet(String text) {
		if (text == null || text.isEmpty()) {
			return "";
		}
		String s = text.replace("\r\n", "\n").replace('\r', '\n');
		if (s.startsWith("---\n")) {
			int end = s.indexOf("\n---", 4);
			if (end > 0) {
				int after = s.indexOf('\n', end + 4);
				s = after >= 0 ? s.substring(after + 1) : "";
			}
		}
		for (String line : s.split("\n")) {
			String t = line.trim();
			if (!t.isEmpty() && !t.startsWith("%%")) {
				int idx = 0;
				while (idx < t.length() && (t.charAt(idx) == '#' || t.charAt(idx) == '>' || t.charAt(idx) == ' ')) {
					idx++;
				}
				String cleaned = t.substring(idx).replace("\t", " ");
				for (char c : TextPreserve.FILTER_CHARS) {
					cleaned = cleaned.replace(String.valueOf(c), "");
				}
				if (!cleaned.isEmpty()) {
					return cleaned;
				}
			}
		}
		return "";
	}

	private static String ellipsize(Font font, String text, int maxWidth) {
		int dotsWidth = font.width("...");
		if (maxWidth <= dotsWidth) {
			return "...";
		}
		return font.plainSubstrByWidth(text, maxWidth - dotsWidth) + "...";
	}

	private static String normalizeExtension(String ext) {
		if (ext == null || ext.isEmpty()) {
			return NotesConfig.newNoteExtension;
		}
		String lower = ext.toLowerCase(Locale.ROOT);
		if (lower.startsWith(".")) {
			lower = lower.substring(1);
		}
		return StoragePaths.NOTE_EXTENSIONS.contains(lower) ? lower : NotesConfig.newNoteExtension;
	}

	private static String computeRelativeFolder(File dir, NoteScope scope) {
		if (dir == null || scope == null) {
			return "";
		}
		File scopeDir = scope.currentSaveDirectory();
		if (scopeDir == null) {
			return "";
		}
		Path root = StoragePaths.canonicalize(scopeDir.toPath());
		return relativeFolderFrom(root, StoragePaths.canonicalize(dir.toPath()));
	}

	private static String relativeFolderFrom(Path root, Path dir) {
		if (root == null || dir == null || dir.equals(root) || !dir.startsWith(root)) {
			return "";
		}
		String rel = root.relativize(dir).toString().replace('\\', '/');
		return rel.isEmpty() ? "" : rel + "/";
	}

	private static Path scopeRootForIndex(NoteScope scope) {
		if (scope == null) {
			return null;
		}
		File dir = scope.currentSaveDirectory();
		return dir != null ? StoragePaths.canonicalize(dir.toPath()) : null;
	}

}
