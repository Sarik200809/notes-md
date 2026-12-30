package dev.sarik.notesmd.markdown.mermaid;

import static dev.sarik.notesmd.markdown.mermaid.MermaidDiagram.MAX_NODES;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import dev.sarik.notesmd.markdown.mermaid.MermaidDiagram.*;

/**
 * Parsers for the Mermaid diagram types beyond flowchart/sequence/pie.
 * stateDiagram, erDiagram and architecture are lowered onto the {@link Flowchart} AST so they reuse the
 * layered flowchart layout; journey and mindmap get dedicated, narrow-friendly vertical layouts.
 * Every parser returns null when it cannot make sense of the input, so the caller falls back to a code block.
 */
final class MermaidExtraParsers {

	private static final NodeStyle STATE_TERMINAL_STYLE = new NodeStyle(0xFFE2E8F0, 0xFFE2E8F0, 0xFF0F172A);
	private static final NodeStyle STATE_END_STYLE = new NodeStyle(0xFF0F172A, 0xFFE2E8F0, 0xFFE2E8F0);
	private static final NodeStyle NOTE_STYLE = new NodeStyle(0xDD3B3420, 0xFFE6C35C, 0xFFFDE68A);
	private static final NodeStyle ENTITY_STYLE = new NodeStyle(0xCC1B2333, 0xFF8BE9FD, 0xFFF0F4FA);

	private MermaidExtraParsers() {
	}

	// =========================================================================
	// stateDiagram / stateDiagram-v2  ->  Flowchart
	// =========================================================================

	private static final class Scope {
		final String id;
		final String title;
		final int depth;
		final List<String> nodeIds = new ArrayList<>();

		Scope(String id, String title, int depth) {
			this.id = id;
			this.title = title;
			this.depth = depth;
		}
	}

	private static final class FlowBuilder {
		final Map<String, FlowNode> nodes = new LinkedHashMap<>();
		final List<FlowEdge> edges = new ArrayList<>();
		final List<Subgraph> subgraphs = new ArrayList<>();
		final List<Scope> stack = new ArrayList<>();
		final Map<String, NodeStyle> classDefs = new HashMap<>();
		final Map<String, String> classAssignments = new HashMap<>();
		Direction direction = Direction.TD;

		String activeScope() {
			return stack.isEmpty() ? null : stack.get(stack.size() - 1).id;
		}

		/** Creates the node if absent (registering it in every enclosing scope); replaces the label when a better one is given. */
		void ensure(String id, String label, NodeShape shape, NodeStyle style) {
			FlowNode existing = nodes.get(id);
			if (existing == null) {
				nodes.put(id, new FlowNode(id, label != null ? label : id, shape, activeScope(), style));
				for (Scope sc : stack) {
					if (!sc.nodeIds.contains(id)) sc.nodeIds.add(id);
				}
				return;
			}
			if (label != null && !label.equals(id)) {
				nodes.put(id, new FlowNode(id, label, shape != NodeShape.RECT ? shape : existing.shape(), existing.subgraphId(),
						style != null ? style : existing.style()));
			}
		}

		void push(String id, String title) {
			stack.add(new Scope(id, title, stack.size()));
		}

		void pop() {
			if (!stack.isEmpty()) {
				Scope sc = stack.remove(stack.size() - 1);
				subgraphs.add(new Subgraph(sc.id, sc.title, sc.nodeIds, sc.depth));
			}
		}

		Flowchart build() {
			while (!stack.isEmpty()) pop();
			if (nodes.isEmpty() || nodes.size() > MAX_NODES) {
				return null;
			}
			List<FlowNode> styled = new ArrayList<>(nodes.size());
			for (FlowNode fn : nodes.values()) {
				String cls = classAssignments.get(fn.id());
				NodeStyle st = cls != null ? classDefs.get(cls) : null;
				styled.add(st != null ? new FlowNode(fn.id(), fn.label(), fn.shape(), fn.subgraphId(), st) : fn);
			}
			subgraphs.sort((a, b) -> Integer.compare(a.depth(), b.depth()));
			return new Flowchart(direction, styled, edges, subgraphs);
		}
	}

