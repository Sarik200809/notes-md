package dev.sarik.notesmd.gui;

import java.util.function.BooleanSupplier;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleFunction;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/** A slider that moves between fixed values. A value in between stays as it is until the slider is moved. */
public class SettingSlider extends AbstractSliderButton {

	private final Component label;
	private final double[] steps;
	private final DoubleFunction<Component> text;
	private final DoubleConsumer onChange;
	private final BooleanSupplier enabled;
	private double current;

	public SettingSlider(int width, Component label, double[] steps, double current, DoubleFunction<Component> text,
			BooleanSupplier enabled, DoubleConsumer onChange) {
		super(0, 0, width, 20, text.apply(current), positionOf(steps, current));
		this.label = label;
		this.steps = steps;
		this.current = current;
		this.text = text;
		this.onChange = onChange;
		this.enabled = enabled;
		refresh();
	}

	public void refresh() {
		active = enabled.getAsBoolean();
	}

	private static double positionOf(double[] steps, double value) {
		int nearest = 0;
		for (int i = 1; i < steps.length; i++) {
			if (Math.abs(steps[i] - value) < Math.abs(steps[nearest] - value)) {
				nearest = i;
			}
		}
		return nearest / (double) (steps.length - 1);
	}

	private int index() {
		return (int) Math.round(value * (steps.length - 1));
	}

	@Override
	protected void applyValue() {
		current = steps[index()];
		onChange.accept(current);
	}

	@Override
	protected void updateMessage() {
		setMessage(text.apply(current));
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (canChangeValue && (event.isLeft() || event.isRight())) {
			setValue((index() + (event.isLeft() ? -1 : 1)) / (double) (steps.length - 1));
			return true;
		}
		return super.keyPressed(event);
	}

	@Override
	public void extractWidgetRenderState(GuiGraphicsExtractor guiGraphics, int mouseX, int mouseY, float partialTicks) {
		int handleX = getX() + (int) (index() / (double) (steps.length - 1) * (getWidth() - 6));
		guiGraphics.fill(getX(), getY(), getRight(), getBottom(), 0x80000000);
		guiGraphics.fill(getX(), getY(), handleX, getBottom(), 0x40ffffff);
		guiGraphics.fill(handleX, getY(), handleX + 6, getBottom(), active && isHoveredOrFocused() ? 0xffffffff : active ? 0xffa0a0a0 : 0xff606060);
		guiGraphics.centeredText(Minecraft.getInstance().font, getMessage(), getX() + getWidth() / 2, getY() + 6, active ? GuiDraw.TEXT_PRIMARY : GuiDraw.TEXT_DISABLED);
		handleCursor(guiGraphics);
	}

	@Override
	protected MutableComponent createNarrationMessage() {
		return Component.translatable("gui.narrate.slider", Component.empty().append(label).append(": ").append(getMessage()));
	}

}
