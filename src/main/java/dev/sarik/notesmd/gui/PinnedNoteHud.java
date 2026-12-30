package dev.sarik.notesmd.gui;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import dev.sarik.notesmd.NotesMd;
import dev.sarik.notesmd.config.NotesConfig;
import dev.sarik.notesmd.markdown.MarkdownRenderer;
import dev.sarik.notesmd.markdown.MarkdownRenderer.DiagramScrollbar;
import dev.sarik.notesmd.markdown.RenderedDocument;
import dev.sarik.notesmd.markdown.RenderedDocument.Deco;
import dev.sarik.notesmd.markdown.RenderedDocument.DiagramOp;
import dev.sarik.notesmd.markdown.RenderedDocument.HitKind;
import dev.sarik.notesmd.markdown.RenderedDocument.HitRegion;
import dev.sarik.notesmd.markdown.RenderedDocument.ImageOp;
import dev.sarik.notesmd.markdown.RenderedDocument.ScrollAnchor;
import dev.sarik.notesmd.markdown.RenderedDocument.TextRow;
import dev.sarik.notesmd.note.Note;
import dev.sarik.notesmd.util.NoteGeometry;
import dev.sarik.notesmd.util.NoteGeometry.Handle;
import dev.sarik.notesmd.util.NoteGeometry.YAnchor;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.cursor.CursorType;
import com.mojang.blaze3d.platform.cursor.CursorTypes;

import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

/**
 * Pinned note sidebar on the HUD. While the chat screen is open the sidebar becomes interactive:
 * mouse wheel scrolls it, Shift+wheel or dragging its scrollbar scrolls wide diagrams sideways,
 * the note body can be dragged to move it (it snaps back to the dock positions unless Shift is held),
 * and any edge or corner can be dragged to resize it, or double-clicked to fit the content.
 * Size and position are persisted in notes_md.json.
 */
@Environment(EnvType.CLIENT)
public final class PinnedNoteHud {

	private static final int PAD = 5;
	private static final int SCROLL_STEP = 18;
	private static final int HEADER_HEIGHT = 12;
	/** Height of the outer box that is not content: header plus top and bottom padding. */
	private static final int CHROME_HEIGHT = PAD * 2 + HEADER_HEIGHT;
	private static final int BRACKET_ARM = 8;
	private static final int BRACKET_THICKNESS = 2;
	private static final int CORNER_DRAG_THRESHOLD = 4;
	private static final int MOVE_THRESHOLD = 3;
	private static final int SNAP_DISTANCE = 6;
	private static final int FIT_SNAP_DISTANCE = 6;
	private static final long DOUBLE_CLICK_NANOS = 300_000_000L;
	private static final int DOUBLE_CLICK_DISTANCE = 4;
	private static final double MAX_FIT_WIDTH_SCALE = 0.50;

	private static final int BG_COLOR = 0x80000000;
	private static final int BORDER_PLAYING = 0x22FFFFFF;
	private static final int BORDER_HOVER = 0x66FFFFFF;
	private static final int DIVIDER_COLOR = 0x22FFFFFF;
	private static final int BRACKET_COLOR = 0x88FFFFFF;
	private static final int HANDLE_HOVER = 0xFF7CC8FF;
	private static final int HANDLE_ACTIVE = 0xFFA5D8FF;
	private static final int LABEL_BG = 0xC0000000;
	private static final int UNPIN_DIM = 0x66C8CDD6;
	private static final int UNPIN_COLOR = 0xFFC8CDD6;
	private static final int UNPIN_HOVER = 0xFFFF7B72;

	// SDL3 system cursor ids. org.lwjgl.sdl.SDLMouse is not on this project's compile classpath.
	private static final int SDL_SYSTEM_CURSOR_NWSE_RESIZE = 5;
	private static final int SDL_SYSTEM_CURSOR_NESW_RESIZE = 6;

	public static final double MIN_WIDTH_SCALE = 0.08;
	public static final double MAX_WIDTH_SCALE = 0.95;
	public static final double MIN_HEIGHT_SCALE = 0.10;
	public static final double MAX_HEIGHT_SCALE = 1.0;

	private enum Drag {
		NONE, RESIZE, PENDING_MOVE, MOVE, SCROLLBAR, DIAGRAM_SCROLLBAR
	}