	static Flowchart parseState(List<String> lines) {
		FlowBuilder fb = new FlowBuilder();
		Set<String> composites = new HashSet<>();
		int noteSeq = 0;

		for (int li = 1; li < lines.size(); li++) {
			String s = lines.get(li);
			String lower = s.toLowerCase(Locale.ROOT);

			if (lower.startsWith("direction ")) {
				fb.direction = parseDirection(s.substring(10).trim(), fb.direction);
				continue;
			}
			if (s.equals("}")) {
				fb.pop();
				continue;
			}
			if (s.equals("--") || lower.startsWith("style ") || lower.startsWith("click ")
					|| lower.startsWith("accdescr") || lower.startsWith("acctitle") || lower.startsWith("title ")) {
				continue;
			}
			if (lower.startsWith("classdef ")) {
				MermaidParser.parseClassDef(s.substring(9).trim(), fb.classDefs);
				continue;
			}
			if (lower.startsWith("class ")) {
				MermaidParser.parseClassAssignment(s.substring(6).trim(), fb.classAssignments);
				continue;
			}

			if (lower.startsWith("note ")) {
				// note right of X : text   |   note left of X \n ... \n end note
				Matcher m = Pattern.compile("^note\\s+(?:left of|right of|over)\\s+([^:]+?)\\s*(?::(.*))?$", Pattern.CASE_INSENSITIVE).matcher(s);
				if (!m.matches()) continue;
				String target = m.group(1).trim();
				StringBuilder text = new StringBuilder();
				if (m.group(2) != null) {
					text.append(m.group(2).trim());
				} else {
					while (li + 1 < lines.size()) {
						String nl = lines.get(++li);
						if (nl.equalsIgnoreCase("end note")) break;
						if (text.length() > 0) text.append('\n');
						text.append(nl);
					}
				}
				String noteId = "__note_" + (noteSeq++);
				fb.ensure(target, null, NodeShape.ROUNDED, null);
				fb.ensure(noteId, decodeNewlines(MermaidParser.cleanLabel(MermaidParser.unquote(text.toString().trim()))), NodeShape.RECT, NOTE_STYLE);
				fb.edges.add(new FlowEdge(target, noteId, "", EdgeStyle.DOTTED, false, false));
				continue;
			}

			if (lower.startsWith("state ")) {
				String rest = s.substring(6).trim();
				boolean opens = rest.endsWith("{");
				if (opens) rest = rest.substring(0, rest.length() - 1).trim();
				String id;
				String label;
				NodeShape shape = NodeShape.ROUNDED;
				if (rest.startsWith("\"")) {
					int close = rest.indexOf('"', 1);
					if (close < 0) return null;
					label = rest.substring(1, close);
					String after = rest.substring(close + 1).trim();
					id = after.toLowerCase(Locale.ROOT).startsWith("as ") ? after.substring(3).trim() : sanitizeId(label);
				} else {
					String[] parts = rest.split("\\s+", 2);
					id = parts[0];
					label = id;
					if (parts.length > 1) {
						String extra = parts[1].trim();
						String le = extra.toLowerCase(Locale.ROOT);
						if (le.equals("<<choice>>")) {
							shape = NodeShape.DIAMOND;
							label = " ";
						} else if (le.equals("<<fork>>") || le.equals("<<join>>")) {
							label = " ";
						} else if (le.startsWith("as ")) {
							label = MermaidParser.unquote(extra.substring(3).trim());
						}
					}
				}
				label = decodeNewlines(MermaidParser.cleanLabel(label));
				if (opens) {
					composites.add(id);
					fb.push(id, label);
				} else {
					fb.ensure(id, label, shape, null);
				}
				continue;
			}

			int arrow = indexOutsideQuotes(s, "-->");
			if (arrow > 0) {
				String left = s.substring(0, arrow).trim();
				String right = s.substring(arrow + 3).trim();
				String label = "";
				int colon = indexOutsideQuotes(right, ":");
				if (colon >= 0) {
					label = decodeNewlines(MermaidParser.cleanLabel(MermaidParser.unquote(right.substring(colon + 1).trim())));
					right = right.substring(0, colon).trim();
				}
				String from = resolveStateRef(fb, left, true);
				String to = resolveStateRef(fb, right, false);
				if (from == null || to == null) return null;
				fb.edges.add(new FlowEdge(from, to, label, EdgeStyle.SOLID, true, false));
				continue;
			}

			int colon = indexOutsideQuotes(s, ":");
			if (colon > 0) {
				String id = stripClass(fb, s.substring(0, colon).trim());
				if (!isIdentifier(id)) continue;
				String desc = decodeNewlines(MermaidParser.cleanLabel(MermaidParser.unquote(s.substring(colon + 1).trim())));
				FlowNode existing = fb.nodes.get(id);
				if (existing != null && !existing.label().equals(id) && !existing.label().isBlank()) {
					desc = existing.label() + "\n" + desc;
				}
				fb.ensure(id, desc, NodeShape.ROUNDED, null);
				continue;
			}

			String id = stripClass(fb, s);
			if (isIdentifier(id)) {
				fb.ensure(id, id, NodeShape.ROUNDED, null);
			}
		}

		// Transitions that target a composite state are redirected to the composite's start node (or first child).
		if (!composites.isEmpty()) {
			Map<String, String> redirect = new HashMap<>();
			for (Subgraph sg : fb.subgraphs) {
				if (!composites.contains(sg.id())) continue;
				String start = "__start_" + sg.id();
				String target = fb.nodes.containsKey(start) ? start : (sg.nodeIds().isEmpty() ? null : sg.nodeIds().get(0));
				if (target != null) redirect.put(sg.id(), target);
			}
			if (!redirect.isEmpty()) {
				List<FlowEdge> fixed = new ArrayList<>(fb.edges.size());
				for (FlowEdge e : fb.edges) {
					String f = redirect.getOrDefault(e.from(), e.from());
					String t = redirect.getOrDefault(e.to(), e.to());
					fixed.add(new FlowEdge(f, t, e.label(), e.style(), e.arrowEnd(), e.arrowStart(), e.edgeId()));
				}
				fb.edges.clear();
				fb.edges.addAll(fixed);
				for (String comp : redirect.keySet()) {
					fb.nodes.remove(comp);
				}
			}
		}
		return fb.build();
	}

