package dev.sarik.notesmd.note;

import java.io.IOException;
import java.io.Reader;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import dev.sarik.notesmd.util.StoragePaths;

/**
 * What this mod knows about Obsidian: where it lists its vaults, which of a vault's own settings
 * matter here, and how to open a note in it. Only reads Obsidian's files, never writes them.
 */
public final class Obsidian {

	private static final String CONFIG_FOLDER = ".obsidian";
	private static final String TRASH_FOLDER = ".trash";

	private Obsidian() {
	}

	/** A vault that Obsidian on this computer has opened before. */
	public record Vault(String name, Path path, boolean open, long lastOpened) {
	}

	/** The parts of a vault's app.json used here. Missing values are Obsidian's own defaults. */
	public record VaultSettings(String attachmentFolder, String newNoteLocation, String newNoteFolder, String deletedFiles) {

		static final VaultSettings DEFAULTS = new VaultSettings("", "root", "", "system");
	}

	public enum FolderKind {
		/** Nothing entered */
		NONE,
		MISSING,
		/** The home folder or a whole drive: reading all of it would freeze the game */
		TOO_BIG,
		/** A folder of notes that Obsidian does not know */
		PLAIN,
		VAULT,
		INSIDE_VAULT
	}

	/** @param vault the Obsidian vault the folder is or belongs to, or null */
	public record FolderCheck(FolderKind kind, Path folder, Path vault) {
	}

	/** Where a note that a link points to, but that does not exist yet, should be created. */
	public record LinkTarget(Path folder, String title) {
	}

	// Finding vaults

	public static List<Vault> findVaults() {
		return findVaults(configFolders(System.getenv(), home()));
	}

	/** Every place Obsidian keeps its list of vaults, on any system. Most of them will not exist. */
	static List<Path> configFolders(Map<String, String> env, Path home) {
		List<Path> folders = new ArrayList<>();
		addFolder(folders, env.get("APPDATA"));
		addFolder(folders, env.get("XDG_CONFIG_HOME"));
		if (home != null) {
			folders.add(home.resolve(".config/obsidian"));
			folders.add(home.resolve(".var/app/md.obsidian.Obsidian/config/obsidian"));
			folders.add(home.resolve("snap/obsidian/current/.config/obsidian"));
			folders.add(home.resolve("Library/Application Support/obsidian"));
		}
		return folders;
	}

	private static void addFolder(List<Path> folders, String parent) {
		if (parent != null && !parent.isBlank()) {
			try {
				folders.add(Path.of(parent).resolve("obsidian"));
			} catch (InvalidPathException ignored) {
			}
		}
	}

	/** Vaults that still exist, the ones open right now first and then the most recently used. */
	static List<Vault> findVaults(List<Path> configFolders) {
		Map<Path, Vault> found = new LinkedHashMap<>();
		for (Path folder : configFolders) {
			JsonObject root = readJson(folder.resolve("obsidian.json"));
			if (root == null || !(root.get("vaults") instanceof JsonObject vaults)) {
				continue;
			}
			for (Map.Entry<String, JsonElement> entry : vaults.entrySet()) {
				if (!(entry.getValue() instanceof JsonObject vault)) {
					continue;
				}
				Path path = resolvePath(string(vault, "path", ""));
				if (path == null || !Files.isDirectory(path)) {
					continue;
				}
				path = StoragePaths.canonicalize(path);
				found.putIfAbsent(path, new Vault(name(path), path, bool(vault, "open"), number(vault, "ts")));
			}
		}
		List<Vault> result = new ArrayList<>(found.values());
		result.sort(Comparator.comparing(Vault::open).thenComparingLong(Vault::lastOpened).reversed());
		return result;
	}

	public static String name(Path folder) {
		Path name = folder.getFileName();
		return name != null ? name.toString() : folder.toString();
	}

	// Checking a folder

	/** Turns what someone typed or pasted into a path; null if it is empty or cannot be one. */
	public static Path resolvePath(String typed) {
		String text = typed != null ? typed.trim() : "";
		// "Copy as path" on Windows adds quotes
		if (text.length() > 1 && text.startsWith("\"") && text.endsWith("\"")) {
			text = text.substring(1, text.length() - 1).trim();
		}
		if (text.isEmpty()) {
			return null;
		}
		try {
			Path userHome = home();
			if (userHome != null && (text.equals("~") || text.startsWith("~/") || text.startsWith("~\\"))) {
				String rest = text.length() <= 2 ? "" : text.substring(2).replace('\\', '/');
				return rest.isEmpty() ? userHome.normalize() : userHome.resolve(rest).normalize();
			}
			return Path.of(text).toAbsolutePath().normalize();
		} catch (InvalidPathException e) {
			return null;
		}
	}

