package dev.sarik.notesmd.note;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import dev.sarik.notesmd.util.StoragePaths;

/**
 * In-memory index mapping note basenames and attachment filenames to canonical Paths.
 * Built during directory walks and updated incrementally by NotesWatcher —
 * never walks the filesystem during rendering.
 */
public class NoteIndex {

	public static final NoteIndex INSTANCE = new NoteIndex();

	private static final Set<String> NOTE_EXTS = StoragePaths.NOTE_EXTENSIONS;
	private static final Set<String> IMAGE_EXTS = StoragePaths.IMAGE_EXTENSIONS;

	/** Shortest path wins; when tied (or same folder), prefer .md over .txt deterministically. */
	private static final Comparator<Path> SHORTEST_PATH = Comparator
			.comparingInt((Path p) -> p.toString().length())
			.thenComparingInt(NoteIndex::noteExtensionRank)
			.thenComparing(Path::toString);

	/** Same-relative-stem priority: always prefer .md over .txt, then shortest path. */
	private static final Comparator<Path> EXTENSION_PRIORITY = Comparator
			.comparingInt(NoteIndex::noteExtensionRank)
			.thenComparingInt((Path p) -> p.toString().length())
			.thenComparing(Path::toString);

	private final Map<String, List<Path>> notesByBase = new HashMap<>();
	private final Map<String, List<Path>> notesByRelNoExt = new HashMap<>();
	private final Map<String, List<Path>> notesByRelWithExt = new HashMap<>();

	private final Map<String, List<Path>> imagesByName = new HashMap<>();
	private final Map<String, List<Path>> imagesByBase = new HashMap<>();
	private final Map<String, List<Path>> imagesByRel = new HashMap<>();

	private final Map<Path, Path> rootByPath = new HashMap<>();
	private final Set<Path> knownRoots = new HashSet<>();

	public synchronized void clear() {
		notesByBase.clear();
		notesByRelNoExt.clear();
		notesByRelWithExt.clear();
		imagesByName.clear();
		imagesByBase.clear();
		imagesByRel.clear();
		rootByPath.clear();
		knownRoots.clear();
	}

	public synchronized void replaceFrom(NoteIndex other) {
		clear();
		for (Map.Entry<String, List<Path>> e : other.notesByBase.entrySet()) {
			notesByBase.put(e.getKey(), new ArrayList<>(e.getValue()));
		}
		for (Map.Entry<String, List<Path>> e : other.notesByRelNoExt.entrySet()) {
			notesByRelNoExt.put(e.getKey(), new ArrayList<>(e.getValue()));
		}
		for (Map.Entry<String, List<Path>> e : other.notesByRelWithExt.entrySet()) {
			notesByRelWithExt.put(e.getKey(), new ArrayList<>(e.getValue()));
		}
		for (Map.Entry<String, List<Path>> e : other.imagesByName.entrySet()) {
			imagesByName.put(e.getKey(), new ArrayList<>(e.getValue()));
		}
		for (Map.Entry<String, List<Path>> e : other.imagesByBase.entrySet()) {
			imagesByBase.put(e.getKey(), new ArrayList<>(e.getValue()));
		}
		for (Map.Entry<String, List<Path>> e : other.imagesByRel.entrySet()) {
			imagesByRel.put(e.getKey(), new ArrayList<>(e.getValue()));
		}
		rootByPath.putAll(other.rootByPath);
		knownRoots.addAll(other.knownRoots);
	}

