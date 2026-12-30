package dev.sarik.notesmd.markdown.mermaid;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import dev.sarik.notesmd.markdown.mermaid.MermaidDiagram.*;

/**
 * Pure-Java layout engine for Mermaid diagrams:
 * - Flowchart: simplified Sugiyama (DFS cycle-break, longest-path layering, dummy nodes, 4 barycenter sweeps, orthogonal edges, multi-line labels, classDef colors).
 * - Sequence: participants/actors, lifelines, message arrows, notes, autonumber.
 * - Pie: percentage bar list with colored bars.
 */
public final class MermaidLayout {

	private static final int NODE_BG = 0xCC1E2634;
	private static final int NODE_BORDER = 0xFF6FA3E0;
	private static final int NODE_DIAMOND_BG = 0xCC2A2338;
	private static final int NODE_DIAMOND_BORDER = 0xFFC58AF9;
	private static final int SUBGRAPH_BG = 0x3A3A4A64;
	private static final int SUBGRAPH_BORDER = 0xFF6B7F9E;
	private static final int EDGE_COLOR = 0xFFB8C7DC;
	private static final int EDGE_LABEL_BG = 0xDD151A24;
	private static final int TEXT_COLOR = 0xFFF0F4FA;
	private static final int MUTED_TEXT = 0xFFB0BEC5;

	private static final int[] PIE_COLORS = {
			0xFF5C9CE6, 0xFF66BB6A, 0xFFFFA726, 0xFFEF5350,
			0xFFAB47BC, 0xFF26C6DA, 0xFFD4E157, 0xFFEC407A
	};

	private MermaidLayout() {
	}

	public static LayoutResult layout(Parsed diagram, TextMeasurer measurer, int targetWidth) {
		if (diagram == null || measurer == null) {
			return null;
		}
		if (diagram instanceof Flowchart fc) {
			return layoutFlowchart(fc, measurer);
		}
		if (diagram instanceof Sequence seq) {
			return layoutSequence(seq, measurer);
		}
		if (diagram instanceof Pie pie) {
			return layoutPie(pie, measurer, Math.max(140, targetWidth));
		}
		if (diagram instanceof Journey journey) {
			return layoutJourney(journey, measurer, targetWidth);
		}
		if (diagram instanceof Mindmap mindmap) {
			return layoutMindmap(mindmap, measurer, targetWidth);
		}
		return null;
	}

	// =========================================================================
	// Flowchart (Simplified Sugiyama)
	// =========================================================================

	private static final class WorkNode {
		final String id;
		final String[] labelLines;
		final NodeShape shape;
		final NodeStyle style;
		final boolean dummy;
		int layer;
		int order;
		int w;
		int h;
		int x;
		int y;

		WorkNode(String id, String[] labelLines, NodeShape shape, NodeStyle style, boolean dummy, int w, int h) {
			this.id = id;
			this.labelLines = labelLines;
			this.shape = shape;
			this.style = style;
			this.dummy = dummy;
			this.w = w;
			this.h = h;
		}
	}

	private record WorkEdge(String from, String to, FlowEdge original, boolean reversed, List<String> chain) {
	}

