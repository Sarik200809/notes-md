package dev.sarik.notesmd.gui;

import java.net.URI;
import java.util.BitSet;
import java.util.HashMap;
import java.util.Map;

import dev.sarik.notesmd.config.NotesConfig;
import dev.sarik.notesmd.markdown.MarkdownLayout;
import dev.sarik.notesmd.markdown.MarkdownParser;
import dev.sarik.notesmd.markdown.MarkdownRenderer;
import dev.sarik.notesmd.markdown.MarkdownRenderer.DiagramScrollbar;
import dev.sarik.notesmd.markdown.MdImages;
import dev.sarik.notesmd.markdown.ParsedDocument;
import dev.sarik.notesmd.markdown.RenderedDocument;
import dev.sarik.notesmd.note.Note;
import dev.sarik.notesmd.util.NoteGeometry;
import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractScrollArea;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.ConfirmLinkScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;

/**
 * Scrollable Markdown viewport extending AbstractScrollArea.
 * Handles scissor clipping, scrollbar, hit-testing (links, wikilinks, tasks, folds, footnotes),
 * tooltips, horizontal Shift+wheel scrolling for wide Mermaid diagrams, and scrollToAnchor.
 */
public class MarkdownView extends AbstractScrollArea {

	private static final int PADDING = 8;

	@FunctionalInterface
	public interface WikiLinkHandler {
		void onWikiLink(String target, String anchor, boolean isBlockAnchor);
	}

	private final Minecraft mc;
	private final Font font;
	private final Screen ownerScreen;
	private final BitSet foldOverrides = new BitSet();
	private final Map<Integer, Integer> diagramScrollX = new HashMap<>();

	private Note note;
	private String previewRawText;
	private ParsedDocument previewParsed;
	private RenderedDocument cachedDoc = RenderedDocument.EMPTY;
	private int cachedLayoutWidth = -1;
	private long cachedFoldHash = -1;
	private long cachedConfigRev = -1;
	private long cachedContentVer = -1;
	private boolean previewMode = false;
	private boolean drawBackground = true;
	private boolean dirty = true;
	private int draggingDiagramId = -1;
	private DiagramScrollbar draggingDiagramBar;
	private double draggingGrabOffset;

	private WikiLinkHandler wikiLinkHandler;

	public MarkdownView(Minecraft mc, Screen ownerScreen, int x, int y, int width, int height) {
		super(x, y, width, height, Component.empty(), AbstractScrollArea.defaultSettings(14));
		this.mc = mc;
		this.font = mc.font;
		this.ownerScreen = ownerScreen;

		MdImages.INSTANCE.setOnImageLoadedCallback(() -> this.dirty = true);
	}

	public void setWikiLinkHandler(WikiLinkHandler handler) {
		this.wikiLinkHandler = handler;
	}

	/** Off when the screen draws one pane around this view and its header. */
	public void setDrawBackground(boolean drawBackground) {
		this.drawBackground = drawBackground;
	}

	public void setNote(Note note, boolean resetScroll) {
		this.note = note;
		this.previewMode = false;
		this.previewRawText = null;
		this.previewParsed = null;
		this.foldOverrides.clear();
		this.diagramScrollX.clear();
		this.dirty = true;
		ensureLayout();
		if (resetScroll) {
			setScrollAmount(0);
		} else {
			refreshScrollAmount();
		}
	}

	public void reloadNotePreservingScroll(Note updatedNote) {
		double prevScroll = scrollAmount();
		this.note = updatedNote;
		this.previewMode = false;
		this.dirty = true;
		ensureLayout();
		setScrollAmount(Math.min(prevScroll, maxScrollAmount()));
	}

	public void setPreviewText(Note backingNote, String rawText) {
		this.note = backingNote;
		this.previewMode = true;
		if (!java.util.Objects.equals(this.previewRawText, rawText)) {
			this.previewRawText = rawText != null ? rawText : "";
			this.previewParsed = MarkdownParser.parse(this.previewRawText);
			this.dirty = true;
		}
		ensureLayout();
	}

	public void invalidateLayout() {
		this.dirty = true;
	}

	public boolean scrollToAnchor(String anchor, boolean isBlockAnchor) {
		ensureLayout();
		Integer y = cachedDoc.getAnchorY(anchor, isBlockAnchor);
		if (y != null) {
			setScrollAmount(Math.max(0, Math.min(y, maxScrollAmount())));
			return true;
		}
		return false;
	}

	private int innerWidth() {
		return Math.max(40, getWidth() - PADDING * 2 - 8);
	}

