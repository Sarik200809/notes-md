package com.chaosthedude.notes.util;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import net.minecraft.client.Minecraft;

public class FileUtils {

	public static final Set<String> NOTE_EXTENSIONS = Set.of("md", "txt");
	public static final Set<String> IMAGE_EXTENSIONS = Set.of("png", "jpg", "jpeg", "gif", "bmp");

	public static File getRootSaveDirectory() {
		final File saveDir = new File(Minecraft.getInstance().gameDirectory, "notes");
		if (!saveDir.exists()) {
			saveDir.mkdirs();
		}

		return saveDir;
	}

	public static boolean isNote(File file) {
		return file != null && file.isFile() && isNoteFileName(file.getName());
	}

	public static boolean isNote(Path path) {
		if (path == null || !Files.isRegularFile(path)) {
			return false;
		}
		Path fileName = path.getFileName();
		return fileName != null && isNoteFileName(fileName.toString());
	}

	public static boolean isNoteFileName(String fileName) {
		if (fileName == null || fileName.isEmpty() || fileName.startsWith(".")) {
			return false;
		}
		String ext = getExtensionFromName(fileName);
		return NOTE_EXTENSIONS.contains(ext);
	}

	public static boolean isImage(Path path) {
		if (path == null || !Files.isRegularFile(path)) {
			return false;
		}
		Path fileName = path.getFileName();
		return fileName != null && isImageFileName(fileName.toString());
	}

	public static boolean isImageFileName(String fileName) {
		if (fileName == null || fileName.isEmpty() || fileName.startsWith(".")) {
			return false;
		}
		String ext = getExtensionFromName(fileName);
		return IMAGE_EXTENSIONS.contains(ext);
	}

	public static String getFileName(File file) {
		return getBaseName(file.getName());
	}

	public static String getBaseName(Path path) {
		Path fileName = path.getFileName();
		return fileName != null ? getBaseName(fileName.toString()) : "";
	}

	public static String getBaseName(String fileName) {
		if (fileName == null) {
			return "";
		}
		int dot = fileName.lastIndexOf('.');
		return dot > 0 ? fileName.substring(0, dot) : fileName;
	}

	public static String getFileExtension(File file) {
		return getExtensionFromName(file.getName());
	}

	public static String getFileExtension(Path path) {
		Path fileName = path.getFileName();
		return fileName != null ? getExtensionFromName(fileName.toString()) : "";
	}

	public static String getExtensionFromName(String fileName) {
		if (fileName == null) {
			return "";
		}
		int dot = fileName.lastIndexOf('.');
		if (dot <= 0 || dot == fileName.length() - 1) {
			return "";
		}
		return fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
	}

	public static Path canonicalize(Path path) {
		if (path == null) {
			return null;
		}
		try {
			return path.toRealPath();
		} catch (Exception e) {
			return path.toAbsolutePath().normalize();
		}
	}

	/**
	 * Atomically replaces {@code target} with UTF-8 {@code content} by writing a
	 * temp dot-file in the same directory first (NotesWatcher ignores dot-files),
	 * then moving it into place with ATOMIC_MOVE and a non-atomic fallback.
	 * Returns the canonical path of the written file.
	 */
	public static Path writeStringAtomic(Path target, String content) throws IOException {
		Path parent = target.getParent();
		Path tmpFile = null;
		try {
			if (parent != null && !Files.exists(parent)) {
				Files.createDirectories(parent);
			}
			tmpFile = (parent != null ? parent : Path.of(".")).resolve(".notes-tmp-" + UUID.randomUUID() + ".tmp");
			Files.writeString(tmpFile, content != null ? content : "", StandardCharsets.UTF_8);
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

}