	private static LayoutResult layoutFlowchart(Flowchart fc, TextMeasurer measurer) {
		int lh = measurer.lineHeight();
		int lineStep = lh + 1;
		int padX = 10;
		int padY = 5;
		int gapMain = 36;
		int gapCross = 18;
		int margin = 12;

		Map<String, WorkNode> nodes = new LinkedHashMap<>();
		for (FlowNode fn : fc.nodes()) {
			String[] lblLines = wrapLines(fn.label().split("\n", -1), measurer, MAX_FLOW_LABEL_WIDTH);
			int maxLineW = 0;
			for (String line : lblLines) {
				maxLineW = Math.max(maxLineW, measurer.width(line));
			}
			int extraW = (fn.shape() == NodeShape.DIAMOND || fn.shape() == NodeShape.HEXAGON) ? 14 : 0;
			int minW = fn.label().isBlank() ? 18 : 34;
			int w = Math.max(minW, maxLineW + padX * 2 + extraW);
			int textH = lblLines.length * lineStep - 1;
			if (fn.label().isBlank() && (fn.shape() == NodeShape.CIRCLE || fn.shape() == NodeShape.RECT)) {
				// [*] start/end states, fork/join bars and architecture junctions
				nodes.put(fn.id(), new WorkNode(fn.id(), new String[0], fn.shape(), fn.style(), false, 12, 12));
				continue;
			}
			int h = textH + padY * 2 + (fn.shape() == NodeShape.DIAMOND ? 4 : 0) + (fn.shape() == NodeShape.ENTITY && lblLines.length > 1 ? 4 : 0);
			nodes.put(fn.id(), new WorkNode(fn.id(), lblLines, fn.shape(), fn.style(), false, w, h));
		}

		// 1. DFS cycle-breaking (deterministic order following node insertion order)
		Map<String, List<FlowEdge>> rawOut = new LinkedHashMap<>();
		for (String id : nodes.keySet()) rawOut.put(id, new ArrayList<>());
		for (FlowEdge e : fc.edges()) {
			if (!e.from().equals(e.to()) && nodes.containsKey(e.from()) && nodes.containsKey(e.to())) {
				rawOut.get(e.from()).add(e);
			}
		}

		Set<String> visited = new HashSet<>();
		Set<String> inStack = new HashSet<>();
		Set<FlowEdge> backEdges = new HashSet<>();
		for (String id : nodes.keySet()) {
			if (!visited.contains(id)) {
				dfsCycleBreak(id, rawOut, visited, inStack, backEdges);
			}
		}

		// Build DAG adjacency
		Map<String, List<String>> dagOut = new LinkedHashMap<>();
		Map<String, List<String>> dagIn = new LinkedHashMap<>();
		for (String id : nodes.keySet()) {
			dagOut.put(id, new ArrayList<>());
			dagIn.put(id, new ArrayList<>());
		}
		List<WorkEdge> workEdges = new ArrayList<>();
		for (FlowEdge e : fc.edges()) {
			if (e.from().equals(e.to()) || !nodes.containsKey(e.from()) || !nodes.containsKey(e.to())) {
				continue;
			}
			boolean rev = backEdges.contains(e);
			String u = rev ? e.to() : e.from();
			String v = rev ? e.from() : e.to();
			dagOut.get(u).add(v);
			dagIn.get(v).add(u);
			workEdges.add(new WorkEdge(u, v, e, rev, new ArrayList<>()));
		}

		// 2. Longest-path layering (Kahn topological sort)
		Map<String, Integer> indeg = new HashMap<>();
		List<String> queue = new ArrayList<>();
		for (String id : nodes.keySet()) {
			int d = dagIn.get(id).size();
			indeg.put(id, d);
			if (d == 0) queue.add(id);
		}
		int maxLayer = 0;
		for (int qi = 0; qi < queue.size(); qi++) {
			String u = queue.get(qi);
			int lu = nodes.get(u).layer;
			for (String v : dagOut.get(u)) {
				WorkNode vn = nodes.get(v);
				if (vn.layer < lu + 1) {
					vn.layer = lu + 1;
					if (vn.layer > maxLayer) maxLayer = vn.layer;
				}
				int nd = indeg.get(v) - 1;
				indeg.put(v, nd);
				if (nd == 0) queue.add(v);
			}
		}

		// 3. Insert dummy nodes for edges spanning > 1 layer
		Map<String, List<String>> layeredOut = new HashMap<>();
		Map<String, List<String>> layeredIn = new HashMap<>();
		for (String id : nodes.keySet()) {
			layeredOut.put(id, new ArrayList<>());
			layeredIn.put(id, new ArrayList<>());
		}
		int dummyCounter = 0;
		for (WorkEdge we : workEdges) {
			int lFrom = nodes.get(we.from).layer;
			int lTo = nodes.get(we.to).layer;
			we.chain.add(we.from);
			String prev = we.from;
			for (int l = lFrom + 1; l < lTo; l++) {
				String did = "__dummy_" + (dummyCounter++);
				WorkNode dn = new WorkNode(did, new String[0], NodeShape.RECT, null, true, 6, 6);
				dn.layer = l;
				nodes.put(did, dn);
				layeredOut.put(did, new ArrayList<>());
				layeredIn.put(did, new ArrayList<>());
				layeredOut.get(prev).add(did);
				layeredIn.get(did).add(prev);
				we.chain.add(did);
				prev = did;
			}
			layeredOut.get(prev).add(we.to);
			layeredIn.get(we.to).add(prev);
			we.chain.add(we.to);
		}

		List<List<WorkNode>> layers = new ArrayList<>();
		for (int l = 0; l <= maxLayer; l++) layers.add(new ArrayList<>());
		for (WorkNode wn : nodes.values()) {
			layers.get(wn.layer).add(wn);
		}
		for (List<WorkNode> layer : layers) {
			for (int idx = 0; idx < layer.size(); idx++) {
				layer.get(idx).order = idx;
			}
		}

		// 4. 4 barycenter sweeps (down, up, down, up) to minimize crossings
		for (int sweep = 0; sweep < 4; sweep++) {
			boolean down = (sweep % 2 == 0);
			if (down) {
				for (int l = 1; l <= maxLayer; l++) {
					orderLayerByBarycenter(layers.get(l), layeredIn, nodes);
				}
			} else {
				for (int l = maxLayer - 1; l >= 0; l--) {
					orderLayerByBarycenter(layers.get(l), layeredOut, nodes);
				}
			}
		}

		// 5. Assign coordinates according to direction (TD, BT, LR, RL)
		boolean horizontal = (fc.direction() == Direction.LR || fc.direction() == Direction.RL);
		boolean reverse = (fc.direction() == Direction.BT || fc.direction() == Direction.RL);

		// Widen main gap between layers if edges carry labels
		boolean anyEdgeLabels = fc.edges().stream().anyMatch(e -> e.label() != null && !e.label().isEmpty());
		if (anyEdgeLabels) {
			// Make the inter-layer gap big enough for the widest (LR) / tallest (TD) edge label
			int maxLabelW = 0;
			int maxLabelLines = 0;
			for (FlowEdge e : fc.edges()) {
				if (e.label() == null || e.label().isEmpty()) continue;
				String[] el = wrapLines(e.label().split("\n", -1), measurer, MAX_FLOW_LABEL_WIDTH);
				maxLabelLines = Math.max(maxLabelLines, el.length);
				for (String line : el) maxLabelW = Math.max(maxLabelW, measurer.width(line));
			}
			gapMain = horizontal
					? Math.max(64, maxLabelW + 28)
					: Math.max(36, maxLabelLines * lineStep + 22);
		}

		int[] layerThickness = new int[layers.size()];
		for (int l = 0; l < layers.size(); l++) {
			int thick = 0;
			for (WorkNode wn : layers.get(l)) {
				thick = Math.max(thick, horizontal ? wn.w : wn.h);
			}
			layerThickness[l] = Math.max(thick, 10);
		}

		int maxSgDepth = 0;
		for (Subgraph sg : fc.subgraphs()) {
			if (sg.depth() + 1 > maxSgDepth) maxSgDepth = sg.depth() + 1;
		}
		int sgPad = maxSgDepth * 16;
		int cursorMain = margin + sgPad;
		int[] layerMainPos = new int[layers.size()];
		for (int idx = 0; idx < layers.size(); idx++) {
			int l = reverse ? (layers.size() - 1 - idx) : idx;
			layerMainPos[l] = cursorMain;
			cursorMain += layerThickness[l] + gapMain;
		}

		// Cross-axis placement: every subgraph gets its own contiguous band across all layers, so a
		// subgraph's box can never contain nodes that are not members of it.
		ClusterTree tree = buildClusterTree(fc, nodes, workEdges, layers);
		int padLead = horizontal ? lh + 8 : 8;
		int padTrail = 8;
		measureCluster(tree, ClusterTree.ROOT, horizontal, gapCross, padLead, padTrail, measurer, layers.size());
		Map<String, int[]> bands = new HashMap<>();
		placeCluster(tree, ClusterTree.ROOT, margin, horizontal, gapCross, padLead, layerMainPos, layerThickness, bands);

		// Emit primitives
		List<FillRect> fills = new ArrayList<>();
		List<OutlineRect> outlines = new ArrayList<>();
		List<TextDraw> texts = new ArrayList<>();
		List<NodeBox> debugBoxes = new ArrayList<>();

		int maxX = 0;
		int maxY = 0;

		// Subgraphs first (outer-to-inner)
		for (Subgraph sg : fc.subgraphs()) {
			int[] band = bands.get(sg.id());
			if (band == null) continue;
			int minMain = Integer.MAX_VALUE;
			int maxMain = Integer.MIN_VALUE;
			for (String nid : sg.nodeIds()) {
				WorkNode wn = nodes.get(nid);
				if (wn != null && !wn.dummy) {
					minMain = Math.min(minMain, horizontal ? wn.x : wn.y);
					maxMain = Math.max(maxMain, horizontal ? wn.x + wn.w : wn.y + wn.h);
				}
			}
			if (minMain >= maxMain) continue;
			int extra = (maxSgDepth - 1 - sg.depth()) * 10;
			int sx, sy, sw, sh;
			if (horizontal) {
				sx = Math.max(2, minMain - 8 - extra);
				sw = (maxMain - sx) + 8 + extra;
				sy = band[0];
				sh = band[1] - band[0];
			} else {
				sx = band[0];
				sw = band[1] - band[0];
				sy = Math.max(2, minMain - lh - 6 - extra);
				sh = (maxMain - sy) + 8 + extra;
			}
			fills.add(new FillRect(sx, sy, sw, sh, SUBGRAPH_BG));
			outlines.add(new OutlineRect(sx, sy, sw, sh, SUBGRAPH_BORDER, true));
			String sgTitle = sg.title();
			int titleMax = Math.max(0, sw - 8);
			while (!sgTitle.isEmpty() && measurer.width(sgTitle) > titleMax) sgTitle = sgTitle.substring(0, sgTitle.length() - 1);
			texts.add(new TextDraw(sx + 4, sy + 2, sgTitle, MUTED_TEXT, true));
			maxX = Math.max(maxX, sx + sw);
			maxY = Math.max(maxY, sy + sh);
		}

		// Node rectangles act as obstacles for edge labels
		List<int[]> labelObstacles = new ArrayList<>();
		for (WorkNode wn : nodes.values()) {
			if (!wn.dummy) labelObstacles.add(new int[] { wn.x, wn.y, wn.w, wn.h });
		}

		// Edges (orthogonal 1px/2px segments)
		for (WorkEdge we : workEdges) {
			FlowEdge orig = we.original;
			List<String> chain = new ArrayList<>(we.chain);
			if (we.reversed) {
				Collections.reverse(chain);
			}
			List<int[]> pts = new ArrayList<>();
			for (int ci = 0; ci < chain.size(); ci++) {
				WorkNode cur = nodes.get(chain.get(ci));
				if (ci == 0) {
					WorkNode next = nodes.get(chain.get(1));
					pts.add(anchorOut(cur, next, horizontal));
				} else if (ci == chain.size() - 1) {
					WorkNode prev = nodes.get(chain.get(ci - 1));
					pts.add(anchorIn(cur, prev, horizontal));
				} else {
					pts.add(new int[] { cur.x + cur.w / 2, cur.y + cur.h / 2 });
				}
			}
			boolean dashed = orig.style() == EdgeStyle.DOTTED;
			int thickness = orig.style() == EdgeStyle.THICK ? 2 : 1;
			int edgeColor = resolveEdgeColor(orig);
			for (int pi = 0; pi < pts.size() - 1; pi++) {
				int[] a = pts.get(pi);
				int[] b = pts.get(pi + 1);
				drawOrthogonalEdge(a[0], a[1], b[0], b[1], horizontal, dashed, thickness, edgeColor, fills);
			}
			if (orig.arrowEnd() && pts.size() >= 2) {
				int[] prev = pts.get(pts.size() - 2);
				int[] end = pts.get(pts.size() - 1);
				drawArrowHead(prev[0], prev[1], end[0], end[1], horizontal, edgeColor, fills);
			}
			if (orig.arrowStart() && pts.size() >= 2) {
				int[] start = pts.get(0);
				int[] next = pts.get(1);
				drawArrowHead(next[0], next[1], start[0], start[1], horizontal, edgeColor, fills);
			}
			if (orig.label() != null && !orig.label().isEmpty() && pts.size() >= 2) {
				int midIdx = pts.size() / 2;
				int[] a = pts.get(midIdx - 1);
				int[] b = pts.get(midIdx);
				int mx = (a[0] + b[0]) / 2;
				int my = (a[1] + b[1]) / 2;
				String[] eLines = wrapLines(orig.label().split("\n", -1), measurer, MAX_FLOW_LABEL_WIDTH);
				int lw = 0;
				for (String el : eLines) lw = Math.max(lw, measurer.width(el));
				int lhTotal = eLines.length * lineStep - 1;
				int lx = Math.max(2, mx - lw / 2 - 2);
				int ly = Math.max(2, my - lhTotal / 2 - 1);
				// Nudge the label along the segment's perpendicular until it no longer collides with nodes or other labels
				if (collides(labelObstacles, lx, ly, lw + 4, lhTotal + 2)) {
					// Nearest free spot on a small grid around the edge midpoint (Manhattan distance)
					int baseLx = lx;
					int baseLy = ly;
					int bestCost = Integer.MAX_VALUE;
					int sx = Math.max(8, lw / 2 + 6);
					for (int dxi = -2; dxi <= 2; dxi++) {
						for (int dy = -80; dy <= 80; dy += 4) {
							int cost = Math.abs(dxi * sx) + Math.abs(dy);
							if (cost >= bestCost) continue;
							int cx = Math.max(2, baseLx + dxi * sx);
							int cy = Math.max(2, baseLy + dy);
							if (!collides(labelObstacles, cx, cy, lw + 4, lhTotal + 2)) {
								bestCost = cost;
								lx = cx;
								ly = cy;
							}
						}
					}
				}
				labelObstacles.add(new int[] { lx, ly, lw + 4, lhTotal + 2 });
				fills.add(new FillRect(lx, ly, lw + 4, lhTotal + 2, EDGE_LABEL_BG));
				for (int li = 0; li < eLines.length; li++) {
					int elw = measurer.width(eLines[li]);
					texts.add(new TextDraw(lx + 2 + (lw - elw) / 2, ly + 1 + li * lineStep, eLines[li], TEXT_COLOR, false));
				}
				maxX = Math.max(maxX, lx + lw + 4);
				maxY = Math.max(maxY, ly + lhTotal + 2);
			}
		}

		// Nodes
		for (WorkNode wn : nodes.values()) {
			if (wn.dummy) continue;
			boolean special = (wn.shape == NodeShape.DIAMOND || wn.shape == NodeShape.HEXAGON);
			int bg = (wn.style != null && wn.style.fillArgb() != null)
					? wn.style.fillArgb()
					: (special ? NODE_DIAMOND_BG : NODE_BG);
			int border = (wn.style != null && wn.style.strokeArgb() != null)
					? wn.style.strokeArgb()
					: (special ? NODE_DIAMOND_BORDER : NODE_BORDER);
			int textCol = (wn.style != null && wn.style.textArgb() != null)
					? wn.style.textArgb()
					: TEXT_COLOR;

			fills.add(new FillRect(wn.x, wn.y, wn.w, wn.h, bg));
			outlines.add(new OutlineRect(wn.x, wn.y, wn.w, wn.h, border, false));
			if (wn.shape == NodeShape.ENTITY) {
				// Header band with the entity name, then left-aligned attribute rows
				int headerH = padY + lineStep + 1;
				fills.add(new FillRect(wn.x + 1, wn.y + 1, wn.w - 2, headerH - 1, (0x55 << 24) | (border & 0x00FFFFFF)));
				fills.add(new FillRect(wn.x, wn.y + headerH, wn.w, 1, border));
				String header = wn.labelLines.length > 0 ? wn.labelLines[0] : "";
				texts.add(new TextDraw(wn.x + (wn.w - measurer.width(header)) / 2, wn.y + padY, header, textCol, true));
				for (int li = 1; li < wn.labelLines.length; li++) {
					texts.add(new TextDraw(wn.x + padX, wn.y + headerH + 3 + (li - 1) * lineStep, wn.labelLines[li], MUTED_TEXT, false));
				}
				debugBoxes.add(new NodeBox(wn.id, wn.layer, wn.x, wn.y, wn.w, wn.h));
				maxX = Math.max(maxX, wn.x + wn.w);
				maxY = Math.max(maxY, wn.y + wn.h);
				continue;
			}
			if (wn.shape == NodeShape.SUBROUTINE) {
				fills.add(new FillRect(wn.x + 3, wn.y, 1, wn.h, border));
				fills.add(new FillRect(wn.x + wn.w - 4, wn.y, 1, wn.h, border));
			} else if (wn.shape == NodeShape.CYLINDER) {
				fills.add(new FillRect(wn.x, wn.y + 3, wn.w, 1, border));
			} else if (wn.shape == NodeShape.DIAMOND) {
				fills.add(new FillRect(wn.x + 1, wn.y + 1, 2, 2, border));
				fills.add(new FillRect(wn.x + wn.w - 3, wn.y + 1, 2, 2, border));
				fills.add(new FillRect(wn.x + 1, wn.y + wn.h - 3, 2, 2, border));
				fills.add(new FillRect(wn.x + wn.w - 3, wn.y + wn.h - 3, 2, 2, border));
			}

			int totalTextH = wn.labelLines.length * lineStep - 1;
			int ty = wn.y + (wn.h - totalTextH) / 2;
			for (int li = 0; li < wn.labelLines.length; li++) {
				String line = wn.labelLines[li];
				int tw = measurer.width(line);
				int tx = wn.x + (wn.w - tw) / 2;
				texts.add(new TextDraw(tx, ty + li * lineStep, line, textCol, false));
			}
			debugBoxes.add(new NodeBox(wn.id, wn.layer, wn.x, wn.y, wn.w, wn.h));

			maxX = Math.max(maxX, wn.x + wn.w);
			maxY = Math.max(maxY, wn.y + wn.h);
		}

		return new LayoutResult(maxX + margin, maxY + margin, fills, outlines, texts, debugBoxes);
	}