	public synchronized void indexFile(Path file, Path root) {
		if (file == null) {
			return;
		}
		Path norm = file.toAbsolutePath().normalize();
		Path normRoot = root != null ? root.toAbsolutePath().normalize() : null;
		Path canonRoot = root != null ? StoragePaths.canonicalize(root) : null;
		if (canonRoot != null) {
			knownRoots.add(canonRoot);
		}
		Path fileNamePath = norm.getFileName();
		if (fileNamePath == null) {
			return;
		}
		String fileName = fileNamePath.toString();
		if (fileName.isEmpty() || fileName.startsWith(".")) {
			return;
		}
		String ext = extension(fileName);
		String base = baseName(fileName);
		String lowerName = fileName.toLowerCase(Locale.ROOT);
		String lowerBase = base.toLowerCase(Locale.ROOT);
		String rel = relativeUnixPath(norm, normRoot);
		if (rel == null && canonRoot != null) {
			rel = relativeUnixPath(StoragePaths.canonicalize(norm), canonRoot);
		}

		if (NOTE_EXTS.contains(ext)) {
			addSorted(notesByBase, lowerBase, norm, SHORTEST_PATH);
			if (rel != null) {
				String lowerRel = rel.toLowerCase(Locale.ROOT);
				addSorted(notesByRelWithExt, lowerRel, norm, SHORTEST_PATH);
				addSorted(notesByRelNoExt, stripExtension(lowerRel), norm, EXTENSION_PRIORITY);
			}
			if (normRoot != null) {
				rootByPath.put(norm, normRoot);
			}
		} else if (IMAGE_EXTS.contains(ext)) {
			addSorted(imagesByName, lowerName, norm, SHORTEST_PATH);
			addSorted(imagesByBase, lowerBase, norm, SHORTEST_PATH);
			if (rel != null) {
				addSorted(imagesByRel, rel.toLowerCase(Locale.ROOT), norm, SHORTEST_PATH);
			}
			if (normRoot != null) {
				rootByPath.put(norm, normRoot);
			}
		}
	}

	public synchronized void removeFile(Path file) {
		if (file == null) {
			return;
		}
		Path norm = file.toAbsolutePath().normalize();
		Path fileNamePath = norm.getFileName();
		if (fileNamePath == null) {
			return;
		}
		String fileName = fileNamePath.toString();
		String ext = extension(fileName);
		String lowerName = fileName.toLowerCase(Locale.ROOT);
		String lowerBase = baseName(fileName).toLowerCase(Locale.ROOT);
		Path root = rootByPath.remove(norm);
		Path canon = StoragePaths.canonicalize(norm);
		if (root == null && canon != null && !canon.equals(norm)) {
			root = rootByPath.remove(canon);
		}
		String rel = relativeUnixPath(norm, root);
		if (rel == null && root != null) {
			rel = relativeUnixPath(canon, StoragePaths.canonicalize(root));
		}
		if (rel == null && root == null && canon != null) {
			for (Path knownRoot : knownRoots) {
				rel = relativeUnixPath(canon, knownRoot);
				if (rel != null) {
					break;
				}
			}
		}

		if (NOTE_EXTS.contains(ext)) {
			removeFromList(notesByBase, lowerBase, norm);
			if (canon != null && !canon.equals(norm)) {
				removeFromList(notesByBase, lowerBase, canon);
			}
			if (rel != null) {
				String lowerRel = rel.toLowerCase(Locale.ROOT);
				removeFromList(notesByRelWithExt, lowerRel, norm);
				if (canon != null && !canon.equals(norm)) {
					removeFromList(notesByRelWithExt, lowerRel, canon);
				}
				removeFromList(notesByRelNoExt, stripExtension(lowerRel), norm);
				if (canon != null && !canon.equals(norm)) {
					removeFromList(notesByRelNoExt, stripExtension(lowerRel), canon);
				}
			}
		} else if (IMAGE_EXTS.contains(ext)) {
			removeFromList(imagesByName, lowerName, norm);
			removeFromList(imagesByBase, lowerBase, norm);
			if (canon != null && !canon.equals(norm)) {
				removeFromList(imagesByName, lowerName, canon);
				removeFromList(imagesByBase, lowerBase, canon);
			}
			if (rel != null) {
				String lowerRel = rel.toLowerCase(Locale.ROOT);
				removeFromList(imagesByRel, lowerRel, norm);
				if (canon != null && !canon.equals(norm)) {
					removeFromList(imagesByRel, lowerRel, canon);
				}
			}
		}
	}

	/**
	 * Removes all indexed notes and images located inside {@code deletedDir}.
	 * Returns the list of removed note paths so callers can unpin or refresh affected views.
	 */
	public synchronized List<Path> removeUnder(Path deletedDir) {
		if (deletedDir == null) {
			return List.of();
		}
		Path normDir = deletedDir.toAbsolutePath().normalize();
		Path canonDir = StoragePaths.canonicalize(deletedDir);

		List<Path> toRemove = new ArrayList<>();
		List<Path> removedNotes = new ArrayList<>();

		for (List<Path> list : notesByBase.values()) {
			for (Path p : list) {
				if (isPathUnder(p, normDir, canonDir)) {
					toRemove.add(p);
					removedNotes.add(p);
				}
			}
		}
		for (List<Path> list : imagesByName.values()) {
			for (Path p : list) {
				if (isPathUnder(p, normDir, canonDir)) {
					toRemove.add(p);
				}
			}
		}
		for (Path p : toRemove) {
			removeFile(p);
		}
		return removedNotes;
	}

