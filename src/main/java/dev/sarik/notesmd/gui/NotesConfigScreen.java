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
import dev.sarik.notesmd.util.StoragePaths;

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

	private static final int GREEN = 0xFF7EE787;
	private static final int YELLOW = 0xFFF2CC60;
	private static final int RED = 0xFFFF7B72;

	private static final int TOP_BAR_Y = 10;
	private static final int TOP_BAR_H = 20;
	private static final int RAIL_X = 12;
	private static final int RAIL_Y = 38;
	private static final int RAIL_W = 124;
	private static final int PANE_X = 144;
	private static final int PANE_Y = 38;
	private static final int RAIL_BG = 0x7A000000;
	private static final int PANE_BG = 0x85000000;
	private static final int BORDER_SUBTLE = 0x2EFFFFFF;
	private static final int BORDER_HOVER = 0x66FFFFFF;
	private static final int ACTIVE_BG = 0x22FFFFFF;
	private static final int HOVER_BG = 0x12FFFFFF;

	private static final List<String> FRONTMATTER_VALUES = List.of("hidden", "collapsed", "expanded");
	private static final List<String> PINNED_POSITIONS = List.of("top_left", "top_right", "center_left", "center_right", "bottom_left", "bottom_right");
	private static final double[] PERCENT_STEPS = IntStream.rangeClosed(2, 20).mapToDouble(i -> i * 5 / 100.0).toArray();
	// A pinned note is never wider than 95% of the screen
	private static final double[] WIDTH_PERCENT_STEPS = IntStream.rangeClosed(2, 19).mapToDouble(i -> i * 5 / 100.0).toArray();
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
	private GlassTabButton[] tabButtons;
	private SettingsList list;
	private EditBox vaultField;
	private EditBox subfolderField;
	private Component error;
	private int titlePillRight;
	private int topButtonsLeft;

	private FolderCheck vaultCheck;
	private List<String> vaultSubfolders = List.of();
	private Component subfolderText;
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
		titlePillRight = RAIL_X + font.width(title) + 16;

		tabButtons = new GlassTabButton[Tab.values().length];
		for (Tab each : Tab.values()) {
			tabButtons[each.ordinal()] = addRenderableWidget(
					new GlassTabButton(RAIL_X, RAIL_Y + 4 + each.ordinal() * 22, RAIL_W, 22, each.title, button -> openTab(each)));
		}

		Component resetLabel = Component.translatable("notes_md.config.resetPage");
		Component cancelLabel = Component.translatable("notes_md.cancel");
		Component saveLabel = Component.translatable("notes_md.save");
		int saveW = Math.max(46, font.width(saveLabel) + 16);
		int cancelW = Math.max(54, font.width(cancelLabel) + 16);
		int resetW = Math.max(72, font.width(resetLabel) + 16);
		int gap = 6;
		int rightEdge = width - RAIL_X;
		int saveX = rightEdge - saveW;
		int cancelX = saveX - gap - cancelW;
		int resetX = cancelX - gap - resetW;
		topButtonsLeft = resetX;

		addRenderableWidget(new GlassBarButton(resetX, TOP_BAR_Y, resetW, TOP_BAR_H, resetLabel, button -> resetPage()));
		addRenderableWidget(new GlassBarButton(cancelX, TOP_BAR_Y, cancelW, TOP_BAR_H, cancelLabel, button -> onClose()));
		addRenderableWidget(new GlassBarButton(saveX, TOP_BAR_Y, saveW, TOP_BAR_H, saveLabel, button -> save()));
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
		list = new SettingsList(minecraft, PANE_X, PANE_Y, width - 156, height - 50);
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
		Component subfolderLabel = label("vaultSubfolder");
		subfolderField = textBox(subfolderLabel, list.wideControlWidth(), 256, draft.vaultSubfolder, text -> {
			draft.vaultSubfolder = text.trim();
			ticksUntilCheck = CHECK_DELAY_TICKS;
		});
		list.addWide(subfolderLabel, () -> subfolderText, subfolderField);
		Component pickFolderLabel = label("vaultSubfolder.pick");
		list.add(pickFolderLabel, description("vaultSubfolder.pick"), new SettingButton(
				list.controlWidth(),
				pickFolderLabel,
				() -> draft.vaultSubfolder.isEmpty()
						? text("vaultSubfolder.wholeVault")
						: Component.literal(shortenedSubfolder(draft.vaultSubfolder, list.controlWidth() - 10)),
				() -> isVaultUsable() && !vaultSubfolders.isEmpty(),
				this::cycleSubfolder));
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
		addSlider("pinnedWidthScale", WIDTH_PERCENT_STEPS, draft.pinnedWidthScale, NotesConfigScreen::percent, () -> true, scale -> draft.pinnedWidthScale = scale);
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

	private String shortenedSubfolder(String name, int maxWidth) {
		if (font.width(name) <= maxWidth) {
			return name;
		}
		return font.plainSubstrByWidth(name, Math.max(8, maxWidth - font.width("..."))) + "...";
	}

	private static String normalizeSubfolderText(String text) {
		if (text == null) {
			return "";
		}
		return text.trim().replace('\\', '/').replaceAll("^/+|/+$", "");
	}

	private void setVaultPath(String path) {
		draft.vaultSubfolder = "";
		if (subfolderField != null) {
			subfolderField.setValue("");
		}
		vaultField.setValue(path);
		checkFolders();
		refreshRows();
	}

	private void cycleSubfolder() {
		if (vaultSubfolders.isEmpty()) {
			return;
		}
		String current = normalizeSubfolderText(draft.vaultSubfolder);
		int idx = vaultSubfolders.indexOf(current);
		String next;
		if (current.isEmpty()) {
			next = vaultSubfolders.getFirst();
		} else if (idx >= 0 && idx + 1 < vaultSubfolders.size()) {
			next = vaultSubfolders.get(idx + 1);
		} else {
			next = "";
		}
		draft.vaultSubfolder = next;
		if (subfolderField != null) {
			subfolderField.setValue(next);
		}
		checkFolders();
		refreshRows();
	}

	private Path effectiveVaultRoot() {
		if (!isVaultUsable()) {
			return null;
		}
		Path base = vaultCheck.folder();
		if (draft.vaultSubfolder.isEmpty()) {
			return base;
		}
		Path sub = Obsidian.folderInside(base, draft.vaultSubfolder);
		return sub != null && Files.isDirectory(sub) ? StoragePaths.canonicalize(sub) : null;
	}

	/** Looks at the entered folders and prepares the texts about them. */
	private void checkFolders() {
		ticksUntilCheck = 0;
		vaultCheck = Obsidian.check(draft.vaultPath);
		Path baseRoot = isVaultUsable() ? vaultCheck.folder() : null;
		vaultSubfolders = baseRoot != null ? Obsidian.listSubfolders(baseRoot, 64) : List.of();
		Path effectiveRoot = effectiveVaultRoot();

		if (baseRoot != null && !draft.vaultSubfolder.isEmpty() && effectiveRoot == null) {
			subfolderText = text("vaultSubfolder.missing").withColor(RED);
		} else {
			subfolderText = text("vaultSubfolder.description");
		}

		if (effectiveRoot == null) {
			newNotesText = text("newNoteFolder.noVault");
		} else if (!draft.newNoteFolder.isEmpty()) {
			newNotesText = Obsidian.folderInside(effectiveRoot, draft.newNoteFolder) != null
					? text("newNoteFolder.description") : text("newNoteFolder.invalid").withColor(RED);
		} else {
			Path folder = effectiveRoot.relativize(Obsidian.newNoteFolder(effectiveRoot, "", null));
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
		Path effectiveRoot = effectiveVaultRoot();
		if (effectiveRoot == null) {
			return text("vaultSubfolder.missing").withColor(RED);
		}
		if (!effectiveRoot.equals(NoteScope.vaultRoot())) {
			return text("vault.unsaved").withColor(YELLOW);
		}
		MutableComponent count = text("vault.count", NoteIndex.INSTANCE.noteCount(effectiveRoot));
		boolean insideVault = vaultCheck.kind() == FolderKind.INSIDE_VAULT || !draft.vaultSubfolder.isEmpty();
		return insideVault ? count.append(" ").append(text("vault.inside.description")) : count;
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
				draft.vaultSubfolder = defaults.vaultSubfolder;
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
		// Likewise a folder inside it that has been moved away since it was chosen
		boolean subfolderChanged = !draft.vaultSubfolder.equals(saved.vaultSubfolder) || !draft.vaultPath.equals(saved.vaultPath);
		if (subfolderChanged && isVaultUsable() && !draft.vaultSubfolder.isEmpty()) {
			Path sub = Obsidian.folderInside(vaultCheck.folder(), draft.vaultSubfolder);
			if (sub == null || !Files.isDirectory(sub)) {
				showError(Tab.OBSIDIAN, "error.vaultSubfolder");
				return;
			}
		}
		Path effectiveRoot = effectiveVaultRoot();
		if (effectiveRoot != null && !draft.newNoteFolder.isEmpty() && Obsidian.folderInside(effectiveRoot, draft.newNoteFolder) == null) {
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
		// Floating top title pill
		int titleW = titlePillRight - RAIL_X;
		guiGraphics.fill(RAIL_X, TOP_BAR_Y, titlePillRight, TOP_BAR_Y + TOP_BAR_H, RAIL_BG);
		guiGraphics.outline(RAIL_X, TOP_BAR_Y, titleW, TOP_BAR_H, BORDER_SUBTLE);
		guiGraphics.text(font, title, RAIL_X + 8, TOP_BAR_Y + 6, 0xFFFFFFFF, true);

		// Floating left category rail background
		int railH = Tab.values().length * 22 + 8;
		guiGraphics.fill(RAIL_X, RAIL_Y, RAIL_X + RAIL_W, RAIL_Y + railH, RAIL_BG);
		guiGraphics.outline(RAIL_X, RAIL_Y, RAIL_W, railH, BORDER_SUBTLE);

		super.extractRenderState(guiGraphics, mouseX, mouseY, partialTicks);

		if (error != null) {
			int availW = topButtonsLeft - titlePillRight - 12;
			if (availW >= font.width(error) + 12) {
				int ex = titlePillRight + (topButtonsLeft - titlePillRight) / 2;
				int ew = font.width(error) + 12;
				guiGraphics.fill(ex - ew / 2, TOP_BAR_Y, ex + ew / 2, TOP_BAR_Y + TOP_BAR_H, PANE_BG);
				guiGraphics.outline(ex - ew / 2, TOP_BAR_Y, ew, TOP_BAR_H, RED);
				guiGraphics.centeredText(font, error, ex, TOP_BAR_Y + 6, RED);
			} else {
				int ex = PANE_X + (width - 156) / 2;
				int ew = Math.min(width - 156, font.width(error) + 12);
				guiGraphics.fill(ex - ew / 2, 10, ex + ew / 2, 30, PANE_BG);
				guiGraphics.outline(ex - ew / 2, 10, ew, 20, RED);
				guiGraphics.centeredText(font, error, ex, 16, RED);
			}
		}
	}

	private static final class GlassBarButton extends FlatButton {
		GlassBarButton(int x, int y, int width, int height, Component label, OnPress onPress) {
			super(x, y, width, height, label, onPress);
		}

		@Override
		public void extractContents(GuiGraphicsExtractor gui, int mouseX, int mouseY, float partialTicks) {
			if (!visible) {
				return;
			}
			int bg = active ? RAIL_BG : 0x55000000;
			int border = active && isHoveredOrFocused() ? BORDER_HOVER : BORDER_SUBTLE;
			int textColor = active ? 0xFFFFFFFF : 0xFF7D8590;
			gui.fill(getX(), getY(), getRight(), getBottom(), bg);
			gui.outline(getX(), getY(), getWidth(), getHeight(), border);
			gui.centeredText(net.minecraft.client.Minecraft.getInstance().font, getMessage(),
					getX() + getWidth() / 2, getY() + (getHeight() - 8) / 2, textColor);
		}
	}

	private static final class GlassTabButton extends FlatButton {
		private boolean activeTab;

		GlassTabButton(int x, int y, int width, int height, Component label, OnPress onPress) {
			super(x, y, width, height, label, onPress);
		}

		@Override
		public void setHighlighted(boolean highlighted) {
			this.activeTab = highlighted;
			super.setHighlighted(highlighted);
		}

		@Override
		public void extractContents(GuiGraphicsExtractor gui, int mouseX, int mouseY, float partialTicks) {
			if (!visible) {
				return;
			}
			if (activeTab) {
				gui.fill(getX() + 1, getY(), getRight() - 1, getBottom(), ACTIVE_BG);
				gui.fill(getX(), getY(), getX() + 2, getBottom(), 0xFFFFFFFF);
			} else if (isHoveredOrFocused()) {
				gui.fill(getX() + 1, getY(), getRight() - 1, getBottom(), HOVER_BG);
			}
			int textColor = activeTab || isHoveredOrFocused() ? 0xFFFFFFFF : 0xFFC8CDD6;
			gui.text(net.minecraft.client.Minecraft.getInstance().font, getMessage(),
					getX() + 9, getY() + (getHeight() - 8) / 2, textColor, true);
		}
	}

}
