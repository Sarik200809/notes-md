package dev.sarik.notesmd.gui;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import dev.sarik.notesmd.NotesMd;
import dev.sarik.notesmd.config.NotesConfig;
import dev.sarik.notesmd.markdown.MarkdownRenderer;
import dev.sarik.notesmd.markdown.MarkdownRenderer.DiagramScrollbar;
import dev.sarik.notesmd.markdown.RenderedDocument;
import dev.sarik.notesmd.markdown.RenderedDocument.DiagramOp;
import dev.sarik.notesmd.markdown.RenderedDocument.HitKind;
import dev.sarik.notesmd.markdown.RenderedDocument.HitRegion;
import dev.sarik.notesmd.note.Note;
import dev.sarik.notesmd.util.NoteGeometry;
import dev.sarik.notesmd.util.NoteGeometry.Corner;
import dev.sarik.notesmd.util.NoteGeometry.CornerResize;
import dev.sarik.notesmd.util.NoteGeometry.YAnchor;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.cursor.CursorType;
import com.mojang.blaze3d.platform.cursor.CursorTypes;

import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.util.Mth;

/**
 * Pinned note sidebar on the HUD. While the chat screen is open the sidebar becomes interactive:
 * mouse wheel scrolls it, Shift+wheel or dragging its scrollbar scrolls wide diagrams sideways,
 * the note body can be dragged to move it, and the edges or any of the four corner grips can be
 * dragged to resize it. Size and position are persisted in notes_md.json.
 */
@Environment(EnvType.CLIENT)
public final class PinnedNoteHud {

	private static final int PAD = 5;
	private static final int EDGE_GRAB = 6;
	private static final int GRIP = 10;
	private static final int SCROLL_STEP = 18;

	// SDL3 system cursor ids. org.lwjgl.sdl.SDLMouse is not on this project's compile classpath.
	private static final int SDL_SYSTEM_CURSOR_NWSE_RESIZE = 5;
	private static final int SDL_SYSTEM_CURSOR_NESW_RESIZE = 6;

	public static final double MIN_WIDTH_SCALE = 0.08;
	public static final double MAX_WIDTH_SCALE = 0.95;
	public static final double MIN_HEIGHT_SCALE = 0.10;
	public static final double MAX_HEIGHT_SCALE = 1.0;

	private enum Drag {
		NONE, WIDTH, HEIGHT, CORNER_TL, CORNER_TR, CORNER_BL, CORNER_BR, SCROLLBAR, DIAGRAM_SCROLLBAR, MOVE
	}

	private record DiagramScrollInfo(int id, DiagramScrollbar bar) {
	}

	private static int scrollY;
	private static final Map<Integer, Integer> diagramScrollX = new HashMap<>();
	private static Note lastNote;

	// Geometry of the last rendered frame (content box, excluding padding)
	private static boolean visible;
	private static int boxX;
	private static int boxY;
	private static int boxW;
	private static int boxH;
	private static int maxScroll;
	private static int contentHeight;
	private static RenderedDocument lastDoc;

	private static Drag drag = Drag.NONE;
	private static double dragGrabOffset;
	private static double dragGrabOffsetX;
	private static double dragOffsetX;
	private static double dragOffsetY;
	private static double dragFixedEdgeX;
	private static double dragFixedEdgeY;
	private static Corner dragCorner;
	private static double dragCornerFixedX;
	private static double dragCornerFixedY;
	private static boolean dragAnchoredX;
	private static boolean dragAnchoredY;
	private static boolean dragRightAnchored;
	private static boolean dragFromTop;
	private static YAnchor dragYAnchor;
	private static int dragDiagramId;
	private static DiagramScrollbar dragDiagramBar;
	private static boolean dirtyConfig;

	// Created on first use (render thread): SDL must be initialized before cursors can be created.
	private static CursorType nwseResizeCursor;
	private static CursorType neswResizeCursor;

