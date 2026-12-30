package dev.sarik.notesmd.gui;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DateTimeException;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleFunction;
import java.util.function.Supplier;
import java.util.stream.IntStream;

import dev.sarik.notesmd.NotesMd;
import dev.sarik.notesmd.config.NotesConfig;
import dev.sarik.notesmd.note.NoteIndex;
import dev.sarik.notesmd.note.Obsidian;
import dev.sarik.notesmd.note.Obsidian.FolderCheck;
import dev.sarik.notesmd.note.Obsidian.FolderKind;
import dev.sarik.notesmd.note.NoteScope;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/** The settings page. Nothing changes until Save is pressed. */
public class NotesConfigScreen extends Screen {

	private enum Tab {
		GENERAL("general"), OBSIDIAN("vault"), READING("markdown"), PINNED("hud");

		private final Component title;

		Tab(String key) {
			title = Component.translatable("notes_md.config.section." + key);
		}
	}

	private static final int GREEN = 0xffa5d6a7;
	private static final int YELLOW = 0xffffe082;
	private static final int RED = 0xffff7070;

	private static final List<String> FRONTMATTER_VALUES = List.of("hidden", "collapsed", "expanded");
	private static final List<String> PINNED_POSITIONS = List.of("top_left", "top_right", "center_left", "center_right", "bottom_left", "bottom_right");
	private static final double[] PERCENT_STEPS = IntStream.rangeClosed(2, 20).mapToDouble(i -> i * 5 / 100.0).toArray();
	private static final double[] IMAGE_SIZE_STEPS = { 64, 96, 128, 192, 256, 384, 512, 768, 1024, 1536, 2048 };
	private static final double[] IMAGE_MEMORY_STEPS = { 4, 8, 16, 32, 64, 128, 256, 512 };

	// Reading folders on every key press could stutter, so wait until typing pauses
	private static final int CHECK_DELAY_TICKS = 6;
	private static final int VAULT_POLL_TICKS = 40;

	private final Screen parent;
	private final NotesConfig.Data saved = NotesConfig.Data.fromCurrent();
	private final NotesConfig.Data draft = NotesConfig.Data.fromCurrent();
	private final List<Obsidian.Vault> vaults = Obsidian.findVaults();

	private Tab tab = Tab.GENERAL;
	private FlatButton[] tabButtons;
	private SettingsList list;
	private EditBox vaultField;
	private Component error;

	private FolderCheck vaultCheck;
	private Component newNotesText;
	private Component attachmentsText;
	private int ticksUntilCheck;
	private int ticksUntilPoll;
	private String vaultStatus = "";

	public NotesConfigScreen(Screen parent) {
		super(Component.translatable("notes_md.config.title"));
		this.parent = parent;
	}

	@Override
	public void init() {
		checkFolders();
		tabButtons = new FlatButton[Tab.values().length];
		for (Tab each : Tab.values()) {
			tabButtons[each.ordinal()] = addRenderableWidget(new FlatButton(10, 40 + each.ordinal() * 24, 110, 20, each.title, button -> openTab(each)));
		}
		addRenderableWidget(new FlatButton(10, height - 78, 110, 20, Component.translatable("notes_md.config.resetPage"), button -> resetPage()));
		addRenderableWidget(new FlatButton(10, height - 54, 110, 20, Component.translatable("notes_md.save"), button -> save()));
		addRenderableWidget(new FlatButton(10, height - 30, 110, 20, Component.translatable("notes_md.cancel"), button -> onClose()));
		buildList();
	}

	private void openTab(Tab newTab) {
		tab = newTab;
		buildList();
	}

	private void buildList() {
		if (list != null) {
			removeWidget(list);
		}
		for (Tab each : Tab.values()) {
			tabButtons[each.ordinal()].setHighlighted(each == tab);
		}
		list = new SettingsList(minecraft, 130, 40, width - 140, height - 50);
		switch (tab) {
			case GENERAL -> buildGeneral();
			case OBSIDIAN -> buildObsidian();
			case READING -> buildReading();
			case PINNED -> buildPinned();
		}
		addRenderableWidget(list);
		refreshRows();
		if (tab == Tab.OBSIDIAN) {
			vaultStatus = currentVaultStatus();
		}
	}