	private static final int MAX_FLOW_LABEL_WIDTH = 200;

	/** Word-wraps every line to maxWidth pixels, hard-breaking words that are wider on their own. */
	static String[] wrapLines(String[] lines, TextMeasurer measurer, int maxWidth) {
		List<String> out = new ArrayList<>();
		for (String line : lines) {
			out.addAll(wrap(line, measurer, maxWidth));
		}
		return out.toArray(new String[0]);
	}

	static List<String> wrap(String text, TextMeasurer measurer, int maxWidth) {
		List<String> out = new ArrayList<>();
		if (text == null || text.isEmpty() || measurer.width(text) <= maxWidth || maxWidth <= 0) {
			out.add(text == null ? "" : text);
			return out;
		}
		StringBuilder cur = new StringBuilder();
		for (String word : text.split(" ")) {
			String candidate = cur.length() == 0 ? word : cur + " " + word;
			if (measurer.width(candidate) <= maxWidth) {
				cur.setLength(0);
				cur.append(candidate);
				continue;
			}
			if (cur.length() > 0) {
				out.add(cur.toString());
				cur.setLength(0);
			}
			// Hard-break words that don't fit on a line by themselves
			String w = word;
			while (measurer.width(w) > maxWidth && w.length() > 1) {
				int cut = w.length() - 1;
				while (cut > 1 && measurer.width(w.substring(0, cut)) > maxWidth) cut--;
				out.add(w.substring(0, cut));
				w = w.substring(cut);
			}
			cur.append(w);
		}
		if (cur.length() > 0) out.add(cur.toString());
		return out;
	}