	public synchronized Path resolveNote(String target) {
		return resolveNote(target, null);
	}

	public synchronized Path resolveNote(String target, Path currentNoteDir) {
		if (target == null) {
			return null;
		}
		String cleaned = cleanTarget(target);
		if (cleaned == null || cleaned.isEmpty()) {
			return null;
		}

		// 1. Direct relative resolution against current note directory (for ./foo or sub/foo)
		if (currentNoteDir != null && (cleaned.contains("/") || cleaned.startsWith("."))) {
			Path rel = tryResolveRelativeNote(currentNoteDir, cleaned);
			if (rel != null) {
				return rel;
			}
		}

		String lower = cleaned.toLowerCase(Locale.ROOT);
		// 2. Exact relative path from root
		List<Path> relWithExt = notesByRelWithExt.get(lower);
		if (relWithExt != null) {
			for (Path candidate : relWithExt) {
				if (isWithinAllowedRoot(candidate, null)) {
					return candidate;
				}
			}
		}
		List<Path> relCandidates = notesByRelNoExt.get(stripNoteExtension(lower));
		if (relCandidates != null) {
			for (Path candidate : relCandidates) {
				if (isWithinAllowedRoot(candidate, null)) {
					return candidate;
				}
			}
		}

		// 3. Basename lookup (shortest path wins, .md preferred over .txt on tie)
		String lookupBase = stripNoteExtension(lastSegment(lower));
		List<Path> candidates = notesByBase.get(lookupBase);
		if (candidates != null) {
			for (Path candidate : candidates) {
				if (isWithinAllowedRoot(candidate, null)) {
					return candidate;
				}
			}
		}
		return null;
	}

	public synchronized Path resolveImage(String target) {
		return resolveImage(target, null);
	}

	public synchronized Path resolveImage(String target, Path currentNoteDir) {
		if (target == null) {
			return null;
		}
		String cleaned = cleanTarget(target);
		if (cleaned == null || cleaned.isEmpty()) {
			return null;
		}

		// 1. Direct relative to current note directory
		if (currentNoteDir != null) {
			try {
				Path direct = currentNoteDir.resolve(cleaned).normalize();
				Path fileName = direct.getFileName();
				if (fileName != null
						&& Files.isRegularFile(direct)
						&& isWithinAllowedRoot(direct, currentNoteDir)
						&& IMAGE_EXTS.contains(extension(fileName.toString()))) {
					return direct.toAbsolutePath().normalize();
				}
			} catch (Exception ignored) {
			}
		}

		String lower = cleaned.toLowerCase(Locale.ROOT);
		// 2. Exact relative path from root
		List<Path> relCandidates = imagesByRel.get(lower);
		if (relCandidates != null) {
			for (Path candidate : relCandidates) {
				if (isWithinAllowedRoot(candidate, null)) {
					return candidate;
				}
			}
		}

		// 3. Filename lookup (shortest path wins)
		String fileName = lastSegment(lower);
		List<Path> byName = imagesByName.get(fileName);
		if (byName != null) {
			for (Path candidate : byName) {
				if (isWithinAllowedRoot(candidate, null)) {
					return candidate;
				}
			}
		}

		// 4. Basename lookup without extension
		List<Path> byBase = imagesByBase.get(stripExtension(fileName));
		if (byBase != null) {
			for (Path candidate : byBase) {
				if (isWithinAllowedRoot(candidate, null)) {
					return candidate;
				}
			}
		}
		return null;
	}

	public synchronized int noteCount() {
		int count = 0;
		for (List<Path> list : notesByBase.values()) {
			count += list.size();
		}
		return count;
	}

	public synchronized int imageCount() {
		int count = 0;
		for (List<Path> list : imagesByName.values()) {
			count += list.size();
		}
		return count;
	}