	private PinnedNoteHud() {
	}

	private static CursorType nwseResizeCursor() {
		if (nwseResizeCursor == null) {
			nwseResizeCursor = createCursor(SDL_SYSTEM_CURSOR_NWSE_RESIZE, "notes_md_resize_nwse");
		}
		return nwseResizeCursor;
	}

	private static CursorType neswResizeCursor() {
		if (neswResizeCursor == null) {
			neswResizeCursor = createCursor(SDL_SYSTEM_CURSOR_NESW_RESIZE, "notes_md_resize_nesw");
		}
		return neswResizeCursor;
	}

	private static CursorType createCursor(int sdlId, String name) {
		try {
			return CursorType.createStandardCursor(sdlId, name, CursorTypes.RESIZE_ALL);
		} catch (RuntimeException | LinkageError e) {
			NotesMd.LOGGER.warn("No diagonal resize cursor on this system", e);
			return CursorTypes.RESIZE_ALL;
		}
	}

	/** Forgets the last drawn note and any drag in progress. */
	public static void clearCachedState() {
		endDrag();
		lastNote = null;
		lastDoc = null;
		visible = false;
		scrollY = 0;
		maxScroll = 0;
		contentHeight = 0;
		diagramScrollX.clear();
		dragDiagramBar = null;
		dragCorner = null;
	}

	public static void register() {
		ScreenEvents.AFTER_INIT.register((client, screen, scaledWidth, scaledHeight) -> {
			if (!(screen instanceof ChatScreen)) {
				return;
			}
			ScreenMouseEvents.allowMouseScroll(screen).register(PinnedNoteHud::onScroll);
			ScreenMouseEvents.allowMouseClick(screen).register(PinnedNoteHud::onClick);
			ScreenMouseEvents.allowMouseDrag(screen).register(PinnedNoteHud::onDrag);
			ScreenMouseEvents.allowMouseRelease(screen).register(PinnedNoteHud::onRelease);
			ScreenEvents.afterExtract(screen).register(PinnedNoteHud::afterChatExtract);
			ScreenEvents.remove(screen).register(s -> endDrag());
		});
	}

	// ---------------------------------------------------------------------
	// Rendering (called from HudMixin every frame)
	// ---------------------------------------------------------------------

	public static void render(GuiGraphicsExtractor gui, Minecraft mc) {
		visible = false;
		Note note = NotesMd.pinnedNote;
		if (note == null || !note.isValidScope()) {
			lastNote = null;
			return;
		}
		if (note != lastNote) {
			lastNote = note;
			scrollY = 0;
			diagramScrollX.clear();
		}

		final int screenW = mc.getWindow().getGuiScaledWidth();
		final int screenH = mc.getWindow().getGuiScaledHeight();
		final int maxWidth = Mth.floor(screenW * NotesConfig.pinnedWidthScale);
		final int maxHeight = Mth.floor(screenH * NotesConfig.pinnedHeightScale) - PAD * 2;
		final int lineHeight = mc.font.lineHeight;
		if (maxWidth <= 0 || maxHeight < lineHeight) {
			return;
		}

		final RenderedDocument doc = note.getOrBuildHudDocument(mc.font, maxWidth);
		if (doc == null || doc.contentHeight() <= 0) {
			return;
		}

		// Always use the configured size so resizing is visible in chat and while playing.
		final int renderWidth = maxWidth;
		final int renderHeight = Math.min(maxHeight, doc.contentHeight());
		final int renderX = noteX(renderWidth, screenW);
		final int renderY = noteY(renderHeight, screenH);

		contentHeight = doc.contentHeight();
		maxScroll = Math.max(0, contentHeight - renderHeight);
		scrollY = Mth.clamp(scrollY, 0, maxScroll);

		final int opacity = (int) (255.0F * mc.options.textBackgroundOpacity().get());
		gui.fill(renderX - PAD, renderY - PAD, renderX + renderWidth + PAD, renderY + renderHeight + PAD, opacity << 24);

		MarkdownRenderer.renderHud(gui, mc.font, doc, renderX, renderY, renderWidth, renderHeight, scrollY, diagramScrollX);

		if (maxScroll > 0) {
			int trackX = isRightAnchored() ? renderX + renderWidth + 2 : renderX - 4;
			int thumbH = Math.max(8, (int) ((long) renderHeight * renderHeight / contentHeight));
			int thumbY = renderY + (int) ((long) (renderHeight - thumbH) * scrollY / maxScroll);
			gui.fill(trackX, renderY, trackX + 2, renderY + renderHeight, 0x33FFFFFF);
			gui.fill(trackX, thumbY, trackX + 2, thumbY + thumbH, 0x8894A3B8);
		}

		visible = true;
		boxX = renderX;
		boxY = renderY;
		boxW = renderWidth;
		boxH = renderHeight;
		lastDoc = doc;
	}