	private record DiagramScrollInfo(int id, DiagramScrollbar bar) {
	}

	/** The laid out note: document, content width and visible content height. */
	private record Layout(RenderedDocument doc, int width, int height) {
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
	/** Whether the note sits on the right half of the screen; decides the scrollbar side. */
	private static boolean rightSide;

	private static Drag drag = Drag.NONE;
	private static double dragStartMouseX;
	private static double dragStartMouseY;
	/** Scrollbar drags: mouse minus thumb. */
	private static double dragGrabOffset;
	/** Resize drags: mouse minus grabbed edge. */
	private static double dragGrabOffsetX;
	private static double dragGrabOffsetY;
	/** Move drags: mouse minus content box. */
	private static double dragOffsetX;
	private static double dragOffsetY;
	private static Handle dragHandle;
	private static int dragFixedX;
	private static int dragFixedY;
	private static boolean dragAnchoredX;
	private static boolean dragAnchoredY;
	private static boolean dragWidthActive;
	private static boolean dragHeightActive;
	private static boolean dragResized;
	private static ScrollAnchor dragScrollAnchor;
	private static int dragDiagramId;
	private static DiagramScrollbar dragDiagramBar;
	private static boolean dirtyConfig;

	private static Handle lastClickHandle;
	private static long lastClickNanos;
	private static double lastClickX;
	private static double lastClickY;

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
		dragHandle = null;
		dragScrollAnchor = null;
		lastClickHandle = null;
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
			dragScrollAnchor = null;
			diagramScrollX.clear();
		}

		final int screenW = mc.getWindow().getGuiScaledWidth();
		final int screenH = mc.getWindow().getGuiScaledHeight();
		// Always use the configured size so resizing is visible in chat and while playing.
		final Layout layout = layoutNote(mc.font, note, screenW, screenH);
		if (layout == null) {
			return;
		}
		final RenderedDocument doc = layout.doc();
		final int renderWidth = layout.width();
		final int renderHeight = layout.height();
		// Pin the opposite edge only now that the reflowed height is known, so it cannot wobble.
		if (drag == Drag.RESIZE && dragResized) {
			anchorFixedEdges(renderWidth, renderHeight, screenW, screenH);
		}
		final int renderX = noteX(renderWidth, screenW);
		final int renderY = noteY(renderHeight, screenH);
		if (drag != Drag.RESIZE && drag != Drag.MOVE) {
			rightSide = NotesConfig.pinnedNoteX >= 0.0
					? renderX + renderWidth / 2.0 >= screenW / 2.0
					: position().endsWith("right");
		}

		contentHeight = doc.contentHeight();
		maxScroll = Math.max(0, contentHeight - renderHeight);
		if (dragScrollAnchor != null) {
			// Keep the same text at the top while the note reflows; one more time after release.
			scrollY = doc.resolveScrollAnchor(dragScrollAnchor);
			if (drag != Drag.RESIZE) {
				dragScrollAnchor = null;
			}
		}
		scrollY = Mth.clamp(scrollY, 0, maxScroll);

		final int ox1 = renderX - PAD;
		final int oy1 = renderY - PAD - HEADER_HEIGHT;
		final int ox2 = renderX + renderWidth + PAD;
		final int oy2 = renderY + renderHeight + PAD;

		gui.fill(ox1, oy1, ox2, oy2, BG_COLOR);
		gui.outline(ox1, oy1, ox2 - ox1, oy2 - oy1, BORDER_PLAYING);
		gui.fill(ox1 + 1, oy1 + HEADER_HEIGHT + 1, ox2 - 1, oy1 + HEADER_HEIGHT + 2, DIVIDER_COLOR);

		int unpinReserve = mc.gui.screen() instanceof ChatScreen ? mc.font.width(unpinLabel()) + 8 : 0;
		GuiDraw.drawEllipsizedText(gui, mc.font, title(note), renderX, oy1 + 4, Math.max(16, renderWidth - unpinReserve), 0xFFFFFFFF, true);

		MarkdownRenderer.renderHud(gui, mc.font, doc, renderX, renderY, renderWidth, renderHeight, scrollY, diagramScrollX,
				oy1 + HEADER_HEIGHT + 2, oy2 - 1);