	/** A folder as text, with ~ for the home folder. */
	public static String displayPath(Path folder) {
		Path home = home() != null ? StoragePaths.canonicalize(home()) : null;
		if (home == null || home.getParent() == null || folder.equals(home) || !folder.startsWith(home)) {
			return folder.toString();
		}
		return Path.of("~").resolve(home.relativize(folder)).toString();
	}

	private static Path home() {
		String home = System.getProperty("user.home");
		return home != null && !home.isEmpty() ? Path.of(home) : null;
	}

	public static FolderCheck check(String typed) {
		if (typed == null || typed.isBlank()) {
			return new FolderCheck(FolderKind.NONE, null, null);
		}
		Path folder = resolvePath(typed);
		if (folder == null || !Files.isDirectory(folder)) {
			return new FolderCheck(FolderKind.MISSING, folder, null);
		}
		folder = StoragePaths.canonicalize(folder);
		Path vault = vaultContaining(folder);
		if (folder.equals(vault)) {
			return new FolderCheck(FolderKind.VAULT, folder, vault);
		}
		if (folder.getParent() == null || (home() != null && folder.equals(StoragePaths.canonicalize(home())))) {
			return new FolderCheck(FolderKind.TOO_BIG, folder, null);
		}
		return new FolderCheck(vault != null ? FolderKind.INSIDE_VAULT : FolderKind.PLAIN, folder, vault);
	}

	/** The vault that a folder is, or is inside of; null if there is none. */
	public static Path vaultContaining(Path folder) {
		for (Path current = folder; current != null; current = current.getParent()) {
			if (Files.isDirectory(current.resolve(CONFIG_FOLDER))) {
				return current;
			}
		}
		return null;
	}

	// The vault's own settings

	public static VaultSettings settings(Path vault) {
		JsonObject app = vault != null ? readJson(vault.resolve(CONFIG_FOLDER).resolve("app.json")) : null;
		if (app == null) {
			return VaultSettings.DEFAULTS;
		}
		VaultSettings defaults = VaultSettings.DEFAULTS;
		return new VaultSettings(
				string(app, "attachmentFolderPath", defaults.attachmentFolder()),
				string(app, "newFileLocation", defaults.newNoteLocation()),
				string(app, "newFileFolderPath", defaults.newNoteFolder()),
				string(app, "trashOption", defaults.deletedFiles()));
	}

	/**
	 * The vault's attachments folder, or null if it has no fixed one. Obsidian writes "./" in front
	 * of folders that are relative to each note; those are found through the note itself.
	 */
	public static Path attachmentsFolder(Path vault) {
		String folder = settings(vault).attachmentFolder();
		if (folder.isBlank() || folder.startsWith(".")) {
			return null;
		}
		Path resolved = folderInside(vault, folder);
		return resolved != null && !resolved.equals(vault) && Files.isDirectory(resolved) ? resolved : null;
	}

	/**
	 * The folder for a new note.
	 *
	 * @param root        the folder whose notes the game shows; the result is always inside it
	 * @param ownFolder   the folder chosen in this mod's settings, relative to root; may be empty
	 * @param currentNote the folder of the note the new one is created from, or null
	 */
	public static Path newNoteFolder(Path root, String ownFolder, Path currentNote) {
		if (ownFolder != null && !ownFolder.isBlank()) {
			Path chosen = folderInside(root, ownFolder);
			return chosen != null ? chosen : root;
		}
		Path vault = vaultContaining(root);
		VaultSettings settings = settings(vault);
		Path folder = switch (settings.newNoteLocation()) {
			case "folder" -> folderInside(vault, settings.newNoteFolder());
			case "current" -> currentNote;
			default -> root;
		};
		return folder != null && StoragePaths.canonicalize(folder).startsWith(StoragePaths.canonicalize(root)) ? folder : root;
	}

	/**
	 * Lists immediate non-hidden child directories inside {@code root}, sorted case-insensitively A–Z,
	 * capped at {@code maxResults}. Returns an empty list if {@code root} is null, missing, or unreadable.
	 */
	public static List<String> listSubfolders(Path root, int maxResults) {
		if (root == null || maxResults <= 0 || !Files.isDirectory(root)) {
			return List.of();
		}
		List<String> folders = new ArrayList<>();
		try (var stream = Files.list(root)) {
			stream.forEach(entry -> {
				Path name = entry.getFileName();
				if (name == null) {
					return;
				}
				String dirName = name.toString();
				if (!StoragePaths.isHiddenOrSystemDir(dirName) && Files.isDirectory(entry)) {
					folders.add(dirName);
				}
			});
		} catch (IOException e) {
			return List.of();
		}
		folders.sort(String.CASE_INSENSITIVE_ORDER);
		return folders.size() > maxResults ? new ArrayList<>(folders.subList(0, maxResults)) : folders;
	}

