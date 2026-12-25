package com.chaosthedude.notes.note;

import java.awt.Desktop;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileVisitOption;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import com.chaosthedude.notes.Notes;
import com.chaosthedude.notes.config.NotesConfig;
import com.chaosthedude.notes.markdown.MarkdownLayout;
import com.chaosthedude.notes.markdown.MarkdownParser;
import com.chaosthedude.notes.markdown.ParsedDocument;
import com.chaosthedude.notes.markdown.RenderedDocument;
import com.chaosthedude.notes.util.FileUtils;
import com.chaosthedude.notes.util.RenderUtils;
import com.chaosthedude.notes.util.StringUtils;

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
	private Scope scope;
	private File prevSaveFile;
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
		this.saveDir = customSaveDir != null ? customSaveDir : this.scope.getCurrentSaveDirectory();
		this.extension = normalizeExtension(extension);
		this.previewSource = extractPreviewSnippet(this.rawText);
		this.lastModified = System.currentTimeMillis();
		this.relativeFolder = computeRelativeFolder(this.saveDir, this.scope);

		updateSaveFile();
		this.prevSaveFile = this.saveFile;
	}

	public Note(File file) {
		update(file);
	}

	private Note(File file, Scope scope, String relativeFolder, long lastModified, long fileSize, String previewSnippet) {
		this.saveFile = file;
		this.prevSaveFile = file;
		this.saveDir = file.getParentFile();
		this.scope = scope != null ? scope : Scope.getScopeFromParentFile(this.saveDir);
		this.title = FileUtils.getFileName(file);
		this.extension = normalizeExtension(FileUtils.getFileExtension(file));
		this.relativeFolder = relativeFolder != null ? relativeFolder : "";
		this.canonicalPath = FileUtils.canonicalize(file.toPath());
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
		if (saveFile == null) {
			rawText = "";
			bodyLoaded = true;
			return;
		}
		Path p = saveFile.toPath();
		try {
			if (Files.isRegularFile(p)) {
				rawText = Files.readString(p, StandardCharsets.UTF_8);
				lastModified = Files.getLastModifiedTime(p).toMillis();
				fileSize = Files.size(p);
			} else {
				rawText = "";
			}
		} catch (IOException e) {
			Notes.LOGGER.warn("Failed to read note {}: {}", p, e.getMessage());
			if (rawText == null) {
				rawText = "";
			}
		}
		bodyLoaded = true;
		previewSource = extractPreviewSnippet(rawText);
		cachedPreviewLine = null;
		cachedPreviewWidth = -1;
		cachedLastModifiedStr = null;
		bumpContentVersion();
	}

	public void repointPath(Path newPath) {
		File f = newPath.toFile();
		this.saveFile = f;
		this.prevSaveFile = f;
		this.saveDir = f.getParentFile();
		this.title = FileUtils.getFileName(f);
		this.extension = normalizeExtension(FileUtils.getFileExtension(f));
		this.scope = Scope.getScopeFromParentFile(this.saveDir);
		this.relativeFolder = computeRelativeFolder(this.saveDir, this.scope);
		this.canonicalPath = FileUtils.canonicalize(newPath);
		reloadFromDisk();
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
			// Only reset saveDir to scope root when scope actually changes
			this.saveDir = this.scope.getCurrentSaveDirectory();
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

	public File getPrevSaveFile() {
		return prevSaveFile;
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
		saveFile = new File(saveDir, getSaveName());
		canonicalPath = FileUtils.canonicalize(saveFile.toPath());
	}

	public void updateSaveDir() {
		if (scope != null) {
			saveDir = scope.getCurrentSaveDirectory();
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
		Path prevCanon = prevSaveFile != null ? FileUtils.canonicalize(prevSaveFile.toPath()) : null;
		String candidate = clean;
		while (collidesInDir(saveDir, candidate, prevCanon)) {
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
	 * deletes prevSaveFile only after a rename/move, and records self-write for NotesWatcher.
	 */
	public void save() {
		ensureLoaded();
		if (saveFile == null) {
			updateSaveFile();
		}
		Path target = saveFile.toPath();
		Path parent = target.getParent();
		Path tmpFile = null;
		try {
			if (parent != null && !Files.exists(parent)) {
				Files.createDirectories(parent);
			}
			tmpFile = (parent != null ? parent : Path.of(".")).resolve(".notes-tmp-" + UUID.randomUUID() + ".tmp");
			Files.writeString(tmpFile, rawText != null ? rawText : "", StandardCharsets.UTF_8);

			try {
				Files.move(tmpFile, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			} catch (AtomicMoveNotSupportedException e) {
				Files.move(tmpFile, target, StandardCopyOption.REPLACE_EXISTING);
			}
			tmpFile = null;

			Path newCanon = FileUtils.canonicalize(target);
			Path oldCanon = prevSaveFile != null ? FileUtils.canonicalize(prevSaveFile.toPath()) : null;

			// Delete old file only AFTER the new file is safely in place and only if path changed
			if (oldCanon != null && !oldCanon.equals(newCanon) && Files.exists(oldCanon)) {
				try {
					Files.deleteIfExists(oldCanon);
					NoteIndex.INSTANCE.removeFile(oldCanon);
				} catch (IOException e) {
					Notes.LOGGER.warn("Failed to delete previous note file {}: {}", oldCanon, e.getMessage());
				}
			}

			this.canonicalPath = newCanon;
			this.prevSaveFile = saveFile;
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
		} finally {
			if (tmpFile != null) {
				try {
					Files.deleteIfExists(tmpFile);
				} catch (IOException ignored) {
				}
			}
		}
	}

	/**
	 * Toggles a Markdown task checkbox on the given 0-based source line after verifying
	 * the line still holds the expected task syntax, then saves atomically with self-write suppression.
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
		setText(rebuilt);
		save();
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

	public boolean tryOpenExternal() {
		if (Desktop.isDesktopSupported()) {
			try {
				Desktop.getDesktop().edit(getSaveFile());
				return true;
			} catch (Exception e) {
				Notes.LOGGER.warn("Failed to open external editor for {}: {}", saveFile, e.getMessage());
			}
		}
		return false;
	}

	public void copy() {
		ensureLoaded();
		final Note copy = new Note(title + " Copy", rawText, scope, saveDir, extension);
		copy.save();
	}

	public void delete() {
		if (isPinned()) {
			Notes.pinnedNote = null;
		}
		if (saveFile != null) {
			Path p = getCanonicalPath();
			if (saveFile.delete() && p != null) {
				NoteIndex.INSTANCE.removeFile(p);
			}
		}
	}

	public void catchNullScope() {
		scope = Scope.GLOBAL;
		saveDir = scope.getCurrentSaveDirectory();
		Notes.LOGGER.error("No scope found for the following note: {}. Setting scope to Global.", getTitle());
	}

	public void update(File file) {
		this.saveFile = file;
		this.prevSaveFile = file;
		this.saveDir = file.getParentFile();
		this.title = FileUtils.getFileName(file);
		this.extension = normalizeExtension(FileUtils.getFileExtension(file));
		this.scope = Scope.getScopeFromParentFile(this.saveDir);
		this.relativeFolder = computeRelativeFolder(this.saveDir, this.scope);
		this.canonicalPath = FileUtils.canonicalize(file.toPath());
		reloadFromDisk();
	}

	public void update() {
		update(saveFile);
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
			String head = new String(buf, 0, total, StandardCharsets.UTF_8);
			return extractPreviewSnippet(head);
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
		s = s.replaceAll("[\\./\"]", "_");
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
