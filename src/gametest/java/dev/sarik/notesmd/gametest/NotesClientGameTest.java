package dev.sarik.notesmd.gametest;

import static dev.sarik.notesmd.gametest.GameTestHelper.check;
import static dev.sarik.notesmd.gametest.GameTestHelper.checkEquals;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;

import dev.sarik.notesmd.NotesMd;
import dev.sarik.notesmd.config.NotesConfig;
import dev.sarik.notesmd.gui.FolderDialogScreen;
import dev.sarik.notesmd.gui.MarkdownEditor;
import dev.sarik.notesmd.gui.NoteEditScreen;
import dev.sarik.notesmd.gui.NoteListScreen;
import dev.sarik.notesmd.gui.NoteViewScreen;
import dev.sarik.notesmd.gui.NotesConfigScreen;
import dev.sarik.notesmd.note.Note;
import dev.sarik.notesmd.note.NoteIndex;
import dev.sarik.notesmd.note.NoteScope;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;

/** In-game tests. Run with {@code ./gradlew runClientGameTest}. */
public class NotesClientGameTest implements FabricClientGameTest {

	/** Buttons of the confirmation dialog, as the English translation words them (notes_md.confirm, notes_md.cancel). */
	private static final String YES = "Confirm";
	private static final String NO = "Cancel";

	private ClientGameTestContext context;
	private GameTestHelper t;

	@Override
	public void runTest(ClientGameTestContext context) {
		this.context = context;
		this.t = new GameTestHelper(context);

		try (TestSingleplayerContext world = context.worldBuilder().create()) {
			world.getConnection().waitForChunksRender();

			t.run("create-note", this::createNote);
			t.run("browse-and-render", this::browseAndRender);
			t.run("pinned-hud", this::pinnedHud);
			t.run("settings-screen", this::settingsScreen);
			t.run("settings-are-saved", this::settingsAreSaved);
			t.run("settings-ask-before-discarding", this::settingsAskBeforeDiscarding);

			t.run("connect-a-vault", this::connectAVault);
			t.run("bad-vault-folder-is-refused", this::badVaultFolderIsRefused);
			t.run("missing-vault-is-reported", this::missingVaultIsReported);
			t.run("new-notes-go-to-obsidians-folder", this::newNotesGoToObsidiansFolder);
			t.run("missing-link-creates-note-in-its-folder", this::missingLinkCreatesNoteInItsFolder);
			t.run("deleted-note-goes-to-vault-trash", this::deletedNoteGoesToVaultTrash);
			t.run("plain-folder-has-no-obsidian-button", this::plainFolderHasNoObsidianButton);

			t.run("reload-keeps-note-with-dot-in-title", this::reloadKeepsNoteWithDotInTitle);
			t.run("change-on-disk-is-noticed-after-retitling", this::changeOnDiskIsNoticedAfterRetitling);
			t.run("non-utf8-note-is-readable-and-kept", this::nonUtf8NoteIsReadableAndKept);
			t.run("global-toggle-keeps-subfolder", this::globalToggleKeepsSubfolder);
			t.run("same-name-md-and-txt", this::sameNameMdAndTxt);
			t.run("long-title-is-not-cut-off", this::longTitleIsNotCutOff);
			t.run("failed-save-keeps-editor-open", this::failedSaveKeepsEditorOpen);
			t.run("escape-asks-before-discarding", this::escapeAsksBeforeDiscarding);
			t.run("pinned-note-keeps-typed-text-when-file-changes", this::pinnedNoteKeepsTypedTextWhenFileChanges);
			t.run("cancel-asks-before-discarding", this::cancelAsksBeforeDiscarding);
			t.run("escape-without-edits-just-closes", this::escapeWithoutEditsJustCloses);
			t.run("resize-keeps-inserted-text", this::resizeKeepsInsertedText);
			t.run("create-folder-in-workspace", this::createFolderInWorkspace);
		}

		t.finish();
	}

	private Note openEditor(Path file) {
		Note note = context.computeOnClient(mc -> Note.fromPath(file));
		t.open(() -> new NoteEditScreen(null, note));
		focusEditor();
		return note;
	}

	/** The Workspace's "+ New" button; older builds called it just "New". */
	private void clickNew() {
		if (t.buttonLabel("+ New") != null) {
			t.click("+ New");
		} else {
			t.click("New");
		}
	}