	/** Brings the buttons, sliders and explanations in line with the draft. */
	private void refreshRows() {
		for (SettingsList.Row row : list.children()) {
			if (row.control() instanceof SettingButton button) {
				button.refresh();
			} else if (row.control() instanceof SettingSlider slider) {
				slider.refresh();
			}
		}
		list.refresh();
	}

	private String currentVaultStatus() {
		return vaultTitle().getString() + "\n" + vaultDescription().getString();
	}

	// Pages

	private void buildGeneral() {
		addToggle("useInGameViewer", () -> draft.useInGameViewer, on -> draft.useInGameViewer = on);
		addToggle("useInGameEditor", () -> draft.useInGameEditor, on -> draft.useInGameEditor = on);
		addToggle("watchFiles", () -> draft.watchFiles, on -> draft.watchFiles = on);
		addButton("newNoteExtension", () -> Component.literal("." + draft.newNoteExtension),
				() -> draft.newNoteExtension = "md".equals(draft.newNoteExtension) ? "txt" : "md");

		Component label = label("dateFormat");
		EditBox field = textBox(label, list.controlWidth(), 128, draft.dateFormat, text -> draft.dateFormat = text.trim());
		list.add(label, () -> {
			String example = formatNow(draft.dateFormat);
			return example != null ? text("dateFormat.example", example) : text("dateFormat.invalid").withColor(RED);
		}, field);
	}

	private void buildObsidian() {
		list.addText(this::vaultTitle, this::vaultDescription);

		list.addHeading(text("vaults"));
		if (vaults.isEmpty()) {
			list.addText(() -> text(vaultCheck.vault() != null ? "vaults.noOthers" : "vaults.none"),
					() -> text(vaultCheck.vault() != null ? "vaults.noOthers.description" : "vaults.none.description"));
		}
		for (Obsidian.Vault vault : vaults) {
			Component name = Component.literal(vault.name());
			BooleanSupplier unused = () -> !vault.path().equals(vaultCheck.folder());
			Component folder = Component.literal(shortened(Obsidian.displayPath(vault.path()), list.textWidth()));
			list.add(name, () -> folder, new SettingButton(list.controlWidth(), name,
					() -> text(unused.getAsBoolean() ? "vaults.use" : "vaults.inUse"), unused, () -> setVaultPath(vault.path().toString())));
		}

		Component pathLabel = label("vaultPath");
		vaultField = textBox(pathLabel, list.wideControlWidth(), 512, draft.vaultPath, text -> {
			draft.vaultPath = text.trim();
			ticksUntilCheck = CHECK_DELAY_TICKS;
		});
		list.addWide(pathLabel, description("vaultPath"), vaultField);
		Component disconnectLabel = label("disconnect");
		list.add(disconnectLabel, description("disconnect"), new SettingButton(list.controlWidth(), disconnectLabel,
				() -> text("disconnect.button"), () -> !draft.vaultPath.isEmpty(), () -> setVaultPath("")));

		list.addHeading(text("insideVault"));
		Component newNotesLabel = label("newNoteFolder");
		list.addWide(newNotesLabel, () -> newNotesText, textBox(newNotesLabel, list.wideControlWidth(), 256, draft.newNoteFolder, text -> {
			draft.newNoteFolder = text.trim();
			ticksUntilCheck = CHECK_DELAY_TICKS;
		}));
		Component attachmentsLabel = label("attachmentsPath");
		list.addWide(attachmentsLabel, () -> attachmentsText, textBox(attachmentsLabel, list.wideControlWidth(), 512, draft.attachmentsPath, text -> {
			draft.attachmentsPath = text.trim();
			ticksUntilCheck = CHECK_DELAY_TICKS;
		}));

		list.addHeading(text("help"));
		for (String topic : List.of("sameFiles", "links", "renaming", "deleting")) {
			list.addText(() -> text("help." + topic), description("help." + topic));
		}
	}