	/** Draws hover highlights, the four resize grips, and the resize cursor on top of the open chat screen. */
	private static void afterChatExtract(Screen screen, GuiGraphicsExtractor gui, int mouseX, int mouseY, float partialTick) {
		if (!visible) {
			return;
		}
		int ox1 = boxX - PAD;
		int oy1 = boxY - PAD;
		int ox2 = boxX + boxW + PAD;
		int oy2 = boxY + boxH + PAD;

		Drag hover = drag != Drag.NONE ? drag : hitTest(mouseX, mouseY);
		boolean inside = mouseX >= ox1 && mouseX < ox2 && mouseY >= oy1 && mouseY < oy2;
		if (hover == Drag.NONE && inside && !(maxScroll > 0 && onScrollbar(mouseX, mouseY)) && diagramScrollAt(mouseX, mouseY) == null) {
			hover = Drag.MOVE;
		}
		if (inside || hover != Drag.NONE) {
			gui.outline(ox1, oy1, ox2 - ox1, oy2 - oy1, 0x66CBD5E1);
		}

		int edgeX = innerEdgeX();
		int edgeY = resizableEdgeY();
		int edgeColor = 0xFF7DD3FC;
		if (hover == Drag.WIDTH) {
			gui.fill(edgeX - 1, oy1, edgeX + 1, oy2, edgeColor);
		}
		if (hover == Drag.HEIGHT) {
			gui.fill(ox1, edgeY - 1, ox2, edgeY + 1, edgeColor);
		}
		if (isCorner(hover)) {
			Corner corner = cornerOf(hover);
			if (corner.right) {
				gui.fill(ox2 - 1, oy1, ox2 + 1, oy2, edgeColor);
			} else {
				gui.fill(ox1 - 1, oy1, ox1 + 1, oy2, edgeColor);
			}
			if (corner.bottom) {
				gui.fill(ox1, oy2 - 1, ox2, oy2 + 1, edgeColor);
			} else {
				gui.fill(ox1, oy1 - 1, ox2, oy1 + 1, edgeColor);
			}
		}

		// Dotted grips in all four corners, mirroring the old single grip's style.
		for (Corner corner : Corner.values()) {
			int cx = corner.right ? ox2 - 1 : ox1;
			int cy = corner.bottom ? oy2 - 1 : oy1;
			int sx = corner.right ? -1 : 1;
			int sy = corner.bottom ? -1 : 1;
			int gripColor = hover == dragForCorner(corner) ? edgeColor : 0xE2CBD5E1;
			gui.outline(sx > 0 ? cx : cx - GRIP + 1, sy > 0 ? cy : cy - GRIP + 1, GRIP, GRIP, 0x66FFFFFF);
			for (int d = 2; d < GRIP; d += 2) {
				for (int t = 0; t <= d; t += 2) {
					int px = cx + sx * (1 + t);
					int py = cy + sy * (1 + d - t);
					gui.fill(px, py, px + 1, py + 1, gripColor);
				}
			}
		}

		boolean overTask = drag == Drag.NONE && taskToggleAt(mouseX, mouseY) != null;
		if (hover == Drag.DIAGRAM_SCROLLBAR || (drag == Drag.NONE && diagramScrollAt(mouseX, mouseY) != null)) {
			gui.requestCursor(CursorTypes.RESIZE_EW);
		} else if (overTask && !isCorner(hover) && hover != Drag.WIDTH && hover != Drag.HEIGHT) {
			// Task checkboxes replace the body-move cursor; resize handles still take priority.
			gui.requestCursor(CursorTypes.POINTING_HAND);
		} else {
			switch (hover) {
				case WIDTH -> gui.requestCursor(CursorTypes.RESIZE_EW);
				case HEIGHT -> gui.requestCursor(CursorTypes.RESIZE_NS);
				case CORNER_TL, CORNER_BR -> gui.requestCursor(nwseResizeCursor());
				case CORNER_TR, CORNER_BL -> gui.requestCursor(neswResizeCursor());
				case MOVE -> gui.requestCursor(CursorTypes.RESIZE_ALL);
				default -> {
				}
			}
		}
	}

