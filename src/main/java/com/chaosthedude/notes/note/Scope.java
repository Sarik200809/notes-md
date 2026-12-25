package com.chaosthedude.notes.note;

import java.io.File;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;

import com.chaosthedude.notes.Notes;
import com.chaosthedude.notes.config.NotesConfig;
import com.chaosthedude.notes.util.FileUtils;
import com.chaosthedude.notes.util.StringUtils;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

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
		Path p = resolveUserPath(raw);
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
	 * 2. Auto-detected from an enclosing Obsidian vault's .obsidian/app.json ("attachmentFolderPath")
	 *    when vaultPath points at a vault or subfolder inside one.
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
			Path explicit = resolveUserPath(NotesConfig.attachmentsPath);
			if (explicit != null && Files.isDirectory(explicit)) {
				return FileUtils.canonicalize(explicit);
			}
		}

		Path vault = getVaultRoot();
		if (vault == null) {
			return null;
		}

		// Walk up up to 6 parent directories looking for .obsidian/app.json
		Path cur = vault;
		for (int depth = 0; depth <= 6 && cur != null; depth++) {
			Path appJson = cur.resolve(".obsidian").resolve("app.json");
			if (Files.isRegularFile(appJson)) {
				try (Reader r = Files.newBufferedReader(appJson, StandardCharsets.UTF_8)) {
					JsonElement rootEl = JsonParser.parseReader(r);
					if (rootEl != null && rootEl.isJsonObject()) {
						JsonObject obj = rootEl.getAsJsonObject();
						JsonElement folderEl = obj.get("attachmentFolderPath");
						if (folderEl != null && folderEl.isJsonPrimitive()) {
							String rel = folderEl.getAsString().trim();
							if (!rel.isEmpty() && !rel.equals("./") && !rel.equals(".")) {
								if (rel.startsWith("./")) {
									rel = rel.substring(2);
								}
								Path canonicalCur = FileUtils.canonicalize(cur);
								Path candidate = cur.resolve(rel).normalize();
								Path canonicalCandidate = FileUtils.canonicalize(candidate);
								if (canonicalCandidate.startsWith(canonicalCur) && Files.isDirectory(canonicalCandidate)) {
									return canonicalCandidate;
								}
							}
						}
					}
				} catch (Exception e) {
					Notes.LOGGER.debug("Failed reading {}: {}", appJson, e.getMessage());
				}
				// Even if attachmentFolderPath is unset, attachments may sit at the Obsidian vault root
				return cur.equals(vault) ? null : FileUtils.canonicalize(cur);
			}
			cur = cur.getParent();
		}
		return null;
	}

	private static Path resolveUserPath(String raw) {
		String expanded = raw.trim();
		if (expanded.startsWith("~/") || expanded.equals("~")) {
			String home = System.getProperty("user.home");
			if (home != null && !home.isEmpty()) {
				expanded = home + expanded.substring(1);
			}
		}
		try {
			return Path.of(expanded).toAbsolutePath().normalize();
		} catch (InvalidPathException e) {
			return null;
		}
	}

	public static boolean isVault() {
		return getVaultRoot() != null;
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