	private void buildReading() {
		BooleanSupplier markdown = () -> draft.renderMarkdown;
		BooleanSupplier images = () -> draft.renderMarkdown && draft.renderImages;
		addToggle("renderMarkdown", markdown, on -> draft.renderMarkdown = on);
		addButton("frontmatterDisplay", () -> text("frontmatter." + draft.frontmatterDisplay), markdown,
				() -> draft.frontmatterDisplay = next(FRONTMATTER_VALUES, draft.frontmatterDisplay));
		addToggle("renderMermaid", () -> draft.renderMermaid, markdown, on -> draft.renderMermaid = on);
		addToggle("renderImages", () -> draft.renderImages, markdown, on -> draft.renderImages = on);
		addSlider("maxImageSize", IMAGE_SIZE_STEPS, draft.maxImageSize, size -> text("pixels", (int) size), images, size -> draft.maxImageSize = (int) size);
		addSlider("imageCacheMB", IMAGE_MEMORY_STEPS, draft.imageCacheMB, size -> text("megabytes", (int) size), images, size -> draft.imageCacheMB = (int) size);
	}

	private void buildPinned() {
		addButton("pinnedNotePosition", () -> text(isPinnedNoteMoved() ? "position.custom" : "position." + draft.pinnedNotePosition), () -> {
			draft.pinnedNotePosition = isPinnedNoteMoved() ? PINNED_POSITIONS.getFirst() : next(PINNED_POSITIONS, draft.pinnedNotePosition);
			draft.pinnedNoteX = -1.0;
			draft.pinnedNoteY = -1.0;
		});
		addSlider("pinnedWidthScale", PERCENT_STEPS, draft.pinnedWidthScale, NotesConfigScreen::percent, () -> true, scale -> draft.pinnedWidthScale = scale);
		addSlider("pinnedHeightScale", PERCENT_STEPS, draft.pinnedHeightScale, NotesConfigScreen::percent, () -> true, scale -> draft.pinnedHeightScale = scale);
		addToggle("markdownInPinnedNote", () -> draft.markdownInPinnedNote, () -> draft.renderMarkdown, on -> draft.markdownInPinnedNote = on);
		BooleanSupplier markdown = () -> draft.renderMarkdown && draft.markdownInPinnedNote;
		addToggle("mermaidInPinnedNote", () -> draft.mermaidInPinnedNote, () -> markdown.getAsBoolean() && draft.renderMermaid, on -> draft.mermaidInPinnedNote = on);
		addToggle("imagesInPinnedNote", () -> draft.imagesInPinnedNote, () -> markdown.getAsBoolean() && draft.renderImages, on -> draft.imagesInPinnedNote = on);
	}

	private boolean isPinnedNoteMoved() {
		return draft.pinnedNoteX >= 0 || draft.pinnedNoteY >= 0;
	}

	// Rows

	private void addToggle(String key, BooleanSupplier value, Consumer<Boolean> set) {
		addToggle(key, value, () -> true, set);
	}

	private void addToggle(String key, BooleanSupplier value, BooleanSupplier enabled, Consumer<Boolean> set) {
		addButton(key, () -> value.getAsBoolean() ? Component.translatable("notes_md.on").withColor(GREEN) : Component.translatable("notes_md.off"),
				enabled, () -> set.accept(!value.getAsBoolean()));
	}

	private void addButton(String key, Supplier<Component> value, Runnable onPress) {
		addButton(key, value, () -> true, onPress);
	}

	private void addButton(String key, Supplier<Component> value, BooleanSupplier enabled, Runnable onPress) {
		Component label = label(key);
		list.add(label, description(key), new SettingButton(list.controlWidth(), label, value, enabled, () -> {
			onPress.run();
			refreshRows();
		}));
	}

	private void addSlider(String key, double[] steps, double value, DoubleFunction<Component> format, BooleanSupplier enabled, DoubleConsumer set) {
		Component label = label(key);
		list.add(label, description(key), new SettingSlider(list.controlWidth(), label, steps, value, format, enabled, changed -> {
			set.accept(changed);
			refreshRows();
		}));
	}

	private EditBox textBox(Component label, int boxWidth, int maxLength, String value, Consumer<String> onChange) {
		// Needs its real width before setValue(), or it scrolls the text out of view
		EditBox box = new EditBox(font, 0, 0, boxWidth, 20, label);
		box.setMaxLength(maxLength);
		box.setValue(value);
		box.setResponder(text -> {
			error = null;
			onChange.accept(text);
			refreshRows();
		});
		return box;
	}

	private static MutableComponent label(String key) {
		return text(key);
	}