	// ---------------------------------------------------------------------
	// Input (only while ChatScreen is open)
	// ---------------------------------------------------------------------

	private static boolean onScroll(Screen screen, double mouseX, double mouseY, double scrollX, double scrollY) {
		if (!visible || !insideOuter(mouseX, mouseY)) {
			return true;
		}
		Minecraft mc = Minecraft.getInstance();
		if (mc.hasShiftDown() && lastDoc != null) {
			double docX = mouseX - boxX;
			double docY = mouseY - boxY + PinnedNoteHud.scrollY;
			RenderedDocument.DiagramOp diag = lastDoc.diagramAt(docX, docY);
			if (diag != null && diag.layout().width() > diag.clipWidth()) {
				int maxSX = diag.layout().width() - diag.clipWidth();
				int cur = diagramScrollX.getOrDefault(diag.id(), 0);
				double delta = (scrollY != 0 ? -scrollY : -scrollX) * 24.0;
				diagramScrollX.put(diag.id(), Mth.clamp((int) Math.round(cur + delta), 0, maxSX));
				return false;
			}
		}
		if (scrollY != 0) {
			PinnedNoteHud.scrollY = Mth.clamp((int) Math.round(PinnedNoteHud.scrollY - scrollY * SCROLL_STEP), 0, maxScroll);
		}
		// Consume the wheel over the sidebar so chat history doesn't scroll underneath.
		return false;
	}

