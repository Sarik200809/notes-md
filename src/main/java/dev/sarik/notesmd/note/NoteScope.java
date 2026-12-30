package dev.sarik.notesmd.note;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

import dev.sarik.notesmd.NotesMd;
import dev.sarik.notesmd.config.NotesConfig;
import dev.sarik.notesmd.util.StoragePaths;
import dev.sarik.notesmd.util.WorldTextUtils;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.world.level.storage.LevelResource;

/**
 * Storage scope for a note: global (or Obsidian vault), singleplayer world, or multiplayer server.
 */
public enum NoteScope {

	GLOBAL("notes_md.scope.global", "global") {
		@Override
		public File currentSaveDirectory() {
			Path vault = vaultRoot();
			return vault != null ? vault.toFile() : rootSaveDirectory();
		}

		@Override
		public File newNoteDirectory(Path currentNote) {
			Path vault = vaultRoot();
			if (vault != null) {
				return Obsidian.newNoteFolder(vault, NotesConfig.newNoteFolder, currentNote).toFile();
			}
			return rootSaveDirectory();
		}
	},

	LOCAL("notes_md.scope.local", "local") {
		@Override
		public File currentSaveDirectory() {
			String world = currentWorldName();
			if (world == null || world.isEmpty()) {
				return rootSaveDirectory();
			}
			File root = rootSaveDirectory();
			Path resolved = root.toPath().resolve(world);
			if (!StoragePaths.isUnder(resolved, root.toPath())) {
				return root;
			}
			return StoragePaths.ensureDirectory(resolved.toFile());
		}
	},

	REMOTE("notes_md.scope.remote", "remote") {
		@Override
		public File currentSaveDirectory() {
			String serverId = currentServerId();
			if (serverId == null || serverId.isEmpty()) {
				return rootSaveDirectory();
			}
			File root = rootSaveDirectory();
			Path resolved = root.toPath().resolve(serverId);
			if (!StoragePaths.isUnder(resolved, root.toPath())) {
				return root;
			}
			return StoragePaths.ensureDirectory(resolved.toFile());
		}
	};

	private static String lastWarnedVaultPath;
	private static String lastWarnedVaultSubfolder;
	private static Path cachedAttachmentsRoot;
	private static long cachedAttachmentsRev = -1L;

	private final String translationKey;
	private final String folderName;

	NoteScope(String translationKey, String folderName) {
		this.translationKey = translationKey;
		this.folderName = folderName;
	}

	public String translationKey() {
		return translationKey;
	}

	public File currentSaveDirectory() {
		return rootSaveDirectory();
	}

	/**
	 * Directory where a newly created note in this scope should be saved.
	 *
	 * @param currentNote directory of the note triggering creation, or null
	 */
	public File newNoteDirectory(Path currentNote) {
		return currentSaveDirectory();
	}

	public File rootSaveDirectory() {
		return StoragePaths.ensureDirectory(new File(StoragePaths.notesRootDir(), folderName));
	}

	/** Canonical path of the configured Obsidian vault / Markdown folder without applying {@link NotesConfig#vaultSubfolder}. */
	public static Path baseVaultRoot() {
		String configured = NotesConfig.vaultPath;
		if (configured == null || configured.isBlank()) {
			lastWarnedVaultPath = null;
			return null;
		}
		Path resolved = Obsidian.resolvePath(configured);
		if (resolved != null && Files.isDirectory(resolved)) {
			lastWarnedVaultPath = null;
			return StoragePaths.canonicalize(resolved);
		}
		if (!configured.equals(lastWarnedVaultPath)) {
			lastWarnedVaultPath = configured;
			NotesMd.LOGGER.warn("Configured vaultPath '{}' does not exist or is not a directory; falling back to notes/global.", configured);
		}
		return null;
	}

	/** Canonical path of the active Obsidian vault / Markdown folder (scoped to {@link NotesConfig#vaultSubfolder} if set), or null if inactive or missing. */
	public static Path vaultRoot() {
		Path base = baseVaultRoot();
		if (base == null) {
			lastWarnedVaultSubfolder = null;
			return null;
		}
		String subfolder = NotesConfig.vaultSubfolder;
		if (subfolder == null || subfolder.isBlank()) {
			lastWarnedVaultSubfolder = null;
			return base;
		}
		Path sub = Obsidian.folderInside(base, subfolder);
		if (sub != null && Files.isDirectory(sub)) {
			lastWarnedVaultSubfolder = null;
			return StoragePaths.canonicalize(sub);
		}
		String warningKey = base + "\n" + subfolder;
		if (!warningKey.equals(lastWarnedVaultSubfolder)) {
			lastWarnedVaultSubfolder = warningKey;
			NotesMd.LOGGER.warn("Configured vaultSubfolder '{}' does not exist inside '{}'; falling back to notes/global.", subfolder, base);
		}
		return null;
	}

	public static boolean isVaultSubfolderMissing() {
		return baseVaultRoot() != null
				&& NotesConfig.vaultSubfolder != null
				&& !NotesConfig.vaultSubfolder.isBlank()
				&& vaultRoot() == null;
	}

