package com.chaosthedude.notes.note;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitOption;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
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

import com.chaosthedude.notes.Notes;
import com.chaosthedude.notes.config.NotesConfig;
import com.chaosthedude.notes.markdown.MarkdownLayout;
import com.chaosthedude.notes.markdown.MarkdownParser;
import com.chaosthedude.notes.markdown.ParsedDocument;
import com.chaosthedude.notes.markdown.RenderedDocument;
import com.chaosthedude.notes.util.FileUtils;
import com.chaosthedude.notes.util.NotesToast;
import com.chaosthedude.notes.util.RenderUtils;
import com.chaosthedude.notes.util.StringUtils;
import com.chaosthedude.notes.util.TextFiles;

import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.resources.language.I18n;

public class Note {

	private static final int PREVIEW_READ_BYTES = 2048;
	private static final int MAX_WALK_DEPTH = 16;

	private static DateTimeFormatter cachedDateFormatter;
	private static long cachedDateFormatterRev = -1;

	private String title;
	private String rawText;
	private boolean bodyLoaded;
	// The file exists but could not be read, so rawText is not its real content
	private boolean loadFailed;
	private Scope scope;
	// The note's own file as it is on disk now, or null if it was never saved
	private File diskFile;
	private Scope diskScope;
	private Path diskPath;
	// Where the next save will write; differs from diskFile after a new title or scope
	private File saveFile;
	private File saveDir;
	private String extension;
	private String relativeFolder = "";

	// Hot-path caches (avoid per-frame disk I/O and re-formatting)
	private Path canonicalPath;
	private long lastModified;
	private long fileSize;
	private String cachedLastModifiedStr;
	private long cachedLastModifiedRev = -1;
	private String previewSource = "";
	private String cachedPreviewLine;
	private int cachedPreviewWidth = -1;

	private long contentVersion = 1;
	private String cachedContentHash;
	private long cachedContentHashVersion = -1;

	// Two-level Markdown caches
	private ParsedDocument parsedDoc;
	private long parsedDocVersion = -1;

	private RenderedDocument viewerDoc;
	private RenderedDocument hudDoc;
	private boolean hudDocRenderMd;
	private boolean hudDocRenderImg;
	private boolean hudDocRenderMermaid;

	public Note(String title, String text, Scope scope) {
		this(title, text, scope, null, NotesConfig.newNoteExtension);
	}

	public Note(String title, String text, Scope scope, File customSaveDir, String extension) {
		this.title = title != null ? title : "New Note";
		this.rawText = text != null ? text : "";
		this.bodyLoaded = true;
		this.scope = scope != null ? scope : Scope.GLOBAL;
		this.saveDir = customSaveDir != null ? customSaveDir : this.scope.getNewNoteDirectory(null);
		this.extension = normalizeExtension(extension);
		this.previewSource = extractPreviewSnippet(this.rawText);
		this.lastModified = System.currentTimeMillis();
		this.relativeFolder = computeRelativeFolder(this.saveDir, this.scope);

		updateSaveFile();
	}

	public Note(File file) {
		pointAt(file);
		reloadFromDisk();
	}

	private Note(File file, Scope scope, String relativeFolder, long lastModified, long fileSize, String previewSnippet) {
		setDiskFile(file, scope != null ? scope : Scope.getScopeFromParentFile(file.getParentFile()));
		this.saveFile = file;
		this.saveDir = file.getParentFile();
		this.scope = this.diskScope;
		this.title = FileUtils.getFileName(file);
		this.extension = normalizeExtension(FileUtils.getFileExtension(file));
		this.relativeFolder = relativeFolder != null ? relativeFolder : "";
		this.canonicalPath = this.diskPath;
		this.lastModified = lastModified;
		this.fileSize = fileSize;
		this.previewSource = previewSnippet != null ? previewSnippet : "";
		this.bodyLoaded = false;
		this.rawText = null;
	}

	public static Note fromDiskLazy(File file, Scope scope, String relativeFolder, long lastModified, long fileSize) {
		String snippet = readPreviewSnippet(file.toPath());
		return new Note(file, scope, relativeFolder, lastModified, fileSize, snippet);
	}

	public static Note fromPath(Path path) {
		return new Note(path.toFile());
	}

	public void ensureLoaded() {
		if (bodyLoaded) {
			return;
		}
		reloadFromDisk();
	}

