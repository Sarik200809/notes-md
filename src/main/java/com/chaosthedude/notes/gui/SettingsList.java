package com.chaosthedude.notes.gui;

import java.util.List;
import java.util.function.Supplier;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.AbstractContainerWidget;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.narration.NarratableEntry;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

/** The scrolling part of the settings page. Every row has a name, an explanation and usually a control. */
public class SettingsList extends AbstractContainerWidget {

	private static final int SCROLLBAR_SPACE = 10;
	private static final int PADDING = 6;
	private static final int LINE_HEIGHT = 10;
	private static final int CONTROL_HEIGHT = 20;
	private static final int TEXT_COLOR = 0xffffffff;
	private static final int DESCRIPTION_COLOR = 0xffb0b0b0;

	private final Font font;

	private final List<Row> rows = new java.util.ArrayList<>();
	private double scroll;
	private boolean draggingBar;

	public SettingsList(Minecraft minecraft, int x, int y, int width, int height) {
		super(x, y, width, height, Component.empty());
		this.font = minecraft.font;
	}

	public List<Row> rows() {
		return rows;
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
		row.height = row.neededHeight();
		rows.add(row);
		layoutRows();
	}

	/** Updates explanations that depend on what has been entered. */
	public void refresh() {
		for (Row row : rows) {
			row.wrapText();
			row.height = row.neededHeight();
		}
		setScroll(scroll);
	}

	public void scrollTo(Row row) {
		setScroll(row.y - getY() + scroll - (getHeight() - row.height) / 2.0);
	}

	public int getRowWidth() {
		return getWidth() - SCROLLBAR_SPACE;
	}

	private int contentHeight() {
		int total = 0;
		for (Row row : rows) {
			total += row.height;
		}
		return total;
	}

	private int maxScroll() {
		return Math.max(0, contentHeight() - getHeight());
	}

	private void setScroll(double amount) {
		scroll = Math.max(0, Math.min(amount, maxScroll()));
		layoutRows();
	}

	private void layoutRows() {
		int y = getY() - (int) scroll;
		for (Row row : rows) {
			row.y = y;
			y += row.height;
		}
	}

	@Override
	public List<? extends GuiEventListener> children() {
		return rows;
	}

	@Override
	protected void renderWidget(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
		guiGraphics.fill(getX(), getY(), getRight(), getBottom(), 0x90000000);
		guiGraphics.enableScissor(getX(), getY(), getRight(), getBottom());
		for (Row row : rows) {
			if (row.y + row.height >= getY() && row.y <= getBottom()) {
				row.draw(guiGraphics, mouseX, mouseY, partialTick);
			}
		}
		guiGraphics.disableScissor();
		if (maxScroll() > 0) {
			int x = getRight() - 6;
			int thumb = Math.max(32, getHeight() * getHeight() / contentHeight());
			int y = getY() + (int) (scroll * (getHeight() - thumb) / maxScroll());
			guiGraphics.fill(x, getY(), getRight(), getBottom(), 0x50000000);
			guiGraphics.fill(x, y, getRight(), y + thumb, 0xb0ffffff);
		}
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
		if (!isMouseOver(mouseX, mouseY)) {
			return false;
		}
		setScroll(scroll - scrollY * 20);
		return true;
	}

	@Override
	public boolean mouseClicked(double mouseX, double mouseY, int button) {
		if (!isMouseOver(mouseX, mouseY)) {
			return false;
		}
		draggingBar = maxScroll() > 0 && mouseX >= getRight() - 6;
		return draggingBar || super.mouseClicked(mouseX, mouseY, button);
	}

	@Override
	public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
		if (draggingBar) {
			int thumb = Math.max(32, getHeight() * getHeight() / contentHeight());
			setScroll(scroll + dragY * maxScroll() / Math.max(1, getHeight() - thumb));
			return true;
		}
		return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
	}

	@Override
	protected void updateWidgetNarration(NarrationElementOutput output) {
		if (getFocused() instanceof Row row && row.getFocused() instanceof AbstractWidget widget) {
			widget.updateNarration(output);
		}
	}

	public final class Row implements net.minecraft.client.gui.components.events.ContainerEventHandler {

		private final Supplier<Component> label;
		private final Supplier<Component> description;
		private final AbstractWidget control;
		private final boolean wide;
		private List<FormattedCharSequence> labelLines = List.of();
		private List<FormattedCharSequence> descriptionLines = List.of();

		private int y;
		private int height;
		private GuiEventListener focused;
		private boolean dragging;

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

		private void draw(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
			int x = SettingsList.this.getX() + PADDING;
			int y = this.y + PADDING + 1;
			// Headings stand out from the settings below them
			int labelColor = description == null ? 0xffffe082 : TEXT_COLOR;
			for (FormattedCharSequence line : labelLines) {
				guiGraphics.drawString(font, line, x, y, labelColor, true);
				y += LINE_HEIGHT;
			}
			for (FormattedCharSequence line : descriptionLines) {
				guiGraphics.drawString(font, line, x, y, DESCRIPTION_COLOR, true);
				y += LINE_HEIGHT;
			}
			if (control != null) {
				control.setX(wide ? x : x + wideControlWidth() - control.getWidth());
				control.setY(wide ? y + 1 : this.y + PADDING);
				control.render(guiGraphics, mouseX, mouseY, partialTick);
			}
		}

		@Override
		public List<? extends GuiEventListener> children() {
			return control != null ? List.of(control) : List.of();
		}

		@Override
		public boolean isDragging() {
			return dragging;
		}

		@Override
		public void setDragging(boolean dragging) {
			this.dragging = dragging;
		}

		@Override
		public GuiEventListener getFocused() {
			return focused;
		}

		@Override
		public void setFocused(GuiEventListener listener) {
			if (focused != null && focused != listener) {
				focused.setFocused(false);
			}
			if (listener != null) {
				listener.setFocused(true);
			}
			focused = listener;
		}

	}

}
