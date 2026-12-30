package dev.sarik.notesmd.gui;

import java.util.List;

import dev.sarik.notesmd.note.Note;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

/**
 * Smoked glass confirmation dialog with Confirm and Cancel buttons, centered over the live world.
 */
public class ConfirmDialogScreen extends Screen {

	private static final int MAX_DIALOG_WIDTH = 320;
	private static final int PADDING = 14;
	private static final int BUTTON_WIDTH = 104;
	private static final int BUTTON_HEIGHT = 20;
	private static final int BUTTON_GAP = 12;

	private final Screen parent;
	private final Component message;
	private final Runnable onConfirm;

	private List<FormattedCharSequence> wrappedMessage = List.of();
	private int dialogX;
	private int dialogY;
	private int dialogW;
	private int dialogH;

	public ConfirmDialogScreen(Screen parent, Component title, Component message, Runnable onConfirm) {
		super(title != null ? title : Component.empty());
		this.parent = parent;
		this.message = message != null ? message : Component.empty();
		this.onConfirm = onConfirm;
	}

	public static Component deleteQuestion(Note note) {
		return Component.translatable(note != null && note.isDeletedToTrash()
				? "notes_md.confirmTrash"
				: "notes_md.confirmDelete");
	}

	@Override
	protected void init() {
		dialogW = Math.min(MAX_DIALOG_WIDTH, Math.max(220, width - 32));
		wrappedMessage = font.split(message, dialogW - PADDING * 2);

		int titleBlockH = font.lineHeight + 12;
		int messageBlockH = Math.max(font.lineHeight, wrappedMessage.size() * (font.lineHeight + 2));
		dialogH = PADDING + titleBlockH + 8 + messageBlockH + 16 + BUTTON_HEIGHT + PADDING;
		dialogX = (width - dialogW) / 2;
		dialogY = (height - dialogH) / 2;

		int totalButtonsW = BUTTON_WIDTH * 2 + BUTTON_GAP;
		int btnStartX = dialogX + (dialogW - totalButtonsW) / 2;
		int btnY = dialogY + dialogH - PADDING - BUTTON_HEIGHT;

		FlatButton confirm = addRenderableWidget(new FlatButton(
				btnStartX, btnY, BUTTON_WIDTH, BUTTON_HEIGHT,
				Component.translatable("notes_md.confirm"),
				btn -> handleConfirm()));
		confirm.setStyle(FlatButton.Style.DANGER);
		addRenderableWidget(new FlatButton(
				btnStartX + BUTTON_WIDTH + BUTTON_GAP, btnY, BUTTON_WIDTH, BUTTON_HEIGHT,
				Component.translatable("notes_md.cancel"),
				btn -> onClose()));
	}

	private void handleConfirm() {
		if (onConfirm != null) {
			onConfirm.run();
		}
		if (minecraft != null && minecraft.gui.screen() == this) {
			minecraft.gui.setScreen(parent);
		}
	}

	@Override
	public void onClose() {
		if (minecraft != null) {
			minecraft.gui.setScreen(parent);
		}
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor gui, int mouseX, int mouseY, float partialTicks) {
		// No blur and no dimming over a world: only the dialog itself is drawn
		if (minecraft.level == null) {
			super.extractBackground(gui, mouseX, mouseY, partialTicks);
		} else {
			minecraft.gui.hud.extractDeferredSubtitles();
		}
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor gui, int mouseX, int mouseY, float partialTicks) {
		GuiDraw.fillPanel(gui, dialogX, dialogY, dialogW, dialogH, GuiDraw.PANEL_BG_DARK, GuiDraw.BORDER_SUBTLE);

		int centerX = dialogX + dialogW / 2;
		int titleY = dialogY + PADDING;
		gui.centeredText(font, GuiDraw.ellipsize(font, title.getString(), dialogW - PADDING * 2), centerX, titleY,
				GuiDraw.TEXT_PRIMARY);
		GuiDraw.drawHorizontalDivider(gui, dialogX + PADDING, titleY + font.lineHeight + 6, dialogW - PADDING * 2, GuiDraw.DIVIDER);

		int lineY = titleY + font.lineHeight + 16;
		for (FormattedCharSequence line : wrappedMessage) {
			gui.centeredText(font, line, centerX, lineY, GuiDraw.TEXT_SECONDARY);
			lineY += font.lineHeight + 2;
		}

		super.extractRenderState(gui, mouseX, mouseY, partialTicks);
	}

}