	public boolean isBodyLoaded() {
		return bodyLoaded;
	}

	public void reloadFromDisk() {
		// A never-saved note, or a file that has disappeared, keeps the text that is in memory
		Path p = diskFile != null ? diskFile.toPath() : null;
		if (p != null && Files.isRegularFile(p)) {
			try {
				// Taken before reading, so a write that happens meanwhile still counts as a change
				lastModified = Files.getLastModifiedTime(p).toMillis();
				fileSize = Files.size(p);
				rawText = TextFiles.read(p);
				loadFailed = false;
			} catch (IOException e) {
				Notes.LOGGER.warn("Failed to read note {}", p, e);
				loadFailed = true;
			}
		}
		if (rawText == null) {
			rawText = "";
		}
		bodyLoaded = true;
		previewSource = extractPreviewSnippet(rawText);
		cachedPreviewLine = null;
		cachedPreviewWidth = -1;
		cachedLastModifiedStr = null;
		bumpContentVersion();
	}

	public void repointPath(Path newPath) {
		pointAt(newPath.toFile());
		reloadFromDisk();
	}

	/** Undoes unsaved title and scope changes, so the note refers to its own file again. */
	public void revertToDiskFile() {
		if (diskFile != null) {
			pointAt(diskFile, diskScope);
		}
	}

	private void pointAt(File file) {
		pointAt(file, Scope.getScopeFromParentFile(file.getParentFile()));
	}

	private void pointAt(File file, Scope fileScope) {
		setDiskFile(file, fileScope);
		this.saveFile = file;
		this.saveDir = file.getParentFile();
		this.title = FileUtils.getFileName(file);
		this.extension = normalizeExtension(FileUtils.getFileExtension(file));
		this.scope = fileScope;
		this.relativeFolder = computeRelativeFolder(this.saveDir, this.scope);
		this.canonicalPath = this.diskPath;
	}

	private void setDiskFile(File file, Scope fileScope) {
		this.diskFile = file;
		this.diskScope = fileScope;
		this.diskPath = FileUtils.canonicalize(file.toPath());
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
		this.cachedPreviewLine = null;
		this.cachedPreviewWidth = -1;
		bumpContentVersion();
		return this;
	}

