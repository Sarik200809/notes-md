package dev.sarik.notesmd.util;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import com.mojang.blaze3d.Blaze3D;

import net.minecraft.client.Minecraft;

/**
 * Path, extension, canonicalization, and safe atomic file I/O helpers for Notes MD.
 */
public final class StoragePaths {

	public static final Set<String> NOTE_EXTENSIONS = Set.of("md", "txt");
	public static final Set<String> IMAGE_EXTENSIONS = Set.of("png", "jpg", "jpeg", "gif", "bmp");

	private StoragePaths() {
	}

	/** Root folder under the Minecraft game directory where built-in scoped notes live. */
	public static File notesRootDir() {
		return ensureDirectory(new File(Minecraft.getInstance().gameDirectory, "notes"));
	}

	/** True for hidden/system directories that should never be walked or indexed. */
	public static boolean isHiddenOrSystemDir(String dirName) {
		return dirName == null || dirName.isEmpty() || dirName.startsWith(".");
	}

	public static boolean isNoteExtension(String ext) {
		return NOTE_EXTENSIONS.contains(normalizeExt(ext));
	}

	public static boolean isImageExtension(String ext) {
		return IMAGE_EXTENSIONS.contains(normalizeExt(ext));
	}

	public static boolean isNoteFileName(String fileName) {
		if (fileName == null || fileName.isEmpty() || fileName.startsWith(".")) {
			return false;
		}
		return isNoteExtension(extensionOf(fileName));
	}

	public static boolean isImageFileName(String fileName) {
		if (fileName == null || fileName.isEmpty() || fileName.startsWith(".")) {
			return false;
		}
		return isImageExtension(extensionOf(fileName));
	}

	public static boolean isNoteFile(File file) {
		return file != null && file.isFile() && isNoteFileName(file.getName());
	}

	public static boolean isNoteFile(Path path) {
		if (path == null || !Files.isRegularFile(path)) {
			return false;
		}
		Path name = path.getFileName();
		return name != null && isNoteFileName(name.toString());
	}

	public static boolean isImageFile(Path path) {
		if (path == null || !Files.isRegularFile(path)) {
			return false;
		}
		Path name = path.getFileName();
		return name != null && isImageFileName(name.toString());
	}

	public static String baseName(File file) {
		return file != null ? baseName(file.getName()) : "";
	}

	public static String baseName(Path path) {
		if (path == null) {
			return "";
		}
		Path name = path.getFileName();
		return name != null ? baseName(name.toString()) : "";
	}

	public static String baseName(String fileName) {
		if (fileName == null) {
			return "";
		}
		int dot = fileName.lastIndexOf('.');
		return dot > 0 ? fileName.substring(0, dot) : fileName;
	}

	public static String extensionOf(File file) {
		return file != null ? extensionOf(file.getName()) : "";
	}

	public static String extensionOf(Path path) {
		if (path == null) {
			return "";
		}
		Path name = path.getFileName();
		return name != null ? extensionOf(name.toString()) : "";
	}

	public static String extensionOf(String fileName) {
		if (fileName == null) {
			return "";
		}
		int dot = fileName.lastIndexOf('.');
		if (dot <= 0 || dot == fileName.length() - 1) {
			return "";
		}
		return fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
	}

	/**
	 * True when {@code candidate} resolves inside (or equal to) {@code root} after symlink resolution.
	 */
	public static boolean isUnder(Path candidate, Path root) {
		if (candidate == null || root == null) {
			return false;
		}
		Path realCandidate = canonicalize(candidate);
		Path realRoot = canonicalize(root);
		return realCandidate != null && realRoot != null && realCandidate.startsWith(realRoot);
	}

	/**
	 * Resolves symlinks via {@link Path#toRealPath}. If the target does not exist yet
	 * (or was just deleted), resolves its deepest existing ancestor so symlinked vaults
	 * still produce consistent canonical paths.
	 */
	public static Path canonicalize(Path path) {
		if (path == null) {
			return null;
		}
		try {
			return path.toRealPath();
		} catch (IOException ignored) {
		}
		Path normalized = path.toAbsolutePath().normalize();
		Deque<Path> tail = new ArrayDeque<>();
		Path probe = normalized;
		while (probe != null && !Files.exists(probe)) {
			Path fileName = probe.getFileName();
			if (fileName == null) {
				break;
			}
			tail.push(fileName);
			probe = probe.getParent();
		}
		if (probe != null) {
			try {
				Path resolved = probe.toRealPath();
				while (!tail.isEmpty()) {
					resolved = resolved.resolve(tail.pop());
				}
				return resolved.normalize();
			} catch (IOException ignored) {
			}
		}
		return normalized;
	}

	public static File ensureDirectory(File dir) {
		if (dir != null && !dir.exists()) {
			dir.mkdirs();
		}
		return dir;
	}

	public static void openExternally(File file) {
		if (file != null && file.exists()) {
			Blaze3D.openPath(file.toPath().toAbsolutePath());
		}
	}

	public static void openUri(URI uri) {
		if (uri != null) {
			Blaze3D.openUri(uri);
		}
	}

	/**
	 * Atomically writes UTF-8 text to {@code target} via a dot-prefixed temp file in the same
	 * directory (ignored by {@code NotesWatcher}), returning the canonical path.
	 */
	public static Path writeStringAtomic(Path target, String content) throws IOException {
		byte[] bytes = (content != null ? content : "").getBytes(StandardCharsets.UTF_8);
		return writeBytesAtomic(target, bytes);
	}

	/**
	 * Atomically writes raw bytes to {@code target} via a dot-prefixed temp file in the same
	 * directory, returning the canonical path.
	 */
	public static Path writeBytesAtomic(Path target, byte[] bytes) throws IOException {
		Path parent = target.getParent();
		Path tmpFile = null;
		try {
			if (parent != null && !Files.exists(parent)) {
				Files.createDirectories(parent);
			}
			Path dir = parent != null ? parent : Path.of(".");
			tmpFile = dir.resolve(".notes-md-tmp-" + UUID.randomUUID() + ".tmp");
			Files.write(tmpFile, bytes != null ? bytes : new byte[0]);
			try {
				Files.move(tmpFile, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			} catch (AtomicMoveNotSupportedException e) {
				Files.move(tmpFile, target, StandardCopyOption.REPLACE_EXISTING);
			}
			tmpFile = null;
			return canonicalize(target);
		} finally {
			if (tmpFile != null) {
				try {
					Files.deleteIfExists(tmpFile);
				} catch (IOException ignored) {
				}
			}
		}
	}

	private static String normalizeExt(String ext) {
		if (ext == null || ext.isEmpty()) {
			return "";
		}
		String trimmed = ext.trim().toLowerCase(Locale.ROOT);
		return trimmed.startsWith(".") ? trimmed.substring(1) : trimmed;
	}

}