	/** Gives the keyboard to the Live Preview Editor's text area, not the title box. */
	private void focusEditor() {
		context.runOnClient(mc -> {
			Screen screen = mc.gui.screen();
			check(screen instanceof NoteEditScreen, "the editor should be open, got " + screen);
			for (GuiEventListener child : screen.children()) {
				if (child instanceof MarkdownEditor editor) {
					screen.setFocused(editor);
					return;
				}
			}
			check(false, "the editor screen has no MarkdownEditor widget");
		});
	}

	private String body(Note note) {
		return context.computeOnClient(mc -> note.getRawText());
	}

	private String editorBody() {
		return context.computeOnClient(mc -> {
			Screen screen = mc.gui.screen();
			for (GuiEventListener child : screen.children()) {
				if (child instanceof MarkdownEditor editor) {
					return editor.getValue();
				}
			}
			return null;
		});
	}

	private String editorTitle() {
		return context.computeOnClient(mc -> {
			Screen screen = mc.gui.screen();
			for (GuiEventListener child : screen.children()) {
				if (child instanceof dev.sarik.notesmd.gui.NoteTitleBox titleBox) {
					return titleBox.getValue();
				}
			}
			return null;
		});
	}

	private String scopeButtonLabel() {
		return context.computeOnClient(mc -> NoteScope.isVaultActive()) ? "Obsidian" : "Global";
	}

	private void ensureGlobalScope() {
		String label = scopeButtonLabel();
		String current = t.buttonLabel(label);
		if (current != null && current.endsWith("Off")) {
			t.click(label);
		}
	}

	// Everyday use

	private void createNote() throws IOException {
		t.open(() -> new NoteListScreen(null));
		clickNew();
		ensureGlobalScope();
		t.clickTitleField();
		t.type(" one");
		focusEditor();
		t.type("hello from the game");
		t.screenshot("editor-new-note");
		t.click("Save");
		// Saving a note started from the list returns to the Workspace, with the new note shown in its reader
		check(t.screen() instanceof NoteListScreen || t.screen() instanceof NoteViewScreen,
				"saving should return to the note list or open the viewer, got " + t.screen());
		if (t.screen() instanceof NoteListScreen) {
			String shown = context.computeOnClient(mc -> mc.gui.screen() instanceof NoteListScreen list && list.getSelectedNote() != null
					? list.getSelectedNote().getTitle() : null);
			checkEquals("New Note one", shown, "note selected in the list after saving");
		}
		checkEquals(List.of("New Note one.md"), t.vaultFiles(), "files");
		checkEquals("hello from the game", t.read("New Note one.md"), "saved text");
	}

	private void browseAndRender() throws IOException {
		t.write("Base plan.md", """
				# Base plan

				Some **bold**, *italic*, ==highlighted== and `inline code`, a #tag and a [[Farm|link to the farm]].

				- [x] Dig the storage room
				- [ ] Build the iron farm
				- [ ] Light up the caves

				> [!warning] Creepers
				> Keep the doors closed.

				| Item | Count |
				| --- | ---: |
				| Iron | 128 |
				| Redstone | 64 |
				""");
		Path diagrams = t.write("Diagrams.md", """
				# Diagrams

				```mermaid
				flowchart LR
				  Mine --> Smelt --> Build
				  Smelt --> Trade
				```

				Inline math: $a^2 + b^2 = c^2$
				""");
		t.write("Farms/Farm.md", "# Farm\n\nWheat and carrots.\n");

		t.open(() -> new NoteListScreen(null));
		t.screenshot("note-list");
		t.checkButtonLayout();
		check(t.buttonLabel("+ New") != null, "the Workspace should have a + New button");

		Note plan = context.computeOnClient(mc -> Note.fromPath(t.vault.resolve("Base plan.md")));
		t.open(() -> new NoteViewScreen(null, plan));
		t.screenshot("viewer-markdown");
		check(context.computeOnClient(mc -> plan.toggleTaskLine(5, ' ')), "ticking a task should work");
		check(t.read("Base plan.md").contains("- [x] Build the iron farm"), "ticked task should be saved");

		t.open(() -> new NoteViewScreen(null, Note.fromPath(diagrams)));
		t.screenshot("viewer-mermaid");

		openEditor(diagrams);
		t.screenshot("editor");
		t.click("Source");
		t.screenshot("editor-source");
		t.click("Source");
	}