	public Note setScope(Scope newScope) {
		if (newScope != null && newScope != this.scope) {
			this.scope = newScope;
			// Going back to the scope the note came from also goes back to its own folder
			this.saveDir = diskFile != null && diskScope == newScope ? diskFile.getParentFile() : this.scope.getNewNoteDirectory(null);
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
		return StringUtils.filter(getRawText());
	}

	/** Path of the note's file on disk, ignoring unsaved title and scope changes. Null if never saved. */
	public Path getDiskPath() {
		return diskPath;
	}

	public boolean isLoadFailed() {
		return loadFailed;
	}

	/** True when another program changed or removed the file since this note was last read or saved. */
	public boolean isChangedOnDisk() {
		return diskFile != null
				&& (!diskFile.isFile() || diskFile.lastModified() != lastModified || diskFile.length() != fileSize);
	}

	public File getSaveFile() {
		return saveFile;
	}

	public Path getCanonicalPath() {
		if (canonicalPath == null && saveFile != null) {
			canonicalPath = FileUtils.canonicalize(saveFile.toPath());
		}
		return canonicalPath;
	}

	public Scope getScope() {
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
		parsedDocVersion = -1;
		viewerDoc = null;
		hudDoc = null;
	}

	private void bumpContentVersion() {
		contentVersion++;
		parsedDoc = null;
		parsedDocVersion = -1;
		viewerDoc = null;
		hudDoc = null;
		cachedContentHash = null;
		cachedContentHashVersion = -1;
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
		if (viewerDoc != null
				&& viewerDoc.contentVersion() == contentVersion
				&& viewerDoc.layoutWidth() == width
				&& viewerDoc.foldStateHash() == foldHash
				&& viewerDoc.configRevision() == cfgRev) {
			return viewerDoc;
		}
		ParsedDocument parsed = getOrParseDocument();
		MarkdownLayout.Options opts = MarkdownLayout.Options.forViewer(getCanonicalPath(), contentVersion);
		viewerDoc = MarkdownLayout.layout(parsed, font, width, foldOverrides, opts);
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
		// An unchanged title keeps its exact file name, even one this mod would not create itself
		// (dots in the name, or a .md and a .txt with the same title).
		saveFile = pointsAtDiskFile() ? diskFile : new File(saveDir, getSaveName());
		canonicalPath = FileUtils.canonicalize(saveFile.toPath());
	}

	private boolean pointsAtDiskFile() {
		return diskFile != null
				&& title.equals(FileUtils.getFileName(diskFile))
				&& extension.equals(FileUtils.getFileExtension(diskFile))
				&& FileUtils.canonicalize(saveDir.toPath()).equals(FileUtils.canonicalize(diskFile.getParentFile().toPath()));
	}

	public void updateSaveDir() {
		if (scope != null) {
			saveDir = scope.getNewNoteDirectory(null);
		} else {
			catchNullScope();
		}
	}

	public String getPreview(int width) {
		if (cachedPreviewLine != null && cachedPreviewWidth == width) {
			return cachedPreviewLine;
		}
		String preview = previewSource != null ? previewSource : "";
		Font font = Minecraft.getInstance().font;
		if (font != null && width > 0 && font.width(preview) > width) {
			preview = RenderUtils.addEllipses(preview, width);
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
		if (cachedLastModifiedStr != null && cachedLastModifiedRev == rev) {
			return cachedLastModifiedStr;
		}
		ZonedDateTime zonedDateTime = ZonedDateTime.ofInstant(Instant.ofEpochMilli(lastModified), ZoneId.systemDefault());
		cachedLastModifiedStr = I18n.get("notes.lastModified") + ": " + getDateFormatter().format(zonedDateTime);
		cachedLastModifiedRev = rev;
		return cachedLastModifiedStr;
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
		String clean = sanitizeBaseName(name);
		if (saveDir == null) {
			updateSaveDir();
		}
		String candidate = clean;
		while (collidesInDir(saveDir, candidate, diskPath)) {
			candidate = candidate + "-";
		}
		return candidate;
	}

	private boolean collidesInDir(File dir, String baseName, Path ownPrevCanon) {
		if (dir == null) {
			return false;
		}
		for (String ext : FileUtils.NOTE_EXTENSIONS) {
			File f = new File(dir, baseName + "." + ext);
			if (f.exists()) {
				Path fCanon = FileUtils.canonicalize(f.toPath());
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
	 * Atomic UTF-8 save: writes to a temp file in the same directory, moves with ATOMIC_MOVE,
	 * deletes the old file only after a rename/move, and records self-write for NotesWatcher.
	 *
	 * @return false if the note was not written; its text is still in memory
	 */
	public boolean save() {
		ensureLoaded();
		if (loadFailed) {
			Notes.LOGGER.error("Not saving {}: it could not be read, so saving would replace its content", diskFile);
			return false;
		}
		// Another file may have taken the name since it was chosen
		updateSaveFile();
		Path target = saveFile.toPath();
		boolean written = false;
		try {
			Path newCanon = FileUtils.writeStringAtomic(target, rawText);
			written = true;
			// Resolved again after writing: a case-only rename can end up on the same file
			Path oldCanon = diskFile != null ? FileUtils.canonicalize(diskFile.toPath()) : null;

			// Delete old file only AFTER the new file is safely in place and only if path changed
			if (oldCanon != null && !oldCanon.equals(newCanon) && Files.exists(oldCanon)) {
				try {
					Files.deleteIfExists(oldCanon);
					NoteIndex.INSTANCE.removeFile(oldCanon);
				} catch (IOException e) {
					Notes.LOGGER.warn("Failed to delete previous note file {}: {}", oldCanon, e.getMessage());
				}
			}

			setDiskFile(saveFile, scope);
			this.canonicalPath = newCanon;
			this.lastModified = Files.getLastModifiedTime(target).toMillis();
			this.fileSize = Files.size(target);
			this.cachedLastModifiedStr = null;
			this.previewSource = extractPreviewSnippet(rawText);
			this.cachedPreviewLine = null;
			this.cachedPreviewWidth = -1;

			Notes.recordSelfWrite(newCanon, this.lastModified, this.fileSize);
			NoteIndex.INSTANCE.indexFile(newCanon, scopeRootForIndex(this.scope));
		} catch (Exception e) {
			Notes.LOGGER.error("Failed to save note {}", target, e);
		}
		return written;
	}

	/**
	 * Toggles a Markdown task checkbox on the given 0-based source line after verifying
	 * the line still holds the expected task syntax, then saves atomically with self-write suppression.
	 * If saving fails the checkbox goes back to how it was.
	 */
	public boolean toggleTaskLine(int sourceLineIndex, char expectedState) {
		ensureLoaded();
		if (rawText == null || sourceLineIndex < 0) {
			return false;
		}
		boolean usesCrlf = rawText.contains("\r\n");
		String normalized = rawText.replace("\r\n", "\n");
		String[] lines = normalized.split("\n", -1);
		if (sourceLineIndex >= lines.length) {
			return false;
		}
		String line = lines[sourceLineIndex];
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
		lines[sourceLineIndex] = line.substring(0, bracketIdx + 1) + nextState + line.substring(bracketIdx + 2);
		String rebuilt = String.join(usesCrlf ? "\r\n" : "\n", lines);
		String before = rawText;
		setText(rebuilt);
		if (!save()) {
			setText(before);
			NotesToast.saveFailed(saveFile.getName());
			return false;
		}
		return true;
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

	/** Opens the note's file in the system's default program, the same way Minecraft opens its own folders. */
	public boolean tryOpenExternal() {
		if (diskFile == null || !diskFile.isFile()) {
			return false;
		}
		net.minecraft.Util.getPlatform().openPath(diskFile.toPath().toAbsolutePath());
		return true;
	}

	/** @return false if the copy was not written */
	public boolean copy() {
		ensureLoaded();
		if (loadFailed) {
			return false;
		}
		return new Note(title + " Copy", rawText, scope, saveDir, extension).save();
	}

	public void delete() {
		if (isPinned()) {
			Notes.pinnedNote = null;
		}
		if (diskFile != null && deleteFile()) {
			NoteIndex.INSTANCE.removeFile(diskPath);
		}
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
			Notes.LOGGER.error("Failed to move {} to the vault's trash folder", diskFile, e);
			return false;
		}
	}

	/** True when deleting this note only moves it to the vault's trash folder. */
	public boolean isDeletedToTrash() {
		return trashVault() != null;
	}

	private Path trashVault() {
		Path vault = Scope.getObsidianVault(diskPath);
		return Obsidian.keepsDeletedNotes(vault) ? vault : null;
	}

	/** Opens the note in Obsidian. Only does something for notes inside an Obsidian vault. */
	public void openInObsidian() {
		if (Scope.getObsidianVault(diskPath) != null) {
			net.minecraft.Util.getPlatform().openUri(Obsidian.openUri(diskPath));
		}
	}

	/** A new, unsaved note for a link that points to a note that does not exist yet. */
	public static Note forMissingLink(String link, Note from) {
		Scope scope = from.scope != null ? from.scope : Scope.GLOBAL;
		Path current = from.diskPath != null ? from.diskPath.getParent() : null;
		Path newNotes = scope.getNewNoteDirectory(current).toPath();
		// Outside a vault the game only lists the top folder, so a folder in the link is left out
		Path root = scope == Scope.GLOBAL ? Scope.getVaultRoot() : null;
		Obsidian.LinkTarget target = Obsidian.linkTarget(link, root != null ? root : newNotes, current, newNotes);
		File folder = (root != null ? target.folder() : newNotes).toFile();
		return new Note(target.title(), "", scope, folder, NotesConfig.newNoteExtension);
	}

	public void catchNullScope() {
		scope = Scope.GLOBAL;
		saveDir = scope.getCurrentSaveDirectory();
		Notes.LOGGER.error("No scope found for the following note: {}. Setting scope to Global.", getTitle());
	}

	public String getContentHash() {
		ensureLoaded();
		if (cachedContentHash != null && cachedContentHashVersion == contentVersion) {
			return cachedContentHash;
		}
		cachedContentHash = sha256String(rawText != null ? rawText : "");
		cachedContentHashVersion = contentVersion;
		return cachedContentHash;
	}

	public static String sha256File(Path path) {
		try {
			byte[] bytes = Files.readAllBytes(path);
			MessageDigest md = MessageDigest.getInstance("SHA-256");
			return HexFormat.of().formatHex(md.digest(bytes));
		} catch (Exception e) {
			return null;
		}
	}

	private static String sha256String(String text) {
		try {
			MessageDigest md = MessageDigest.getInstance("SHA-256");
			return HexFormat.of().formatHex(md.digest(text.getBytes(StandardCharsets.UTF_8)));
		} catch (Exception e) {
			return "";
		}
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
		return Notes.pinnedNote != null && equals(Notes.pinnedNote);
	}

	public boolean isValidScope() {
		return scope == Scope.getCurrentScope() || scope == Scope.GLOBAL;
	}

	/**
	 * Lists notes for the active world/server scope (flat) and Global scope (recursive if vault, skipping dot-dirs).
	 * Reads only size, mtime, and first ~2 KB for list previews; builds NoteIndex in the same pass.
	 */
	public static List<Note> getCurrentNotes() {
		final List<Note> notes = new ArrayList<>();
		final NoteIndex newIndex = new NoteIndex();
		final Scope activeScope = Scope.currentScopeIsValid() ? Scope.getCurrentScope() : null;

		walkRoots(currentIndexWalkRoots(), (root, file, lastModified, size, relativeFolder) -> {
			Path fileName = file.getFileName();
			if (fileName != null && FileUtils.isNoteFileName(fileName.toString())) {
				Scope noteScope = root.globalScope() ? Scope.GLOBAL : activeScope;
				notes.add(fromDiskLazy(file.toFile(), noteScope, relativeFolder, lastModified, size));
			}
			newIndex.indexFile(file, root.path());
		});

		NoteIndex.INSTANCE.replaceFrom(newIndex);
		notes.sort(Comparator.comparingLong(Note::getLastModified).reversed());
		return notes;
	}

	/**
	 * Rebuilds the index from paths and file attributes only: no Note objects are created and no file
	 * contents are read. The new index is swapped in atomically, so watcher updates cannot observe a
	 * half-built index. Kept synchronous on purpose - off-thread swaps would race with watcher updates.
	 */
	public static void rebuildIndexOnly() {
		Scope.forgetAttachmentsRoot();
		NoteIndex.INSTANCE.replaceFrom(indexFromRoots(currentIndexWalkRoots()));
	}

	/** Resolves the three walk roots (current scope, global, attachments) from Minecraft scope state. */
	private static List<IndexWalkRoot> currentIndexWalkRoots() {
		Path currentRoot = null;
		Scope activeScope = Scope.currentScopeIsValid() ? Scope.getCurrentScope() : null;
		if (activeScope != null) {
			File dir = activeScope.getCurrentSaveDirectory();
			if (dir != null && dir.isDirectory()) {
				currentRoot = FileUtils.canonicalize(dir.toPath());
			}
		}

		File globalDir = Scope.GLOBAL.getCurrentSaveDirectory();
		Path globalRoot = null;
		if (globalDir != null && globalDir.isDirectory()) {
			globalRoot = FileUtils.canonicalize(globalDir.toPath());
		}

		return rootsFromPaths(currentRoot, globalRoot, Scope.getAttachmentsRoot(), Scope.isVault());
	}

	/** Minecraft-free root assembly, shared by getNoteList and index-only rebuild (and used by tests). */
	private static List<IndexWalkRoot> rootsFromPaths(Path currentRoot, Path globalRoot, Path attachmentsRoot, boolean vault) {
		List<IndexWalkRoot> roots = new ArrayList<>(3);
		if (currentRoot != null && Files.isDirectory(currentRoot)) {
			roots.add(new IndexWalkRoot(currentRoot, 1, false, false));
		}
		if (globalRoot != null && Files.isDirectory(globalRoot)) {
			roots.add(new IndexWalkRoot(globalRoot, vault ? MAX_WALK_DEPTH : 1, false, true));
		}
		// Extra Obsidian attachments folder (e.g. 5.Attachments when vaultPath points at a vault subfolder)
		if (attachmentsRoot != null && Files.isDirectory(attachmentsRoot)
				&& (globalRoot == null || !attachmentsRoot.startsWith(globalRoot))) {
			roots.add(new IndexWalkRoot(attachmentsRoot, 8, true, false));
		}
		return roots;
	}

	/** Minecraft-free index-only entry point: never constructs Note objects or reads file contents. */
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

	/** Flat pass, using listFiles()/File.isFile() exactly as before (symlinks included). */
	private static void walkFlat(IndexWalkRoot root, IndexFileConsumer consumer) {
		File[] files = root.path().toFile().listFiles();
		if (files == null) {
			return;
		}
		for (File file : files) {
			Path path = file.toPath();
			if (!FileUtils.isNote(file) && !FileUtils.isImage(path)) {
				continue;
			}
			acceptIndexedFile(root, path, file.lastModified(), file.length(), false, consumer);
		}
	}

	/** Recursive pass: dot-folders skipped, per-root depth limit, metadata-only (no file contents). */
	private static void walkRecursive(IndexWalkRoot root, IndexFileConsumer consumer) {
		try {
			Files.walkFileTree(root.path(), EnumSet.noneOf(FileVisitOption.class), root.maxDepth(), new SimpleFileVisitor<>() {
				@Override
				public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
					if (!dir.equals(root.path())) {
						Path fn = dir.getFileName();
						if (fn != null && fn.toString().startsWith(".")) {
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
			// An unreadable root contributes no entries; no file contents were read.
		}
	}

	/** Shared per-file gate; keeps the old note/image classification and dot-file rule. */
	private static void acceptIndexedFile(IndexWalkRoot root, Path file, long lastModified, long size,
			boolean computeRelativeFolder, IndexFileConsumer consumer) {
		Path fn = file.getFileName();
		if (fn == null) {
			return;
		}
		String name = fn.toString();
		if (root.imagesOnly()) {
			if (FileUtils.isImageFileName(name)) {
				consumer.accept(root, file, lastModified, size, "");
			}
			return;
		}
		if (!FileUtils.isNoteFileName(name) && !FileUtils.isImageFileName(name)) {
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
				if (read < 0) break;
				total += read;
			}
			if (total <= 0) return "";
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
		// Skip YAML frontmatter if closed within the snippet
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
				// Strip leading markdown heading hashes / quote markers for cleaner list preview
				int idx = 0;
				while (idx < t.length() && (t.charAt(idx) == '#' || t.charAt(idx) == '>' || t.charAt(idx) == ' ')) {
					idx++;
				}
				String cleaned = t.substring(idx).replace("\t", " ");
				for (char c : StringUtils.FILTER_CHARS) {
					cleaned = cleaned.replace(String.valueOf(c), "");
				}
				if (!cleaned.isEmpty()) {
					return cleaned;
				}
			}
		}
		return "";
	}

	private static String sanitizeBaseName(String raw) {
		String s = raw != null ? raw.trim() : "";
		for (char c : SharedConstants.ILLEGAL_FILE_CHARACTERS) {
			s = s.replace(c, '_');
		}
		s = s.replaceAll("[\\\\/\"]", "_");
		// Files that start with a dot are hidden
		if (s.startsWith(".")) {
			s = "_" + s.substring(1);
		}
		if (s.isEmpty()) {
			s = "New Note";
		}
		return s;
	}

	private static String normalizeExtension(String ext) {
		if (ext == null || ext.isEmpty()) {
			return NotesConfig.newNoteExtension;
		}
		String lower = ext.toLowerCase(Locale.ROOT);
		if (lower.startsWith(".")) lower = lower.substring(1);
		return FileUtils.NOTE_EXTENSIONS.contains(lower) ? lower : NotesConfig.newNoteExtension;
	}

	private static String computeRelativeFolder(File dir, Scope scope) {
		if (dir == null || scope != Scope.GLOBAL || !Scope.isVault()) {
			return "";
		}
		Path vault = Scope.getVaultRoot();
		if (vault == null) {
			return "";
		}
		return relativeFolderFrom(vault, FileUtils.canonicalize(dir.toPath()));
	}

	private static String relativeFolderFrom(Path root, Path dir) {
		if (root == null || dir == null || dir.equals(root) || !dir.startsWith(root)) {
			return "";
		}
		String rel = root.relativize(dir).toString().replace('\\', '/');
		return rel.isEmpty() ? "" : rel + "/";
	}

	private static Path scopeRootForIndex(Scope scope) {
		if (scope == null) {
			return null;
		}
		File dir = scope.getCurrentSaveDirectory();
		return dir != null ? FileUtils.canonicalize(dir.toPath()) : null;
	}

}
