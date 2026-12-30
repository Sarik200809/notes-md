package dev.sarik.notesmd.markdown;

import java.util.Map;

import dev.sarik.notesmd.markdown.RenderedDocument.*;
import dev.sarik.notesmd.markdown.mermaid.MermaidDiagram;
import dev.sarik.notesmd.util.NoteGeometry;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;

/**
 * Renders a pre-laid-out RenderedDocument using binary search over sorted arrays.
 * Zero per-frame allocations and zero font scaling.
 */
public final class MarkdownRenderer {

	/** Geometry of a Mermaid diagram's horizontal scrollbar, shared by rendering and mouse hit-testing. */
	public record DiagramScrollbar(int trackX, int trackY, int trackWidth, int thumbX, int thumbWidth, int height, int maxScroll) {
	}

	private MarkdownRenderer() {
	}

	/**
	 * Computes the scrollbar for an overflowing diagram. screenX/screenY are the diagram's on-screen origin
	 * after vertical scrolling; scrollX is the current horizontal offset.
	 */
	public static DiagramScrollbar diagramScrollbar(int screenX, int screenY, DiagramOp diag, int scrollX) {
		int clipW = diag.clipWidth();
		int thumbW = NoteGeometry.thumbWidth(clipW, diag.layout().width(), 16);
		int maxScroll = Math.max(1, diag.layout().width() - clipW);
		int thumbX = NoteGeometry.thumbX(screenX, clipW, thumbW, scrollX, maxScroll);
		return new DiagramScrollbar(screenX, screenY + diag.height() - 3, clipW, thumbX, thumbW, 2, maxScroll);
	}

	/**
	 * Renders the visible slice [scrollY, scrollY + viewHeight] of doc at screen origin (originX, originY - scrollY).
	 * Caller should enable scissor for the viewport rectangle before calling.
	 */
	public static void render(
			GuiGraphicsExtractor gui,
			Font font,
			RenderedDocument doc,
			int originX,
			int originY,
			int scrollY,
			int viewHeight,
			Map<Integer, Integer> diagramScrollX) {
		if (doc == null) {
			return;
		}
		renderVisible(gui, font, doc, originX, originY, scrollY, viewHeight, diagramScrollX, 0, 0);
	}