	// ---- Subgraph clustering for cross-axis placement ----

	private static final class Cluster {
		final String id;
		final String title;
		final List<String> children = new ArrayList<>();
		final List<WorkNode> direct = new ArrayList<>();
		final List<Object> segments = new ArrayList<>(); // List<WorkNode> (free run) or String (child cluster id)
		final List<Integer> segmentBreadth = new ArrayList<>();
		double key;
		int breadth;
		int contentBreadth;

		Cluster(String id, String title) {
			this.id = id;
			this.title = title;
		}
	}

	private static final class ClusterTree {
		static final String ROOT = "\u0000root";
		final Map<String, Cluster> clusters = new LinkedHashMap<>();
		final Map<String, String> parent = new HashMap<>();
	}

	private static ClusterTree buildClusterTree(Flowchart fc, Map<String, WorkNode> nodes, List<WorkEdge> workEdges,
			List<List<WorkNode>> layers) {
		ClusterTree tree = new ClusterTree();
		tree.clusters.put(ClusterTree.ROOT, new Cluster(ClusterTree.ROOT, ""));
		Map<String, Subgraph> byId = new LinkedHashMap<>();
		for (Subgraph sg : fc.subgraphs()) {
			if (!sg.nodeIds().isEmpty() && !byId.containsKey(sg.id())) byId.put(sg.id(), sg);
		}
		// Parent = deepest shallower subgraph that contains this subgraph's first member
		for (Subgraph sg : byId.values()) {
			tree.clusters.put(sg.id(), new Cluster(sg.id(), sg.title()));
			String parent = ClusterTree.ROOT;
			int best = -1;
			for (Subgraph other : byId.values()) {
				if (other != sg && other.depth() < sg.depth() && other.depth() > best
						&& other.nodeIds().containsAll(sg.nodeIds())) {
					parent = other.id();
					best = other.depth();
				}
			}
			tree.parent.put(sg.id(), parent);
		}
		for (Subgraph sg : byId.values()) {
			tree.clusters.get(tree.parent.get(sg.id())).children.add(sg.id());
		}

		// Innermost cluster for each real node
		Map<String, String> nodeCluster = new HashMap<>();
		Map<String, Integer> nodeDepth = new HashMap<>();
		for (Subgraph sg : byId.values()) {
			for (String nid : sg.nodeIds()) {
				if (nodes.containsKey(nid) && sg.depth() >= nodeDepth.getOrDefault(nid, -1)) {
					nodeCluster.put(nid, sg.id());
					nodeDepth.put(nid, sg.depth());
				}
			}
		}
		// Dummy nodes live in the lowest common cluster of their edge's endpoints
		for (WorkEdge we : workEdges) {
			if (we.chain.size() <= 2) continue;
			String lca = lowestCommonCluster(tree, nodeCluster.getOrDefault(we.from, ClusterTree.ROOT),
					nodeCluster.getOrDefault(we.to, ClusterTree.ROOT));
			for (int i = 1; i < we.chain.size() - 1; i++) nodeCluster.put(we.chain.get(i), lca);
		}
		for (List<WorkNode> layer : layers) {
			for (WorkNode wn : layer) {
				tree.clusters.get(nodeCluster.getOrDefault(wn.id, ClusterTree.ROOT)).direct.add(wn);
			}
		}
		return tree;
	}

	private static String lowestCommonCluster(ClusterTree tree, String a, String b) {
		Set<String> ancestors = new HashSet<>();
		for (String c = a; c != null; c = tree.parent.get(c)) ancestors.add(c);
		for (String c = b; c != null; c = tree.parent.get(c)) {
			if (ancestors.contains(c)) return c;
		}
		return ClusterTree.ROOT;
	}

	/** Returns the sum and count of normalised barycenter positions of all nodes under a cluster. */
	private static double[] clusterKeyStats(ClusterTree tree, String id, int[] layerSizes) {
		Cluster c = tree.clusters.get(id);
		double sum = 0;
		int count = 0;
		for (WorkNode wn : c.direct) {
			sum += (wn.order + 0.5) / Math.max(1, layerSizes[wn.layer]);
			count++;
		}
		for (String child : c.children) {
			double[] st = clusterKeyStats(tree, child, layerSizes);
			sum += st[0];
			count += (int) st[1];
		}
		c.key = count == 0 ? 0.5 : sum / count;
		return new double[] { sum, count };
	}