	private static Supplier<Component> description(String key) {
		Component description = text(key + ".description");
		return () -> description;
	}

	private static MutableComponent text(String key, Object... args) {
		return Component.translatable("notes_md.config." + key, args);
	}

	private static Component percent(double value) {
		return Component.literal(Math.round(value * 100) + "%");
	}

	private static String next(List<String> values, String current) {
		return values.get((values.indexOf(current) + 1) % values.size());
	}

	// Obsidian

	/** Leaves out the first folders of a path that does not fit on one line. */
	private String shortened(String path, int maxWidth) {
		String text = path;
		int start = 0;
		while (font.width(text) > maxWidth) {
			start = path.indexOf(File.separatorChar, start + 1);
			if (start < 0) {
				return text;
			}
			text = "..." + path.substring(start);
		}
		return text;
	}

	private void setVaultPath(String path) {
		vaultField.setValue(path);
		checkFolders();
		refreshRows();
	}

	/** Looks at the entered folders and prepares the texts about them. */
	private void checkFolders() {
		ticksUntilCheck = 0;
		vaultCheck = Obsidian.check(draft.vaultPath);
		Path root = isVaultUsable() ? vaultCheck.folder() : null;

		if (root == null) {
			newNotesText = text("newNoteFolder.noVault");
		} else if (!draft.newNoteFolder.isEmpty()) {
			newNotesText = Obsidian.folderInside(root, draft.newNoteFolder) != null
					? text("newNoteFolder.description") : text("newNoteFolder.invalid").withColor(RED);
		} else {
			Path folder = root.relativize(Obsidian.newNoteFolder(root, "", null));
			newNotesText = folder.toString().isEmpty() ? text("newNoteFolder.top") : text("newNoteFolder.auto", folder.toString());
		}

		if (!draft.attachmentsPath.isEmpty()) {
			attachmentsText = isFolder(draft.attachmentsPath)
					? text("attachmentsPath.description") : text("attachmentsPath.invalid").withColor(RED);
		} else {
			Path vault = vaultCheck.vault();
			Path folder = vault != null ? Obsidian.attachmentsFolder(vault) : null;
			attachmentsText = folder != null ? text("attachmentsPath.auto", vault.relativize(folder).toString()) : text("attachmentsPath.anywhere");
		}
	}

	private boolean isVaultUsable() {
		return switch (vaultCheck.kind()) {
			case PLAIN, VAULT, INSIDE_VAULT -> true;
			case NONE, MISSING, TOO_BIG -> false;
		};
	}

	private static boolean isFolder(String typed) {
		Path path = Obsidian.resolvePath(typed);
		return path != null && Files.isDirectory(path);
	}

	private Component vaultTitle() {
		return switch (vaultCheck.kind()) {
			case NONE -> text("vault.none");
			case MISSING -> text("vault.missing").withColor(RED);
			case TOO_BIG -> text("vault.tooBig").withColor(RED);
			case PLAIN -> text("vault.plain", Obsidian.name(vaultCheck.folder())).withColor(GREEN);
			case VAULT -> text("vault.vault", Obsidian.name(vaultCheck.folder())).withColor(GREEN);
			case INSIDE_VAULT -> text("vault.inside", Obsidian.name(vaultCheck.folder()), Obsidian.name(vaultCheck.vault())).withColor(GREEN);
		};
	}

	private Component vaultDescription() {
		if (!isVaultUsable()) {
			return switch (vaultCheck.kind()) {
				case MISSING -> text("vault.missing.description");
				case TOO_BIG -> text("vault.tooBig.description");
				default -> text("vault.none.description");
			};
		}
		if (!vaultCheck.folder().equals(NoteScope.vaultRoot())) {
			return text("vault.unsaved").withColor(YELLOW);
		}
		MutableComponent count = text("vault.count", NoteIndex.INSTANCE.noteCount(vaultCheck.folder()));
		return vaultCheck.kind() == FolderKind.INSIDE_VAULT ? count.append(" ").append(text("vault.inside.description")) : count;
	}

	// Saving and leaving