	private static boolean onClick(Screen screen, MouseButtonEvent event) {
		// Minecraft 26.3 uses InputConstants.MOUSE_BUTTON_LEFT (1) for left click.
		if (!visible || event.button() != InputConstants.MOUSE_BUTTON_LEFT) {
			return true;
		}
		double mx = event.x();
		double my = event.y();
		Drag hit = hitTest(mx, my);
		if (hit != Drag.NONE) {
			drag = hit;
			if (hit == Drag.WIDTH) {
				dragRightAnchored = isRightAnchored();
				dragFixedEdgeX = dragRightAnchored ? boxX + boxW + PAD : boxX - PAD;
			}
			if (hit == Drag.HEIGHT) {
				dragFromTop = resizesFromTop();
				dragFixedEdgeY = dragFromTop ? boxY + boxH + PAD : boxY - PAD;
			}
			if (isCorner(hit)) {
				dragCorner = cornerOf(hit);
				int ox1 = boxX - PAD;
				int ox2 = boxX + boxW + PAD;
				int oy1 = boxY - PAD;
				int oy2 = boxY + boxH + PAD;
				dragCornerFixedX = dragCorner.right ? ox1 : ox2;
				dragCornerFixedY = dragCorner.bottom ? oy1 : oy2;
				dragAnchoredX = NotesConfig.pinnedNoteX < 0.0;
				dragAnchoredY = NotesConfig.pinnedNoteY < 0.0;
				dragRightAnchored = isRightAnchored();
				dragYAnchor = yAnchor();
			}
			return false;
		}
		DiagramScrollInfo diagram = diagramScrollAt(mx, my);
		if (diagram != null) {
			drag = Drag.DIAGRAM_SCROLLBAR;
			dragDiagramId = diagram.id();
			dragDiagramBar = diagram.bar();
			dragGrabOffsetX = Mth.clamp(mx - diagram.bar().thumbX(), 0.0, (double) diagram.bar().thumbWidth());
			return false;
		}
		if (maxScroll > 0 && onScrollbar(mx, my)) {
			drag = Drag.SCROLLBAR;
			int thumbH = Math.max(8, (int) ((long) boxH * boxH / contentHeight));
			int thumbY = boxY + (int) ((long) (boxH - thumbH) * scrollY / maxScroll);
			dragGrabOffset = (my >= thumbY && my < thumbY + thumbH) ? my - thumbY : thumbH / 2.0;
			applyScrollbarDrag(my);
			return false;
		}
		HitRegion task = taskToggleAt(mx, my);
		if (task != null) {
			// Toggle the checkbox only: consume the click without starting a move drag.
			if (NotesMd.pinnedNote != null) {
				NotesMd.pinnedNote.toggleTaskLine(task.intValue(), task.charValue());
			}
			return false;
		}
		if (insideOuter(mx, my)) {
			// Grab the note body to move it around; handles and scrollbars take priority.
			drag = Drag.MOVE;
			dragOffsetX = mx - boxX;
			dragOffsetY = my - boxY;
			return false;
		}
		return true;
	}

