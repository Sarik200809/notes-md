package dev.sarik.notesmd.gui;

import java.util.List;
import java.util.function.Supplier;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.ContainerObjectSelectionList;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.narration.NarratableEntry;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

/** The scrolling part of the settings page. Every row has a name, an explanation and usually a control. */
public class SettingsList extends ContainerObjectSelectionList<SettingsList.Row> {

	private static final int SCROLLBAR_SPACE = 10;
	private static final int PADDING = 6;
	private static final int LINE_HEIGHT = 10;
	private static final int CONTROL_HEIGHT = 20;
	private static final int TEXT_COLOR = 0xFFFFFFFF;
	private static final int DESCRIPTION_COLOR = 0xFFAEB5C1;
	private static final int HEADING_COLOR = 0xFFF2CC60;
	private static final int PANE_BG = 0x85000000;
	private static final int BORDER_SUBTLE = 0x2EFFFFFF;
	private static final int ROW_SEPARATOR = 0x24FFFFFF;

	private final Font font;

	public SettingsList(Minecraft minecraft, int x, int y, int width, int height) {
		super(minecraft, width, height, y, CONTROL_HEIGHT + PADDING * 2);
		this.font = minecraft.font;
		setX(x);
	}

	/** Width of a control next to the text. */
	public int controlWidth() {
		return Math.clamp(getRowWidth() * 2 / 5, 60, 130);
	}

	/** Width of a control below the text. */
	public int wideControlWidth() {
		return getRowWidth() - PADDING * 2;
	}

	/** Width of the text next to a control. */
	public int textWidth() {
		return wideControlWidth() - controlWidth() - PADDING;
	}

	/** A control next to its name and explanation. */
	public void add(Component label, Supplier<Component> description, AbstractWidget control) {
		addRow(new Row(() -> label, description, control, false));
	}

	/** A text box below its name and explanation, for long values such as paths. */
	public void addWide(Component label, Supplier<Component> description, AbstractWidget control) {
		addRow(new Row(() -> label, description, control, true));
	}

	public void addText(Supplier<Component> label, Supplier<Component> description) {
		addRow(new Row(label, description, null, false));
	}

	public void addHeading(Component label) {
		addRow(new Row(() -> label, null, null, false));
	}

	private void addRow(Row row) {
		row.wrapText();
		addEntry(row, row.neededHeight());
	}

	/** Updates explanations that depend on what has been entered. */
	public void refresh() {
		boolean resized = false;
		for (Row row : children()) {
			row.wrapText();
			if (row.getHeight() != row.neededHeight()) {
				row.setHeight(row.neededHeight());
				resized = true;
			}
		}
		if (resized) {
			setScrollAmount(scrollAmount());
		}
	}

	public void scrollTo(Row row) {
		centerScrollOn(row);
	}

	@Override
	public int getRowWidth() {
		return getWidth() - SCROLLBAR_SPACE;
	}

	@Override
	public int getRowLeft() {
		return getX();
	}

	@Override
	protected int scrollBarX() {
		return getRight() - 6;
	}

	@Override
	protected void extractListBackground(GuiGraphicsExtractor guiGraphics) {
		guiGraphics.fill(getX(), getY(), getRight(), getBottom(), PANE_BG);
		guiGraphics.outline(getX(), getY(), getWidth(), getHeight(), BORDER_SUBTLE);
	}

	@Override
	protected void extractListSeparators(GuiGraphicsExtractor guiGraphics) {
	}

	@Override
	protected void extractScrollbar(GuiGraphicsExtractor guiGraphics, int mouseX, int mouseY) {
		if (scrollable()) {
			guiGraphics.fill(scrollBarX(), getY(), getRight(), getBottom(), 0x22000000);
			guiGraphics.fill(scrollBarX(), scrollBarY(), getRight(), scrollBarY() + scrollerHeight(), 0x66FFFFFF);
		}
	}

	public final class Row extends ContainerObjectSelectionList.Entry<Row> {

		private final Supplier<Component> label;
		private final Supplier<Component> description;
		private final AbstractWidget control;
		private final boolean wide;
		private List<FormattedCharSequence> labelLines = List.of();
		private List<FormattedCharSequence> descriptionLines = List.of();

		private Row(Supplier<Component> label, Supplier<Component> description, AbstractWidget control, boolean wide) {
			this.label = label;
			this.description = description;
			this.control = control;
			this.wide = wide;
		}

		public String label() {
			return label.get().getString();
		}

		public String description() {
			return description != null ? description.get().getString() : "";
		}

		public AbstractWidget control() {
			return control;
		}

		private void wrapText() {
			int width = control != null && !wide ? textWidth() : wideControlWidth();
			labelLines = font.split(label.get(), width);
			descriptionLines = description != null ? font.split(description.get(), width) : List.of();
		}

		private int textHeight() {
			return (labelLines.size() + descriptionLines.size()) * LINE_HEIGHT;
		}

		private int neededHeight() {
			if (control == null) {
				return textHeight() + PADDING * 2;
			}
			return (wide ? textHeight() + 2 + CONTROL_HEIGHT : Math.max(textHeight(), CONTROL_HEIGHT)) + PADDING * 2;
		}

		@Override
		public void extractContent(GuiGraphicsExtractor guiGraphics, int mouseX, int mouseY, boolean isHovering, float partialTick) {
			if (SettingsList.this.children().indexOf(this) > 0) {
				guiGraphics.fill(getX() + PADDING, getY(), getRight() - PADDING, getY() + 1, ROW_SEPARATOR);
			}
			int x = getX() + PADDING;
			int y = getY() + PADDING + 1;
			// Headings stand out from the settings below them
			int labelColor = description == null ? HEADING_COLOR : TEXT_COLOR;
			for (FormattedCharSequence line : labelLines) {
				guiGraphics.text(font, line, x, y, labelColor, true);
				y += LINE_HEIGHT;
			}
			for (FormattedCharSequence line : descriptionLines) {
				guiGraphics.text(font, line, x, y, DESCRIPTION_COLOR, true);
				y += LINE_HEIGHT;
			}
			if (control != null) {
				control.setX(wide ? x : x + wideControlWidth() - control.getWidth());
				control.setY(wide ? y + 1 : getY() + PADDING);
				control.extractRenderState(guiGraphics, mouseX, mouseY, partialTick);
			}
		}

		@Override
		public List<? extends GuiEventListener> children() {
			return control != null ? List.of(control) : List.of();
		}

		@Override
		public List<? extends NarratableEntry> narratables() {
			return control != null ? List.of(control) : List.of();
		}

	}

}