	private static void measureCluster(ClusterTree tree, String id, boolean horizontal, int gapCross,
			int padLead, int padTrail, TextMeasurer measurer, int layerCount) {
		int[] layerSizes = new int[layerCount];
		for (Cluster c : tree.clusters.values()) {
			for (WorkNode wn : c.direct) layerSizes[wn.layer]++;
		}
		clusterKeyStats(tree, id, layerSizes);
		measureClusterRec(tree, id, horizontal, gapCross, padLead, padTrail, measurer, layerSizes);
	}

	private static int measureClusterRec(ClusterTree tree, String id, boolean horizontal, int gapCross,
			int padLead, int padTrail, TextMeasurer measurer, int[] layerSizes) {
		Cluster c = tree.clusters.get(id);
		List<Object> items = new ArrayList<>(c.direct);
		items.addAll(c.children);
		items.sort((a, b) -> Double.compare(itemKey(tree, a, layerSizes), itemKey(tree, b, layerSizes)));

		c.segments.clear();
		c.segmentBreadth.clear();
		List<WorkNode> run = null;
		for (Object item : items) {
			if (item instanceof WorkNode wn) {
				if (run == null) {
					run = new ArrayList<>();
					c.segments.add(run);
				}
				run.add(wn);
			} else {
				run = null;
				c.segments.add(item);
			}
		}
		int total = 0;
		for (int i = 0; i < c.segments.size(); i++) {
			Object seg = c.segments.get(i);
			int b;
			if (seg instanceof String childId) {
				b = measureClusterRec(tree, childId, horizontal, gapCross, padLead, padTrail, measurer, layerSizes);
			} else {
				@SuppressWarnings("unchecked")
				List<WorkNode> nodesInRun = (List<WorkNode>) seg;
				b = runBreadth(nodesInRun, horizontal, gapCross, layerSizes.length);
			}
			c.segmentBreadth.add(b);
			total += b + (i > 0 ? gapCross : 0);
		}
		c.contentBreadth = total;
		if (id.equals(ClusterTree.ROOT)) {
			c.breadth = total;
		} else {
			int titleNeed = horizontal ? 0 : measurer.width(c.title) + 12;
			c.breadth = Math.max(total + padLead + padTrail, titleNeed);
		}
		return c.breadth;
	}

	private static double itemKey(ClusterTree tree, Object item, int[] layerSizes) {
		if (item instanceof WorkNode wn) {
			return (wn.order + 0.5) / Math.max(1, layerSizes[wn.layer]);
		}
		return tree.clusters.get((String) item).key;
	}

	private static int runBreadth(List<WorkNode> run, boolean horizontal, int gapCross, int layerCount) {
		int[] perLayer = new int[layerCount];
		int[] countPerLayer = new int[layerCount];
		for (WorkNode wn : run) {
			if (countPerLayer[wn.layer]++ > 0) perLayer[wn.layer] += gapCross;
			perLayer[wn.layer] += horizontal ? wn.h : wn.w;
		}
		int max = 0;
		for (int b : perLayer) max = Math.max(max, b);
		return max;
	}

	private static void placeCluster(ClusterTree tree, String id, int crossStart, boolean horizontal, int gapCross,
			int padLead, int[] layerMainPos, int[] layerThickness, Map<String, int[]> bands) {
		Cluster c = tree.clusters.get(id);
		boolean root = id.equals(ClusterTree.ROOT);
		int inner = root ? 0 : padLead;
		int slack = root ? 0 : Math.max(0, c.breadth - c.contentBreadth - padLead - 8) / 2;
		int cursor = crossStart + inner + slack;
		for (int i = 0; i < c.segments.size(); i++) {
			Object seg = c.segments.get(i);
			int segB = c.segmentBreadth.get(i);
			if (seg instanceof String childId) {
				placeCluster(tree, childId, cursor, horizontal, gapCross, padLead, layerMainPos, layerThickness, bands);
			} else {
				@SuppressWarnings("unchecked")
				List<WorkNode> run = (List<WorkNode>) seg;
				Map<Integer, List<WorkNode>> byLayer = new LinkedHashMap<>();
				for (WorkNode wn : run) byLayer.computeIfAbsent(wn.layer, k -> new ArrayList<>()).add(wn);
				for (Map.Entry<Integer, List<WorkNode>> en : byLayer.entrySet()) {
					int l = en.getKey();
					List<WorkNode> layerNodes = en.getValue();
					int b = 0;
					for (int k = 0; k < layerNodes.size(); k++) {
						b += (horizontal ? layerNodes.get(k).h : layerNodes.get(k).w) + (k > 0 ? gapCross : 0);
					}
					int cc = cursor + (segB - b) / 2;
					for (WorkNode wn : layerNodes) {
						if (horizontal) {
							wn.x = layerMainPos[l] + (layerThickness[l] - wn.w) / 2;
							wn.y = cc;
							cc += wn.h + gapCross;
						} else {
							wn.x = cc;
							wn.y = layerMainPos[l] + (layerThickness[l] - wn.h) / 2;
							cc += wn.w + gapCross;
						}
					}
				}
			}
			cursor += segB + gapCross;
		}
		bands.put(id, new int[] { crossStart, crossStart + c.breadth });
	}

	private static boolean collides(List<int[]> rects, int x, int y, int w, int h) {
		for (int[] r : rects) {
			if (x < r[0] + r[2] && x + w > r[0] && y < r[1] + r[3] && y + h > r[1]) return true;
		}
		return false;
	}

	private static int resolveEdgeColor(FlowEdge e) {
		return EDGE_COLOR;
	}

	private static void dfsCycleBreak(String u, Map<String, List<FlowEdge>> out,
			Set<String> visited, Set<String> inStack, Set<FlowEdge> backEdges) {
		visited.add(u);
		inStack.add(u);
		for (FlowEdge e : out.getOrDefault(u, Collections.emptyList())) {
			String v = e.to();
			if (inStack.contains(v)) {
				backEdges.add(e);
			} else if (!visited.contains(v)) {
				dfsCycleBreak(v, out, visited, inStack, backEdges);
			}
		}
		inStack.remove(u);
	}

	private static void orderLayerByBarycenter(List<WorkNode> layer, Map<String, List<String>> adj, Map<String, WorkNode> nodes) {
		if (layer.size() <= 1) return;
		Map<String, Double> weight = new HashMap<>();
		for (WorkNode wn : layer) {
			List<String> neighbors = adj.getOrDefault(wn.id, Collections.emptyList());
			if (neighbors.isEmpty()) {
				weight.put(wn.id, (double) wn.order);
			} else {
				double sum = 0.0;
				for (String nb : neighbors) {
					sum += nodes.get(nb).order;
				}
				weight.put(wn.id, sum / neighbors.size());
			}
		}
		layer.sort(Comparator.comparingDouble((WorkNode wn) -> weight.get(wn.id)).thenComparingInt(wn -> wn.order));
		for (int i = 0; i < layer.size(); i++) {
			layer.get(i).order = i;
		}
	}