	private static boolean onDrag(Screen screen, MouseButtonEvent event, double dx, double dy) {
		if (drag == Drag.NONE) {
			return true;
		}
		Minecraft mc = Minecraft.getInstance();
		int screenW = mc.getWindow().getGuiScaledWidth();
		int screenH = mc.getWindow().getGuiScaledHeight();
		double mx = event.x();
		double my = event.y();

		if (drag == Drag.SCROLLBAR) {
			applyScrollbarDrag(my);
			return false;
		}
		if (drag == Drag.DIAGRAM_SCROLLBAR) {
			DiagramScrollbar bar = dragDiagramBar;
			diagramScrollX.put(dragDiagramId, NoteGeometry.scrollFromDrag(
					mx, dragGrabOffsetX, bar.trackX(), bar.trackWidth(), bar.thumbWidth(), bar.maxScroll()));
			return false;
		}
		if (drag == Drag.MOVE) {
			double x = normalize(mx - dragOffsetX, screenW, boxW);
			double y = normalize(my - dragOffsetY, screenH, boxH);
			if (Math.abs(x - NotesConfig.pinnedNoteX) > 1e-4 || Math.abs(y - NotesConfig.pinnedNoteY) > 1e-4) {
				NotesConfig.pinnedNoteX = x;
				NotesConfig.pinnedNoteY = y;
				dirtyConfig = true;
			}
			return false;
		}
		if (isCorner(drag)) {
			CornerResize resize = NoteGeometry.resizeFromCorner(dragCorner, dragCornerFixedX, dragCornerFixedY,
					mx, my, screenW, screenH, PAD, contentHeight,
					MIN_WIDTH_SCALE, MAX_WIDTH_SCALE, MIN_HEIGHT_SCALE, MAX_HEIGHT_SCALE);
			if (Math.abs(resize.widthScale() - NotesConfig.pinnedWidthScale) > 1e-4) {
				NotesConfig.pinnedWidthScale = resize.widthScale();
				dirtyConfig = true;
			}
			if (Math.abs(resize.heightScale() - NotesConfig.pinnedHeightScale) > 1e-4) {
				NotesConfig.pinnedHeightScale = resize.heightScale();
				dirtyConfig = true;
			}
			// An anchored layout only keeps the fixed edge on its own side (or the centre on Y).
			// Elsewhere, pin that edge by converting the axis to a custom top-left position.
			if ((!dragAnchoredX || !NoteGeometry.anchoredKeepsFixedX(dragRightAnchored, dragCorner))
					&& Math.abs(resize.normalizedX() - NotesConfig.pinnedNoteX) > 1e-4) {
				NotesConfig.pinnedNoteX = resize.normalizedX();
				dirtyConfig = true;
			}
			if ((!dragAnchoredY || !NoteGeometry.anchoredKeepsFixedY(dragYAnchor, dragCorner))
					&& Math.abs(resize.normalizedY() - NotesConfig.pinnedNoteY) > 1e-4) {
				NotesConfig.pinnedNoteY = resize.normalizedY();
				dirtyConfig = true;
			}
			return false;
		}
		if (drag == Drag.WIDTH) {
			// Resize relative to the fixed edge captured on mouse-down (works for moved notes too).
			double width = dragRightAnchored ? dragFixedEdgeX - mx - PAD * 2.0 : mx - dragFixedEdgeX - PAD * 2.0;
			double scale = Mth.clamp(width / screenW, MIN_WIDTH_SCALE, MAX_WIDTH_SCALE);
			if (Math.abs(scale - NotesConfig.pinnedWidthScale) > 1e-4) {
				NotesConfig.pinnedWidthScale = scale;
				dirtyConfig = true;
			}
			// A moved note is placed by its left edge, so move that to keep the right edge still
			if (NotesConfig.pinnedNoteX >= 0.0 && dragRightAnchored) {
				int newWidth = Mth.floor(screenW * NotesConfig.pinnedWidthScale);
				double x = NoteGeometry.adjustedPositionForEdgeResize(dragFixedEdgeX, newWidth, true, screenW, PAD);
				if (Math.abs(x - NotesConfig.pinnedNoteX) > 1e-4) {
					NotesConfig.pinnedNoteX = x;
					dirtyConfig = true;
				}
			}
		}
		if (drag == Drag.HEIGHT) {
			double outerHeight;
			if (NotesConfig.pinnedNoteY >= 0.0) {
				// A moved note is resized from the edge facing the middle of the screen.
				outerHeight = dragFromTop ? dragFixedEdgeY - my : my - dragFixedEdgeY;
			} else {
				String pos = position();
				if (pos.startsWith("top")) {
					outerHeight = my;
				} else if (pos.startsWith("bottom")) {
					outerHeight = screenH - my;
				} else {
					outerHeight = Math.abs(my - screenH / 2.0) * 2.0;
				}
			}
			// pinnedHeightScale covers the whole box including padding (see render()).
			double scale = Mth.clamp(outerHeight / screenH, MIN_HEIGHT_SCALE, MAX_HEIGHT_SCALE);
			if (Math.abs(scale - NotesConfig.pinnedHeightScale) > 1e-4) {
				NotesConfig.pinnedHeightScale = scale;
				dirtyConfig = true;
			}
			// Likewise the top edge moves to keep the bottom edge still
			if (NotesConfig.pinnedNoteY >= 0.0 && dragFromTop) {
				int newHeight = Math.max(0, Math.min(Mth.floor(screenH * NotesConfig.pinnedHeightScale) - PAD * 2, contentHeight));
				double y = NoteGeometry.adjustedPositionForEdgeResize(dragFixedEdgeY, newHeight, true, screenH, PAD);
				if (Math.abs(y - NotesConfig.pinnedNoteY) > 1e-4) {
					NotesConfig.pinnedNoteY = y;
					dirtyConfig = true;
				}
			}
		}
		// render() re-clamps a custom position whenever the box size changes, so the note stays on screen.
		return false;
	}