	private void resetPage() {
		NotesConfig.Data defaults = new NotesConfig.Data();
		switch (tab) {
			case GENERAL -> {
				draft.useInGameViewer = defaults.useInGameViewer;
				draft.useInGameEditor = defaults.useInGameEditor;
				draft.watchFiles = defaults.watchFiles;
				draft.newNoteExtension = defaults.newNoteExtension;
				draft.dateFormat = defaults.dateFormat;
			}
			case OBSIDIAN -> {
				draft.vaultPath = defaults.vaultPath;
				draft.newNoteFolder = defaults.newNoteFolder;
				draft.attachmentsPath = defaults.attachmentsPath;
			}
			case READING -> {
				draft.renderMarkdown = defaults.renderMarkdown;
				draft.frontmatterDisplay = defaults.frontmatterDisplay;
				draft.renderMermaid = defaults.renderMermaid;
				draft.renderImages = defaults.renderImages;
				draft.maxImageSize = defaults.maxImageSize;
				draft.imageCacheMB = defaults.imageCacheMB;
			}
			case PINNED -> {
				draft.pinnedNotePosition = defaults.pinnedNotePosition;
				draft.pinnedNoteX = defaults.pinnedNoteX;
				draft.pinnedNoteY = defaults.pinnedNoteY;
				draft.pinnedWidthScale = defaults.pinnedWidthScale;
				draft.pinnedHeightScale = defaults.pinnedHeightScale;
				draft.markdownInPinnedNote = defaults.markdownInPinnedNote;
				draft.mermaidInPinnedNote = defaults.mermaidInPinnedNote;
				draft.imagesInPinnedNote = defaults.imagesInPinnedNote;
			}
		}
		error = null;
		checkFolders();
		buildList();
	}

	private void save() {
		checkFolders();
		if (formatNow(draft.dateFormat) == null) {
			showError(Tab.GENERAL, "error.dateFormat");
			return;
		}
		// A folder that was already set may be on a drive that is not connected right now
		if (!draft.vaultPath.equals(saved.vaultPath) && !isVaultUsable() && vaultCheck.kind() != FolderKind.NONE) {
			showError(Tab.OBSIDIAN, "error.vaultPath");
			return;
		}
		if (isVaultUsable() && !draft.newNoteFolder.isEmpty() && Obsidian.folderInside(vaultCheck.folder(), draft.newNoteFolder) == null) {
			showError(Tab.OBSIDIAN, "error.newNoteFolder");
			return;
		}
		if (!draft.attachmentsPath.equals(saved.attachmentsPath) && !draft.attachmentsPath.isEmpty() && !isFolder(draft.attachmentsPath)) {
			showError(Tab.OBSIDIAN, "error.attachmentsPath");
			return;
		}

		NotesConfig.replaceWith(draft);
		NotesMd.applyConfigChange();
		minecraft.gui.setScreen(parent);
	}

	private void showError(Tab where, String key) {
		error = text(key);
		if (tab != where) {
			openTab(where);
		}
	}

	private static String formatNow(String pattern) {
		if (pattern.isEmpty()) {
			return null;
		}
		try {
			return DateTimeFormatter.ofPattern(pattern).format(ZonedDateTime.now());
		} catch (IllegalArgumentException | DateTimeException e) {
			return null;
		}
	}

	@Override
	public void onClose() {
		if (draft.sameAs(saved)) {
			minecraft.gui.setScreen(parent);
			return;
		}
		minecraft.gui.setScreen(new ConfirmDialogScreen(this, title, Component.translatable("notes_md.confirmDiscard"),
				() -> minecraft.gui.setScreen(parent)));
	}

	@Override
	public void tick() {
		if (ticksUntilCheck > 0 && --ticksUntilCheck == 0) {
			checkFolders();
			refreshRows();
		}
		// The note count can change underneath this page
		if (tab == Tab.OBSIDIAN && ++ticksUntilPoll >= VAULT_POLL_TICKS) {
			ticksUntilPoll = 0;
			String status = currentVaultStatus();
			if (!status.equals(vaultStatus)) {
				vaultStatus = status;
				refreshRows();
			}
		}
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor guiGraphics, int mouseX, int mouseY, float partialTicks) {
		super.extractRenderState(guiGraphics, mouseX, mouseY, partialTicks);
		int center = 130 + (width - 140) / 2;
		guiGraphics.centeredText(font, title, center, 15, 0xffffffff);
		if (error != null) {
			guiGraphics.centeredText(font, error, center, 28, RED);
		}
	}

}
