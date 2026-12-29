package com.chaosthedude.notes.gui;

import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/** A button on the settings page that shows the current value of its setting. */
public class SettingButton extends NotesButton {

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

	@Override
	protected MutableComponent createNarrationMessage() {
		return wrapDefaultNarrationMessage(Component.empty().append(label).append(": ").append(getMessage()));
	}

}
