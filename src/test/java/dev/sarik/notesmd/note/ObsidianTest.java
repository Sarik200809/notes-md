package dev.sarik.notesmd.note;

import static org.junit.jupiter.api.Assertions.*;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.sarik.notesmd.note.Obsidian.FolderKind;
import dev.sarik.notesmd.note.Obsidian.LinkTarget;
import dev.sarik.notesmd.note.Obsidian.Vault;

class ObsidianTest {

	@TempDir
	Path temp;
	private Path tmp;

	@BeforeEach
	void useRealPath() throws Exception {
		tmp = temp.toRealPath();
	}

	private Path vault(String name, String appJson) throws Exception {
		Path vault = Files.createDirectories(tmp.resolve(name));
		Files.createDirectories(vault.resolve(".obsidian"));
		if (appJson != null) {
			Files.writeString(vault.resolve(".obsidian/app.json"), appJson);
		}
		return vault;
	}

	private static String json(Path path) {
		return path.toString().replace("\\", "\\\\");
	}

	// Finding vaults

	@Test
	void listsExistingVaultsMostRecentFirst() throws Exception {
		Path old = vault("Old", null);
		Path recent = vault("Recent", null);
		Path open = vault("Open now", null);
		Path config = Files.createDirectories(tmp.resolve("config"));
		Files.writeString(config.resolve("obsidian.json"), """
				{"vaults": {
				  "a": {"path": "%s", "ts": 100},
				  "b": {"path": "%s", "ts": 200},
				  "c": {"path": "%s", "ts": 50, "open": true},
				  "gone": {"path": "%s", "ts": 300},
				  "odd": 7, "empty": {}
				}, "cli": true}
				""".formatted(json(old), json(recent), json(open), json(tmp.resolve("deleted"))));

		List<Vault> vaults = Obsidian.findVaults(List.of(tmp.resolve("nowhere"), config, config));
		assertEquals(List.of("Open now", "Recent", "Old"), vaults.stream().map(Vault::name).toList());
		assertEquals(open, vaults.getFirst().path());
	}

	@Test
	void unreadableVaultListMeansNoVaults() throws Exception {
		for (String text : List.of("", "not json {", "[]", "{\"vaults\": []}", "{\"vaults\": {\"a\": {\"path\": 5, \"ts\": \"x\"}}}")) {
			Files.writeString(tmp.resolve("obsidian.json"), text);
			assertEquals(List.of(), Obsidian.findVaults(List.of(tmp)), text);
		}
	}

	@Test
	void looksWhereEachSystemKeepsTheList() {
		List<Path> folders = Obsidian.configFolders(Map.of("APPDATA", tmp.resolve("roaming").toString()), tmp.resolve("home"));
		assertTrue(folders.contains(tmp.resolve("roaming/obsidian")), "Windows");
		assertTrue(folders.contains(tmp.resolve("home/.config/obsidian")), "Linux");
		assertTrue(folders.contains(tmp.resolve("home/.var/app/md.obsidian.Obsidian/config/obsidian")), "Flatpak");
		assertTrue(folders.contains(tmp.resolve("home/Library/Application Support/obsidian")), "macOS");
	}

	// Checking a folder

	@Test
	void tellsWhatKindOfFolderItIs() throws Exception {
		Path vault = vault("Vault", null);
		Path inside = Files.createDirectories(vault.resolve("Games/Minecraft"));
		Path plain = Files.createDirectories(tmp.resolve("Plain"));

		assertEquals(FolderKind.NONE, Obsidian.check(" ").kind());
		assertEquals(FolderKind.MISSING, Obsidian.check(tmp.resolve("nope").toString()).kind());
		assertEquals(FolderKind.MISSING, Obsidian.check("bad\0path").kind());
		assertEquals(FolderKind.VAULT, Obsidian.check(vault.toString()).kind());
		assertEquals(FolderKind.VAULT, Obsidian.check(" \"" + vault + "\" ").kind(), "quotes from Copy as path");
		assertEquals(FolderKind.INSIDE_VAULT, Obsidian.check(inside.toString()).kind());
		assertEquals(vault, Obsidian.check(inside.toString()).vault());
		assertEquals(FolderKind.PLAIN, Obsidian.check(plain.toString()).kind());
	}

