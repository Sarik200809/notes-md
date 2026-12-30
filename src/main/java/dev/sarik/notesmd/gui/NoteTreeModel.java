package dev.sarik.notesmd.gui;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Turns a list of notes into the rows of a collapsible folder tree. Plain Java, so that it can be
 * tested without the game.
 */
public final class NoteTreeModel {

	/** A workspace with this many folders starts with its folders closed. */
	private static final int MANY_FOLDERS = 4;
	/** As does one with at least a folder and this many notes. */
	private static final int MANY_NOTES = 15;

	// A-Z regardless of case, but "Farms" and "farms" stay two folders where the disk has two
	private static final Comparator<String> FOLDER_ORDER =
			String.CASE_INSENSITIVE_ORDER.thenComparing(Comparator.naturalOrder());

	/** One note to place in the tree. */
	public record Item<T>(String folder, String title, boolean pinned, long lastModified, T payload) {

		public Item {
			folder = normalizeFolder(folder);
		}

	}

	public sealed interface TreeRow<T> permits FolderRow, NoteRow {
	}

	/** @param noteCount notes in this folder and in every folder below it */
	public record FolderRow<T>(String folderPath, String displayName, int depth, boolean collapsed, int noteCount)
			implements TreeRow<T> {
	}

	public record NoteRow<T>(T payload, int depth) implements TreeRow<T> {
	}

	private static final class Folder<T> {

		private final Map<String, Folder<T>> folders = new TreeMap<>(FOLDER_ORDER);
		private final List<Item<T>> notes = new ArrayList<>();
		private int noteCount;

	}

	private NoteTreeModel() {
	}

	/**
	 * The rows to show, top to bottom: at every level the folders A-Z, then the notes, pinned first
	 * and then newest first. Without a single folder this is a flat list of notes.
	 *
	 * @param forceExpand shows the content of closed folders too, for search results
	 */
	public static <T> List<TreeRow<T>> build(List<Item<T>> items, Set<String> collapsedFolders, boolean forceExpand) {
		return build(items, null, collapsedFolders, forceExpand);
	}

	/**
	 * As {@link #build(List, Set, boolean)}, plus every folder in {@code extraFolders} (normalized)
	 * is ensured in the tree, creating empty folder nodes (note count 0) where no notes live.
	 */
	public static <T> List<TreeRow<T>> build(List<Item<T>> items, Set<String> extraFolders,
			Set<String> collapsedFolders, boolean forceExpand) {
		Folder<T> root = new Folder<>();
		for (Item<T> item : items) {
			Folder<T> folder = root;
			if (!item.folder().isEmpty()) {
				for (String name : item.folder().split("/")) {
					folder = folder.folders.computeIfAbsent(name, key -> new Folder<>());
					folder.noteCount++;
				}
			}
			folder.notes.add(item);
		}
		if (extraFolders != null) {
			for (String extra : extraFolders) {
				String normalized = normalizeFolder(extra);
				if (normalized.isEmpty()) {
					continue;
				}
				Folder<T> folder = root;
				for (String name : normalized.split("/")) {
					if (!name.isEmpty()) {
						folder = folder.folders.computeIfAbsent(name, key -> new Folder<>());
					}
				}
			}
		}
		List<TreeRow<T>> rows = new ArrayList<>();
		addRows(rows, root, "", 0, collapsedFolders, forceExpand);
		return rows;
	}

	private static <T> void addRows(List<TreeRow<T>> rows, Folder<T> folder, String path, int depth,
			Set<String> collapsedFolders, boolean forceExpand) {
		folder.folders.forEach((name, child) -> {
			String childPath = path.isEmpty() ? name : path + "/" + name;
			boolean collapsed = !forceExpand && collapsedFolders.contains(childPath);
			rows.add(new FolderRow<>(childPath, name, depth, collapsed, child.noteCount));
			if (!collapsed) {
				addRows(rows, child, childPath, depth + 1, collapsedFolders, forceExpand);
			}
		});
		List<Item<T>> notes = new ArrayList<>(folder.notes);
		// Stable, so that notes of the same age keep the order they came in
		notes.sort(Comparator.<Item<T>, Boolean>comparing(item -> !item.pinned())
				.thenComparing(Comparator.<Item<T>>comparingLong(Item::lastModified).reversed()));
		for (Item<T> item : notes) {
			rows.add(new NoteRow<>(item.payload(), depth));
		}
	}

	/** {@code "A/B/C"} gives {@code A}, {@code A/B} and {@code A/B/C}. */
	public static List<String> ancestorPaths(String folderPath) {
		String path = normalizeFolder(folderPath);
		List<String> paths = new ArrayList<>();
		if (path.isEmpty()) {
			return paths;
		}
		for (int slash = path.indexOf('/'); slash >= 0; slash = path.indexOf('/', slash + 1)) {
			paths.add(path.substring(0, slash));
		}
		paths.add(path);
		return paths;
	}

	/**
	 * The folders to close when a workspace is first shown. A small one starts fully open. A big one
	 * starts with its top-level folders closed, except those leading to the two folders to keep open.
	 */
	public static <T> Set<String> computeDefaultCollapsed(List<Item<T>> items, String keepExpandedFolder1,
			String keepExpandedFolder2) {
		return computeDefaultCollapsed(items, null, keepExpandedFolder1, keepExpandedFolder2);
	}

	/**
	 * As {@link #computeDefaultCollapsed(List, String, String)}, also counting {@code extraFolders}
	 * (normalized, non-empty) so a workspace with many empty folders collapses cleanly too.
	 */
	public static <T> Set<String> computeDefaultCollapsed(List<Item<T>> items, Set<String> extraFolders,
			String keepExpandedFolder1, String keepExpandedFolder2) {
		Set<String> folders = new HashSet<>();
		Set<String> topLevel = new HashSet<>();
		for (Item<T> item : items) {
			if (!item.folder().isEmpty()) {
				folders.add(item.folder());
				topLevel.add(ancestorPaths(item.folder()).get(0));
			}
		}
		if (extraFolders != null) {
			for (String extra : extraFolders) {
				String normalized = normalizeFolder(extra);
				if (!normalized.isEmpty()) {
					folders.add(normalized);
					topLevel.add(ancestorPaths(normalized).get(0));
				}
			}
		}
		boolean big = folders.size() >= MANY_FOLDERS || !folders.isEmpty() && items.size() >= MANY_NOTES;
		if (!big) {
			return new HashSet<>();
		}
		topLevel.removeAll(ancestorPaths(keepExpandedFolder1));
		topLevel.removeAll(ancestorPaths(keepExpandedFolder2));
		return topLevel;
	}

	/** Forward slashes only, none doubled, none at either end. Null and blank give {@code ""}. */
	public static String normalizeFolder(String folder) {
		if (folder == null) {
			return "";
		}
		String path = folder.replace('\\', '/').replaceAll("/{2,}", "/");
		int start = 0;
		int end = path.length();
		while (start < end && isPadding(path.charAt(start))) {
			start++;
		}
		while (end > start && isPadding(path.charAt(end - 1))) {
			end--;
		}
		return path.substring(start, end);
	}

	private static boolean isPadding(char c) {
		return c == '/' || Character.isWhitespace(c);
	}

}