	/** Number of notes in a folder and its subfolders. */
	public synchronized int noteCount(Path folder) {
		if (folder == null) {
			return 0;
		}
		Path normFolder = folder.toAbsolutePath().normalize();
		Path canonFolder = StoragePaths.canonicalize(folder);
		int count = 0;
		for (List<Path> list : notesByBase.values()) {
			for (Path note : list) {
				if (isPathUnder(note, normFolder, canonFolder)) {
					count++;
				}
			}
		}
		return count;
	}

	/** True if any indexed note or image lives strictly inside {@code dir}. */
	public synchronized boolean hasEntriesUnder(Path dir) {
		if (dir == null) {
			return false;
		}
		Path normDir = dir.toAbsolutePath().normalize();
		Path canonDir = StoragePaths.canonicalize(dir);
		for (List<Path> list : notesByBase.values()) {
			for (Path note : list) {
				if (isPathUnder(note, normDir, canonDir)) {
					return true;
				}
			}
		}
		for (List<Path> list : imagesByName.values()) {
			for (Path img : list) {
				if (isPathUnder(img, normDir, canonDir)) {
					return true;
				}
			}
		}
		return false;
	}

	private static boolean isPathUnder(Path candidate, Path normDir, Path canonDir) {
		if (candidate == null) {
			return false;
		}
		if (normDir != null && candidate.startsWith(normDir)) {
			return true;
		}
		if (canonDir != null) {
			if (candidate.startsWith(canonDir)) {
				return true;
			}
			Path real = StoragePaths.canonicalize(candidate);
			if (real != null && real.startsWith(canonDir)) {
				return true;
			}
		}
		return false;
	}

	private Path tryResolveRelativeNote(Path baseDir, String cleaned) {
		try {
			Path candidate = baseDir.resolve(cleaned).normalize();
			Path fileName = candidate.getFileName();
			if (fileName != null
					&& Files.isRegularFile(candidate)
					&& isWithinAllowedRoot(candidate, baseDir)
					&& NOTE_EXTS.contains(extension(fileName.toString()))) {
				return candidate.toAbsolutePath().normalize();
			}
			// Check .md first, then .txt deterministically
			for (String ext : new String[] { "md", "txt" }) {
				Path withExt = baseDir.resolve(cleaned + "." + ext).normalize();
				if (Files.isRegularFile(withExt) && isWithinAllowedRoot(withExt, baseDir)) {
					return withExt.toAbsolutePath().normalize();
				}
			}
		} catch (Exception ignored) {
		}
		return null;
	}

	/**
	 * Verifies that {@code candidate} really lives inside an indexed root after resolving symlinks.
	 * If {@code fallbackBase} is inside a known indexed root, resolution is confined to that root;
	 * otherwise it is confined strictly to {@code fallbackBase} itself. When no fallback is given,
	 * the candidate must be inside at least one known indexed root.
	 */
	private boolean isWithinAllowedRoot(Path candidate, Path fallbackBase) {
		Path realCandidate = StoragePaths.canonicalize(candidate);
		if (realCandidate == null) {
			return false;
		}
		if (fallbackBase != null) {
			Path realBase = StoragePaths.canonicalize(fallbackBase);
			if (realBase != null) {
				Path containingRoot = null;
				for (Path root : knownRoots) {
					if (realBase.startsWith(root)
							&& (containingRoot == null || root.getNameCount() > containingRoot.getNameCount())) {
						containingRoot = root;
					}
				}
				if (containingRoot != null) {
					return realCandidate.startsWith(containingRoot);
				}
				return realCandidate.startsWith(realBase);
			}
		}
		for (Path root : knownRoots) {
			if (realCandidate.startsWith(root)) {
				return true;
			}
		}
		return false;
	}

	private static int noteExtensionRank(Path path) {
		Path fn = path.getFileName();
		if (fn == null) {
			return 2;
		}
		String ext = extension(fn.toString());
		if ("md".equals(ext)) {
			return 0;
		}
		if ("txt".equals(ext)) {
			return 1;
		}
		return 2;
	}

	private static void addSorted(Map<String, List<Path>> map, String key, Path path, Comparator<Path> comparator) {
		List<Path> list = map.computeIfAbsent(key, k -> new ArrayList<>(1));
		if (!list.contains(path)) {
			list.add(path);
			if (list.size() > 1) {
				list.sort(comparator);
			}
		}
	}

