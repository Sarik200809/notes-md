package com.chaosthedude.notes.note;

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

/**
 * In-memory index mapping note basenames and attachment filenames to Paths.
 * Built during directory walks and updated incrementally by NotesWatcher —
 * never walks the filesystem during rendering.
 */
public class NoteIndex {

	public static final NoteIndex INSTANCE = new NoteIndex();

	private static final Set<String> NOTE_EXTS = Set.of("md", "txt");
	private static final Set<String> IMAGE_EXTS = Set.of("png", "jpg", "jpeg", "gif", "bmp");

	private static final Comparator<Path> SHORTEST_PATH = Comparator
			.comparingInt((Path p) -> p.toString().length())
			.thenComparing(Path::toString);

	private final Map<String, List<Path>> notesByBase = new HashMap<>();
	private final Map<String, Path> notesByRelNoExt = new HashMap<>();
	private final Map<String, Path> notesByRelWithExt = new HashMap<>();

	private final Map<String, List<Path>> imagesByName = new HashMap<>();
	private final Map<String, List<Path>> imagesByBase = new HashMap<>();
	private final Map<String, Path> imagesByRel = new HashMap<>();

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
		notesByRelNoExt.putAll(other.notesByRelNoExt);
		notesByRelWithExt.putAll(other.notesByRelWithExt);
		for (Map.Entry<String, List<Path>> e : other.imagesByName.entrySet()) {
			imagesByName.put(e.getKey(), new ArrayList<>(e.getValue()));
		}
		for (Map.Entry<String, List<Path>> e : other.imagesByBase.entrySet()) {
			imagesByBase.put(e.getKey(), new ArrayList<>(e.getValue()));
		}
		imagesByRel.putAll(other.imagesByRel);
		rootByPath.putAll(other.rootByPath);
		knownRoots.addAll(other.knownRoots);
	}

	public synchronized void indexFile(Path file, Path root) {
		if (file == null) {
			return;
		}
		Path norm = file.toAbsolutePath().normalize();
		if (root != null) {
			knownRoots.add(canonicalize(root));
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
		String rel = relativeUnixPath(norm, root);

		if (NOTE_EXTS.contains(ext)) {
			addSorted(notesByBase, lowerBase, norm);
			if (rel != null) {
				String lowerRel = rel.toLowerCase(Locale.ROOT);
				notesByRelWithExt.put(lowerRel, norm);
				notesByRelNoExt.put(stripExtension(lowerRel), norm);
			}
			if (root != null) {
				rootByPath.put(norm, root.toAbsolutePath().normalize());
			}
		} else if (IMAGE_EXTS.contains(ext)) {
			addSorted(imagesByName, lowerName, norm);
			addSorted(imagesByBase, lowerBase, norm);
			if (rel != null) {
				imagesByRel.put(rel.toLowerCase(Locale.ROOT), norm);
			}
			if (root != null) {
				rootByPath.put(norm, root.toAbsolutePath().normalize());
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
		String rel = relativeUnixPath(norm, root);

		if (NOTE_EXTS.contains(ext)) {
			removeFromList(notesByBase, lowerBase, norm);
			if (rel != null) {
				String lowerRel = rel.toLowerCase(Locale.ROOT);
				notesByRelWithExt.remove(lowerRel, norm);
				notesByRelNoExt.remove(stripExtension(lowerRel), norm);
			}
		} else if (IMAGE_EXTS.contains(ext)) {
			removeFromList(imagesByName, lowerName, norm);
			removeFromList(imagesByBase, lowerBase, norm);
			if (rel != null) {
				imagesByRel.remove(rel.toLowerCase(Locale.ROOT), norm);
			}
		}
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
		Path p = notesByRelWithExt.get(lower);
		if (p != null && isWithinAllowedRoot(p, null)) {
			return p;
		}
		p = notesByRelNoExt.get(stripNoteExtension(lower));
		if (p != null && isWithinAllowedRoot(p, null)) {
			return p;
		}

		// 3. Basename lookup (shortest path wins)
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
					return direct;
				}
			} catch (Exception ignored) {
			}
		}

		String lower = cleaned.toLowerCase(Locale.ROOT);
		// 2. Exact relative path from root
		Path p = imagesByRel.get(lower);
		if (p != null && isWithinAllowedRoot(p, null)) {
			return p;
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
		int count = 0;
		for (List<Path> list : notesByBase.values()) {
			for (Path note : list) {
				if (note.startsWith(folder)) {
					count++;
				}
			}
		}
		return count;
	}

	private Path tryResolveRelativeNote(Path baseDir, String cleaned) {
		try {
			Path candidate = baseDir.resolve(cleaned).normalize();
			Path fileName = candidate.getFileName();
			if (fileName != null
					&& Files.isRegularFile(candidate)
					&& isWithinAllowedRoot(candidate, baseDir)
					&& NOTE_EXTS.contains(extension(fileName.toString()))) {
				return candidate;
			}
			for (String ext : NOTE_EXTS) {
				Path withExt = baseDir.resolve(cleaned + "." + ext).normalize();
				if (Files.isRegularFile(withExt) && isWithinAllowedRoot(withExt, baseDir)) {
					return withExt;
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
		Path realCandidate = canonicalize(candidate);
		if (realCandidate == null) {
			return false;
		}
		if (fallbackBase != null) {
			Path realBase = canonicalize(fallbackBase);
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

	private static Path canonicalize(Path path) {
		if (path == null) {
			return null;
		}
		try {
			return path.toRealPath();
		} catch (Exception e) {
			return path.toAbsolutePath().normalize();
		}
	}

	private static void addSorted(Map<String, List<Path>> map, String key, Path path) {
		List<Path> list = map.computeIfAbsent(key, k -> new ArrayList<>(1));
		if (!list.contains(path)) {
			list.add(path);
			if (list.size() > 1) {
				list.sort(SHORTEST_PATH);
			}
		}
	}

	private static void removeFromList(Map<String, List<Path>> map, String key, Path path) {
		List<Path> list = map.get(key);
		if (list != null) {
			list.remove(path);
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
		// Reject absolute, UNC, and Windows drive-letter targets instead of treating them as relative.
		if (trimmed.startsWith("/") || trimmed.startsWith("\\")) {
			return null;
		}
		if (trimmed.length() >= 2 && Character.isLetter(trimmed.charAt(0)) && trimmed.charAt(1) == ':') {
			return null;
		}
		String s = trimmed.replace('\\', '/');
		// Strip URL percent-encoding for spaces (%20)
		if (s.contains("%20")) {
			s = s.replace("%20", " ");
		}
		if (s.startsWith("/")) {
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

	private static String relativeUnixPath(Path norm, Path root) {
		if (root == null) {
			return null;
		}
		Path normRoot = root.toAbsolutePath().normalize();
		if (!norm.startsWith(normRoot)) {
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