	private static void renderVisible(GuiGraphicsExtractor gui, Font font, RenderedDocument doc,
			int originX, int originY, int scrollY, int viewHeight,
			Map<Integer, Integer> diagramScrollX, int visTopOffset, int visBottomOffset) {
		int visTop = scrollY - visTopOffset;
		int visBottom = scrollY + viewHeight + visBottomOffset;

		// 1. Decos (sorted by y; note tall boxes can start above visTop, so scan conservatively)
		Deco[] decos = doc.decos();
		int decoEnd = upperBoundDeco(decos, visBottom);
		for (int i = 0; i < decoEnd; i++) {
			Deco d = decos[i];
			if (d.y() + d.height() < visTop) {
				continue;
			}
			int dx = originX + d.x();
			int dy = originY + d.y() - scrollY;
			if (d.outline()) {
				gui.outline(dx, dy, d.width(), d.height(), d.argb());
			} else {
				gui.fill(dx, dy, dx + d.width(), dy + d.height(), d.argb());
			}
		}

		// 2. Images
		ImageOp[] images = doc.images();
		for (int i = 0; i < images.length; i++) {
			ImageOp img = images[i];
			if (img.y() + img.height() < visTop || img.y() > visBottom) {
				continue;
			}
			int ix = originX + img.x();
			int iy = originY + img.y() - scrollY;
			MdImages.ImageEntry entry = MdImages.INSTANCE.getOrRequest(img.imagePath());
			if (entry != null && entry.state() == MdImages.State.READY && entry.textureId() != null) {
				gui.blit(RenderPipelines.GUI_TEXTURED, entry.textureId(),
						ix, iy, 0.0f, 0.0f,
						img.width(), img.height(),
						img.width(), img.height());
			} else {
				// Placeholder box
				gui.fill(ix, iy, ix + img.width(), iy + img.height(), 0x881C2430);
				gui.outline(ix, iy, img.width(), img.height(), 0xFF475569);
				String msg = (entry != null && entry.state() == MdImages.State.FAILED) ? tr("notes_md.md.imageFailed", "[Image failed]") : tr("notes_md.md.imageLoading", "Loading image...");
				String clipped = font.plainSubstrByWidth(msg, Math.max(0, img.width() - 8));
				int mw = font.width(clipped);
				gui.text(font, clipped, ix + Math.max(4, (img.width() - mw) / 2), iy + Math.max(4, (img.height() - font.lineHeight) / 2), 0xFF94A3B8, false);
			}
		}

		// 3. Mermaid diagrams (clipped horizontally with optional Shift+wheel scroll)
		DiagramOp[] diagrams = doc.diagrams();
		for (int i = 0; i < diagrams.length; i++) {
			DiagramOp diag = diagrams[i];
			if (diag.y() + diag.height() < visTop || diag.y() > visBottom) {
				continue;
			}
			int dx = originX + diag.x();
			int dy = originY + diag.y() - scrollY;
			int sx = (diagramScrollX != null) ? diagramScrollX.getOrDefault(diag.id(), 0) : 0;
			renderDiagram(gui, font, diag, dx, dy, sx);
		}

		// 4. Text rows (sorted by y -> binary search start & end!)
		TextRow[] rows = doc.textRows();
		int startIdx = lowerBoundText(rows, visTop - font.lineHeight - 4);
		for (int i = startIdx; i < rows.length; i++) {
			TextRow row = rows[i];
			if (row.y() > visBottom) {
				break;
			}
			if (row.y() + row.height() < visTop) {
				continue;
			}
			gui.text(font, row.text(), originX + row.x(), originY + row.y() - scrollY, row.defaultColor(), true);
		}
	}

	/**
	 * Renders a pinned HUD document into a viewport of viewWidth x viewHeight, scrolled by scrollY.
	 * Never crashes when viewHeight < lineHeight.
	 */
	public static void renderHud(
			GuiGraphicsExtractor gui,
			Font font,
			RenderedDocument doc,
			int originX,
			int originY,
			int viewWidth,
			int viewHeight,
			int scrollY,
			Map<Integer, Integer> diagramScrollX) {
		renderHud(gui, font, doc, originX, originY, viewWidth, viewHeight, scrollY, diagramScrollX,
				originY, originY + viewHeight);
	}

	public static void renderHud(
			GuiGraphicsExtractor gui,
			Font font,
			RenderedDocument doc,
			int originX,
			int originY,
			int viewWidth,
			int viewHeight,
			int scrollY,
			Map<Integer, Integer> diagramScrollX,
			int clipTopY,
			int clipBottomY) {
		if (doc == null || viewWidth <= 0 || viewHeight < font.lineHeight) {
			return;
		}
		gui.enableScissor(originX - 2, clipTopY, originX + viewWidth + 2, clipBottomY);
		int visTopOffset = Math.max(0, originY - clipTopY);
		int visBottomOffset = Math.max(0, clipBottomY - (originY + viewHeight));
		renderVisible(gui, font, doc, originX, originY, scrollY, viewHeight, diagramScrollX, visTopOffset, visBottomOffset);
		if (scrollY > 0) drawEdgeFade(gui, originX - 2, clipTopY, originX + viewWidth + 2, true);
		if (scrollY < Math.max(0, doc.contentHeight() - viewHeight)) {
			drawEdgeFade(gui, originX - 2, clipBottomY, originX + viewWidth + 2, false);
		}
		gui.disableScissor();
	}