	private static void removeFromList(Map<String, List<Path>> map, String key, Path path) {
		List<Path> list = map.get(key);
		if (list != null) {
			Path canon = StoragePaths.canonicalize(path);
			list.removeIf(entry -> entry.equals(path)
					|| (canon != null && canon.equals(StoragePaths.canonicalize(entry))));
			if (list.isEmpty()) {
				map.remove(key);
			}
		}
	}

	private static String cleanTarget(String raw) {
		if (raw == null) {
			return null;
		}
		String trimmed = raw.trim();
		if (trimmed.isEmpty()) {
			return null;
		}
		String decoded = decodePercentUtf8(trimmed);
		// Reject absolute, UNC, NUL, and Windows drive-letter targets (before AND after decoding)
		if (isUnsafeAbsolute(trimmed) || isUnsafeAbsolute(decoded)) {
			return null;
		}
		String s = decoded.replace('\\', '/');
		if (s.startsWith("/") || s.indexOf('\0') >= 0) {
			return null;
		}
		try {
			if (Path.of(s).isAbsolute()) {
				return null;
			}
		} catch (InvalidPathException e) {
			return null;
		}
		return s;
	}

	private static boolean isUnsafeAbsolute(String s) {
		if (s.startsWith("/") || s.startsWith("\\")) {
			return true;
		}
		return s.length() >= 2 && Character.isLetter(s.charAt(0)) && s.charAt(1) == ':';
	}

	/**
	 * Decodes RFC 3986 percent-encoded UTF-8 sequences (e.g. %20, %28, %29, %C3%A9)
	 * without turning literal '+' characters into spaces or failing on stray '%' signs.
	 */
	private static String decodePercentUtf8(String input) {
		if (input.indexOf('%') < 0) {
			return input;
		}
		int len = input.length();
		StringBuilder out = new StringBuilder(len);
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		int i = 0;
		while (i < len) {
			char c = input.charAt(i);
			if (c == '%' && i + 2 < len) {
				int hi = hexDigit(input.charAt(i + 1));
				int lo = hexDigit(input.charAt(i + 2));
				if (hi >= 0 && lo >= 0) {
					bytes.reset();
					while (i + 2 < len && input.charAt(i) == '%') {
						int h = hexDigit(input.charAt(i + 1));
						int l = hexDigit(input.charAt(i + 2));
						if (h < 0 || l < 0) {
							break;
						}
						bytes.write((h << 4) | l);
						i += 3;
					}
					out.append(bytes.toString(StandardCharsets.UTF_8));
					continue;
				}
			}
			out.append(c);
			i++;
		}
		return out.toString();
	}

	private static int hexDigit(char c) {
		if (c >= '0' && c <= '9') return c - '0';
		if (c >= 'a' && c <= 'f') return c - 'a' + 10;
		if (c >= 'A' && c <= 'F') return c - 'A' + 10;
		return -1;
	}

	private static String relativeUnixPath(Path norm, Path normRoot) {
		if (normRoot == null || !norm.startsWith(normRoot)) {
			return null;
		}
		Path rel = normRoot.relativize(norm);
		return rel.toString().replace('\\', '/');
	}

	private static String lastSegment(String unixPath) {
		int slash = unixPath.lastIndexOf('/');
		return slash >= 0 ? unixPath.substring(slash + 1) : unixPath;
	}

	private static String stripExtension(String name) {
		int dot = name.lastIndexOf('.');
		int slash = name.lastIndexOf('/');
		return dot > slash ? name.substring(0, dot) : name;
	}

	private static String stripNoteExtension(String lowerName) {
		if (lowerName.endsWith(".md")) {
			return lowerName.substring(0, lowerName.length() - 3);
		}
		if (lowerName.endsWith(".txt")) {
			return lowerName.substring(0, lowerName.length() - 4);
		}
		return lowerName;
	}

	private static String baseName(String fileName) {
		int dot = fileName.lastIndexOf('.');
		return dot > 0 ? fileName.substring(0, dot) : fileName;
	}

	private static String extension(String fileName) {
		int dot = fileName.lastIndexOf('.');
		if (dot <= 0 || dot == fileName.length() - 1) {
			return "";
		}
		return fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
	}

}