	private static String resolveStateRef(FlowBuilder fb, String ref, boolean source) {
		ref = stripClass(fb, ref);
		if (ref.equals("[*]")) {
			String scope = fb.activeScope() == null ? "root" : fb.activeScope();
			String id = (source ? "__start_" : "__end_") + scope;
			fb.ensure(id, " ", NodeShape.CIRCLE, source ? STATE_TERMINAL_STYLE : STATE_END_STYLE);
			return id;
		}
		if (!isIdentifier(ref)) {
			return null;
		}
		fb.ensure(ref, null, NodeShape.ROUNDED, null);
		return ref;
	}

	private static String stripClass(FlowBuilder fb, String ref) {
		int idx = ref.indexOf(":::");
		if (idx > 0) {
			String id = ref.substring(0, idx).trim();
			fb.classAssignments.put(id, ref.substring(idx + 3).trim());
			return id;
		}
		return ref.trim();
	}

	// =========================================================================
	// erDiagram  ->  Flowchart with ENTITY nodes
	// =========================================================================

	private static final Pattern ER_REL = Pattern.compile(
			"^(\"[^\"]+\"|[\\w\\-]+)\\s*([|}][o|]|o\\||\\|\\|)(--|\\.\\.)([o|][|{]|\\|\\|)\\s*(\"[^\"]+\"|[\\w\\-]+)\\s*:\\s*(.+)$");
	private static final Pattern ER_ENTITY_OPEN = Pattern.compile("^(\"[^\"]+\"|[\\w\\-]+)(?:\\s*\\[\\s*\"?([^\\]\"]*)\"?\\s*\\])?\\s*\\{\\s*(.*)$");
	private static final Pattern ER_ATTR = Pattern.compile("^([\\w\\-\\[\\]\\(\\),<>]+)\\s+([\\w\\-\\*\\[\\]]+)\\s*((?:PK|FK|UK)(?:\\s*,\\s*(?:PK|FK|UK))*)?\\s*(\"[^\"]*\")?$");