	private static void drawEdgeFade(GuiGraphicsExtractor gui, int left, int edgeY, int right, boolean top) {
		int[] colors = { 0x55000000, 0x33000000, 0x16000000 };
		for (int i = 0; i < colors.length; i++) {
			int y0 = top ? edgeY + i * 2 : edgeY - 6 + i * 2;
			int color = top ? colors[i] : colors[colors.length - 1 - i];
			gui.fill(left, y0, right, y0 + 2, color);
		}
	}

	private static String tr(String key, String fallback, Object... args) {
		try {
			String localized = net.minecraft.client.resources.language.I18n.get(key, args);
			if (localized != null && !localized.equals(key)) {
				return localized;
			}
		} catch (Exception ignored) {
		}
		return String.format(fallback, args);
	}

	private static void renderDiagram(GuiGraphicsExtractor gui, Font font, DiagramOp diag, int screenX, int screenY, int scrollX) {
		MermaidDiagram.LayoutResult lr = diag.layout();
		int clipW = diag.clipWidth();
		int clipH = diag.height();

		gui.enableScissor(screenX, screenY, screenX + clipW, screenY + clipH);
		int baseX = screenX - scrollX;

		for (MermaidDiagram.FillRect f : lr.fills()) {
			gui.fill(baseX + f.x(), screenY + f.y(), baseX + f.x() + f.w(), screenY + f.y() + f.h(), f.argb());
		}
		for (MermaidDiagram.OutlineRect o : lr.outlines()) {
			if (!o.dashed()) {
				gui.outline(baseX + o.x(), screenY + o.y(), o.w(), o.h(), o.argb());
			} else {
				drawDashedOutline(gui, baseX + o.x(), screenY + o.y(), o.w(), o.h(), o.argb());
			}
		}
		for (MermaidDiagram.TextDraw t : lr.texts()) {
			gui.text(font, net.minecraft.network.chat.Component.literal(t.text()).withStyle(net.minecraft.network.chat.Style.EMPTY.withBold(t.bold())), baseX + t.x(), screenY + t.y(), t.argb(), false);
		}

		// Subtle horizontal scrollbar indicator if diagram overflows clipWidth
		if (lr.width() > clipW) {
			DiagramScrollbar bar = diagramScrollbar(screenX, screenY, diag, scrollX);
			gui.fill(bar.trackX(), bar.trackY(), bar.trackX() + bar.trackWidth(), bar.trackY() + bar.height(), 0x55334155);
			gui.fill(bar.thumbX(), bar.trackY(), bar.thumbX() + bar.thumbWidth(), bar.trackY() + bar.height(), 0xCC94A3B8);
		}

		gui.disableScissor();
	}

	private static void drawDashedOutline(GuiGraphicsExtractor gui, int x, int y, int w, int h, int argb) {
		for (int dx = 0; dx < w; dx += 6) {
			int len = Math.min(3, w - dx);
			gui.fill(x + dx, y, x + dx + len, y + 1, argb);
			gui.fill(x + dx, y + h - 1, x + dx + len, y + h, argb);
		}
		for (int dy = 0; dy < h; dy += 6) {
			int len = Math.min(3, h - dy);
			gui.fill(x, y + dy, x + 1, y + dy + len, argb);
			gui.fill(x + w - 1, y + dy, x + w, y + dy + len, argb);
		}
	}

	private static int lowerBoundText(TextRow[] rows, int minY) {
		int lo = 0;
		int hi = rows.length;
		while (lo < hi) {
			int mid = (lo + hi) >>> 1;
			if (rows[mid].y() < minY) {
				lo = mid + 1;
			} else {
				hi = mid;
			}
		}
		return lo;
	}

	private static int upperBoundDeco(Deco[] decos, int maxY) {
		int lo = 0;
		int hi = decos.length;
		while (lo < hi) {
			int mid = (lo + hi) >>> 1;
			if (decos[mid].y() <= maxY) {
				lo = mid + 1;
			} else {
				hi = mid;
			}
		}
		return lo;
	}

}
