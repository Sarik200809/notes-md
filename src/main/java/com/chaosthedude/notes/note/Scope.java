package com.chaosthedude.notes.note;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

import com.chaosthedude.notes.Notes;
import com.chaosthedude.notes.config.NotesConfig;
import com.chaosthedude.notes.util.FileUtils;
import com.chaosthedude.notes.util.StringUtils;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.world.level.storage.LevelResource;

public class Scope {

	private static String lastWarnedInvalidVault;
	private static Path cachedAttachmentsRoot;
	private static long cachedAttachmentsRev = -1;

	public static final Scope GLOBAL = new Scope("notes.scope.global", "global") {
		@Override
		public File getCurrentSaveDirectory() {
			Path vault = getVaultRoot();
			if (vault != null) {
				return vault.toFile();
			}
			return getRootSaveDirectory();
		}

		@Override
		public File getNewNoteDirectory(Path currentNote) {
			Path vault = getVaultRoot();
			return vault != null ? Obsidian.newNoteFolder(vault, NotesConfig.newNoteFolder, currentNote).toFile() : getRootSaveDirectory();
		}
	};

	public static final Scope LOCAL = new Scope("notes.scope.local", "local") {
		@Override
		public File getCurrentSaveDirectory() {
			String world = getWorldName();
			if (world == null) {
				return getRootSaveDirectory();
			}
			final File saveDirFile = new File(getRootSaveDirectory(), world);
			if (!saveDirFile.exists()) {
				saveDirFile.mkdirs();
			}

			return saveDirFile;
		}
	};

	public static final Scope REMOTE = new Scope("notes.scope.remote", "remote") {
		@Override
		public File getCurrentSaveDirectory() {
			String serverId = getServerID();
			if (serverId == null) {
				return getRootSaveDirectory();
			}
			final File saveDirFile = new File(getRootSaveDirectory(), serverId);
			if (!saveDirFile.exists()) {
				saveDirFile.mkdirs();
			}

			return saveDirFile;
		}
	};

	private final String unlocName;
	private final String saveDir;

	public Scope(String unlocName, String saveDir) {
		this.unlocName = unlocName;
		this.saveDir = saveDir;
	}

	private static Minecraft mc() {
		return Minecraft.getInstance();
	}

	public String getUnlocalizedName() {
		return unlocName;
	}

	public File getCurrentSaveDirectory() {
		return getRootSaveDirectory();
	}

	/**
	 * The folder a new note goes into.
	 *
	 * @param currentNote the folder of the note it is created from, or null
	 */
	public File getNewNoteDirectory(Path currentNote) {
		return getCurrentSaveDirectory();
	}

	public File getRootSaveDirectory() {
		final File saveDirFile = new File(FileUtils.getRootSaveDirectory(), saveDir);
		if (!saveDirFile.exists()) {
			saveDirFile.mkdirs();
		}

		return saveDirFile;
	}

	public static Path getVaultRoot() {
		String raw = NotesConfig.vaultPath;
		if (raw == null || raw.isBlank()) {
			lastWarnedInvalidVault = null;
			return null;
		}
		Path p = Obsidian.resolvePath(raw);
		if (p != null && Files.isDirectory(p)) {
			lastWarnedInvalidVault = null;
			return FileUtils.canonicalize(p);
		}
		if (!raw.equals(lastWarnedInvalidVault)) {
			lastWarnedInvalidVault = raw;
			Notes.LOGGER.warn("Configured vaultPath '{}' does not exist or is not a directory; falling back to notes/global.", raw);
		}
		return null;
	}

	/**
	 * Returns the attachments folder for image embeds:
	 * 1. Explicit NotesConfig.attachmentsPath if configured and valid.
	 * 2. The one set in Obsidian, when vaultPath points at a vault or a folder inside one.
	 */
	public static Path getAttachmentsRoot() {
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
		if (NotesConfig.attachmentsPath != null && !NotesConfig.attachmentsPath.isBlank()) {
			Path explicit = Obsidian.resolvePath(NotesConfig.attachmentsPath);
			if (explicit != null && Files.isDirectory(explicit)) {
				return FileUtils.canonicalize(explicit);
			}
		}

		Path root = getVaultRoot();
		Path vault = root != null ? Obsidian.vaultContaining(root) : null;
		if (vault == null) {
			return null;
		}
		Path attachments = Obsidian.attachmentsFolder(vault);
		if (attachments != null) {
			return FileUtils.canonicalize(attachments);
		}
		// Without a fixed folder, images can be anywhere in the vault
		return vault.equals(root) ? null : FileUtils.canonicalize(vault);
	}

	public static boolean isVault() {
		return getVaultRoot() != null;
	}

	/** A vault folder is set but cannot be found, e.g. on a drive that is not connected. */
	public static boolean isVaultMissing() {
		return NotesConfig.vaultPath != null && !NotesConfig.vaultPath.isBlank() && getVaultRoot() == null;
	}

	/** The Obsidian vault that a note belongs to, or null if Obsidian cannot open it. */
	public static Path getObsidianVault(Path note) {
		Path root = getVaultRoot();
		return root != null && note != null && note.startsWith(root) ? Obsidian.vaultContaining(root) : null;
	}

	/** Makes the next lookup read the vault's own settings again. */
	public static void forgetAttachmentsRoot() {
		cachedAttachmentsRev = -1;
	}

	public static Scope getCurrentScope() {
		if (isLocal()) {
			return LOCAL;
		} else if (isRemote()) {
			return REMOTE;
		}

		return GLOBAL;
	}

	public static Scope getCurrentScopeOrGlobal(boolean global) {
		return global ? GLOBAL : getCurrentScope();
	}

	public static Scope getScopeFromParentFile(File parentFile) {
		if (parentFile == null) {
			return GLOBAL;
		}
		Path parentPath = FileUtils.canonicalize(parentFile.toPath());
		Path vault = getVaultRoot();
		if (vault != null && parentPath.startsWith(vault)) {
			return GLOBAL;
		}
		Path localRoot = FileUtils.canonicalize(LOCAL.getRootSaveDirectory().toPath());
		if (parentPath.startsWith(localRoot)) {
			return LOCAL;
		}
		Path remoteRoot = FileUtils.canonicalize(REMOTE.getRootSaveDirectory().toPath());
		if (parentPath.startsWith(remoteRoot)) {
			return REMOTE;
		}
		return GLOBAL;
	}

	public static boolean currentScopeIsValid() {
		return getCurrentScope() != GLOBAL;
	}

	public static boolean isLocal() {
		Minecraft client = mc();
		return client != null && client.isLocalServer();
	}

	public static boolean isRemote() {
		Minecraft client = mc();
		return client != null && client.getCurrentServer() != null;
	}

	public static String getServerID() {
		if (isRemote()) {
			final ServerData server = mc().getCurrentServer();
			if (server.type() == ServerData.Type.REALM || server.type() == ServerData.Type.LAN) {
				return StringUtils.filterFileName(server.name);
			}
			return StringUtils.filterFileName(server.ip);
		}

		return null;
	}

	public static String getWorldName() {
		if (isLocal() && mc().getSingleplayerServer() != null) {
			return StringUtils.filterFileName(mc().getSingleplayerServer().getWorldPath(LevelResource.ICON_FILE).getParent().getFileName().toString());
		}

		return null;
	}

}
