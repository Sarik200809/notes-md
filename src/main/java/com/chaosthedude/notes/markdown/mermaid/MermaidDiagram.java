package com.chaosthedude.notes.markdown.mermaid;

import java.util.List;

/**
 * Pure-Java parsed AST and laid-out vector primitives for Mermaid diagrams.
 */
public final class MermaidDiagram {

	public static final int MAX_NODES = 150;

	public interface TextMeasurer {
		int width(String text);
		int lineHeight();
	}

	public sealed interface Parsed permits Flowchart, Sequence, Pie, Journey, Mindmap {
	}

	// ---- Flowchart AST ----

	public enum Direction {
		TD, BT, LR, RL
	}

	public enum NodeShape {
		RECT,          // [label]
		ROUNDED,       // (label)
		STADIUM,       // ([label])
		SUBROUTINE,    // [[label]]
		CYLINDER,      // [(label)]
		CIRCLE,        // ((label))
		DIAMOND,       // {label}
		HEXAGON,       // {{label}}
		ASYMMETRIC,    // >label]
		PARALLELOGRAM, // [/label/]
		TRAPEZOID,     // [\label\]
		ENTITY,        // erDiagram entity: first label line is a header, remaining lines are left-aligned attributes
		PLAIN          // mindmap default: text without a border
	}

	public enum EdgeStyle {
		SOLID,
		DOTTED,
		THICK
	}

	public record NodeStyle(Integer fillArgb, Integer strokeArgb, Integer textArgb) {
	}

	public record FlowNode(String id, String label, NodeShape shape, String subgraphId, NodeStyle style) {
		public FlowNode(String id, String label, NodeShape shape, String subgraphId) {
			this(id, label, shape, subgraphId, null);
		}
	}

	public record FlowEdge(String from, String to, String label, EdgeStyle style, boolean arrowEnd, boolean arrowStart, String edgeId) {
		public FlowEdge(String from, String to, String label, EdgeStyle style, boolean arrowEnd, boolean arrowStart) {
			this(from, to, label, style, arrowEnd, arrowStart, null);
		}
	}

	public record Subgraph(String id, String title, List<String> nodeIds, int depth) {
		public Subgraph(String id, String title, List<String> nodeIds) {
			this(id, title, nodeIds, 0);
		}
	}

	public record Flowchart(Direction direction, List<FlowNode> nodes, List<FlowEdge> edges, List<Subgraph> subgraphs) implements Parsed {
	}

	// ---- Sequence AST ----

	public record Participant(String id, String label, boolean actor) {
	}

	public sealed interface SeqItem permits SeqMessage, SeqNote {
	}

	public record SeqMessage(String from, String to, String text, boolean dashed, boolean arrow, boolean cross) implements SeqItem {
	}

	public record SeqNote(String placement, String from, String to, String text) implements SeqItem {
	}

	public record Sequence(List<Participant> participants, List<SeqItem> items, boolean autonumber) implements Parsed {
	}

	// ---- Pie AST ----

	public record PieSlice(String label, double value) {
	}

	public record Pie(String title, boolean showData, List<PieSlice> slices) implements Parsed {
	}

	// ---- User Journey AST ----

	public record JourneyTask(String text, int score, List<String> actors) {
	}

	public record JourneySection(String name, List<JourneyTask> tasks) {
	}

	public record Journey(String title, List<JourneySection> sections) implements Parsed {
	}

	// ---- Mindmap AST ----

	public record MindmapNode(String label, NodeShape shape, List<MindmapNode> children) {
	}

	public record Mindmap(MindmapNode root) implements Parsed {
	}

	// ---- Laid-out vector primitives (relative to diagram top-left) ----

	public record FillRect(int x, int y, int w, int h, int argb) {
	}

	public record OutlineRect(int x, int y, int w, int h, int argb, boolean dashed) {
	}

	public record TextDraw(int x, int y, String text, int argb, boolean bold) {
	}

	public record LayoutResult(
			int width,
			int height,
			List<FillRect> fills,
			List<OutlineRect> outlines,
			List<TextDraw> texts,
			List<NodeBox> debugNodeBoxes) {
	}

	/** Exposed for layout verification tests (no overlaps, deterministic layering). */
	public record NodeBox(String id, int layer, int x, int y, int w, int h) {
	}

	private MermaidDiagram() {
	}

}