	static Flowchart parseEr(List<String> lines) {
		FlowBuilder fb = new FlowBuilder();
		Map<String, List<String>> attrs = new LinkedHashMap<>();
		Map<String, String> aliases = new HashMap<>();

		for (int li = 1; li < lines.size(); li++) {
			String s = lines.get(li);
			String lower = s.toLowerCase(Locale.ROOT);
			if (lower.startsWith("direction ")) {
				fb.direction = parseDirection(s.substring(10).trim(), fb.direction);
				continue;
			}
			if (lower.startsWith("title ") || lower.startsWith("style ") || lower.startsWith("classdef ") || lower.startsWith("class ")) {
				continue;
			}
			Matcher rel = ER_REL.matcher(s);
			if (rel.matches()) {
				String a = MermaidParser.unquote(rel.group(1));
				String b = MermaidParser.unquote(rel.group(5));
				attrs.computeIfAbsent(a, k -> new ArrayList<>());
				attrs.computeIfAbsent(b, k -> new ArrayList<>());
				String label = MermaidParser.cleanLabel(MermaidParser.unquote(rel.group(6).trim()));
				String card = cardinality(rel.group(2)) + " : " + cardinality(rel.group(4));
				EdgeStyle style = rel.group(3).equals("..") ? EdgeStyle.DOTTED : EdgeStyle.SOLID;
				fb.edges.add(new FlowEdge(a, b, label.isEmpty() ? card : label + "\n" + card, style, false, false));
				continue;
			}
			Matcher open = ER_ENTITY_OPEN.matcher(s);
			if (open.matches()) {
				String name = MermaidParser.unquote(open.group(1));
				if (open.group(2) != null && !open.group(2).isBlank()) aliases.put(name, open.group(2).trim());
				List<String> list = attrs.computeIfAbsent(name, k -> new ArrayList<>());
				String tail = open.group(3).trim();
				boolean closed = tail.endsWith("}");
				if (closed) {
					tail = tail.substring(0, tail.length() - 1).trim();
					if (!tail.isEmpty()) addErAttr(list, tail);
					continue;
				}
				if (!tail.isEmpty()) addErAttr(list, tail);
				while (li + 1 < lines.size()) {
					String al = lines.get(++li);
					if (al.equals("}")) break;
					if (al.endsWith("}")) {
						addErAttr(list, al.substring(0, al.length() - 1).trim());
						break;
					}
					addErAttr(list, al);
				}
				continue;
			}
			// Bare entity name
			String bare = MermaidParser.unquote(s);
			if (isIdentifier(bare)) {
				attrs.computeIfAbsent(bare, k -> new ArrayList<>());
			}
		}

		for (Map.Entry<String, List<String>> en : attrs.entrySet()) {
			StringBuilder label = new StringBuilder(aliases.getOrDefault(en.getKey(), en.getKey()));
			for (String a : en.getValue()) {
				label.append('\n').append(a);
			}
			fb.ensure(en.getKey(), label.toString(), NodeShape.ENTITY, ENTITY_STYLE);
		}
		return fb.build();
	}

	private static void addErAttr(List<String> list, String line) {
		String t = line.trim();
		if (t.isEmpty()) return;
		Matcher m = ER_ATTR.matcher(t);
		if (m.matches()) {
			StringBuilder sb = new StringBuilder(m.group(2)).append(": ").append(m.group(1));
			if (m.group(3) != null) sb.append(' ').append(m.group(3).replaceAll("\\s+", ""));
			list.add(sb.toString());
		} else {
			list.add(t);
		}
	}

	private static String cardinality(String token) {
		return switch (token) {
			case "||" -> "1";
			case "|o", "o|" -> "0..1";
			case "}|", "|{" -> "1..n";
			case "}o", "o{" -> "0..n";
			default -> token;
		};
	}

	// =========================================================================
	// architecture-beta  ->  Flowchart (groups = subgraphs, services = nodes)
	// =========================================================================

	private static final Pattern ARCH_DECL = Pattern.compile(
			"^(group|service)\\s+([\\w\\-]+)\\s*(?:\\(([^)]*)\\))?\\s*(?:\\[([^\\]]*)\\])?\\s*(?:in\\s+([\\w\\-]+))?$", Pattern.CASE_INSENSITIVE);
	private static final Pattern ARCH_JUNCTION = Pattern.compile("^junction\\s+([\\w\\-]+)\\s*(?:in\\s+([\\w\\-]+))?$", Pattern.CASE_INSENSITIVE);
	private static final Pattern ARCH_EDGE = Pattern.compile(
			"^([\\w\\-]+)(?:\\{group\\})?\\s*:\\s*([LRTB])\\s*(<)?-(?:\\[([^\\]]*)\\])?-(>)?\\s*([LRTB])\\s*:\\s*([\\w\\-]+)(?:\\{group\\})?$");