	private static int[] anchorOut(WorkNode from, WorkNode to, boolean horizontal) {
		int fx = from.x + from.w / 2;
		int fy = from.y + from.h / 2;
		int tx = to.x + to.w / 2;
		int ty = to.y + to.h / 2;
		if (horizontal) {
			return tx >= fx ? new int[] { from.x + from.w, fy } : new int[] { from.x, fy };
		}
		return ty >= fy ? new int[] { fx, from.y + from.h } : new int[] { fx, from.y };
	}

	private static int[] anchorIn(WorkNode to, WorkNode from, boolean horizontal) {
		int fx = from.x + from.w / 2;
		int fy = from.y + from.h / 2;
		int tx = to.x + to.w / 2;
		int ty = to.y + to.h / 2;
		if (horizontal) {
			return fx <= tx ? new int[] { to.x, ty } : new int[] { to.x + to.w, ty };
		}
		return fy <= ty ? new int[] { tx, to.y } : new int[] { tx, to.y + to.h };
	}

	private static void drawOrthogonalEdge(int x1, int y1, int x2, int y2, boolean horizontal,
			boolean dashed, int thickness, int color, List<FillRect> fills) {
		if (horizontal) {
			int midX = (x1 + x2) / 2;
			drawHSeg(x1, midX, y1, dashed, thickness, color, fills);
			drawVSeg(midX, y1, y2, dashed, thickness, color, fills);
			drawHSeg(midX, x2, y2, dashed, thickness, color, fills);
		} else {
			int midY = (y1 + y2) / 2;
			drawVSeg(x1, y1, midY, dashed, thickness, color, fills);
			drawHSeg(x1, x2, midY, dashed, thickness, color, fills);
			drawVSeg(x2, midY, y2, dashed, thickness, color, fills);
		}
	}

	private static void drawHSeg(int x1, int x2, int y, boolean dashed, int thickness, int color, List<FillRect> fills) {
		int a = Math.min(x1, x2);
		int b = Math.max(x1, x2);
		if (b <= a) return;
		if (!dashed) {
			fills.add(new FillRect(a, y, b - a + 1, thickness, color));
		} else {
			for (int x = a; x <= b; x += 6) {
				int len = Math.min(3, b - x + 1);
				fills.add(new FillRect(x, y, len, thickness, color));
			}
		}
	}

	private static void drawVSeg(int x, int y1, int y2, boolean dashed, int thickness, int color, List<FillRect> fills) {
		int a = Math.min(y1, y2);
		int b = Math.max(y1, y2);
		if (b <= a) return;
		if (!dashed) {
			fills.add(new FillRect(x, a, thickness, b - a + 1, color));
		} else {
			for (int y = a; y <= b; y += 6) {
				int len = Math.min(3, b - y + 1);
				fills.add(new FillRect(x, y, thickness, len, color));
			}
		}
	}

	private static void drawArrowHead(int fromX, int fromY, int toX, int toY, boolean horizontal, int color, List<FillRect> fills) {
		if (horizontal) {
			int dir = toX >= fromX ? 1 : -1;
			fills.add(new FillRect(toX - dir * 3, toY - 2, 1, 5, color));
			fills.add(new FillRect(toX - dir * 2, toY - 1, 1, 3, color));
			fills.add(new FillRect(toX - dir, toY, 1, 1, color));
		} else {
			int dir = toY >= fromY ? 1 : -1;
			fills.add(new FillRect(toX - 2, toY - dir * 3, 5, 1, color));
			fills.add(new FillRect(toX - 1, toY - dir * 2, 3, 1, color));
			fills.add(new FillRect(toX, toY - dir, 1, 1, color));
		}
	}

	// =========================================================================
	// Sequence Diagram
	// =========================================================================

	private static LayoutResult layoutSequence(Sequence seq, TextMeasurer measurer) {
		int lh = measurer.lineHeight();
		int margin = 10;
		int boxPadX = 8;
		int boxH = lh + 8;
		int minColGap = 24;

		List<Participant> parts = seq.participants();
		Map<String, Integer> partIndex = new HashMap<>();
		int[] boxW = new int[parts.size()];
		for (int i = 0; i < parts.size(); i++) {
			Participant p = parts.get(i);
			partIndex.put(p.id(), i);
			String display = p.actor() ? "☺ " + p.label() : p.label();
			boxW[i] = Math.max(46, measurer.width(display) + boxPadX * 2);
		}

		int[] gapAfter = new int[parts.size()];
		for (int i = 0; i < parts.size(); i++) gapAfter[i] = minColGap;
		int msgNum = 1;
		for (SeqItem item : seq.items()) {
			if (item instanceof SeqMessage msg) {
				String lbl = seq.autonumber() ? (msgNum++ + ". " + msg.text()) : msg.text();
				int i1 = partIndex.getOrDefault(msg.from(), 0);
				int i2 = partIndex.getOrDefault(msg.to(), 0);
				if (Math.abs(i1 - i2) == 1) {
					int left = Math.min(i1, i2);
					int needed = measurer.width(lbl) + 18 - (boxW[left] + boxW[left + 1]) / 2;
					if (needed > gapAfter[left]) {
						gapAfter[left] = needed;
					}
				}
			}
		}

		int[] colCenterX = new int[parts.size()];
		int[] boxX = new int[parts.size()];
		int curX = margin;
		for (int i = 0; i < parts.size(); i++) {
			boxX[i] = curX;
			colCenterX[i] = curX + boxW[i] / 2;
			curX += boxW[i] + gapAfter[i];
		}

		List<FillRect> fills = new ArrayList<>();
		List<OutlineRect> outlines = new ArrayList<>();
		List<TextDraw> texts = new ArrayList<>();
		List<NodeBox> debugBoxes = new ArrayList<>();

		int topY = margin;
		int curY = topY + boxH + 14;
		int maxX = curX;

		List<Runnable> drawOps = new ArrayList<>();
		msgNum = 1;
		for (SeqItem item : seq.items()) {
			if (item instanceof SeqMessage msg) {
				int fi = partIndex.getOrDefault(msg.from(), 0);
				int ti = partIndex.getOrDefault(msg.to(), 0);
				int fx = colCenterX[fi];
				int tx = colCenterX[ti];
				String lbl = seq.autonumber() ? (msgNum++ + ". " + msg.text()) : msg.text();
				int y = curY;

				if (fi == ti) {
					int loopW = Math.max(26, measurer.width(lbl) + 8);
					int finalY = y;
					drawOps.add(() -> {
						texts.add(new TextDraw(fx + 6, finalY, lbl, TEXT_COLOR, false));
						int ly = finalY + lh + 2;
						drawHSeg(fx, fx + loopW, ly, msg.dashed(), 1, EDGE_COLOR, fills);
						drawVSeg(fx + loopW, ly, ly + 10, msg.dashed(), 1, EDGE_COLOR, fills);
						drawHSeg(fx, fx + loopW, ly + 10, msg.dashed(), 1, EDGE_COLOR, fills);
						drawArrowHead(fx + loopW, ly + 10, fx, ly + 10, true, EDGE_COLOR, fills);
					});
					maxX = Math.max(maxX, fx + loopW + margin);
					curY += lh + 20;
				} else {
					int finalY = y;
					drawOps.add(() -> {
						int tw = measurer.width(lbl);
						int mx = (fx + tx) / 2 - tw / 2;
						texts.add(new TextDraw(mx, finalY, lbl, TEXT_COLOR, false));
						int ay = finalY + lh + 3;
						drawHSeg(fx, tx, ay, msg.dashed(), 1, EDGE_COLOR, fills);
						if (msg.cross()) {
							int dir = tx >= fx ? 1 : -1;
							fills.add(new FillRect(tx - dir * 3, ay - 2, 5, 5, 0xFFEF5350));
						} else if (msg.arrow()) {
							drawArrowHead(fx, ay, tx, ay, true, EDGE_COLOR, fills);
						}
					});
					curY += lh + 14;
				}
			} else if (item instanceof SeqNote note) {
				int fi = partIndex.getOrDefault(note.from(), 0);
				int ti = partIndex.getOrDefault(note.to(), fi);
				int nw = measurer.width(note.text()) + 12;
				int nh = lh + 6;
				int nx;
				if (note.placement().equals("left of")) {
					nx = Math.max(4, colCenterX[fi] - nw - 6);
				} else if (note.placement().equals("right of")) {
					nx = colCenterX[fi] + 6;
				} else {
					int leftX = Math.min(colCenterX[fi], colCenterX[ti]);
					int rightX = Math.max(colCenterX[fi], colCenterX[ti]);
					nx = (leftX + rightX) / 2 - nw / 2;
				}
				int finalNx = Math.max(4, nx);
				int finalY = curY;
				drawOps.add(() -> {
					fills.add(new FillRect(finalNx, finalY, nw, nh, 0xCC3A3318));
					outlines.add(new OutlineRect(finalNx, finalY, nw, nh, 0xFFD4B04A, false));
					texts.add(new TextDraw(finalNx + 6, finalY + 3, note.text(), TEXT_COLOR, false));
				});
				maxX = Math.max(maxX, finalNx + nw + margin);
				curY += nh + 8;
			}
		}

		int lifelineBottom = curY + 6;

		for (int i = 0; i < parts.size(); i++) {
			drawVSeg(colCenterX[i], topY + boxH, lifelineBottom, true, 1, 0xFF5A6B82, fills);
		}

		for (int i = 0; i < parts.size(); i++) {
			Participant p = parts.get(i);
			String display = p.actor() ? "☺ " + p.label() : p.label();
			fills.add(new FillRect(boxX[i], topY, boxW[i], boxH, NODE_BG));
			outlines.add(new OutlineRect(boxX[i], topY, boxW[i], boxH, NODE_BORDER, false));
			int tw = measurer.width(display);
			texts.add(new TextDraw(boxX[i] + (boxW[i] - tw) / 2, topY + 4, display, TEXT_COLOR, true));
			debugBoxes.add(new NodeBox(p.id(), 0, boxX[i], topY, boxW[i], boxH));
		}

		for (Runnable op : drawOps) {
			op.run();
		}

		return new LayoutResult(maxX, lifelineBottom + margin, fills, outlines, texts, debugBoxes);
	}