	private void pinnedHud() throws IOException {
		Path file = t.write("Shopping.md", "# Shopping\n\n- [ ] Iron\n- [x] Wood\n- [ ] Coal\n");
		context.runOnClient(mc -> {
			NotesMd.pinnedNote = Note.fromPath(file);
			mc.gui.setScreen(null);
		});
		t.screenshot("pinned-hud");
		t.write("Shopping.md", "# Shopping\n\nall done\n");
		t.waitUntil("the pinned note to pick up the change on disk", mc -> NotesMd.pinnedNote != null && NotesMd.pinnedNote.getRawText().contains("all done"));
	}

	private void settingsScreen() {
		t.open(() -> new NotesConfigScreen(null));
		t.checkButtonLayout();
		t.screenshot("settings-general");
		t.click("Obsidian");
		t.screenshot("settings-obsidian");
		t.click("Reading");
		t.screenshot("settings-reading");
		t.click("Pinned Note");
		t.screenshot("settings-pinned");
	}

	private void settingsAreSaved() throws IOException {
		t.open(() -> new NotesConfigScreen(null));
		t.clickSetting("Edit notes in the game");
		t.typeSetting("Date format", "yyyy");
		t.click("Reading");
		t.clickSetting("Properties");
		// The middle of eleven steps
		t.clickSetting("Image quality");
		t.click("Pinned Note");
		t.clickSetting("Position");
		check(NotesConfig.useInGameEditor, "nothing may change before Save");
		t.click("Save");
		check(t.screen() == null, "Save should close the page, got " + t.screen());
		check(!NotesConfig.useInGameEditor, "Edit notes in the game should be off");
		checkEquals("yyyy", NotesConfig.dateFormat, "date format");
		checkEquals("expanded", NotesConfig.frontmatterDisplay, "properties");
		checkEquals(384, NotesConfig.maxImageSize, "image quality");
		checkEquals("bottom_left", NotesConfig.pinnedNotePosition, "position");
		check(Files.readString(NotesConfig.getFilePath()).contains("\"maxImageSize\": 384"), "settings should be in the file");

		t.open(() -> new NotesConfigScreen(null));
		t.click("Reset Page");
		t.click("Save");
		check(NotesConfig.useInGameEditor, "Reset Page should reset this page");
		checkEquals(384, NotesConfig.maxImageSize, "Reset Page should leave the other pages alone");
	}

	private void settingsAskBeforeDiscarding() {
		t.open(() -> new NotesConfigScreen(null));
		t.clickSetting("Live updates");
		t.press(InputConstants.KEY_ESCAPE);
		check(t.screen() != null, "Esc threw the changes away without asking");
		t.click(NO);
		check(t.screen() instanceof NotesConfigScreen, "going back should return to the settings, got " + t.screen());
		t.click("Cancel");
		t.click(YES);
		check(t.screen() == null, "confirming should close the page, got " + t.screen());
		check(NotesConfig.watchFiles, "discarded change was kept");

		t.open(() -> new NotesConfigScreen(null));
		t.press(InputConstants.KEY_ESCAPE);
		check(t.screen() == null, "Esc should close an unchanged page, got " + t.screen());
	}

	private void createFolderInWorkspace() throws IOException {
		t.open(() -> new NoteListScreen(null));
		t.checkButtonLayout();
		t.click("New folder");
		check(t.screen() instanceof FolderDialogScreen, "the folder dialog should open, got " + t.screen());
		t.type("Farms");
		t.screenshot("new-folder-dialog");
		t.click("Create");
		check(t.screen() instanceof NoteListScreen, "Create should return to the note list, got " + t.screen());
		check(Files.isDirectory(t.vault.resolve("Farms")), "the folder should be on disk");
		t.screenshot("empty-folder-in-list");
		clickNew();
		t.clickTitleField();
		t.type(" in farm");
		focusEditor();
		t.type("wheat");
		t.screenshot("editor-in-folder");
		t.click("Save");
		checkEquals(List.of("Farms/New Note in farm.md"), t.vaultFiles(), "files");
	}

	// Obsidian

	private void makeVault(String appJson) throws IOException {
		t.write(".obsidian/app.json", appJson);
	}

	private void useVaultPath(String path) {
		context.runOnClient(mc -> {
			NotesConfig.vaultPath = path;
			NotesConfig.bumpRevision();
			NotesMd.applyConfigChange();
		});
	}