	@Test
	void refusesTheWholeDriveOrHomeFolder() throws Exception {
		assertEquals(FolderKind.TOO_BIG, Obsidian.check(tmp.getRoot().toString()).kind());
		String home = System.getProperty("user.home");
		try {
			System.setProperty("user.home", tmp.toString());
			assertEquals(FolderKind.TOO_BIG, Obsidian.check("~").kind());
			Files.createDirectories(tmp.resolve("notes"));
			assertEquals(FolderKind.PLAIN, Obsidian.check("~/notes").kind());
			Files.createDirectories(tmp.resolve(".obsidian"));
			assertEquals(FolderKind.VAULT, Obsidian.check("~").kind(), "unless it really is a vault");
		} finally {
			System.setProperty("user.home", home);
		}
	}

	/** Windows users paste "~\Vault" from Explorer-style text; it must mean the same as "~/Vault". */
	@Test
	void resolvesWindowsStyleHomeFolderPaths() {
		String home = System.getProperty("user.home");
		try {
			System.setProperty("user.home", tmp.toString());
			assertEquals(tmp.resolve("Vault").normalize(), Obsidian.resolvePath("~\\Vault"));
			assertEquals(tmp.resolve("Vault").normalize(), Obsidian.resolvePath("~/Vault"));
		} finally {
			System.setProperty("user.home", home);
		}
	}

	// The vault's own settings

	@Test
	void newNotesFollowObsidiansSetting() throws Exception {
		Path current = Files.createDirectories(tmp.resolve("V/Farms"));
		Path vault = vault("V", null);
		assertEquals(vault, Obsidian.newNoteFolder(vault, "", current), "Obsidian's default is the top folder");

		vault("V", "{\"newFileLocation\": \"current\"}");
		assertEquals(current, Obsidian.newNoteFolder(vault, "", current));
		assertEquals(vault, Obsidian.newNoteFolder(vault, "", null));

		vault("V", "{\"newFileLocation\": \"folder\", \"newFileFolderPath\": \"0. Inbox/New\"}");
		assertEquals(vault.resolve("0. Inbox/New"), Obsidian.newNoteFolder(vault, "", current));
		assertEquals(vault.resolve("Minecraft"), Obsidian.newNoteFolder(vault, "/Minecraft/", current), "this mod's own setting wins");
		assertEquals(current, Obsidian.newNoteFolder(current, "", null), "a folder the game does not show is not used");

		vault("V", "broken {");
		assertEquals(vault, Obsidian.newNoteFolder(vault, "", current));
	}

	@Test
	void listSubfoldersSortsCaseInsensitivelySkipsHiddenAndHandlesMissingDirs() throws Exception {
		Path vault = vault("SubList", null);
		Files.createDirectories(vault.resolve(".trash"));
		Files.createDirectories(vault.resolve(".hidden"));
		Files.createDirectories(vault.resolve("zeta"));
		Files.createDirectories(vault.resolve("Alpha"));
		Files.createDirectories(vault.resolve("middle"));
		Files.writeString(vault.resolve("note.md"), "not a directory");

		assertEquals(List.of("Alpha", "middle", "zeta"), Obsidian.listSubfolders(vault, 10));
		assertEquals(List.of("Alpha", "middle"), Obsidian.listSubfolders(vault, 2));
		assertEquals(List.of(), Obsidian.listSubfolders(vault.resolve("does-not-exist"), 10));
		assertEquals(List.of(), Obsidian.listSubfolders(null, 10));
	}

	@Test
	void newNotesNeverLeaveTheVault() throws Exception {
		Path vault = vault("V", "{\"newFileLocation\": \"folder\", \"newFileFolderPath\": \"../outside\"}");
		assertEquals(vault, Obsidian.newNoteFolder(vault, "", null));
		for (String folder : List.of("../outside", "a/../../outside", ".obsidian", "a/.hidden", "bad\0name")) {
			assertNull(Obsidian.folderInside(vault, folder), folder);
			assertEquals(vault, Obsidian.newNoteFolder(vault, folder, null), folder);
		}
	}