		if (maxScroll > 0) {
			int trackX = rightSide ? renderX + renderWidth + 2 : renderX - 4;
			int inset = NoteGeometry.scrollbarInset(renderHeight);
			int trackY = renderY + inset;
			int trackH = renderHeight - inset * 2;
			int thumbH = thumbHeight(renderHeight, contentHeight);
			int thumbY = trackY + (int) ((long) (trackH - thumbH) * scrollY / maxScroll);
			gui.fill(trackX, trackY, trackX + 2, trackY + trackH, 0x22FFFFFF);
			gui.fill(trackX, thumbY, trackX + 2, thumbY + thumbH, 0x88FFFFFF);
		}

		visible = true;
		boxX = renderX;
		boxY = renderY;
		boxW = renderWidth;
		boxH = renderHeight;
		lastDoc = doc;
	}

	/** Lays the note out at the configured size, or returns null when there is nothing to draw. */
	private static Layout layoutNote(Font font, Note note, int screenW, int screenH) {
		int width = NoteGeometry.scaledSize(screenW, NotesConfig.pinnedWidthScale, NoteGeometry.minWidthPx(screenW));
		int maxHeight = NoteGeometry.scaledSize(screenH, NotesConfig.pinnedHeightScale, NoteGeometry.minHeightPx(screenH))
				- CHROME_HEIGHT;
		if (width <= 0 || maxHeight < font.lineHeight) {
			return null;
		}
		RenderedDocument doc = note.getOrBuildHudDocument(font, width);
		if (doc == null || doc.contentHeight() <= 0) {
			return null;
		}
		return new Layout(doc, width, Math.min(maxHeight, doc.contentHeight()));
	}

	private static String title(Note note) {
		return note.getTitle() != null && !note.getTitle().isEmpty() ? note.getTitle() : "Note";
	}

	private static String unpinLabel() {
		return Component.translatable("notes_md.unpin").getString();
	}

	/** Draws the progressively revealed resize handles, the size label and the cursor on top of the chat screen. */
	private static void afterChatExtract(Screen screen, GuiGraphicsExtractor gui, int mouseX, int mouseY, float partialTick) {
		if (!visible) {
			return;
		}
		int ox1 = boxX - PAD;
		int oy1 = boxY - PAD - HEADER_HEIGHT;
		int ox2 = boxX + boxW + PAD;
		int oy2 = boxY + boxH + PAD;

		boolean resizing = drag == Drag.RESIZE;
		boolean overUnpin = drag == Drag.NONE && onUnpin(mouseX, mouseY);
		Handle hover = resizing ? dragHandle : (drag == Drag.NONE && !overUnpin ? handleAt(mouseX, mouseY) : null);
		boolean over = drag != Drag.NONE || hover != null || insideOuter(mouseX, mouseY);

		if (over) {
			gui.outline(ox1, oy1, ox2 - ox1, oy2 - oy1, BORDER_HOVER);
		}

		Minecraft mc = Minecraft.getInstance();
		String unpin = unpinLabel();
		int unpinX = boxX + boxW - mc.font.width(unpin);
		gui.text(mc.font, unpin, unpinX, oy1 + 4, overUnpin ? UNPIN_HOVER : over ? UNPIN_COLOR : UNPIN_DIM, true);

		if (over) {
			for (Handle handle : Handle.values()) {
				boolean hovered = handle == hover;
				// While resizing only the dragged handle stays on screen.
				if (resizing && !hovered) {
					continue;
				}
				int color = !hovered ? BRACKET_COLOR : resizing ? HANDLE_ACTIVE : HANDLE_HOVER;
				if (handle.isCorner()) {
					drawBracket(gui, handle, ox1, oy1, ox2, oy2, color);
				} else if (hovered) {
					drawEdge(gui, handle, ox1, oy1, ox2, oy2, color);
				}
			}
		}

		if (resizing) {
			drawSizeLabel(gui, mc.font, ox1, ox2, oy2);
		}

		if (overUnpin) {
			gui.requestCursor(CursorTypes.POINTING_HAND);
		} else if (drag == Drag.MOVE) {
			gui.requestCursor(CursorTypes.RESIZE_ALL);
		} else if (drag == Drag.DIAGRAM_SCROLLBAR) {
			gui.requestCursor(CursorTypes.RESIZE_EW);
		} else if (hover != null) {
			gui.requestCursor(cursorFor(hover));
		} else if (drag == Drag.NONE) {
			if (diagramScrollAt(mouseX, mouseY) != null) {
				gui.requestCursor(CursorTypes.RESIZE_EW);
			} else if (taskToggleAt(mouseX, mouseY) != null) {
				gui.requestCursor(CursorTypes.POINTING_HAND);
			}
		}
	}

	/** An L-shaped grip drawn inside the padding, so it never covers the note's text. */
	private static void drawBracket(GuiGraphicsExtractor gui, Handle corner, int x1, int y1, int x2, int y2, int color) {
		int hx = corner.dirX < 0 ? x1 : x2 - BRACKET_ARM;
		int hy = corner.dirY < 0 ? y1 : y2 - BRACKET_THICKNESS;
		int vx = corner.dirX < 0 ? x1 : x2 - BRACKET_THICKNESS;
		int vy = corner.dirY < 0 ? y1 + BRACKET_THICKNESS : y2 - BRACKET_ARM;
		gui.fill(hx, hy, hx + BRACKET_ARM, hy + BRACKET_THICKNESS, color);
		// The upright arm skips the shared square so translucent colors do not stack there.
		gui.fill(vx, vy, vx + BRACKET_THICKNESS, vy + BRACKET_ARM - BRACKET_THICKNESS, color);
	}

	private static void drawEdge(GuiGraphicsExtractor gui, Handle edge, int x1, int y1, int x2, int y2, int color) {
		switch (edge) {
			case LEFT -> gui.fill(x1, y1, x1 + BRACKET_THICKNESS, y2, color);
			case RIGHT -> gui.fill(x2 - BRACKET_THICKNESS, y1, x2, y2, color);
			case TOP -> gui.fill(x1, y1, x2, y1 + BRACKET_THICKNESS, color);
			case BOTTOM -> gui.fill(x1, y2 - BRACKET_THICKNESS, x2, y2, color);
			default -> {
			}
		}
	}

	private static void drawSizeLabel(GuiGraphicsExtractor gui, Font font, int x1, int x2, int y2) {
		String height = NotesConfig.pinnedHeightScale >= 0.999 ? "Fit" : Math.round(NotesConfig.pinnedHeightScale * 100) + "%";
		String label = Math.round(NotesConfig.pinnedWidthScale * 100) + "% \u00d7 " + height;
		int width = font.width(label);
		int x = (x1 + x2 - width) / 2;
		int y = y2 - font.lineHeight - 5;
		gui.fill(x - 3, y - 2, x + width + 3, y + font.lineHeight + 1, LABEL_BG);
		gui.text(font, label, x, y, 0xFFFFFFFF, false);
	}

	private static CursorType cursorFor(Handle handle) {
		if (!handle.isCorner()) {
			return handle.dirX != 0 ? CursorTypes.RESIZE_EW : CursorTypes.RESIZE_NS;
		}
		return handle.dirX * handle.dirY > 0 ? nwseResizeCursor() : neswResizeCursor();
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
			if (drag == Drag.RESIZE && lastDoc != null) {
				dragScrollAnchor = PinnedNoteHud.scrollY > 0 ? lastDoc.captureScrollAnchor(PinnedNoteHud.scrollY) : null;
			}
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
		if (onUnpin(mx, my)) {
			NotesMd.pinnedNote = null;
			clearCachedState();
			return false;
		}
		dragStartMouseX = mx;
		dragStartMouseY = my;
		Handle handle = handleAt(mx, my);
		if (handle != null) {
			if (isDoubleClick(handle, mx, my)) {
				fitToContent(handle);
			} else {
				startResize(handle, mx, my);
			}
			return false;
		}
		lastClickHandle = null;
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
			int inset = NoteGeometry.scrollbarInset(boxH);
			int thumbH = thumbHeight(boxH, contentHeight);
			int thumbY = boxY + inset + (int) ((long) (boxH - inset * 2 - thumbH) * scrollY / maxScroll);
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
			// Grab the note body to move it around; it only starts moving past a small threshold.
			drag = Drag.PENDING_MOVE;
			dragOffsetX = mx - boxX;
			dragOffsetY = my - boxY;
			return false;
		}
		return true;
	}

	private static boolean isDoubleClick(Handle handle, double mx, double my) {
		long now = System.nanoTime();
		boolean twice = handle == lastClickHandle && now - lastClickNanos <= DOUBLE_CLICK_NANOS
				&& Math.hypot(mx - lastClickX, my - lastClickY) <= DOUBLE_CLICK_DISTANCE;
		lastClickHandle = twice ? null : handle;
		lastClickNanos = now;
		lastClickX = mx;
		lastClickY = my;
		return twice;
	}

	/** Remembers the edges that must stay put while the given handle changes the size. */
	private static void captureResize(Handle handle) {
		dragHandle = handle;
		dragFixedX = handle.dirX > 0 ? boxX - PAD : boxX + boxW + PAD;
		dragFixedY = handle.dirY > 0 ? boxY - PAD - HEADER_HEIGHT : boxY + boxH + PAD;
		dragAnchoredX = NotesConfig.pinnedNoteX < 0.0;
		dragAnchoredY = NotesConfig.pinnedNoteY < 0.0;
		dragScrollAnchor = scrollY > 0 && lastDoc != null ? lastDoc.captureScrollAnchor(scrollY) : null;
		dragResized = false;
	}

	private static void startResize(Handle handle, double mx, double my) {
		captureResize(handle);
		drag = Drag.RESIZE;
		int edgeX = handle.dirX > 0 ? boxX + boxW + PAD : boxX - PAD;
		int edgeY = handle.dirY > 0 ? boxY + boxH + PAD : boxY - PAD - HEADER_HEIGHT;
		dragGrabOffsetX = mx - edgeX;
		dragGrabOffsetY = my - edgeY;
		// Corners wait for movement on each axis, so a width drag does not lock the automatic height.
		dragWidthActive = handle.dirX != 0 && !handle.isCorner();
		dragHeightActive = handle.dirY != 0 && !handle.isCorner();
	}

	/** Widest content the dragged side can reach while the opposite edge stays where it is. */
	private static int maxWidthPx(int screenW) {
		int room = dragHandle.dirX > 0 ? screenW - dragFixedX - PAD * 2 : dragFixedX - PAD * 2;
		return Math.min(Mth.floor(screenW * MAX_WIDTH_SCALE), room);
	}

	private static int minWidthPx(int screenW) {
		return Math.max(NoteGeometry.minWidthPx(screenW), Mth.ceil(screenW * MIN_WIDTH_SCALE));
	}

	private static void setWidthScale(double scale) {
		if (Math.abs(scale - NotesConfig.pinnedWidthScale) > 1e-7) {
			NotesConfig.pinnedWidthScale = scale;
			dirtyConfig = true;
			dragResized = true;
		}
	}

	private static void setHeightScale(double scale) {
		if (Math.abs(scale - NotesConfig.pinnedHeightScale) > 1e-7) {
			NotesConfig.pinnedHeightScale = scale;
			dirtyConfig = true;
			dragResized = true;
		}
	}

	private static void setPosition(double x, double y) {
		if (Math.abs(x - NotesConfig.pinnedNoteX) > 1e-7 || Math.abs(y - NotesConfig.pinnedNoteY) > 1e-7) {
			NotesConfig.pinnedNoteX = x;
			NotesConfig.pinnedNoteY = y;
			dirtyConfig = true;
		}
	}

	/**
	 * Keeps the edges opposite the dragged handle still. An anchored layout already does that for the
	 * edge on its own side; otherwise that axis becomes a custom position.
	 */
	private static void anchorFixedEdges(int width, int height, int screenW, int screenH) {
		double x = NotesConfig.pinnedNoteX;
		double y = NotesConfig.pinnedNoteY;
		int dirX = dragHandle.dirX;
		int dirY = dragHandle.dirY;
		if (dirX != 0 && !(dragAnchoredX && NoteGeometry.anchoredKeepsFixedX(position().endsWith("right"), dirX))) {
			int left = dirX > 0 ? dragFixedX + PAD : dragFixedX - PAD - width;
			x = NoteGeometry.normalizePosition(left, screenW, width, PAD);
		}
		if (dirY != 0 && !(dragAnchoredY && NoteGeometry.anchoredKeepsFixedY(yAnchor(), dirY))) {
			int top = dirY > 0 ? dragFixedY + PAD + HEADER_HEIGHT : dragFixedY - PAD - height;
			y = NoteGeometry.normalizePosition(top, screenH, height, PAD + HEADER_HEIGHT, PAD);
		}
		setPosition(x, y);
	}

	private static void applyResize(double mx, double my) {
		Minecraft mc = Minecraft.getInstance();
		Note note = NotesMd.pinnedNote;
		if (note == null) {
			return;
		}
		int screenW = mc.getWindow().getGuiScaledWidth();
		int screenH = mc.getWindow().getGuiScaledHeight();
		dragWidthActive |= dragHandle.dirX != 0 && Math.abs(mx - dragStartMouseX) >= CORNER_DRAG_THRESHOLD;
		dragHeightActive |= dragHandle.dirY != 0 && Math.abs(my - dragStartMouseY) >= CORNER_DRAG_THRESHOLD;

		if (dragWidthActive) {
			double width = NoteGeometry.draggedSize(dragHandle.dirX, dragFixedX, mx, dragGrabOffsetX) - PAD * 2;
			setWidthScale(NoteGeometry.dragScale(width, screenW, minWidthPx(screenW), maxWidthPx(screenW)));
		}
		if (dragHeightActive) {
			double outer = NoteGeometry.draggedSize(dragHandle.dirY, dragFixedY, my, dragGrabOffsetY);
			int min = Math.max(NoteGeometry.minHeightPx(screenH), Mth.ceil(screenH * MIN_HEIGHT_SCALE));
			int room = dragHandle.dirY > 0 ? screenH - dragFixedY : dragFixedY;
			int max = Math.max(min, Math.min(screenH, room));
			double scale = NoteGeometry.dragScale(outer, screenH, min, max);
			// The content height depends on the width just chosen.
			Layout layout = layoutNote(mc.font, note, screenW, screenH);
			if (layout != null
					&& Math.round(scale * screenH) >= layout.doc().contentHeight() + CHROME_HEIGHT - FIT_SNAP_DISTANCE) {
				scale = MAX_HEIGHT_SCALE;
			}
			setHeightScale(scale);
		}
		// Also done in render(); repeated here in case the button is released before the next frame.
		if (dragResized) {
			Layout layout = layoutNote(mc.font, note, screenW, screenH);
			if (layout != null) {
				anchorFixedEdges(layout.width(), layout.height(), screenW, screenH);
			}
		}
	}

	/** Double-click on a handle: fit the axes it controls to the note's content and save. */
	private static void fitToContent(Handle handle) {
		Minecraft mc = Minecraft.getInstance();
		Note note = NotesMd.pinnedNote;
		if (note == null) {
			return;
		}
		int screenW = mc.getWindow().getGuiScaledWidth();
		int screenH = mc.getWindow().getGuiScaledHeight();
		captureResize(handle);
		if (handle.dirX != 0) {
			int min = minWidthPx(screenW);
			int max = Math.max(min, Math.min(Mth.floor(screenW * MAX_FIT_WIDTH_SCALE), maxWidthPx(screenW)));
			RenderedDocument wide = note.getOrBuildHudDocument(mc.font, max);
			if (wide != null) {
				int titleWidth = mc.font.width(title(note)) + mc.font.width(unpinLabel()) + 8;
				int width = Math.max(titleWidth, naturalWidth(wide, max));
				setWidthScale(NoteGeometry.dragScale(width, screenW, min, max));
			}
		}
		if (handle.dirY != 0) {
			setHeightScale(MAX_HEIGHT_SCALE);
		}
		Layout layout = layoutNote(mc.font, note, screenW, screenH);
		if (dragResized && layout != null) {
			anchorFixedEdges(layout.width(), layout.height(), screenW, screenH);
		}
		saveIfDirty();
	}

	/** Width the laid out text really uses; full-width backgrounds and rules are ignored. */
	private static int naturalWidth(RenderedDocument doc, int layoutWidth) {
		int right = 0;
		for (TextRow row : doc.textRows()) {
			right = Math.max(right, row.x() + row.width() + 4);
		}
		for (ImageOp image : doc.images()) {
			right = Math.max(right, image.x() + image.width());
		}
		for (DiagramOp diagram : doc.diagrams()) {
			right = Math.max(right, diagram.x() + diagram.layout().width() + 2);
		}
		for (Deco deco : doc.decos()) {
			if (deco.x() + deco.width() < layoutWidth) {
				right = Math.max(right, deco.x() + deco.width());
			}
		}
		return Math.min(right, layoutWidth);
	}

	private static boolean onDrag(Screen screen, MouseButtonEvent event, double dx, double dy) {
		if (drag == Drag.NONE) {
			return true;
		}
		double mx = event.x();
		double my = event.y();
		// A real drag is not the first half of a double-click; a little jitter still is.
		if (Math.hypot(mx - dragStartMouseX, my - dragStartMouseY) > DOUBLE_CLICK_DISTANCE) {
			lastClickHandle = null;
		}

		if (drag == Drag.SCROLLBAR) {
			applyScrollbarDrag(my);
		} else if (drag == Drag.DIAGRAM_SCROLLBAR) {
			DiagramScrollbar bar = dragDiagramBar;
			diagramScrollX.put(dragDiagramId, NoteGeometry.scrollFromDrag(
					mx, dragGrabOffsetX, bar.trackX(), bar.trackWidth(), bar.thumbWidth(), bar.maxScroll()));
		} else if (drag == Drag.RESIZE) {
			applyResize(mx, my);
		} else {
			if (drag == Drag.PENDING_MOVE) {
				if (Math.hypot(mx - dragStartMouseX, my - dragStartMouseY) < MOVE_THRESHOLD) {
					return false;
				}
				drag = Drag.MOVE;
			}
			applyMove(mx - dragOffsetX, my - dragOffsetY);
		}
		return false;
	}

	/** Moves the note to the content position (px, py), snapping each axis back to its dock unless Shift is held. */
	private static void applyMove(double px, double py) {
		Minecraft mc = Minecraft.getInstance();
		int screenW = mc.getWindow().getGuiScaledWidth();
		int screenH = mc.getWindow().getGuiScaledHeight();
		int snapX = -1;
		int snapY = -1;
		String[] parts = position().split("_");
		if (!mc.hasShiftDown()) {
			snapX = NoteGeometry.snapIndex(px, SNAP_DISTANCE, PAD, screenW - boxW - PAD);
			int[] docks = { PAD + HEADER_HEIGHT, centeredY(boxH, screenH), screenH - boxH - PAD };
			snapY = NoteGeometry.snapIndex(py, SNAP_DISTANCE, docks);
			// A full-height note has all three docks in one place: keep the one it already uses.
			int current = yAnchor().ordinal();
			if (snapY >= 0 && Math.abs(docks[current] - docks[snapY]) <= 1) {
				snapY = current;
			}
		}
		if (snapX >= 0 || snapY >= 0) {
			String vertical = snapY >= 0 ? new String[] { "top", "center", "bottom" }[snapY] : parts[0];
			String horizontal = snapX >= 0 ? (snapX == 0 ? "left" : "right") : parts[parts.length - 1];
			String docked = vertical + "_" + horizontal;
			if (!docked.equals(NotesConfig.pinnedNotePosition)) {
				NotesConfig.pinnedNotePosition = docked;
				dirtyConfig = true;
			}
		}
		double x = snapX >= 0 ? -1.0 : NoteGeometry.normalizePosition(px, screenW, boxW, PAD);
		double y = snapY >= 0 ? -1.0
				: NoteGeometry.normalizePosition(py, screenH, boxH, PAD + HEADER_HEIGHT, PAD);
		setPosition(x, y);
	}

	private static boolean onRelease(Screen screen, MouseButtonEvent event) {
		// Releasing another button does not end a drag held with the left one
		if (drag == Drag.NONE || event.button() != InputConstants.MOUSE_BUTTON_LEFT) {
			return true;
		}
		endDrag();
		return false;
	}

	private static void endDrag() {
		drag = Drag.NONE;
		saveIfDirty();
	}

	private static void saveIfDirty() {
		if (dirtyConfig) {
			dirtyConfig = false;
			NotesConfig.pinnedWidthScale = NoteGeometry.roundScale(NotesConfig.pinnedWidthScale);
			NotesConfig.pinnedHeightScale = NoteGeometry.roundScale(NotesConfig.pinnedHeightScale);
			NotesConfig.pinnedNoteX = NotesConfig.pinnedNoteX < 0.0 ? -1.0 : Math.round(NotesConfig.pinnedNoteX * 10000.0) / 10000.0;
			NotesConfig.pinnedNoteY = NotesConfig.pinnedNoteY < 0.0 ? -1.0 : Math.round(NotesConfig.pinnedNoteY * 10000.0) / 10000.0;
			NotesConfig.save();
		}
	}

	private static int thumbHeight(int viewHeight, int content) {
		int track = viewHeight - NoteGeometry.scrollbarInset(viewHeight) * 2;
		return Math.min(track, Math.max(8, (int) ((long) track * viewHeight / Math.max(1, content))));
	}

	private static void applyScrollbarDrag(double mouseY) {
		int inset = NoteGeometry.scrollbarInset(boxH);
		int track = Math.max(1, boxH - inset * 2 - thumbHeight(boxH, contentHeight));
		double frac = (mouseY - dragGrabOffset - boxY - inset) / track;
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

	private static int noteX(int noteWidth, int screenW) {
		return NoteGeometry.resolvePosition(NotesConfig.pinnedNoteX, screenW, noteWidth, PAD,
				position().endsWith("left") ? PAD : screenW - noteWidth - PAD);
	}

	/** Content top. The header sits above it, so it needs extra room at the top of the screen. */
	private static int noteY(int noteHeight, int screenH) {
		return NoteGeometry.resolvePosition(NotesConfig.pinnedNoteY, screenH, noteHeight, PAD + HEADER_HEIGHT, PAD,
				anchoredY(noteHeight, screenH));
	}

	private static int anchoredY(int noteHeight, int screenH) {
		return switch (yAnchor()) {
			case TOP -> PAD + HEADER_HEIGHT;
			case BOTTOM -> screenH - noteHeight - PAD;
			case CENTER -> centeredY(noteHeight, screenH);
		};
	}

	private static int centeredY(int noteHeight, int screenH) {
		return screenH / 2 - (noteHeight + HEADER_HEIGHT) / 2 + HEADER_HEIGHT;
	}

	private static boolean insideOuter(double mx, double my) {
		return mx >= boxX - PAD && mx < boxX + boxW + PAD && my >= boxY - PAD - HEADER_HEIGHT && my < boxY + boxH + PAD;
	}

	private static boolean onUnpin(double mx, double my) {
		int unpinW = Minecraft.getInstance().font.width(unpinLabel());
		int unpinX = boxX + boxW - unpinW;
		int unpinY = boxY - PAD - HEADER_HEIGHT + 3;
		return mx >= unpinX - 2 && mx < unpinX + unpinW + 2 && my >= unpinY && my < unpinY + HEADER_HEIGHT;
	}

	private static boolean onScrollbar(double mx, double my) {
		int trackX = rightSide ? boxX + boxW + 2 : boxX - 4;
		int inset = NoteGeometry.scrollbarInset(boxH);
		return mx >= trackX - 2 && mx < trackX + 4 && my >= boxY + inset && my < boxY + boxH - inset;
	}

	/**
	 * Finds a task checkbox under the mouse, using the same document coordinates as MarkdownView.
	 * Hit-tests the content width over the whole area where rows are drawn, so grips and the external
	 * scrollbar are excluded.
	 */
	private static HitRegion taskToggleAt(double mx, double my) {
		if (lastDoc == null || mx < boxX || mx >= boxX + boxW || my < boxY - PAD + 2 || my >= boxY + boxH + PAD - 1) {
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

	/** Resize handle under the mouse. Corners win over the scrollbar, the scrollbar over the edges. */
	private static Handle handleAt(double mx, double my) {
		if (!visible) {
			return null;
		}
		Handle handle = NoteGeometry.handleAt(mx, my, boxX - PAD, boxY - PAD - HEADER_HEIGHT,
				boxX + boxW + PAD, boxY + boxH + PAD);
		if (handle != null && !handle.isCorner() && maxScroll > 0 && onScrollbar(mx, my)) {
			return null;
		}
		return handle;
	}

}
