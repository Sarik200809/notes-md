package com.chaosthedude.notes.gui;

import java.time.DateTimeException;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

import com.chaosthedude.notes.Notes;
import com.chaosthedude.notes.config.NotesConfig;
import com.chaosthedude.notes.note.Note;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public class NotesConfigScreen extends Screen {

	private static final int ROW_HEIGHT = 24;
	private static final int CONTENT_PADDING = 6;
	private static final String[] FRONTMATTER_VALUES = { "hidden", "collapsed", "expanded" };
	private static final String[] PINNED_POSITIONS = { "top_left", "top_right", "center_left", "center_right",
			"bottom_left", "bottom_right" };

	private final Screen parent;

	// Draft values: only copied into NotesConfig when the user clicks Save.
	private String draftDateFormat;
	private boolean draftUseInGameEditor;
	private boolean draftUseInGameViewer;
	private String draftNewNoteExtension;
	private boolean draftWrapNote;
	private boolean draftWatchFiles;
	private String draftVaultPath;
	private String draftAttachmentsPath;
	private boolean draftRenderMarkdown;
	private boolean draftMarkdownInPinnedNote;
	private String draftFrontmatterDisplay;
	private boolean draftRenderImages;
	private boolean draftImagesInPinnedNote;
	private String draftMaxImageSize;
	private String draftImageCacheMB;
	private boolean draftRenderMermaid;
	private boolean draftMermaidInPinnedNote;
	private String draftPinnedNotePosition;
	private String draftPinnedWidthScale;
	private String draftPinnedHeightScale;
	private String draftPinnedNoteX;
	private String draftPinnedNoteY;

	private final List<Row> rows = new ArrayList<>();
	private final List<AbstractWidget> fixedWidgets = new ArrayList<>();
	private int scrollOffset;
	private int maxScroll;
	private Component errorMessage;

	private int panelX;
	private int panelWidth;
	private int labelX;
	private int labelWidth;
	private int controlX;
	private int controlWidth;
	private int contentTop;
	private int contentBottom;
	private int bottomBarY;
	private int errorY;

	private EditBox dateFormatField;
	private EditBox vaultPathField;
	private EditBox attachmentsPathField;
	private EditBox maxImageSizeField;
	private EditBox imageCacheMBField;
	private EditBox pinnedWidthScaleField;
	private EditBox pinnedHeightScaleField;
	private EditBox pinnedNoteXField;
	private EditBox pinnedNoteYField;

	private NotesButton useInGameEditorButton;
	private NotesButton useInGameViewerButton;
	private NotesButton newNoteExtensionButton;
	private NotesButton wrapNoteButton;
	private NotesButton watchFilesButton;
	private NotesButton renderMarkdownButton;
	private NotesButton markdownInPinnedNoteButton;
	private NotesButton frontmatterDisplayButton;
	private NotesButton renderImagesButton;
	private NotesButton imagesInPinnedNoteButton;
	private NotesButton renderMermaidButton;
	private NotesButton mermaidInPinnedNoteButton;
	private NotesButton pinnedNotePositionButton;

	public NotesConfigScreen(Screen parent) {
		super(Component.translatable("notes.config.title"));
		this.parent = parent;
		loadDraftsFromConfig();
	}

	private void loadDraftsFromConfig() {
		draftDateFormat = NotesConfig.dateFormat;
		draftUseInGameEditor = NotesConfig.useInGameEditor;
		draftUseInGameViewer = NotesConfig.useInGameViewer;
		draftNewNoteExtension = NotesConfig.newNoteExtension;
		draftWrapNote = NotesConfig.wrapNote;
		draftWatchFiles = NotesConfig.watchFiles;
		draftVaultPath = NotesConfig.vaultPath;
		draftAttachmentsPath = NotesConfig.attachmentsPath;
		draftRenderMarkdown = NotesConfig.renderMarkdown;
		draftMarkdownInPinnedNote = NotesConfig.markdownInPinnedNote;
		draftFrontmatterDisplay = NotesConfig.frontmatterDisplay;
		draftRenderImages = NotesConfig.renderImages;
		draftImagesInPinnedNote = NotesConfig.imagesInPinnedNote;
		draftMaxImageSize = String.valueOf(NotesConfig.maxImageSize);
		draftImageCacheMB = String.valueOf(NotesConfig.imageCacheMB);
		draftRenderMermaid = NotesConfig.renderMermaid;
		draftMermaidInPinnedNote = NotesConfig.mermaidInPinnedNote;
		draftPinnedNotePosition = NotesConfig.pinnedNotePosition;
		draftPinnedWidthScale = String.valueOf(NotesConfig.pinnedWidthScale);
		draftPinnedHeightScale = String.valueOf(NotesConfig.pinnedHeightScale);
		draftPinnedNoteX = String.valueOf(NotesConfig.pinnedNoteX);
		draftPinnedNoteY = String.valueOf(NotesConfig.pinnedNoteY);
	}

	@Override
	public void init() {
		clearWidgets();
		rows.clear();
		fixedWidgets.clear();
		computeGeometry();
		buildRows();
		buildFixedButtons();
		updateLayout();
	}

	@Override
	protected void repositionElements() {
		rebuildWidgets();
	}

	private void computeGeometry() {
		panelWidth = Math.min(520, Math.max(120, width - 20));
		panelX = (width - panelWidth) / 2;
		labelX = panelX + 10;
		controlWidth = Math.min(200, Math.max(80, panelWidth / 2 - 10));
		controlX = panelX + panelWidth - 10 - controlWidth;
		labelWidth = Math.max(30, controlX - labelX - 8);
		contentTop = 32;
		bottomBarY = height - 28;
		errorY = bottomBarY - 14;
		contentBottom = Math.max(contentTop + ROW_HEIGHT, height - 48);
	}

	private void buildRows() {
		addSection("notes.config.section.general");

		dateFormatField = addTextField(Component.translatable("notes.config.dateFormat"), 128);
		dateFormatField.setValue(draftDateFormat);
		dateFormatField.setResponder(value -> draftDateFormat = value);
		addWidgetRow("notes.config.dateFormat", dateFormatField);

		useInGameEditorButton = addRowButton("notes.config.useInGameEditor", toggleMessage(draftUseInGameEditor), button -> {
			draftUseInGameEditor = !draftUseInGameEditor;
			button.setMessage(toggleMessage(draftUseInGameEditor));
		});

		useInGameViewerButton = addRowButton("notes.config.useInGameViewer", toggleMessage(draftUseInGameViewer), button -> {
			draftUseInGameViewer = !draftUseInGameViewer;
			button.setMessage(toggleMessage(draftUseInGameViewer));
		});

		newNoteExtensionButton = addRowButton("notes.config.newNoteExtension", Component.literal(draftNewNoteExtension), button -> {
			draftNewNoteExtension = "md".equals(draftNewNoteExtension) ? "txt" : "md";
			button.setMessage(Component.literal(draftNewNoteExtension));
		});

		wrapNoteButton = addRowButton("notes.config.wrapNote", toggleMessage(draftWrapNote), button -> {
			draftWrapNote = !draftWrapNote;
			button.setMessage(toggleMessage(draftWrapNote));
		});

		watchFilesButton = addRowButton("notes.config.watchFiles", toggleMessage(draftWatchFiles), button -> {
			draftWatchFiles = !draftWatchFiles;
			button.setMessage(toggleMessage(draftWatchFiles));
		});

		addSection("notes.config.section.vault");

		vaultPathField = addTextField(Component.translatable("notes.config.vaultPath"), 512);
		vaultPathField.setValue(draftVaultPath);
		vaultPathField.setResponder(value -> draftVaultPath = value);
		addWidgetRow("notes.config.vaultPath", vaultPathField);

		attachmentsPathField = addTextField(Component.translatable("notes.config.attachmentsPath"), 512);
		attachmentsPathField.setValue(draftAttachmentsPath);
		attachmentsPathField.setResponder(value -> draftAttachmentsPath = value);
		addWidgetRow("notes.config.attachmentsPath", attachmentsPathField);

		addSection("notes.config.section.markdown");

		renderMarkdownButton = addRowButton("notes.config.renderMarkdown", toggleMessage(draftRenderMarkdown), button -> {
			draftRenderMarkdown = !draftRenderMarkdown;
			button.setMessage(toggleMessage(draftRenderMarkdown));
		});

		markdownInPinnedNoteButton = addRowButton("notes.config.markdownInPinnedNote", toggleMessage(draftMarkdownInPinnedNote), button -> {
			draftMarkdownInPinnedNote = !draftMarkdownInPinnedNote;
			button.setMessage(toggleMessage(draftMarkdownInPinnedNote));
		});

		frontmatterDisplayButton = addRowButton("notes.config.frontmatterDisplay", frontmatterMessage(draftFrontmatterDisplay), button -> {
			draftFrontmatterDisplay = nextValue(FRONTMATTER_VALUES, draftFrontmatterDisplay);
			button.setMessage(frontmatterMessage(draftFrontmatterDisplay));
		});

		renderImagesButton = addRowButton("notes.config.renderImages", toggleMessage(draftRenderImages), button -> {
			draftRenderImages = !draftRenderImages;
			button.setMessage(toggleMessage(draftRenderImages));
		});

		imagesInPinnedNoteButton = addRowButton("notes.config.imagesInPinnedNote", toggleMessage(draftImagesInPinnedNote), button -> {
			draftImagesInPinnedNote = !draftImagesInPinnedNote;
			button.setMessage(toggleMessage(draftImagesInPinnedNote));
		});

		maxImageSizeField = addTextField(Component.translatable("notes.config.maxImageSize"), 64);
		maxImageSizeField.setValue(draftMaxImageSize);
		maxImageSizeField.setResponder(value -> draftMaxImageSize = value);
		addWidgetRow("notes.config.maxImageSize", maxImageSizeField);

		imageCacheMBField = addTextField(Component.translatable("notes.config.imageCacheMB"), 64);
		imageCacheMBField.setValue(draftImageCacheMB);
		imageCacheMBField.setResponder(value -> draftImageCacheMB = value);
		addWidgetRow("notes.config.imageCacheMB", imageCacheMBField);

		renderMermaidButton = addRowButton("notes.config.renderMermaid", toggleMessage(draftRenderMermaid), button -> {
			draftRenderMermaid = !draftRenderMermaid;
			button.setMessage(toggleMessage(draftRenderMermaid));
		});

		mermaidInPinnedNoteButton = addRowButton("notes.config.mermaidInPinnedNote", toggleMessage(draftMermaidInPinnedNote), button -> {
			draftMermaidInPinnedNote = !draftMermaidInPinnedNote;
			button.setMessage(toggleMessage(draftMermaidInPinnedNote));
		});

		addSection("notes.config.section.hud");

		pinnedNotePositionButton = addRowButton("notes.config.pinnedNotePosition", positionMessage(draftPinnedNotePosition), button -> {
			draftPinnedNotePosition = nextValue(PINNED_POSITIONS, draftPinnedNotePosition);
			button.setMessage(positionMessage(draftPinnedNotePosition));
		});

		pinnedWidthScaleField = addTextField(Component.translatable("notes.config.pinnedWidthScale"), 64);
		pinnedWidthScaleField.setValue(draftPinnedWidthScale);
		pinnedWidthScaleField.setResponder(value -> draftPinnedWidthScale = value);
		addWidgetRow("notes.config.pinnedWidthScale", pinnedWidthScaleField);

		pinnedHeightScaleField = addTextField(Component.translatable("notes.config.pinnedHeightScale"), 64);
		pinnedHeightScaleField.setValue(draftPinnedHeightScale);
		pinnedHeightScaleField.setResponder(value -> draftPinnedHeightScale = value);
		addWidgetRow("notes.config.pinnedHeightScale", pinnedHeightScaleField);

		pinnedNoteXField = addTextField(Component.translatable("notes.config.pinnedNoteX"), 64);
		pinnedNoteXField.setValue(draftPinnedNoteX);
		pinnedNoteXField.setResponder(value -> draftPinnedNoteX = value);
		addWidgetRow("notes.config.pinnedNoteX", pinnedNoteXField);

		pinnedNoteYField = addTextField(Component.translatable("notes.config.pinnedNoteY"), 64);
		pinnedNoteYField.setValue(draftPinnedNoteY);
		pinnedNoteYField.setResponder(value -> draftPinnedNoteY = value);
		addWidgetRow("notes.config.pinnedNoteY", pinnedNoteYField);

		addRowButton("notes.config.hudCustomPosition", Component.translatable("notes.config.resetHud"), button -> {
			draftPinnedNoteX = "-1";
			draftPinnedNoteY = "-1";
			if (pinnedNoteXField != null) {
				pinnedNoteXField.setValue(draftPinnedNoteX);
			}
			if (pinnedNoteYField != null) {
				pinnedNoteYField.setValue(draftPinnedNoteY);
			}
		});
	}

	private EditBox addTextField(Component narration, int maxLength) {
		EditBox field = addWidget(new EditBox(font, 0, 0, 10, 20, narration));
		field.setMaxLength(maxLength);
		return field;
	}

	private NotesButton addRowButton(String labelKey, Component message, Consumer<Button> action) {
		NotesButton button = addWidget(new NotesButton(0, 0, 10, 20, message, action::accept));
		addWidgetRow(labelKey, button);
		return button;
	}

	private void addWidgetRow(String labelKey, AbstractWidget widget) {
		rows.add(new Row(Component.translatable(labelKey), false, widget));
	}

	private void addSection(String labelKey) {
		rows.add(new Row(Component.translatable(labelKey), true, null));
	}

	private void buildFixedButtons() {
		int gap = 8;
		int buttonWidth = Math.max(50, (panelWidth - gap * 2) / 3);
		int totalWidth = buttonWidth * 3 + gap * 2;
		int startX = panelX + Math.max(0, (panelWidth - totalWidth) / 2);
		addFixedButton(startX, buttonWidth, Component.translatable("notes.save"), button -> saveAndClose());
		addFixedButton(startX + buttonWidth + gap, buttonWidth, Component.translatable("notes.config.resetDefaults"),
				button -> resetDefaults());
		addFixedButton(startX + (buttonWidth + gap) * 2, buttonWidth, Component.translatable("gui.cancel"),
				button -> minecraft.gui.setScreen(parent));
	}

	private void addFixedButton(int x, int buttonWidth, Component message, Consumer<Button> action) {
		NotesButton button = addWidget(new NotesButton(x, bottomBarY, buttonWidth, 20, message, action::accept));
		fixedWidgets.add(button);
	}

	private void updateLayout() {
		int viewportHeight = Math.max(0, contentBottom - contentTop);
		int totalHeight = CONTENT_PADDING * 2 + rows.size() * ROW_HEIGHT;
		maxScroll = Math.max(0, totalHeight - viewportHeight);
		if (scrollOffset < 0) {
			scrollOffset = 0;
		} else if (scrollOffset > maxScroll) {
			scrollOffset = maxScroll;
		}

		int y = contentTop + CONTENT_PADDING - scrollOffset;
		for (Row row : rows) {
			row.y = y;
			if (row.widget != null) {
				row.widget.setWidth(controlWidth);
				row.widget.setX(controlX);
				int widgetY = y + (ROW_HEIGHT - row.widget.getHeight()) / 2;
				row.widget.setY(widgetY);
				boolean fullyVisible = widgetY >= contentTop && widgetY + row.widget.getHeight() <= contentBottom;
				row.widget.visible = fullyVisible;
				row.widget.active = fullyVisible;
				if (!fullyVisible && row.widget.isFocused()) {
					clearFocus();
				}
			}
			y += ROW_HEIGHT;
		}
	}

	private void setScroll(int newScroll) {
		int clamped = Math.max(0, Math.min(maxScroll, newScroll));
		if (clamped != scrollOffset) {
			scrollOffset = clamped;
			updateLayout();
		}
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
		if (scrollY != 0.0 && mouseX >= panelX && mouseX < panelX + panelWidth
				&& mouseY >= contentTop && mouseY <= contentBottom) {
			if (maxScroll > 0) {
				setScroll(scrollOffset - (int) Math.round(scrollY * ROW_HEIGHT));
				return true;
			}
		}
		return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor guiGraphics, int mouseX, int mouseY, float partialTicks) {
		super.extractRenderState(guiGraphics, mouseX, mouseY, partialTicks);
		guiGraphics.centeredText(font, title, width / 2, 12, 0xffffffff);

		guiGraphics.enableScissor(panelX, contentTop, panelX + panelWidth, contentBottom);
		for (Row row : rows) {
			if (row.y + ROW_HEIGHT <= contentTop || row.y >= contentBottom) {
				continue;
			}
			String label = font.plainSubstrByWidth(row.label.getString(), labelWidth);
			guiGraphics.text(font, label, labelX, row.y + 8, row.section ? 0xFFFFE082 : 0xffffffff, true);
			if (row.widget != null && row.widget.visible) {
				row.widget.extractRenderState(guiGraphics, mouseX, mouseY, partialTicks);
			}
		}
		guiGraphics.disableScissor();

		renderScrollbar(guiGraphics);

		if (errorMessage != null) {
			guiGraphics.centeredText(font, errorMessage, width / 2, errorY, 0xffff5555);
		}

		for (AbstractWidget widget : fixedWidgets) {
			widget.extractRenderState(guiGraphics, mouseX, mouseY, partialTicks);
		}
	}

	private void renderScrollbar(GuiGraphicsExtractor guiGraphics) {
		if (maxScroll <= 0) {
			return;
		}
		int trackX = panelX + panelWidth - 4;
		int trackHeight = contentBottom - contentTop;
		int thumbHeight = Math.max(16, (int) ((long) trackHeight * trackHeight / (trackHeight + maxScroll)));
		int thumbY = contentTop + (int) ((long) (trackHeight - thumbHeight) * scrollOffset / maxScroll);
		guiGraphics.fill(trackX, contentTop, trackX + 3, contentBottom, 0x50000000);
		guiGraphics.fill(trackX, thumbY, trackX + 3, thumbY + thumbHeight, 0xB0FFFFFF);
	}

	private void resetDefaults() {
		draftDateFormat = "M/d/yy h:mm a";
		draftUseInGameEditor = true;
		draftUseInGameViewer = true;
		draftNewNoteExtension = "md";
		draftWrapNote = true;
		draftWatchFiles = true;
		draftVaultPath = "";
		draftAttachmentsPath = "";
		draftRenderMarkdown = true;
		draftMarkdownInPinnedNote = true;
		draftFrontmatterDisplay = "collapsed";
		draftRenderImages = true;
		draftImagesInPinnedNote = true;
		draftMaxImageSize = "256";
		draftImageCacheMB = "16";
		draftRenderMermaid = true;
		draftMermaidInPinnedNote = true;
		draftPinnedNotePosition = "center_right";
		draftPinnedWidthScale = "0.2";
		draftPinnedHeightScale = "1.0";
		draftPinnedNoteX = "-1.0";
		draftPinnedNoteY = "-1.0";
		errorMessage = null;
		syncWidgetsFromDraft();
	}

	private void syncWidgetsFromDraft() {
		setFieldValue(dateFormatField, draftDateFormat);
		setFieldValue(vaultPathField, draftVaultPath);
		setFieldValue(attachmentsPathField, draftAttachmentsPath);
		setFieldValue(maxImageSizeField, draftMaxImageSize);
		setFieldValue(imageCacheMBField, draftImageCacheMB);
		setFieldValue(pinnedWidthScaleField, draftPinnedWidthScale);
		setFieldValue(pinnedHeightScaleField, draftPinnedHeightScale);
		setFieldValue(pinnedNoteXField, draftPinnedNoteX);
		setFieldValue(pinnedNoteYField, draftPinnedNoteY);

		setButtonMessage(useInGameEditorButton, toggleMessage(draftUseInGameEditor));
		setButtonMessage(useInGameViewerButton, toggleMessage(draftUseInGameViewer));
		setButtonMessage(newNoteExtensionButton, Component.literal(draftNewNoteExtension));
		setButtonMessage(wrapNoteButton, toggleMessage(draftWrapNote));
		setButtonMessage(watchFilesButton, toggleMessage(draftWatchFiles));
		setButtonMessage(renderMarkdownButton, toggleMessage(draftRenderMarkdown));
		setButtonMessage(markdownInPinnedNoteButton, toggleMessage(draftMarkdownInPinnedNote));
		setButtonMessage(frontmatterDisplayButton, frontmatterMessage(draftFrontmatterDisplay));
		setButtonMessage(renderImagesButton, toggleMessage(draftRenderImages));
		setButtonMessage(imagesInPinnedNoteButton, toggleMessage(draftImagesInPinnedNote));
		setButtonMessage(renderMermaidButton, toggleMessage(draftRenderMermaid));
		setButtonMessage(mermaidInPinnedNoteButton, toggleMessage(draftMermaidInPinnedNote));
		setButtonMessage(pinnedNotePositionButton, positionMessage(draftPinnedNotePosition));
	}

	private static void setFieldValue(EditBox field, String value) {
		if (field != null) {
			field.setValue(value);
		}
	}

	private static void setButtonMessage(NotesButton button, Component message) {
		if (button != null) {
			button.setMessage(message);
		}
	}

	private void saveAndClose() {
		String dateFormat = draftDateFormat.trim();
		if (dateFormat.isEmpty()) {
			showError("notes.config.error.dateFormat");
			return;
		}
		try {
			DateTimeFormatter formatter = DateTimeFormatter.ofPattern(dateFormat);
			formatter.format(ZonedDateTime.now());
		} catch (IllegalArgumentException | DateTimeException e) {
			showError("notes.config.error.dateFormat");
			return;
		}

		Integer maxImageSize = parseInteger(draftMaxImageSize);
		if (maxImageSize == null || maxImageSize < 16 || maxImageSize > 2048) {
			showError("notes.config.error.maxImageSize");
			return;
		}
		Integer imageCacheMB = parseInteger(draftImageCacheMB);
		if (imageCacheMB == null || imageCacheMB < 1 || imageCacheMB > 512) {
			showError("notes.config.error.imageCacheMB");
			return;
		}
		Double widthScale = parseFiniteDouble(draftPinnedWidthScale);
		if (widthScale == null || !(widthScale > 0.0 && widthScale <= 1.0)) {
			showError("notes.config.error.pinnedWidthScale");
			return;
		}
		Double heightScale = parseFiniteDouble(draftPinnedHeightScale);
		if (heightScale == null || !(heightScale > 0.0 && heightScale <= 1.0)) {
			showError("notes.config.error.pinnedHeightScale");
			return;
		}
		Double hudX = parseFiniteDouble(draftPinnedNoteX);
		if (hudX == null || !(hudX == -1.0 || (hudX >= 0.0 && hudX <= 1.0))) {
			showError("notes.config.error.pinnedNoteX");
			return;
		}
		Double hudY = parseFiniteDouble(draftPinnedNoteY);
		if (hudY == null || !(hudY == -1.0 || (hudY >= 0.0 && hudY <= 1.0))) {
			showError("notes.config.error.pinnedNoteY");
			return;
		}

		String vaultPath = draftVaultPath.trim();
		String attachmentsPath = draftAttachmentsPath.trim();
		boolean pathsChanged = !Objects.equals(NotesConfig.vaultPath, vaultPath)
				|| !Objects.equals(NotesConfig.attachmentsPath, attachmentsPath);

		NotesConfig.dateFormat = dateFormat;
		NotesConfig.useInGameEditor = draftUseInGameEditor;
		NotesConfig.useInGameViewer = draftUseInGameViewer;
		NotesConfig.pinnedNotePosition = draftPinnedNotePosition;
		NotesConfig.pinnedNoteX = hudX;
		NotesConfig.pinnedNoteY = hudY;
		NotesConfig.pinnedWidthScale = widthScale;
		NotesConfig.pinnedHeightScale = heightScale;
		NotesConfig.wrapNote = draftWrapNote;

		NotesConfig.vaultPath = vaultPath;
		NotesConfig.attachmentsPath = attachmentsPath;
		NotesConfig.newNoteExtension = draftNewNoteExtension;
		NotesConfig.renderMarkdown = draftRenderMarkdown;
		NotesConfig.markdownInPinnedNote = draftMarkdownInPinnedNote;
		NotesConfig.renderImages = draftRenderImages;
		NotesConfig.imagesInPinnedNote = draftImagesInPinnedNote;
		NotesConfig.maxImageSize = maxImageSize;
		NotesConfig.imageCacheMB = imageCacheMB;
		NotesConfig.renderMermaid = draftRenderMermaid;
		NotesConfig.mermaidInPinnedNote = draftMermaidInPinnedNote;
		NotesConfig.frontmatterDisplay = draftFrontmatterDisplay;
		NotesConfig.watchFiles = draftWatchFiles;

		NotesConfig.save();
		NotesConfig.bumpRevision();
		Notes.syncWatcherState();
		if (pathsChanged) {
			Note.rebuildIndexOnly();
			Notes.syncWatcherRoots();
		}
		if (Notes.pinnedNote != null) {
			Notes.pinnedNote.invalidateRenderCaches();
		}

		errorMessage = null;
		minecraft.gui.setScreen(parent);
	}

	@Override
	public void onClose() {
		minecraft.gui.setScreen(parent);
	}

	private void showError(String translationKey) {
		errorMessage = Component.translatable(translationKey);
	}

	private static Integer parseInteger(String text) {
		try {
			return Integer.parseInt(text.trim());
		} catch (NumberFormatException e) {
			return null;
		}
	}

	private static Double parseFiniteDouble(String text) {
		try {
			double value = Double.parseDouble(text.trim());
			return Double.isFinite(value) ? value : null;
		} catch (NumberFormatException e) {
			return null;
		}
	}

	private static String nextValue(String[] values, String current) {
		for (int i = 0; i < values.length; i++) {
			if (values[i].equals(current)) {
				return values[(i + 1) % values.length];
			}
		}
		return values[0];
	}

	private static Component toggleMessage(boolean value) {
		return Component.translatable(value ? "notes.on" : "notes.off");
	}

	private static Component frontmatterMessage(String value) {
		return Component.translatable("notes.config.frontmatter." + value);
	}

	private static Component positionMessage(String value) {
		return Component.translatable("notes.config.position." + value);
	}

	private static final class Row {
		private final Component label;
		private final boolean section;
		private final AbstractWidget widget;
		private int y;

		private Row(Component label, boolean section, AbstractWidget widget) {
			this.label = label;
			this.section = section;
			this.widget = widget;
		}
	}

}
