package dev.sarik.notesmd.gui;

import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/** A button on the settings page that shows the current value of its setting. */
public class SettingButton extends FlatButton {

	private static final int BG_COLOR = 0x85000000;
	private static final int BG_DISABLED = 0x55000000;
	private static final int BORDER_COLOR = 0x2EFFFFFF;
	private static final int BORDER_HOVER = 0x66FFFFFF;
	private static final int BORDER_DISABLED = 0x1EFFFFFF;
	private static final int TEXT_ON = 0xFF7EE787;
	private static final int TEXT_PRIMARY = 0xFFFFFFFF;
	private static final int TEXT_DISABLED = 0xFF7D8590;

	private final Component label;
	private final Supplier<Component> value;
	private final BooleanSupplier enabled;

	public SettingButton(int width, Component label, Supplier<Component> value, BooleanSupplier enabled, Runnable onPress) {
		super(0, 0, width, 20, value.get(), button -> onPress.run());
		this.label = label;
		this.value = value;
		this.enabled = enabled;
		refresh();
	}

	public void refresh() {
		setMessage(value.get());
		active = enabled.getAsBoolean();
	}

	@Override
	public void onPress(net.minecraft.client.input.InputWithModifiers input) {
		super.onPress(input);
		refresh();
	}

	private boolean isOnLabel() {
		String msg = getMessage().getString();
		return "On".equals(msg) || Component.translatable("notes_md.on").getString().equals(msg);
	}

	@Override
	public void extractContents(GuiGraphicsExtractor gui, int mouseX, int mouseY, float partialTicks) {
		if (!visible) {
			return;
		}
		boolean on = isOnLabel();
		int bgColor = active ? BG_COLOR : BG_DISABLED;
		int borderColor;
		int textColor;
		if (!active) {
			borderColor = BORDER_DISABLED;
			textColor = TEXT_DISABLED;
		} else if (isHoveredOrFocused()) {
			borderColor = on ? 0x99FFFFFF : BORDER_HOVER;
			textColor = on ? TEXT_ON : TEXT_PRIMARY;
		} else {
			borderColor = on ? BORDER_HOVER : BORDER_COLOR;
			textColor = on ? TEXT_ON : TEXT_PRIMARY;
		}

		gui.fill(getX(), getY(), getRight(), getBottom(), bgColor);
		gui.outline(getX(), getY(), getWidth(), getHeight(), borderColor);
		gui.centeredText(Minecraft.getInstance().font, getMessage(), getX() + getWidth() / 2, getY() + (getHeight() - 8) / 2, textColor);
	}

	@Override
	protected MutableComponent createNarrationMessage() {
		return wrapDefaultNarrationMessage(Component.empty().append(label).append(": ").append(getMessage()));
	}

}