	private void ensureLayout() {
		int w = innerWidth();
		long foldHash = MarkdownLayout.computeFoldHash(foldOverrides);
		long cfgRev = NotesConfig.getRevision();

		if (previewMode) {
			if (!dirty && cachedLayoutWidth == w && cachedFoldHash == foldHash && cachedConfigRev == cfgRev) {
				return;
			}
			MarkdownLayout.Options opts = MarkdownLayout.Options.forViewer(
					note != null ? note.getCanonicalPath() : null, 0L);
			cachedDoc = MarkdownLayout.layout(previewParsed, font, w, foldOverrides, opts);
			cachedLayoutWidth = w;
			cachedFoldHash = foldHash;
			cachedConfigRev = cfgRev;
			dirty = false;
			refreshScrollAmount();
			return;
		}

		if (note == null) {
			cachedDoc = RenderedDocument.EMPTY;
			dirty = false;
			return;
		}

		if (!dirty
				&& cachedLayoutWidth == w
				&& cachedFoldHash == foldHash
				&& cachedConfigRev == cfgRev
				&& cachedContentVer == note.getContentVersion()) {
			return;
		}

		if (dirty) {
			note.invalidateRenderCaches();
		}
		cachedDoc = note.getOrBuildViewerDocument(font, w, foldOverrides);
		cachedLayoutWidth = w;
		cachedFoldHash = foldHash;
		cachedConfigRev = cfgRev;
		cachedContentVer = note.getContentVersion();
		dirty = false;
		refreshScrollAmount();
	}

	@Override
	protected int contentHeight() {
		ensureLayout();
		return cachedDoc.contentHeight() + PADDING * 2;
	}

	@Override
	protected double scrollRate() {
		return font.lineHeight * 2.0;
	}

	@Override
	protected void extractWidgetRenderState(GuiGraphicsExtractor gui, int mouseX, int mouseY, float partialTicks) {
		ensureLayout();

		int x = getX();
		int y = getY();
		int w = getWidth();
		int h = getHeight();

		if (drawBackground) {
			GuiDraw.fillPanel(gui, x, y, w, h, GuiDraw.PANEL_BG_READER, GuiDraw.BORDER_SUBTLE);
		}

		int contentX = x + PADDING;
		int contentY = y + PADDING;
		int scrollY = (int) Math.round(scrollAmount());

		gui.enableScissor(x + 1, y + 1, x + w - 7, y + h - 1);
		MarkdownRenderer.render(gui, font, cachedDoc, contentX, contentY, scrollY, h - PADDING, diagramScrollX);
		gui.disableScissor();

		extractCustomScrollbar(gui);

		// Hover tooltips (footnotes, external URLs, missing wikilinks, task toggles)
		if (mouseX >= x && mouseX < x + w - 6 && mouseY >= y && mouseY < y + h) {
			double docX = mouseX - contentX;
			double docY = mouseY - contentY + scrollY;
			RenderedDocument.HitRegion hit = cachedDoc.hitTest(docX, docY);
			if (hit != null && hit.tooltip() != null && !hit.tooltip().isEmpty()) {
				int maxTipWidth = Math.max(120, Math.min(260, getWidth() - 20));
				gui.setTooltipForNextFrame(font, font.split(Component.literal(hit.tooltip()), maxTipWidth), mouseX, mouseY);
			}
		}
	}

	private void extractCustomScrollbar(GuiGraphicsExtractor gui) {
		if (scrollable()) {
			GuiDraw.drawScrollbar(gui, scrollBarX(), getY() + 1, 5, getHeight() - 2, scrollBarY(), scrollerHeight());
		}
	}

	@Override
	protected int scrollBarX() {
		// One pixel in from the pane's border
		return getX() + getWidth() - 6;
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
		if (!isMouseOver(mouseX, mouseY)) {
			return false;
		}
		ensureLayout();
		if (mc.hasShiftDown()) {
			double docX = mouseX - (getX() + PADDING);
			double docY = mouseY - (getY() + PADDING) + scrollAmount();
			RenderedDocument.DiagramOp diag = cachedDoc.diagramAt(docX, docY);
			if (diag != null && diag.layout().width() > diag.clipWidth()) {
				int maxSX = diag.layout().width() - diag.clipWidth();
				int cur = diagramScrollX.getOrDefault(diag.id(), 0);
				double delta = (scrollY != 0 ? -scrollY : -scrollX) * 24.0;
				int next = Math.max(0, Math.min(maxSX, (int) Math.round(cur + delta)));
				diagramScrollX.put(diag.id(), next);
				return true;
			}
		}
		return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (!visible || !active) {
			return false;
		}
		if (updateScrolling(event)) {
			return true;
		}
		double mx = event.x();
		double my = event.y();
		ensureLayout();
		DiagramScrollTarget target = diagramScrollAt(mx, my);
		if (target != null && event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
			DiagramScrollbar bar = target.bar();
			draggingDiagramId = target.id();
			draggingDiagramBar = bar;
			draggingGrabOffset = Mth.clamp(mx - bar.thumbX(), 0.0, (double) bar.thumbWidth());
			return true;
		}
		if (event.button() == InputConstants.MOUSE_BUTTON_LEFT && mx >= getX() && mx < getX() + getWidth() - 6 && my >= getY() && my < getY() + getHeight()) {
			double docX = mx - (getX() + PADDING);
			double docY = my - (getY() + PADDING) + scrollAmount();
			RenderedDocument.HitRegion hit = cachedDoc.hitTest(docX, docY);
			if (hit != null) {
				handleHit(hit);
				return true;
			}
		}
		return super.mouseClicked(event, doubleClick);
	}