	// =========================================================================
	// Pie Chart (Percentage Bar List)
	// =========================================================================

	private static LayoutResult layoutPie(Pie pie, TextMeasurer measurer, int targetWidth) {
		int lh = measurer.lineHeight();
		int margin = 10;
		int barH = lh + 4;
		int rowGap = 5;

		double total = 0.0;
		for (PieSlice s : pie.slices()) {
			total += s.value();
		}
		if (total <= 0.0) {
			total = 1.0;
		}

		List<FillRect> fills = new ArrayList<>();
		List<OutlineRect> outlines = new ArrayList<>();
		List<TextDraw> texts = new ArrayList<>();
		List<NodeBox> debugBoxes = new ArrayList<>();

		int curY = margin;
		int width = Math.max(160, Math.min(targetWidth, 340));
		int innerW = width - margin * 2;

		if (pie.title() != null && !pie.title().isEmpty()) {
			texts.add(new TextDraw(margin, curY, pie.title(), TEXT_COLOR, true));
			curY += lh + 6;
		}

		for (int i = 0; i < pie.slices().size(); i++) {
			PieSlice slice = pie.slices().get(i);
			double pct = (slice.value() / total) * 100.0;
			String pctStr = pie.showData()
					? String.format(Locale.ROOT, "%.1f%% (%.0f)", pct, slice.value())
					: String.format(Locale.ROOT, "%.1f%%", pct);

			int color = PIE_COLORS[i % PIE_COLORS.length];
			int barW = Math.max(2, (int) Math.round(innerW * (slice.value() / total)));
			int rowBarH = Math.max(6, barH);

			while (!pctStr.isEmpty() && measurer.width(pctStr) > innerW) pctStr = pctStr.substring(0, pctStr.length() - 1);
			int pctW = measurer.width(pctStr);
			String label = slice.label();
			int labelMax = Math.max(0, innerW - pctW - 8);
			while (!label.isEmpty() && measurer.width(label) > labelMax) label = label.substring(0, label.length() - 1);
			texts.add(new TextDraw(margin, curY, label, TEXT_COLOR, false));
			texts.add(new TextDraw(margin + innerW - pctW, curY, pctStr, MUTED_TEXT, false));
			curY += lh + 2;

			fills.add(new FillRect(margin, curY, innerW, rowBarH, 0x661C2430));
			fills.add(new FillRect(margin, curY, barW, rowBarH, color));
			outlines.add(new OutlineRect(margin, curY, innerW, rowBarH, 0x88445566, false));
			debugBoxes.add(new NodeBox(slice.label(), i, margin, curY, innerW, rowBarH));

			curY += rowBarH + rowGap;
		}

		return new LayoutResult(width, curY + margin, fills, outlines, texts, debugBoxes);
	}

	// =========================================================================
	// User Journey (vertical timeline of task cards grouped by section)
	// =========================================================================

	private static final int[] SECTION_COLORS = {
			0xFF5C9CE6, 0xFFAB47BC, 0xFF26A69A, 0xFFFFA726,
			0xFFEC407A, 0xFF7E57C2, 0xFF66BB6A, 0xFFEF5350
	};

	private static int scoreColor(int score) {
		return switch (score) {
			case 5 -> 0xFF66BB6A;
			case 4 -> 0xFF9CCC65;
			case 3 -> 0xFFFFCA28;
			case 2 -> 0xFFFFA726;
			case 1 -> 0xFFEF5350;
			default -> 0xFF9E9E9E;
		};
	}