	static Flowchart parseArchitecture(List<String> lines) {
		Map<String, String> groupTitle = new LinkedHashMap<>();
		Map<String, String> groupParent = new HashMap<>();
		Map<String, String> nodeGroup = new LinkedHashMap<>();
		Map<String, String> groupEndpoints = new HashMap<>();
		Map<String, FlowNode> nodes = new LinkedHashMap<>();
		List<FlowEdge> edges = new ArrayList<>();
		int horizontal = 0;
		int vertical = 0;

		for (int li = 1; li < lines.size(); li++) {
			String s = lines.get(li);
			Matcher d = ARCH_DECL.matcher(s);
			if (d.matches()) {
				String kind = d.group(1).toLowerCase(Locale.ROOT);
				String id = d.group(2);
				String icon = d.group(3) == null ? "" : d.group(3).trim().toLowerCase(Locale.ROOT);
				String title = d.group(4) == null || d.group(4).isBlank() ? id : MermaidParser.cleanLabel(d.group(4).trim());
				String parent = d.group(5);
				if (kind.equals("group")) {
					groupTitle.put(id, title);
					if (parent != null) groupParent.put(id, parent);
				} else {
					nodes.put(id, new FlowNode(id, title, archShape(icon), parent));
					if (parent != null) nodeGroup.put(id, parent);
				}
				continue;
			}
			Matcher j = ARCH_JUNCTION.matcher(s);
			if (j.matches()) {
				String id = j.group(1);
				nodes.put(id, new FlowNode(id, " ", NodeShape.CIRCLE, j.group(2)));
				if (j.group(2) != null) nodeGroup.put(id, j.group(2));
				continue;
			}
			Matcher e = ARCH_EDGE.matcher(s);
			if (e.matches()) {
				String from = e.group(1);
				String to = e.group(7);
				if (s.substring(0, s.indexOf(':')).contains("{group}")) groupEndpoints.put(from, from);
				int lastColon = s.lastIndexOf(':');
				if (lastColon >= 0 && s.substring(lastColon).contains("{group}")) groupEndpoints.put(to, to);
				String label = e.group(4) == null ? "" : MermaidParser.cleanLabel(e.group(4).trim());
				boolean arrowStart = e.group(3) != null;
				boolean arrowEnd = e.group(5) != null;
				for (String side : new String[] { e.group(2), e.group(6) }) {
					if (side.equals("L") || side.equals("R")) horizontal++;
					else vertical++;
				}
				// "a:L <-- R:b" reads right-to-left; normalise so the layered layout flows the same way as the sides.
				if (e.group(2).equals("L") && e.group(6).equals("R")) {
					edges.add(new FlowEdge(to, from, label, EdgeStyle.SOLID, arrowStart, arrowEnd));
				} else if (e.group(2).equals("T") && e.group(6).equals("B")) {
					edges.add(new FlowEdge(to, from, label, EdgeStyle.SOLID, arrowStart, arrowEnd));
				} else {
					edges.add(new FlowEdge(from, to, label, EdgeStyle.SOLID, arrowEnd, arrowStart));
				}
				nodes.putIfAbsent(from, new FlowNode(from, from, NodeShape.RECT, null));
				nodes.putIfAbsent(to, new FlowNode(to, to, NodeShape.RECT, null));
			}
		}
		if (!groupEndpoints.isEmpty()) {
			Map<String, String> resolved = new HashMap<>();
			for (String groupId : groupEndpoints.keySet()) {
				if (!groupTitle.containsKey(groupId)) continue;
				String member = null;
				for (Map.Entry<String, String> ng : nodeGroup.entrySet()) {
					if (isWithinGroup(ng.getValue(), groupId, groupParent)) {
						member = ng.getKey();
						break;
					}
				}
				if (member != null) resolved.put(groupId, member);
			}
			if (!resolved.isEmpty()) {
				List<FlowEdge> fixed = new ArrayList<>();
				for (FlowEdge edge : edges) {
					fixed.add(new FlowEdge(
							resolved.getOrDefault(edge.from(), edge.from()),
							resolved.getOrDefault(edge.to(), edge.to()),
							edge.label(), edge.style(), edge.arrowEnd(), edge.arrowStart(), edge.edgeId()));
				}
				edges = fixed;
				for (String groupId : resolved.keySet()) {
					nodes.remove(groupId);
					nodeGroup.remove(groupId);
				}
			}
		}
		if (nodes.isEmpty() || nodes.size() > MAX_NODES) {
			return null;
		}

		List<Subgraph> subgraphs = new ArrayList<>();
		for (Map.Entry<String, String> g : groupTitle.entrySet()) {
			String gid = g.getKey();
			List<String> members = new ArrayList<>();
			for (Map.Entry<String, String> ng : nodeGroup.entrySet()) {
				if (isWithinGroup(ng.getValue(), gid, groupParent)) members.add(ng.getKey());
			}
			if (!members.isEmpty()) {
				subgraphs.add(new Subgraph(gid, g.getValue(), members, groupDepth(gid, groupParent)));
			}
		}
		subgraphs.sort((a, b) -> Integer.compare(a.depth(), b.depth()));
		Direction dir = vertical > horizontal ? Direction.TD : Direction.LR;
		return new Flowchart(dir, new ArrayList<>(nodes.values()), edges, subgraphs);
	}

