package dev.sarik.notesmd.util;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.network.chat.Component;

/** Pop-up messages for problems the player has to know about. */
public final class NotesToast {

	private static final SystemToast.SystemToastId ID = new SystemToast.SystemToastId();

	private NotesToast() {
	}

	public static void saveFailed(String fileName) {
		show(Component.translatable("notes_md.saveFailed"), Component.literal(fileName));
	}

	public static void readFailed(String fileName) {
		show(Component.translatable("notes_md.readFailed"), Component.literal(fileName));
	}

	public static void configBroken() {
		show(Component.translatable("notes_md.configBroken"), Component.translatable("notes_md.configBroken.detail"));
	}

	public static void vaultMissing() {
		show(Component.translatable("notes_md.vaultMissing"), Component.translatable("notes_md.vaultMissing.detail"));
	}

	private static void show(Component title, Component message) {
		Minecraft mc = Minecraft.getInstance();
		if (mc != null && mc.gui != null) {
			SystemToast.addOrUpdate(mc.gui.toastManager(), ID, title, message);
		}
	}

}