	private static LayoutResult layoutJourney(Journey journey, TextMeasurer measurer, int targetWidth) {
		int lh = measurer.lineHeight();
		int lineStep = lh + 1;
		int margin = 6;
		int width = Math.max(110, Math.min(targetWidth, 420));
		int inner = width - margin * 2;
		int railX = margin + 3;
		int cardX = margin + 12;
		int cardW = width - margin - cardX;
		int pipsW = 5 * 5 + 4 * 2;

		List<FillRect> fills = new ArrayList<>();
		List<OutlineRect> outlines = new ArrayList<>();
		List<TextDraw> texts = new ArrayList<>();
		List<NodeBox> debugBoxes = new ArrayList<>();

		int y = margin;
		if (journey.title() != null && !journey.title().isEmpty()) {
			for (String line : wrap(journey.title(), measurer, inner)) {
				texts.add(new TextDraw(margin, y, line, TEXT_COLOR, true));
				y += lineStep;
			}
			y += 4;
		}

		int railTop = -1;
		int railBottom = -1;
		int taskIdx = 0;
		for (int si = 0; si < journey.sections().size(); si++) {
			JourneySection section = journey.sections().get(si);
			int color = SECTION_COLORS[si % SECTION_COLORS.length];
			if (!section.name().isEmpty()) {
				List<String> lines = wrap(section.name(), measurer, inner - 8);
				int h = lines.size() * lineStep + 4;
				fills.add(new FillRect(margin, y, inner, h, (0x55 << 24) | (color & 0x00FFFFFF)));
				fills.add(new FillRect(margin, y, 2, h, color));
				for (int k = 0; k < lines.size(); k++) {
					texts.add(new TextDraw(margin + 5, y + 2 + k * lineStep, lines.get(k), TEXT_COLOR, true));
				}
				y += h + 4;
			}
			for (JourneyTask task : section.tasks()) {
				List<String> textLines = wrap(task.text(), measurer, cardW - 8);
				List<String> actorLines = task.actors().isEmpty()
						? List.of()
						: wrap(String.join(", ", task.actors()), measurer, Math.max(20, cardW - 8 - pipsW - 5));
				int metaH = Math.max(1, actorLines.size()) * lineStep;
				int cardH = 3 + textLines.size() * lineStep + 2 + metaH + 1;

				fills.add(new FillRect(cardX, y, cardW, cardH, NODE_BG));
				outlines.add(new OutlineRect(cardX, y, cardW, cardH, (0xAA << 24) | (color & 0x00FFFFFF), false));
				fills.add(new FillRect(cardX, y, 2, cardH, color));
				for (int k = 0; k < textLines.size(); k++) {
					texts.add(new TextDraw(cardX + 5, y + 3 + k * lineStep, textLines.get(k), TEXT_COLOR, false));
				}
				int metaY = y + 3 + textLines.size() * lineStep + 2;
				int sc = scoreColor(task.score());
				for (int p = 0; p < 5; p++) {
					fills.add(new FillRect(cardX + 5 + p * 7, metaY + 1, 5, 5, p < task.score() ? sc : 0x44FFFFFF));
				}
				for (int k = 0; k < actorLines.size(); k++) {
					texts.add(new TextDraw(cardX + 5 + pipsW + 5, metaY + k * lineStep, actorLines.get(k), MUTED_TEXT, false));
				}

				int midY = y + cardH / 2;
				fills.add(new FillRect(railX + 2, midY, cardX - railX - 2, 1, 0x88B0BEC5));
				fills.add(new FillRect(railX - 2, midY - 2, 5, 5, sc));
				if (railTop < 0) railTop = midY;
				railBottom = midY;
				debugBoxes.add(new NodeBox("task" + (taskIdx++), si, cardX, y, cardW, cardH));
				y += cardH + 4;
			}
		}
		if (railTop >= 0 && railBottom > railTop) {
			fills.add(0, new FillRect(railX, railTop, 1, railBottom - railTop, 0x88B0BEC5));
		}
		return new LayoutResult(width, y + margin - 4, fills, outlines, texts, debugBoxes);
	}

	// =========================================================================
	// Mindmap (indented tree with elbow connectors; stays readable in narrow sidebars)
	// =========================================================================

	private static final class TreeCursor {
		int y;
		int maxX;
		int count;
	}

	private static LayoutResult layoutMindmap(Mindmap mindmap, TextMeasurer measurer, int targetWidth) {
		int margin = 6;
		int width = Math.max(110, Math.min(targetWidth, 480));
		List<FillRect> fills = new ArrayList<>();
		List<OutlineRect> outlines = new ArrayList<>();
		List<TextDraw> texts = new ArrayList<>();
		List<NodeBox> debugBoxes = new ArrayList<>();
		TreeCursor cur = new TreeCursor();
		cur.y = margin;
		layoutMindNode(mindmap.root(), 0, 0xFFFFD166, -1, -1, width, margin, measurer, cur, fills, outlines, texts, debugBoxes);
		return new LayoutResult(Math.max(width, cur.maxX + margin), cur.y + margin - 3, fills, outlines, texts, debugBoxes);
	}

	private static void layoutMindNode(MindmapNode node, int depth, int color, int parentConnX, int parentBottom,
			int width, int margin, TextMeasurer measurer, TreeCursor cur,
			List<FillRect> fills, List<OutlineRect> outlines, List<TextDraw> texts, List<NodeBox> debugBoxes) {
		int lineStep = measurer.lineHeight() + 1;
		int indent = 12;
		int x = margin + depth * indent;
		int avail = Math.max(30, width - margin - x);
		boolean boxed = depth <= 1 || node.shape() != NodeShape.PLAIN;
		int padX = boxed ? 4 : 2;
		List<String> lines = wrap(node.label(), measurer, avail - padX * 2);
		int textW = 0;
		for (String l : lines) textW = Math.max(textW, measurer.width(l));
		int boxW = Math.min(avail, textW + padX * 2);
		int boxH = lines.size() * lineStep + (boxed ? 5 : 1);
		int y = cur.y;

		if (parentConnX >= 0) {
			int midY = y + boxH / 2;
			int connColor = color;
			fills.add(new FillRect(parentConnX, parentBottom, 1, Math.max(1, midY - parentBottom + 1), connColor));
			fills.add(new FillRect(parentConnX, midY, Math.max(1, x - parentConnX), 1, connColor));
		}
		if (boxed) {
			int alpha = depth == 0 ? 0x66 : (depth == 1 ? 0x44 : 0x22);
			fills.add(new FillRect(x, y, boxW, boxH, NODE_BG));
			fills.add(new FillRect(x, y, boxW, boxH, (alpha << 24) | (color & 0x00FFFFFF)));
			outlines.add(new OutlineRect(x, y, boxW, boxH, color, false));
		}
		int textY = y + (boxed ? 3 : 0);
		for (int k = 0; k < lines.size(); k++) {
			texts.add(new TextDraw(x + padX, textY + k * lineStep, lines.get(k), depth <= 1 ? TEXT_COLOR : 0xFFDCE3EC, depth == 0));
		}
		debugBoxes.add(new NodeBox("mm" + (cur.count++), depth, x, y, boxW, boxH));
		cur.maxX = Math.max(cur.maxX, x + boxW);
		cur.y = y + boxH + 3;

		int connX = x + 4;
		int bottom = y + boxH;
		for (int i = 0; i < node.children().size(); i++) {
			int childColor = depth == 0 ? PIE_COLORS[i % PIE_COLORS.length] : color;
			layoutMindNode(node.children().get(i), depth + 1, childColor, connX, bottom,
					width, margin, measurer, cur, fills, outlines, texts, debugBoxes);
		}
	}

}