	private static NodeShape archShape(String icon) {
		return switch (icon) {
			case "database" -> NodeShape.CYLINDER;
			case "cloud" -> NodeShape.ROUNDED;
			case "internet" -> NodeShape.STADIUM;
			case "disk" -> NodeShape.SUBROUTINE;
			default -> NodeShape.RECT;
		};
	}

	private static boolean isWithinGroup(String group, String target, Map<String, String> parents) {
		Set<String> seen = new HashSet<>();
		for (String g = group; g != null && seen.add(g); g = parents.get(g)) {
			if (g.equals(target)) return true;
		}
		return false;
	}

	private static int groupDepth(String group, Map<String, String> parents) {
		int depth = 0;
		Set<String> seen = new HashSet<>();
		for (String g = parents.get(group); g != null && seen.add(g); g = parents.get(g)) depth++;
		return depth;
	}

	// =========================================================================
	// journey
	// =========================================================================

	private static final Pattern JOURNEY_TASK = Pattern.compile("^(.+?)\\s*:\\s*(-?\\d+)\\s*(?::\\s*(.*))?$");

	static Journey parseJourney(List<String> lines) {
		String title = "";
		List<JourneySection> sections = new ArrayList<>();
		String curName = null;
		List<JourneyTask> curTasks = new ArrayList<>();
		int total = 0;

		for (int li = 1; li < lines.size(); li++) {
			String s = lines.get(li);
			String lower = s.toLowerCase(Locale.ROOT);
			if (lower.startsWith("title ")) {
				title = MermaidParser.cleanLabel(s.substring(6).trim());
				continue;
			}
			if (lower.equals("section") || lower.startsWith("section ")) {
				if (curName != null || !curTasks.isEmpty()) {
					sections.add(new JourneySection(curName == null ? "" : curName, curTasks));
				}
				curName = MermaidParser.cleanLabel(s.length() > 7 ? s.substring(8).trim() : "");
				curTasks = new ArrayList<>();
				continue;
			}
			if (lower.startsWith("accdescr") || lower.startsWith("acctitle")) {
				continue;
			}
			Matcher m = JOURNEY_TASK.matcher(s);
			if (m.matches()) {
				int score = Math.max(0, Math.min(5, Integer.parseInt(m.group(2))));
				List<String> actors = new ArrayList<>();
				if (m.group(3) != null) {
					for (String a : m.group(3).split(",")) {
						if (!a.isBlank()) actors.add(a.trim());
					}
				}
				curTasks.add(new JourneyTask(MermaidParser.cleanLabel(m.group(1).trim()), score, actors));
				if (++total > MAX_NODES) return null;
			}
		}
		if (curName != null || !curTasks.isEmpty()) {
			sections.add(new JourneySection(curName == null ? "" : curName, curTasks));
		}
		if (total == 0) {
			return null;
		}
		return new Journey(title, sections);
	}

	// =========================================================================
	// mindmap (indentation-based tree)
	// =========================================================================

	private static final class MutableMindNode {
		final String label;
		final NodeShape shape;
		final int indent;
		final List<MutableMindNode> children = new ArrayList<>();

		MutableMindNode(String label, NodeShape shape, int indent) {
			this.label = label;
			this.shape = shape;
			this.indent = indent;
		}