	/** The whole way a player takes: the vault is found, one click connects it, its notes show up. */
	private void connectAVault() throws IOException {
		t.write("home/My Vault/.obsidian/app.json", "{\"newFileLocation\": \"folder\", \"newFileFolderPath\": \"Inbox\", \"attachmentFolderPath\": \"Files\"}");
		t.write("home/My Vault/Files/readme.txt", "keeps the folder");
		t.write("home/My Vault/Games/Base plan.md", "walls first");
		Path vault = t.vault.resolve("home/My Vault");
		t.write("home/.config/obsidian/obsidian.json", "{\"vaults\": {\"a\": {\"path\": \"" + vault.toString().replace("\\", "\\\\") + "\", \"ts\": 1, \"open\": true}}}");
		useVaultPath("");

		String home = System.getProperty("user.home");
		System.setProperty("user.home", t.vault.resolve("home").toString());
		try {
			t.open(() -> new NoteListScreen(null));
			t.click("Settings");
			t.click("Obsidian");
			check(t.hasSetting("No vault connected"), "status before connecting");
			checkEquals("~" + File.separator + "My Vault", t.settingText("My Vault"), "folder of the found vault");
			t.screenshot("obsidian-1-found");
			t.clickSetting("My Vault");
			check(t.hasSetting("Vault: My Vault"), "status after choosing the vault");
			checkEquals("Empty: the folder set in Obsidian (Inbox).", t.settingText("Folder for new notes"), "new notes");
			checkEquals("Empty: the folder set in Obsidian (Files).", t.settingText("Folder for images"), "images");
			t.click("Save");
		} finally {
			System.setProperty("user.home", home);
		}
		check(t.screen() instanceof NoteListScreen, "Save should go back to the note list, got " + t.screen());
		t.screenshot("obsidian-2-connected");
		checkEquals(vault.toRealPath(), context.computeOnClient(mc -> NoteScope.vaultRoot()), "connected vault");
		List<String> titles = context.computeOnClient(mc -> Note.listCurrentNotes().stream().map(n -> n.getRelativeFolder() + n.getTitle()).toList());
		check(titles.contains("Games/Base plan"), "the vault's notes should be listed, got " + titles);

		t.click("Settings");
		t.click("Obsidian");
		checkEquals("Connected. Notes found: 2.", t.settingText("Vault: My Vault"), "status once connected");
		check(t.hasSetting("No other vaults found"), "a connected vault should not be followed by \"No vaults found\"");
		t.screenshot("obsidian-3-status");
		t.clickSetting("Folder for new notes");
		t.screenshot("obsidian-4-folders");
		t.clickSetting("Stop using this folder");
		t.click("Save");
		check(context.computeOnClient(mc -> NoteScope.vaultRoot()) == null, "Disconnect should stop using the vault");
		checkEquals("walls first", t.read("home/My Vault/Games/Base plan.md"), "note after disconnecting");
	}

	private void badVaultFolderIsRefused() {
		String before = NotesConfig.vaultPath;
		t.open(() -> new NotesConfigScreen(null));
		t.click("Obsidian");
		t.typeSetting("Folder", "/no/such/folder");
		check(t.hasSetting("Folder not found"), "the page should say that the folder does not exist");
		t.click("General");
		t.click("Save");
		check(t.screen() instanceof NotesConfigScreen, "a folder that does not exist must not be saved");
		check(t.hasSetting("Folder not found"), "the page with the mistake should open");
		t.screenshot("settings-bad-folder");
		checkEquals(before, NotesConfig.vaultPath, "saved folder");
	}

	/** Without this, notes would quietly go somewhere else while the drive with the vault is not connected. */
	private void missingVaultIsReported() {
		useVaultPath(t.vault.resolve("unplugged").toString());
		check(context.computeOnClient(mc -> NoteScope.isVaultMissing()), "vault should count as missing");
		t.open(() -> new NoteListScreen(null));
		t.screenshot("vault-missing");
		t.click("Settings");
		t.clickSetting("Live updates");
		t.click("Save");
		check(t.screen() instanceof NoteListScreen, "other settings can still be saved, got " + t.screen());
	}

	private void newNotesGoToObsidiansFolder() throws IOException {
		makeVault("{\"newFileLocation\": \"folder\", \"newFileFolderPath\": \"Inbox\"}");
		t.open(() -> new NoteListScreen(null));
		clickNew();
		ensureGlobalScope();
		t.clickTitleField();
		t.type(" v1.2");
		t.screenshot("editor-new-note-in-vault");
		t.click("Save");
		check(t.vaultFiles().contains("Inbox/New Note v1.2.md"), "files: " + t.vaultFiles());
		check(t.buttonLabel("Obsidian") != null, "a note in a vault should have an Obsidian button");
		t.checkButtonLayout();
		t.screenshot("viewer-in-vault");
	}