	private static boolean onRelease(Screen screen, MouseButtonEvent event) {
		if (drag == Drag.NONE) {
			return true;
		}
		endDrag();
		return false;
	}

	private static void endDrag() {
		drag = Drag.NONE;
		if (dirtyConfig) {
			dirtyConfig = false;
			NotesConfig.pinnedWidthScale = Math.round(NotesConfig.pinnedWidthScale * 1000.0) / 1000.0;
			NotesConfig.pinnedHeightScale = Math.round(NotesConfig.pinnedHeightScale * 1000.0) / 1000.0;
			NotesConfig.pinnedNoteX = NotesConfig.pinnedNoteX < 0.0 ? -1.0 : Math.round(NotesConfig.pinnedNoteX * 10000.0) / 10000.0;
			NotesConfig.pinnedNoteY = NotesConfig.pinnedNoteY < 0.0 ? -1.0 : Math.round(NotesConfig.pinnedNoteY * 10000.0) / 10000.0;
			NotesConfig.save();
		}
	}

	private static void applyScrollbarDrag(double mouseY) {
		int thumbH = Math.max(8, (int) ((long) boxH * boxH / Math.max(1, contentHeight)));
		int track = Math.max(1, boxH - thumbH);
		double frac = (mouseY - dragGrabOffset - boxY) / track;
		scrollY = Mth.clamp((int) Math.round(frac * maxScroll), 0, maxScroll);
	}

	// ---------------------------------------------------------------------
	// Geometry helpers
	// ---------------------------------------------------------------------

	private static String position() {
		return NotesConfig.pinnedNotePosition == null ? "center_right" : NotesConfig.pinnedNotePosition.toLowerCase(Locale.ROOT);
	}

	private static YAnchor yAnchor() {
		String pos = position();
		if (pos.startsWith("top")) {
			return YAnchor.TOP;
		}
		if (pos.startsWith("bottom")) {
			return YAnchor.BOTTOM;
		}
		return YAnchor.CENTER;
	}

	private static boolean isCorner(Drag value) {
		return value == Drag.CORNER_TL || value == Drag.CORNER_TR || value == Drag.CORNER_BL || value == Drag.CORNER_BR;
	}

	private static Corner cornerOf(Drag value) {
		return switch (value) {
			case CORNER_TL -> Corner.TL;
			case CORNER_TR -> Corner.TR;
			case CORNER_BL -> Corner.BL;
			case CORNER_BR -> Corner.BR;
			default -> null;
		};
	}

	private static Drag dragForCorner(Corner corner) {
		return switch (corner) {
			case TL -> Drag.CORNER_TL;
			case TR -> Drag.CORNER_TR;
			case BL -> Drag.CORNER_BL;
			case BR -> Drag.CORNER_BR;
		};
	}

	private static boolean isRightAnchored() {
		if (NotesConfig.pinnedNoteX >= 0.0) {
			return NotesConfig.pinnedNoteX >= 0.5;
		}
		return position().endsWith("right");
	}

	/**
	 * Bottom-anchored sidebars grow upward, so their resizable horizontal edge is the top one.
	 * A moved note in the lower half of the screen behaves the same way.
	 */
	private static boolean resizesFromTop() {
		if (NotesConfig.pinnedNoteY >= 0.0) {
			return NotesConfig.pinnedNoteY >= 0.5;
		}
		return position().startsWith("bottom");
	}

	private static int noteX(int noteWidth, int screenW) {
		return NoteGeometry.resolvePosition(NotesConfig.pinnedNoteX, screenW, noteWidth, PAD,
				position().endsWith("left") ? PAD : screenW - noteWidth - PAD);
	}

	private static int noteY(int noteHeight, int screenH) {
		return NoteGeometry.resolvePosition(NotesConfig.pinnedNoteY, screenH, noteHeight, PAD,
				anchoredY(noteHeight, screenH));
	}