	/**
	 * Resolves {@code relativeFolder} safely inside {@code scope}'s root directory.
	 * Returns {@code scope.currentSaveDirectory()} when {@code relativeFolder} is null or blank,
	 * or {@code null} if {@code relativeFolder} is invalid (traversal or hidden dot-folder).
	 */
	public static File folderInScope(NoteScope scope, String relativeFolder) {
		NoteScope resolvedScope = scope != null ? scope : GLOBAL;
		File rootDir = resolvedScope.currentSaveDirectory();
		if (rootDir == null) {
			return null;
		}
		if (relativeFolder == null || relativeFolder.isBlank()) {
			return rootDir;
		}
		Path rootPath = StoragePaths.canonicalize(rootDir.toPath());
		if (rootPath == null) {
			return null;
		}
		Path resolved = Obsidian.folderInside(rootPath, relativeFolder);
		return resolved != null ? resolved.toFile() : null;
	}

	/**
	 * Attachments root for image resolution:
	 * 1. Explicit {@link NotesConfig#attachmentsPath} if configured and existing.
	 * 2. The vault's configured attachments folder from {@code .obsidian/app.json}, or the enclosing vault root.
	 */
	public static Path attachmentsRoot() {
		long rev = NotesConfig.getRevision();
		if (cachedAttachmentsRev == rev) {
			return cachedAttachmentsRoot;
		}
		Path resolved = resolveAttachmentsRootUncached();
		cachedAttachmentsRoot = resolved;
		cachedAttachmentsRev = rev;
		return resolved;
	}

	private static Path resolveAttachmentsRootUncached() {
		String explicitPath = NotesConfig.attachmentsPath;
		if (explicitPath != null && !explicitPath.isBlank()) {
			Path explicit = Obsidian.resolvePath(explicitPath);
			if (explicit != null && Files.isDirectory(explicit)) {
				return StoragePaths.canonicalize(explicit);
			}
		}

		Path root = vaultRoot();
		Path vault = root != null ? Obsidian.vaultContaining(root) : null;
		if (vault == null) {
			return null;
		}
		Path obsidianAttachments = Obsidian.attachmentsFolder(vault);
		if (obsidianAttachments != null) {
			return StoragePaths.canonicalize(obsidianAttachments);
		}
		return vault.equals(root) ? null : StoragePaths.canonicalize(vault);
	}

	public static boolean isVaultActive() {
		return vaultRoot() != null;
	}

	public static boolean isVaultMissing() {
		return NotesConfig.vaultPath != null && !NotesConfig.vaultPath.isBlank() && vaultRoot() == null;
	}

	/** Returns the Obsidian vault containing {@code note}, or null if outside any active vault. */
	public static Path obsidianVaultFor(Path note) {
		Path root = vaultRoot();
		if (root == null || note == null) {
			return null;
		}
		Path canonNote = StoragePaths.canonicalize(note);
		return canonNote != null && canonNote.startsWith(root) ? Obsidian.vaultContaining(root) : null;
	}

	public static void clearAttachmentsCache() {
		cachedAttachmentsRev = -1L;
	}

	public static NoteScope currentWorldScope() {
		if (isSingleplayer()) {
			return LOCAL;
		}
		if (isMultiplayer()) {
			return REMOTE;
		}
		return GLOBAL;
	}

	public static NoteScope resolveScope(boolean global) {
		return global ? GLOBAL : currentWorldScope();
	}

	public static NoteScope fromParentDirectory(File parentDir) {
		if (parentDir == null) {
			return GLOBAL;
		}
		Path parentPath = StoragePaths.canonicalize(parentDir.toPath());
		if (parentPath == null) {
			return GLOBAL;
		}
		Path vault = vaultRoot();
		if (vault != null && parentPath.startsWith(vault)) {
			return GLOBAL;
		}
		Path localRoot = StoragePaths.canonicalize(LOCAL.rootSaveDirectory().toPath());
		if (localRoot != null && parentPath.startsWith(localRoot)) {
			return LOCAL;
		}
		Path remoteRoot = StoragePaths.canonicalize(REMOTE.rootSaveDirectory().toPath());
		if (remoteRoot != null && parentPath.startsWith(remoteRoot)) {
			return REMOTE;
		}
		return GLOBAL;
	}

	public static boolean hasValidWorldScope() {
		return currentWorldScope() != GLOBAL;
	}

	public static boolean isSingleplayer() {
		Minecraft client = Minecraft.getInstance();
		return client != null && client.isLocalServer();
	}

	public static boolean isMultiplayer() {
		Minecraft client = Minecraft.getInstance();
		return client != null && client.getCurrentServer() != null;
	}

	public static String currentServerId() {
		if (!isMultiplayer()) {
			return null;
		}
		ServerData server = Minecraft.getInstance().getCurrentServer();
		if (server == null) {
			return null;
		}
		if (server.type() == ServerData.Type.REALM || server.type() == ServerData.Type.LAN) {
			return WorldTextUtils.sanitizePathSegment(server.name);
		}
		return WorldTextUtils.sanitizePathSegment(server.ip);
	}

	public static String currentWorldName() {
		Minecraft client = Minecraft.getInstance();
		if (client == null || !client.isLocalServer() || client.getSingleplayerServer() == null) {
			return null;
		}
		Path worldRoot = client.getSingleplayerServer().getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
		Path folder = worldRoot.getFileName();
		return folder != null ? WorldTextUtils.sanitizePathSegment(folder.toString()) : null;
	}

}