	@Override
	public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
		if (draggingDiagramBar != null) {
			DiagramScrollbar bar = draggingDiagramBar;
			diagramScrollX.put(draggingDiagramId, NoteGeometry.scrollFromDrag(
					event.x(), draggingGrabOffset, bar.trackX(), bar.trackWidth(), bar.thumbWidth(), bar.maxScroll()));
			return true;
		}
		return super.mouseDragged(event, dx, dy);
	}

	@Override
	public void onRelease(MouseButtonEvent event) {
		draggingDiagramBar = null;
		draggingDiagramId = -1;
		super.onRelease(event);
	}

	private record DiagramScrollTarget(int id, DiagramScrollbar bar) {
	}

	/** Finds a diagram horizontal scrollbar under the mouse, using the same geometry as the renderer. */
	private DiagramScrollTarget diagramScrollAt(double mx, double my) {
		int scrollY = (int) Math.round(scrollAmount());
		for (RenderedDocument.DiagramOp diag : cachedDoc.diagrams()) {
			if (diag.layout().width() <= diag.clipWidth()) {
				continue;
			}
			int dy = getY() + PADDING + diag.y() - scrollY;
			if (my < dy - 3 || my > dy + diag.height() + 3) {
				continue;
			}
			int sx = diagramScrollX.getOrDefault(diag.id(), 0);
			DiagramScrollbar bar = MarkdownRenderer.diagramScrollbar(getX() + PADDING + diag.x(), dy, diag, sx);
			if (mx >= bar.trackX() - 2 && mx < bar.trackX() + bar.trackWidth() + 2
					&& my >= bar.trackY() - 3 && my < bar.trackY() + bar.height() + 3) {
				return new DiagramScrollTarget(diag.id(), bar);
			}
		}
		return null;
	}

	private void handleHit(RenderedDocument.HitRegion hit) {
		boolean deadLink = hit.kind() == RenderedDocument.HitKind.WIKILINK && wikiLinkHandler == null
				&& hit.target() != null && !hit.target().isEmpty();
		if (!deadLink) {
			mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
		}
		switch (hit.kind()) {
			case EXTERNAL_LINK -> {
				try {
					URI uri = Util.parseAndValidateUntrustedUri(hit.target());
					ConfirmLinkScreen.confirmLinkNow(ownerScreen, uri);
				} catch (Exception ignored) {
				}
			}
			case WIKILINK -> {
				if ((hit.target() == null || hit.target().isEmpty()) && hit.anchor() != null) {
					scrollToAnchor(hit.anchor(), hit.flag());
				} else if (wikiLinkHandler != null) {
					wikiLinkHandler.onWikiLink(hit.target(), hit.anchor(), hit.flag());
				}
			}
			case FOLD_TOGGLE -> {
				int foldId = hit.intValue();
				if (foldId >= 0) {
					foldOverrides.flip(foldId);
					double prevScroll = scrollAmount();
					dirty = true;
					ensureLayout();
					setScrollAmount(Math.min(prevScroll, maxScrollAmount()));
				}
			}
			case TASK_TOGGLE -> {
				if (!previewMode && note != null) {
					if (note.toggleTaskLine(hit.intValue(), hit.charValue())) {
						double prevScroll = scrollAmount();
						dirty = true;
						ensureLayout();
						setScrollAmount(Math.min(prevScroll, maxScrollAmount()));
					}
				}
			}
			case FOOTNOTE -> {
				// Tooltip is shown on hover; clicking scrolls to bottom where footnotes live
				setScrollAmount(maxScrollAmount());
			}
		}
	}

	@Override
	protected void updateWidgetNarration(NarrationElementOutput output) {
		defaultButtonNarrationText(output);
	}

}