	private static int anchoredY(int noteHeight, int screenH) {
		return switch (yAnchor()) {
			case TOP -> PAD;
			case BOTTOM -> screenH - noteHeight - PAD;
			case CENTER -> screenH / 2 - noteHeight / 2;
		};
	}

	private static double normalize(double pixel, int screenSize, int boxSize) {
		return NoteGeometry.normalizePosition(pixel, screenSize, boxSize, PAD);
	}

	private static int innerEdgeX() {
		return isRightAnchored() ? boxX - PAD : boxX + boxW + PAD;
	}

	private static int resizableEdgeY() {
		return resizesFromTop() ? boxY - PAD : boxY + boxH + PAD;
	}

	private static boolean insideOuter(double mx, double my) {
		return mx >= boxX - PAD && mx < boxX + boxW + PAD && my >= boxY - PAD && my < boxY + boxH + PAD;
	}

	private static boolean onScrollbar(double mx, double my) {
		int trackX = isRightAnchored() ? boxX + boxW + 2 : boxX - 4;
		return mx >= trackX - 2 && mx < trackX + 4 && my >= boxY && my < boxY + boxH;
	}

	/**
	 * Finds a task checkbox under the mouse, using the same document coordinates as MarkdownView.
	 * Only the content box is hit-tested, so padding, grips and the external scrollbar are excluded.
	 */
	private static HitRegion taskToggleAt(double mx, double my) {
		if (lastDoc == null || mx < boxX || mx >= boxX + boxW || my < boxY || my >= boxY + boxH) {
			return null;
		}
		HitRegion hit = lastDoc.hitTest(mx - boxX, my - boxY + scrollY);
		return hit != null && hit.kind() == HitKind.TASK_TOGGLE ? hit : null;
	}

	/** Finds a diagram horizontal scrollbar under the mouse, using the same geometry as the renderer. */
	private static DiagramScrollInfo diagramScrollAt(double mx, double my) {
		if (lastDoc == null) {
			return null;
		}
		for (DiagramOp diag : lastDoc.diagrams()) {
			if (diag.layout().width() <= diag.clipWidth()) {
				continue;
			}
			int dy = boxY + diag.y() - scrollY;
			if (my < dy - 3 || my > dy + diag.height() + 3) {
				continue;
			}
			int sx = diagramScrollX.getOrDefault(diag.id(), 0);
			DiagramScrollbar bar = MarkdownRenderer.diagramScrollbar(boxX + diag.x(), dy, diag, sx);
			if (mx >= bar.trackX() - 2 && mx < bar.trackX() + bar.trackWidth() + 2
					&& my >= bar.trackY() - 3 && my < bar.trackY() + bar.height() + 3) {
				return new DiagramScrollInfo(diag.id(), bar);
			}
		}
		return null;
	}

	private static Drag hitTest(double mx, double my) {
		if (!visible) {
			return Drag.NONE;
		}
		int ox1 = boxX - PAD;
		int oy1 = boxY - PAD;
		int ox2 = boxX + boxW + PAD;
		int oy2 = boxY + boxH + PAD;
		if (mx < ox1 - EDGE_GRAB || mx > ox2 + EDGE_GRAB || my < oy1 - EDGE_GRAB || my > oy2 + EDGE_GRAB) {
			return Drag.NONE;
		}
		// Corners take priority over the single edges (and, via onClick, the scrollbars and body).
		Corner corner = NoteGeometry.cornerAt(mx, my, ox1, oy1, ox2, oy2, GRIP, EDGE_GRAB);
		if (corner != null) {
			return dragForCorner(corner);
		}
		int ex = innerEdgeX();
		int ey = resizableEdgeY();
		if (Math.abs(mx - ex) <= EDGE_GRAB) {
			return Drag.WIDTH;
		}
		if (Math.abs(my - ey) <= EDGE_GRAB) {
			return Drag.HEIGHT;
		}
		return Drag.NONE;
	}

}