	/**
	 * Resolves a folder written relative to another one. Null if it leads outside of it, or into a
	 * hidden folder, where the game would not show its notes.
	 */
	public static Path folderInside(Path root, String relative) {
		if (root == null) {
			return null;
		}
		if (relative == null) {
			return root;
		}
		String text = relative.trim().replace('\\', '/').replaceAll("^/+|/+$", "");
		if (text.isEmpty()) {
			return root;
		}
		try {
			Path folder = root.resolve(text).normalize();
			Path canonFolder = StoragePaths.canonicalize(folder);
			Path canonRoot = StoragePaths.canonicalize(root);
			if (canonFolder == null || canonRoot == null || !canonFolder.startsWith(canonRoot)) {
				return null;
			}
			for (Path part : root.relativize(folder)) {
				if (part.toString().startsWith(".")) {
					return null;
				}
			}
			if (!canonFolder.equals(canonRoot)) {
				for (Path part : canonRoot.relativize(canonFolder)) {
					if (part.toString().startsWith(".")) {
						return null;
					}
				}
			}
			return folder;
		} catch (IllegalArgumentException e) {
			return null;
		}
	}

	/**
	 * Splits a link such as {@code Farms/Iron farm} into a folder and a title, the way Obsidian does.
	 *
	 * @param newNotes the folder to use when the link does not name one
	 */
	public static LinkTarget linkTarget(String link, Path root, Path currentNote, Path newNotes) {
		String text = link.trim().replace('\\', '/');
		if (text.toLowerCase(Locale.ROOT).endsWith(".md")) {
			text = text.substring(0, text.length() - 3);
		}
		int slash = text.lastIndexOf('/');
		String title = text.substring(slash + 1);
		if (slash < 0) {
			return new LinkTarget(newNotes, title);
		}
		String folder = text.substring(0, slash);
		Path resolved = null;
		if (folder.startsWith(".") && currentNote != null) {
			try {
				Path relative = root.relativize(currentNote.resolve(folder).normalize());
				resolved = folderInside(root, relative.toString());
			} catch (IllegalArgumentException ignored) {
			}
		} else {
			resolved = folderInside(root, folder);
		}
		return new LinkTarget(resolved != null ? resolved : newNotes, title);
	}

	// Working with a note

	/** Opens the note in the vault it belongs to, starting Obsidian if needed. */
	public static URI openUri(Path note) {
		String path = URLEncoder.encode(note.toAbsolutePath().toString(), StandardCharsets.UTF_8).replace("+", "%20");
		return URI.create("obsidian://open?path=" + path);
	}

	/** Whether deleting a note keeps a copy. Only a vault set to delete permanently opts out. */
	public static boolean keepsDeletedNotes(Path vault) {
		return vault != null && !"none".equals(settings(vault).deletedFiles());
	}

	/** Moves a note to the vault's own trash folder, never replacing something already in there. */
	public static Path moveToTrash(Path vault, Path note) throws IOException {
		Path trash = Files.createDirectories(vault.resolve(TRASH_FOLDER));
		String fileName = note.getFileName().toString();
		Path target = trash.resolve(fileName);
		for (int i = 2; Files.exists(target); i++) {
			String ext = StoragePaths.extensionOf(fileName);
			String candidate = StoragePaths.baseName(fileName) + " " + i + (!ext.isEmpty() ? "." + ext : "");
			target = trash.resolve(candidate);
		}
		return Files.move(note, target);
	}

	// JSON written by another program: anything may be missing or have an unexpected type

	private static JsonObject readJson(Path file) {
		if (!Files.isRegularFile(file)) {
			return null;
		}
		try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
			return JsonParser.parseReader(reader) instanceof JsonObject object ? object : null;
		} catch (IOException | JsonParseException e) {
			return null;
		}
	}

	private static String string(JsonObject object, String key, String fallback) {
		JsonElement value = object.get(key);
		return value != null && value.isJsonPrimitive() ? value.getAsString() : fallback;
	}

	private static boolean bool(JsonObject object, String key) {
		JsonElement value = object.get(key);
		return value != null && value.isJsonPrimitive() && value.getAsBoolean();
	}

	private static long number(JsonObject object, String key) {
		JsonElement value = object.get(key);
		return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber() ? value.getAsLong() : 0;
	}

}