	@Test
	void findsTheAttachmentsFolder() throws Exception {
		Path vault = vault("V", "{\"attachmentFolderPath\": \"5.Attachments\"}");
		assertNull(Obsidian.attachmentsFolder(vault), "not created yet");
		Path folder = Files.createDirectories(vault.resolve("5.Attachments"));
		assertEquals(folder, Obsidian.attachmentsFolder(vault));

		Files.createDirectories(vault.resolve("images"));
		for (String notFixed : List.of("/", "./", "./images", "../V/images")) {
			vault("V", "{\"attachmentFolderPath\": \"" + notFixed + "\"}");
			assertNull(Obsidian.attachmentsFolder(vault), notFixed);
		}
	}

	// Links to notes that do not exist yet

	@Test
	void missingLinksAreCreatedWhereObsidianWouldCreateThem() throws Exception {
		Path vault = vault("V", null);
		Path current = Files.createDirectories(vault.resolve("Farms"));
		Path newNotes = vault.resolve("Inbox");

		assertEquals(new LinkTarget(newNotes, "Iron v1.2"), Obsidian.linkTarget("Iron v1.2", vault, current, newNotes));
		assertEquals(new LinkTarget(newNotes, "Iron"), Obsidian.linkTarget("Iron.md", vault, current, newNotes));
		assertEquals(new LinkTarget(vault.resolve("Mobs/Hostile"), "Creeper"), Obsidian.linkTarget("Mobs/Hostile/Creeper", vault, current, newNotes));
		assertEquals(new LinkTarget(current, "Wheat"), Obsidian.linkTarget("./Wheat", vault, current, newNotes));
		assertEquals(new LinkTarget(vault, "Home"), Obsidian.linkTarget("../Home", vault, current, newNotes));
		assertEquals(new LinkTarget(newNotes, "Secret"), Obsidian.linkTarget("../../../Secret", vault, current, newNotes), "never outside the vault");
	}

	// Opening and deleting

	@Test
	void opensNotesByTheirFullPath() {
		Path note = tmp.resolve("My Vault/50% + caf\u00e9 & #1.md");
		URI uri = Obsidian.openUri(note);
		assertEquals("obsidian", uri.getScheme());
		assertEquals("open", uri.getHost());
		String query = uri.getRawQuery();
		assertTrue(query.startsWith("path=") && !query.contains(" ") && !query.contains("+") && !query.contains("&") && uri.getRawFragment() == null, query);
		assertEquals("path=" + note, uri.getQuery());
	}

	@Test
	void deletedNotesGoToTheVaultsTrash() throws Exception {
		Path vault = vault("V", null);
		for (int i = 1; i <= 3; i++) {
			Path note = Files.writeString(vault.resolve("Plan.md"), "version " + i);
			Obsidian.moveToTrash(vault, note);
			assertFalse(Files.exists(note));
		}
		assertEquals("version 1", Files.readString(vault.resolve(".trash/Plan.md")));
		assertEquals("version 2", Files.readString(vault.resolve(".trash/Plan 2.md")));
		assertEquals("version 3", Files.readString(vault.resolve(".trash/Plan 3.md")));
	}

	@Test
	void deletesForGoodOnlyIfObsidianDoesToo() throws Exception {
		assertTrue(Obsidian.keepsDeletedNotes(vault("A", null)));
		assertTrue(Obsidian.keepsDeletedNotes(vault("B", "{\"trashOption\": \"system\"}")));
		assertTrue(Obsidian.keepsDeletedNotes(vault("C", "{\"trashOption\": \"local\"}")));
		assertTrue(Obsidian.keepsDeletedNotes(vault("D", "{\"trashOption\": null}")));
		assertFalse(Obsidian.keepsDeletedNotes(vault("E", "{\"trashOption\": \"none\"}")));
		assertFalse(Obsidian.keepsDeletedNotes(null), "not a vault");
	}

}