	private void missingLinkCreatesNoteInItsFolder() throws IOException {
		makeVault("{}");
		Path file = t.write("Home.md", "[[Mobs/Creeper v2.0]]");
		Note link = context.computeOnClient(mc -> Note.forMissingLink("Mobs/Creeper v2.0", Note.fromPath(file)));
		t.open(() -> NoteEditScreen.forUnsavedNote(null, link));
		t.click("Save");
		check(t.vaultFiles().contains("Mobs/Creeper v2.0.md"), "files: " + t.vaultFiles());
		check(context.computeOnClient(mc -> NoteIndex.INSTANCE.resolveNote("Mobs/Creeper v2.0")) != null, "the link should lead to the new note");
	}

	private void deletedNoteGoesToVaultTrash() throws IOException {
		makeVault("{}");
		Path file = t.write("Farms/Old plan.md", "maybe later");
		t.open(() -> new NoteViewScreen(null, Note.fromPath(file)));
		t.click("Delete");
		t.screenshot("delete-in-vault");
		t.click(YES);
		checkEquals("maybe later", t.read(".trash/Old plan.md"), "note in the trash folder");
		check(!Files.exists(file), "the note should be gone from its folder");
	}

	private void plainFolderHasNoObsidianButton() throws IOException {
		Path file = t.write("Plain.md", "text");
		t.open(() -> new NoteViewScreen(null, Note.fromPath(file)));
		check(t.buttonLabel("Obsidian") == null, "Obsidian cannot open notes outside its vaults");
		t.click("Delete");
		t.click(YES);
		checkEquals(List.of(), t.vaultFiles(), "files after deleting");
	}

	// Regression tests: each of these lost or hid something the player wrote

	private void reloadKeepsNoteWithDotInTitle() throws IOException {
		Path file = t.write("v1.2 plan.md", "first version");
		Note note = openEditor(file);
		t.write("v1.2 plan.md", "second version, longer");
		t.waitForButton("Reload");
		t.screenshot("changed-on-disk-banner");
		t.click("Reload");
		checkEquals("second version, longer", body(note), "text after Reload");
		t.click("Save");
		checkEquals(List.of("v1.2 plan.md"), t.vaultFiles(), "files after Save");
		checkEquals("second version, longer", t.read("v1.2 plan.md"), "file after Save");
	}

	private void changeOnDiskIsNoticedAfterRetitling() throws IOException {
		Path file = t.write("Old title.md", "original");
		Note note = openEditor(file);
		// Let the watcher report the file this test just created
		context.waitTicks(40);
		check(t.buttonLabel("Reload") == null, "a note that was just opened has not changed on disk");
		t.clickTitleField();
		t.type(" two");
		checkEquals("Old title two", editorTitle(), "title");
		t.write("Old title.md", "changed by another program");
		t.waitForButton("Reload");
		t.click("Reload");
		t.click("Save");
		checkEquals(List.of("Old title.md"), t.vaultFiles(), "files after Reload and Save");
		checkEquals("changed by another program", t.read("Old title.md"), "file after Reload and Save");
	}

	private void nonUtf8NoteIsReadableAndKept() throws IOException {
		Path file = t.writeBytes("Cafe.txt", "Caf\u00e9 costs \u00a35".getBytes(StandardCharsets.ISO_8859_1));
		Note note = openEditor(file);
		checkEquals("Caf\u00e9 costs \u00a35", body(note), "text of a Latin-1 note");
		t.click("Save");
		checkEquals("Caf\u00e9 costs \u00a35", context.computeOnClient(mc -> Note.fromPath(file).getRawText()), "text after Save");
	}

	private void globalToggleKeepsSubfolder() throws IOException {
		Path file = t.write("Farms/Wheat.md", "seeds");
		openEditor(file);
		String scopeLabel = scopeButtonLabel();
		checkEquals(scopeLabel + ": On", t.buttonLabel(scopeLabel), "scope button");
		t.click(scopeLabel);
		checkEquals(scopeLabel + ": Off", t.buttonLabel(scopeLabel), "scope button");
		t.click(scopeLabel);
		t.click("Save");
		checkEquals(List.of("Farms/Wheat.md"), t.vaultFiles(), "files after switching Global off and on");
	}