		MindmapNode freeze() {
			List<MindmapNode> kids = new ArrayList<>(children.size());
			for (MutableMindNode c : children) kids.add(c.freeze());
			return new MindmapNode(label, shape, kids);
		}
	}

	static Mindmap parseMindmap(List<String> indentedLines) {
		MutableMindNode root = null;
		List<MutableMindNode> stack = new ArrayList<>();
		int count = 0;

		for (int li = 1; li < indentedLines.size(); li++) {
			String raw = indentedLines.get(li);
			String t = raw.trim();
			if (t.isEmpty() || t.startsWith("::icon(")) {
				continue;
			}
			int indent = 0;
			while (indent < raw.length() && raw.charAt(indent) == ' ') indent++;

			int cls = t.indexOf(":::");
			if (cls >= 0) t = t.substring(0, cls).trim();
			int icon = t.indexOf("::icon(");
			if (icon >= 0) t = t.substring(0, icon).trim();
			if (t.isEmpty()) continue;

			MutableMindNode node = parseMindNode(t, indent);
			if (++count > MAX_NODES) return null;
			if (root == null) {
				root = node;
				stack.add(node);
				continue;
			}
			while (stack.size() > 1 && stack.get(stack.size() - 1).indent >= indent) {
				stack.remove(stack.size() - 1);
			}
			stack.get(stack.size() - 1).children.add(node);
			stack.add(node);
		}
		return root == null ? null : new Mindmap(root.freeze());
	}

	private static MutableMindNode parseMindNode(String t, int indent) {
		// Bang ))text(( and cloud )text( shapes are not handled by the flowchart node-spec parser
		Matcher bang = Pattern.compile("^[\\w\\-]*\\)\\)(.*)\\(\\($").matcher(t);
		if (bang.matches()) return new MutableMindNode(clean(bang.group(1)), NodeShape.HEXAGON, indent);
		Matcher cloud = Pattern.compile("^[\\w\\-]*\\)(.*)\\($").matcher(t);
		if (cloud.matches()) return new MutableMindNode(clean(cloud.group(1)), NodeShape.ROUNDED, indent);

		String spec = t;
		char c0 = t.charAt(0);
		if (c0 == '(' || c0 == '[' || c0 == '{') {
			spec = "n" + t; // shape without an id
		}
		FlowNode fn = MermaidParser.parseNodeSpec(spec, null);
		if (fn != null && !spec.equals(fn.id())) {
			return new MutableMindNode(clean(fn.label()), fn.shape(), indent);
		}
		return new MutableMindNode(clean(t), NodeShape.PLAIN, indent);
	}

	private static String clean(String s) {
		String t = MermaidParser.cleanLabel(MermaidParser.unquote(s.trim()));
		if (t.length() >= 2 && t.startsWith("`") && t.endsWith("`")) {
			t = t.substring(1, t.length() - 1);
		}
		return t.replace("**", "");
	}

	// =========================================================================
	// Helpers
	// =========================================================================

	private static Direction parseDirection(String d, Direction fallback) {
		return switch (d.toUpperCase(Locale.ROOT)) {
			case "LR" -> Direction.LR;
			case "RL" -> Direction.RL;
			case "BT" -> Direction.BT;
			case "TB", "TD" -> Direction.TD;
			default -> fallback;
		};
	}

	private static String decodeNewlines(String s) {
		return s.replace("\\n", "\n");
	}

	private static String sanitizeId(String s) {
		String id = s.replaceAll("[^A-Za-z0-9_]", "_");
		return id.isEmpty() ? "state" : id;
	}

	private static boolean isIdentifier(String s) {
		if (s == null || s.isEmpty()) return false;
		for (int i = 0; i < s.length(); i++) {
			char c = s.charAt(i);
			if (!(Character.isLetterOrDigit(c) || c == '_' || c == '-' || c == '.')) return false;
		}
		return true;
	}

	private static int indexOutsideQuotes(String s, String needle) {
		boolean inQuote = false;
		for (int i = 0; i <= s.length() - needle.length(); i++) {
			char c = s.charAt(i);
			if (c == '"') {
				inQuote = !inQuote;
				continue;
			}
			if (!inQuote && s.startsWith(needle, i)) return i;
		}
		return -1;
	}

}