	private void sameNameMdAndTxt() throws IOException {
		Path file = t.write("Twin.md", "markdown twin");
		t.write("Twin.txt", "text twin");
		openEditor(file);
		t.click(scopeButtonLabel());
		t.click(scopeButtonLabel());
		t.click("Save");
		checkEquals(List.of("Twin.md", "Twin.txt"), t.vaultFiles(), "files after Save");
	}

	private void longTitleIsNotCutOff() throws IOException {
		String title = "Everything I still have to build before winter";
		openEditor(t.write(title + ".md", "list"));
		t.clickTitleField();
		t.type("!");
		t.click("Save");
		checkEquals(List.of(title + "!.md"), t.vaultFiles(), "files after adding one character to the title");
	}

	private void failedSaveKeepsEditorOpen() throws IOException {
		// A file where the folder should be makes every write fail, on any system and for any user
		Path blocker = t.write("blocker.txt", "not a folder");
		File impossibleDir = blocker.resolve("sub").toFile();
		Note note = context.computeOnClient(mc -> new Note("Lost", "", NoteScope.GLOBAL, impossibleDir, "md"));
		t.open(() -> NoteEditScreen.forUnsavedNote(null, note));
		focusEditor();
		t.type("precious text");
		t.click("Save");
		t.screenshot("save-failed");
		check(t.screen() instanceof NoteEditScreen, "editor should stay open when saving fails, got " + t.screen());
		checkEquals("precious text", editorBody(), "text after a failed save");
	}

	private void escapeAsksBeforeDiscarding() throws IOException {
		Path file = t.write("Draft.md", "draft");
		Note note = openEditor(file);
		t.type("more ");
		String edited = editorBody();
		check(!"draft".equals(edited), "typing should change the draft");
		t.press(InputConstants.KEY_ESCAPE);
		check(t.screen() != null, "Esc threw the edits away without asking");
		t.screenshot("discard-confirmation");
		t.click(NO);
		check(t.screen() instanceof NoteEditScreen, "going back should return to the editor, got " + t.screen());
		checkEquals(edited, editorBody(), "text after answering No");
		t.press(InputConstants.KEY_ESCAPE);
		t.click(YES);
		check(t.screen() == null, "confirming should close the editor, got " + t.screen());
		checkEquals("draft", body(note), "text after answering Yes");
		checkEquals("draft", t.read("Draft.md"), "file after answering Yes");
	}

	private void pinnedNoteKeepsTypedTextWhenFileChanges() throws IOException {
		Path file = t.write("Pinned.md", "pinned");
		Note note = openEditor(file);
		context.runOnClient(mc -> NotesMd.pinnedNote = note);
		t.type("typed ");
		String edited = editorBody();
		t.press(InputConstants.KEY_ESCAPE);
		t.write("Pinned.md", "changed by another program");
		context.waitTicks(40);
		t.click(NO);
		checkEquals(edited, editorBody(), "text after the file changed");
		t.waitForButton("Reload");
	}

	private void cancelAsksBeforeDiscarding() throws IOException {
		Path file = t.write("Draft.md", "draft");
		openEditor(file);
		t.type("more ");
		t.click("Cancel");
		check(t.screen() != null, "Cancel threw the edits away without asking");
		t.click(YES);
		check(t.screen() == null, "confirming should close the editor, got " + t.screen());
		checkEquals("draft", t.read("Draft.md"), "file after answering Yes");
	}

	private void escapeWithoutEditsJustCloses() throws IOException {
		openEditor(t.write("Tabs.md", "a\tb\r\nc"));
		t.press(InputConstants.KEY_ESCAPE);
		check(t.screen() == null, "Esc should close an unchanged note, got " + t.screen());
		checkEquals("a\tb\r\nc", t.read("Tabs.md"), "file");
	}

	private void resizeKeepsInsertedText() throws IOException {
		openEditor(t.write("Where.md", ""));
		t.click("+ Coords");
		context.runOnClient(mc -> mc.gui.screen().resize(mc.gui.screen().width, mc.gui.screen().height));
		context.waitTicks(2);
		check(editorBody().matches("-?\\d+, -?\\d+, -?\\d+"), "coordinates should survive a window resize, got <" + editorBody() + ">");
	}

}
