package com.chaosthedude.notes.markdown.mermaid;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.chaosthedude.notes.markdown.mermaid.MermaidDiagram.*;
import static com.chaosthedude.notes.markdown.mermaid.MermaidDiagram.MAX_NODES;

/**
 * Pure-Java parser for Mermaid flowchart/graph (including Mermaid v11 edge IDs like flow1@-->,
 * classDef/class node styles, nested subgraphs, <br> multiline labels, parallelograms),
 * sequenceDiagram, and pie charts.
 * Returns null on unsupported diagram types, >150 nodes, or syntax errors so the caller
 * falls back cleanly to a labelled code block.
 */
public final class MermaidParser {

	private static final Pattern FLOW_HEADER = Pattern.compile("^(?:flowchart|graph)\\s+(TD|TB|BT|LR|RL)\\b.*", Pattern.CASE_INSENSITIVE);
	private static final Pattern SEQ_PARTICIPANT = Pattern.compile("^(participant|actor)\\s+([^\\s]+)(?:\\s+as\\s+(.+))?$", Pattern.CASE_INSENSITIVE);
	private static final Pattern SEQ_MESSAGE = Pattern.compile("^([^\\s:\\-]+)\\s*(-->>|->>|-->|->|--x|-x|--\\)|-\\))\\s*([^\\s:]+)\\s*:(.*)$");
	private static final Pattern SEQ_NOTE = Pattern.compile("^Note\\s+(left of|right of|over)\\s+([^:]+):(.*)$", Pattern.CASE_INSENSITIVE);
	private static final Pattern PIE_SLICE = Pattern.compile("^\"([^\"]+)\"\\s*:\\s*([0-9]+(?:\\.[0-9]+)?)$");

	private static final java.util.Set<String> SEQ_SKIP_KEYWORDS = java.util.Set.of(
			"activate", "deactivate", "loop", "alt", "else", "opt", "par", "and", "box", "rect",
			"critical", "break", "option", "create", "destroy", "end", "title", "links", "link", "properties", "details");

	private MermaidParser() {
	}

	public static Parsed parse(String source) {
		if (source == null || source.isBlank()) {
			return null;
		}
		String[] rawLines = source.replace("\r\n", "\n").replace('\r', '\n').split("\n");
		List<String> lines = new ArrayList<>();
		List<String> indentedLines = new ArrayList<>();
		boolean inFrontmatter = false;
		boolean sawContent = false;
		for (String l : rawLines) {
			String t = l.trim();
			// Optional YAML front-matter block (--- title: x ---) before the diagram header
			if (t.equals("---") && (!sawContent || inFrontmatter)) {
				inFrontmatter = !inFrontmatter;
				sawContent = true;
				continue;
			}
			if (inFrontmatter) {
				continue;
			}
			if (t.isEmpty() || t.startsWith("%%")) {
				continue;
			}
			int cmt = findCommentStart(t);
			if (cmt >= 0) {
				t = t.substring(0, cmt).trim();
				if (t.isEmpty()) continue;
			}
			sawContent = true;
			lines.add(t);
			int rawCmt = findCommentStart(l);
			indentedLines.add(stripTrailing(rawCmt >= 0 ? l.substring(0, rawCmt) : l).replace("\t", "    "));
		}
		if (lines.isEmpty()) {
			return null;
		}

		String first = lines.get(0);
		String lowerFirst = first.toLowerCase(Locale.ROOT);
		String keyword = lowerFirst.split("\\s+", 2)[0];
		try {
			return switch (keyword) {
				case "flowchart", "graph", "flowchart-elk" -> parseFlowchart(lines);
				case "sequencediagram" -> parseSequence(lines);
				case "pie" -> parsePie(lines);
				case "statediagram", "statediagram-v2" -> MermaidExtraParsers.parseState(lines);
				case "erdiagram" -> MermaidExtraParsers.parseEr(lines);
				case "architecture", "architecture-beta" -> MermaidExtraParsers.parseArchitecture(lines);
				case "journey" -> MermaidExtraParsers.parseJourney(lines);
				case "mindmap" -> MermaidExtraParsers.parseMindmap(indentedLines);
				default -> null;
			};
		} catch (RuntimeException e) {
			// Malformed diagram: fall back to a labelled code block instead of crashing the layout pass.
			return null;
		}
	}

	private static String stripTrailing(String s) {
		int end = s.length();
		while (end > 0 && Character.isWhitespace(s.charAt(end - 1))) end--;
		return s.substring(0, end);
	}

	// ---- Flowchart / Graph ----

	private static Flowchart parseFlowchart(List<String> lines) {
		Matcher hm = FLOW_HEADER.matcher(lines.get(0));
		Direction dir = Direction.TD;
		if (hm.matches()) {
			String d = hm.group(1).toUpperCase(Locale.ROOT);
			dir = switch (d) {
				case "BT" -> Direction.BT;
				case "LR" -> Direction.LR;
				case "RL" -> Direction.RL;
				default -> Direction.TD;
			};
		} else if (!lines.get(0).trim().equalsIgnoreCase("flowchart") && !lines.get(0).trim().equalsIgnoreCase("graph")) {
			return null;
		}

		Map<String, FlowNode> nodeMap = new LinkedHashMap<>();
		List<FlowEdge> edges = new ArrayList<>();
		List<Subgraph> subgraphs = new ArrayList<>();
		List<SubgraphBuilder> sgStack = new ArrayList<>();
		Map<String, NodeStyle> classDefs = new HashMap<>();
		Map<String, String> nodeClassAssignments = new HashMap<>();

		for (int li = 1; li < lines.size(); li++) {
			for (String stmt : splitStatements(lines.get(li))) {
				String s = stmt.trim();
				if (s.isEmpty()) continue;
				String lower = s.toLowerCase(Locale.ROOT);

				if (lower.startsWith("classdef ")) {
					parseClassDef(s.substring(9).trim(), classDefs);
					continue;
				}
				if (lower.startsWith("class ")) {
					parseClassAssignment(s.substring(6).trim(), nodeClassAssignments);
					continue;
				}
				if (lower.startsWith("style ") || lower.startsWith("linkstyle ")
						|| lower.startsWith("click ") || lower.startsWith("direction ")) {
					continue;
				}

				if (lower.startsWith("subgraph")) {
					String rest = s.length() > 8 ? s.substring(8).trim() : "";
					String sgId = "sg_" + subgraphs.size();
					String sgTitle = rest;
					int brOpen = rest.indexOf('[');
					int brClose = rest.lastIndexOf(']');
					if (brOpen > 0 && brClose > brOpen) {
						sgId = rest.substring(0, brOpen).trim();
						sgTitle = cleanLabel(unquote(rest.substring(brOpen + 1, brClose).trim()));
					} else if (!rest.isEmpty()) {
						sgTitle = cleanLabel(unquote(rest));
						sgId = sgTitle.replaceAll("[^A-Za-z0-9_]", "_");
					}
					sgStack.add(new SubgraphBuilder(sgId, sgTitle, sgStack.size()));
					continue;
				}
				if (lower.equals("end")) {
					if (!sgStack.isEmpty()) {
						SubgraphBuilder finished = sgStack.remove(sgStack.size() - 1);
						subgraphs.add(new Subgraph(finished.id, finished.title, finished.nodeIds, finished.depth));
					}
					continue;
				}

				String activeSg = sgStack.isEmpty() ? null : sgStack.get(sgStack.size() - 1).id;
				if (!parseFlowStatement(s, activeSg, nodeMap, edges, sgStack, nodeClassAssignments)) {
					return null;
				}
				if (nodeMap.size() > MAX_NODES) {
					return null;
				}
			}
		}

		if (nodeMap.isEmpty()) {
			return null;
		}

		// Apply classDef styles to assigned nodes
		List<FlowNode> styledNodes = new ArrayList<>(nodeMap.size());
		for (FlowNode fn : nodeMap.values()) {
			String clsName = nodeClassAssignments.get(fn.id());
			NodeStyle st = clsName != null ? classDefs.get(clsName) : null;
			styledNodes.add(st != null ? new FlowNode(fn.id(), fn.label(), fn.shape(), fn.subgraphId(), st) : fn);
		}

		// Sort subgraphs outer-first (lower depth first) so nested subgraphs render cleanly
		subgraphs.sort((a, b) -> Integer.compare(a.depth(), b.depth()));

		return new Flowchart(dir, styledNodes, edges, subgraphs);
	}

	static void parseClassDef(String rest, Map<String, NodeStyle> classDefs) {
		int sp = indexOfWhitespace(rest);
		if (sp <= 0) return;
		String name = rest.substring(0, sp).trim();
		String props = rest.substring(sp + 1).trim();
		Integer fill = null;
		Integer stroke = null;
		Integer color = null;
		for (String part : props.split(",")) {
			int colon = part.indexOf(':');
			if (colon <= 0) continue;
			String k = part.substring(0, colon).trim().toLowerCase(Locale.ROOT);
			String v = part.substring(colon + 1).trim();
			Integer argb = parseCssHexColor(v);
			if (argb == null) continue;
			switch (k) {
				case "fill" -> fill = (0xDD << 24) | (argb & 0x00FFFFFF);
				case "stroke" -> stroke = argb;
				case "color" -> color = argb;
			}
		}
		if (fill != null || stroke != null || color != null) {
			classDefs.put(name, new NodeStyle(fill, stroke, color));
		}
	}

	static void parseClassAssignment(String rest, Map<String, String> assignments) {
		int sp = indexOfWhitespace(rest);
		if (sp <= 0) return;
		String idsPart = rest.substring(0, sp).trim();
		String className = rest.substring(sp + 1).trim();
		int sp2 = indexOfWhitespace(className);
		if (sp2 > 0) {
			className = className.substring(0, sp2);
		}
		for (String id : idsPart.split(",")) {
			String trimmed = id.trim();
			if (!trimmed.isEmpty()) {
				assignments.put(trimmed, className);
			}
		}
	}

	static Integer parseCssHexColor(String v) {
		if (v == null || !v.startsWith("#")) return null;
		String hex = v.substring(1).trim();
		try {
			if (hex.length() == 3) {
				int r = Integer.parseInt(hex.substring(0, 1), 16) * 17;
				int g = Integer.parseInt(hex.substring(1, 2), 16) * 17;
				int b = Integer.parseInt(hex.substring(2, 3), 16) * 17;
				return 0xFF000000 | (r << 16) | (g << 8) | b;
			}
			if (hex.length() == 6) {
				return 0xFF000000 | Integer.parseInt(hex, 16);
			}
		} catch (NumberFormatException ignored) {
		}
		return null;
	}

	private static final class SubgraphBuilder {
		final String id;
		final String title;
		final int depth;
		final List<String> nodeIds = new ArrayList<>();

		SubgraphBuilder(String id, String title, int depth) {
			this.id = id;
			this.title = title;
			this.depth = depth;
		}
	}

	private record EdgeToken(EdgeStyle style, boolean arrowStart, boolean arrowEnd, String label, String edgeId, int startIdx, int endIdx) {
	}

	private static boolean parseFlowStatement(String stmt, String activeSg, Map<String, FlowNode> nodeMap,
			List<FlowEdge> edges, List<SubgraphBuilder> sgStack, Map<String, String> nodeClassAssignments) {
		List<EdgeToken> tokens = findEdgeTokens(stmt);
		if (tokens.isEmpty()) {
			List<String> ids = parseNodeGroup(stmt, activeSg, nodeMap, sgStack, nodeClassAssignments);
			return !ids.isEmpty();
		}

		List<List<String>> groups = new ArrayList<>();
		int prev = 0;
		for (EdgeToken tok : tokens) {
			String part = stmt.substring(prev, tok.startIdx).trim();
			List<String> ids = parseNodeGroup(part, activeSg, nodeMap, sgStack, nodeClassAssignments);
			if (ids.isEmpty()) {
				return false;
			}
			groups.add(ids);
			prev = tok.endIdx;
		}
		String lastPart = stmt.substring(prev).trim();
		List<String> lastIds = parseNodeGroup(lastPart, activeSg, nodeMap, sgStack, nodeClassAssignments);
		if (lastIds.isEmpty()) {
			return false;
		}
		groups.add(lastIds);

		for (int i = 0; i < tokens.size(); i++) {
			EdgeToken tok = tokens.get(i);
			for (String from : groups.get(i)) {
				for (String to : groups.get(i + 1)) {
					edges.add(new FlowEdge(from, to, tok.label, tok.style, tok.arrowEnd, tok.arrowStart, tok.edgeId));
				}
			}
		}
		return true;
	}

	private static List<String> parseNodeGroup(String groupStr, String activeSg, Map<String, FlowNode> nodeMap,
			List<SubgraphBuilder> sgStack, Map<String, String> nodeClassAssignments) {
		List<String> ids = new ArrayList<>();
		for (String part : splitOutsideBrackets(groupStr, '&')) {
			String s = part.trim();
			if (s.isEmpty()) continue;
			String inlineClass = null;
			int clsIdx = s.indexOf(":::");
			if (clsIdx > 0) {
				inlineClass = s.substring(clsIdx + 3).trim();
				s = s.substring(0, clsIdx).trim();
			}
			FlowNode parsed = parseNodeSpec(s, activeSg);
			if (parsed == null) {
				return List.of();
			}
			FlowNode existing = nodeMap.get(parsed.id());
			if (existing == null) {
				nodeMap.put(parsed.id(), parsed);
			} else if (!parsed.label().equals(parsed.id()) || parsed.shape() != NodeShape.RECT) {
				String sg = existing.subgraphId() != null ? existing.subgraphId() : parsed.subgraphId();
				nodeMap.put(parsed.id(), new FlowNode(parsed.id(), parsed.label(), parsed.shape(), sg));
			}
			if (inlineClass != null && !inlineClass.isEmpty()) {
				nodeClassAssignments.put(parsed.id(), inlineClass);
			}
			// Register node in ALL enclosing subgraphs so nested subgraphs wrap their children
			for (SubgraphBuilder sg : sgStack) {
				if (!sg.nodeIds.contains(parsed.id())) {
					sg.nodeIds.add(parsed.id());
				}
			}
			ids.add(parsed.id());
		}
		return ids;
	}

	static FlowNode parseNodeSpec(String s, String activeSg) {
		if (s.isEmpty()) return null;
		int idEnd = 0;
		while (idEnd < s.length()) {
			char c = s.charAt(idEnd);
			if (Character.isLetterOrDigit(c) || c == '_' || c == '-') {
				idEnd++;
			} else {
				break;
			}
		}
		if (idEnd == 0) {
			return null;
		}
		String id = s.substring(0, idEnd);
		String rest = s.substring(idEnd).trim();
		if (rest.isEmpty()) {
			return new FlowNode(id, id, NodeShape.RECT, activeSg);
		}

		NodeShape shape = NodeShape.RECT;
		String label = id;
		if (rest.startsWith("([") && rest.endsWith("])") && rest.length() >= 4) {
			shape = NodeShape.STADIUM;
			label = rest.substring(2, rest.length() - 2);
		} else if (rest.startsWith("[[") && rest.endsWith("]]") && rest.length() >= 4) {
			shape = NodeShape.SUBROUTINE;
			label = rest.substring(2, rest.length() - 2);
		} else if (rest.startsWith("[(") && rest.endsWith(")]") && rest.length() >= 4) {
			shape = NodeShape.CYLINDER;
			label = rest.substring(2, rest.length() - 2);
		} else if (rest.startsWith("((") && rest.endsWith("))") && rest.length() >= 4) {
			shape = NodeShape.CIRCLE;
			label = rest.substring(2, rest.length() - 2);
		} else if (rest.startsWith("{{") && rest.endsWith("}}") && rest.length() >= 4) {
			shape = NodeShape.HEXAGON;
			label = rest.substring(2, rest.length() - 2);
		} else if (rest.startsWith("[/") && rest.endsWith("/]") && rest.length() >= 4) {
			shape = NodeShape.PARALLELOGRAM;
			label = rest.substring(2, rest.length() - 2);
		} else if (rest.startsWith("[\\") && rest.endsWith("\\]") && rest.length() >= 4) {
			shape = NodeShape.TRAPEZOID;
			label = rest.substring(2, rest.length() - 2);
		} else if (rest.startsWith("[") && rest.endsWith("]") && rest.length() >= 2) {
			shape = NodeShape.RECT;
			label = rest.substring(1, rest.length() - 1);
		} else if (rest.startsWith("(") && rest.endsWith(")") && rest.length() >= 2) {
			shape = NodeShape.ROUNDED;
			label = rest.substring(1, rest.length() - 1);
		} else if (rest.startsWith("{") && rest.endsWith("}") && rest.length() >= 2) {
			shape = NodeShape.DIAMOND;
			label = rest.substring(1, rest.length() - 1);
		} else if (rest.startsWith(">") && rest.endsWith("]") && rest.length() >= 2) {
			shape = NodeShape.ASYMMETRIC;
			label = rest.substring(1, rest.length() - 1);
		} else {
			return null;
		}
		String unquoted = unquote(label.trim());
		String cleaned = cleanLabel(unquoted);
		// Allow intentionally blank labels like src((" "))
		boolean wasQuotedSpace = label.trim().startsWith("\"") && unquoted.isBlank();
		return new FlowNode(id, wasQuotedSpace ? " " : (cleaned.isEmpty() ? id : cleaned), shape, activeSg);
	}

	private static List<EdgeToken> findEdgeTokens(String s) {
		List<EdgeToken> tokens = new ArrayList<>();
		int depth = 0;
		boolean inQuote = false;
		int i = 0;
		int n = s.length();

		while (i < n) {
			char c = s.charAt(i);
			if (c == '"') {
				inQuote = !inQuote;
				i++;
				continue;
			}
			if (inQuote) {
				i++;
				continue;
			}
			if (c == '[' || c == '(' || c == '{') {
				depth++;
				i++;
				continue;
			}
			if (c == ']' || c == ')' || c == '}') {
				if (depth > 0) depth--;
				i++;
				continue;
			}
			if (depth > 0) {
				i++;
				continue;
			}

			// Support Mermaid v11 named edge IDs: e.g. `flowfast1@==>`, `flow1@-->`, `e1@-.->`, `e1@---`
			if (i > 0 && Character.isWhitespace(s.charAt(i - 1)) && (Character.isLetter(c) || c == '_')) {
				int idEnd = i;
				while (idEnd < n && (Character.isLetterOrDigit(s.charAt(idEnd)) || s.charAt(idEnd) == '_' || s.charAt(idEnd) == '-')) {
					idEnd++;
				}
				if (idEnd < n && s.charAt(idEnd) == '@') {
					String edgeId = s.substring(i, idEnd);
					EdgeToken afterAt = matchEdgeAt(s, idEnd + 1, i, edgeId);
					if (afterAt != null) {
						tokens.add(afterAt);
						i = afterAt.endIdx;
						continue;
					}
				}
			}

			EdgeToken tok = matchEdgeAt(s, i, i, null);
			if (tok != null) {
				tokens.add(tok);
				i = tok.endIdx;
				continue;
			}
			i++;
		}
		return tokens;
	}

	private static EdgeToken matchEdgeAt(String s, int arrowIdx, int tokenStartIdx, String edgeId) {
		int n = s.length();
		// Bidirectional <--> , o--o , x--x
		if (s.startsWith("<-->", arrowIdx)) {
			return readOptionalPipeLabel(s, tokenStartIdx, arrowIdx + 4, EdgeStyle.SOLID, true, true, "", edgeId);
		}
		if (s.startsWith("o--o", arrowIdx) || s.startsWith("x--x", arrowIdx)) {
			return readOptionalPipeLabel(s, tokenStartIdx, arrowIdx + 4, EdgeStyle.SOLID, true, true, "", edgeId);
		}
		// Dotted: -.-> , -.- , -. label .-> , -. label .-
		if (s.startsWith("-.->", arrowIdx)) {
			return readOptionalPipeLabel(s, tokenStartIdx, arrowIdx + 4, EdgeStyle.DOTTED, false, true, "", edgeId);
		}
		if (s.startsWith("-.-", arrowIdx)) {
			return readOptionalPipeLabel(s, tokenStartIdx, arrowIdx + 3, EdgeStyle.DOTTED, false, false, "", edgeId);
		}
		if (s.startsWith("-.", arrowIdx) && arrowIdx + 2 < n && s.charAt(arrowIdx + 2) != '-') {
			int endArrow = s.indexOf(".->", arrowIdx + 2);
			int endLine = s.indexOf(".-", arrowIdx + 2);
			if (endArrow > arrowIdx + 2 && (endLine < 0 || endArrow <= endLine)) {
				String lbl = cleanLabel(unquote(s.substring(arrowIdx + 2, endArrow).trim()));
				return new EdgeToken(EdgeStyle.DOTTED, false, true, lbl, edgeId, tokenStartIdx, endArrow + 3);
			}
			if (endLine > arrowIdx + 2) {
				String lbl = cleanLabel(unquote(s.substring(arrowIdx + 2, endLine).trim()));
				return new EdgeToken(EdgeStyle.DOTTED, false, false, lbl, edgeId, tokenStartIdx, endLine + 2);
			}
		}
		// Thick: ==> , === , == label ==> , == label ===
		if (s.startsWith("==>", arrowIdx)) {
			return readOptionalPipeLabel(s, tokenStartIdx, arrowIdx + 3, EdgeStyle.THICK, false, true, "", edgeId);
		}
		if (s.startsWith("===", arrowIdx)) {
			return readOptionalPipeLabel(s, tokenStartIdx, arrowIdx + 3, EdgeStyle.THICK, false, false, "", edgeId);
		}
		if (s.startsWith("==", arrowIdx) && arrowIdx + 2 < n && s.charAt(arrowIdx + 2) == ' ') {
			int endArrow = s.indexOf("==>", arrowIdx + 3);
			int endLine = s.indexOf("===", arrowIdx + 3);
			if (endArrow > arrowIdx + 3 && (endLine < 0 || endArrow <= endLine)) {
				String lbl = cleanLabel(unquote(s.substring(arrowIdx + 2, endArrow).trim()));
				return new EdgeToken(EdgeStyle.THICK, false, true, lbl, edgeId, tokenStartIdx, endArrow + 3);
			}
			if (endLine > arrowIdx + 3) {
				String lbl = cleanLabel(unquote(s.substring(arrowIdx + 2, endLine).trim()));
				return new EdgeToken(EdgeStyle.THICK, false, false, lbl, edgeId, tokenStartIdx, endLine + 3);
			}
		}
		// Solid: --> , --o , --x , --- , -- label --> , -- label ---
		if (s.startsWith("-->", arrowIdx) || s.startsWith("--o", arrowIdx) || s.startsWith("--x", arrowIdx)) {
			return readOptionalPipeLabel(s, tokenStartIdx, arrowIdx + 3, EdgeStyle.SOLID, false, true, "", edgeId);
		}
		if (s.startsWith("---", arrowIdx)) {
			return readOptionalPipeLabel(s, tokenStartIdx, arrowIdx + 3, EdgeStyle.SOLID, false, false, "", edgeId);
		}
		if (s.startsWith("--", arrowIdx) && arrowIdx + 2 < n && s.charAt(arrowIdx + 2) == ' ') {
			int endArrow = s.indexOf("-->", arrowIdx + 3);
			int endLine = s.indexOf("---", arrowIdx + 3);
			if (endArrow > arrowIdx + 3 && (endLine < 0 || endArrow <= endLine)) {
				String lbl = cleanLabel(unquote(s.substring(arrowIdx + 2, endArrow).trim()));
				return new EdgeToken(EdgeStyle.SOLID, false, true, lbl, edgeId, tokenStartIdx, endArrow + 3);
			}
			if (endLine > arrowIdx + 3) {
				String lbl = cleanLabel(unquote(s.substring(arrowIdx + 2, endLine).trim()));
				return new EdgeToken(EdgeStyle.SOLID, false, false, lbl, edgeId, tokenStartIdx, endLine + 3);
			}
		}
		return null;
	}

	private static EdgeToken readOptionalPipeLabel(String s, int tokenStartIdx, int afterOp, EdgeStyle style,
			boolean arrowStart, boolean arrowEnd, String existingLabel, String edgeId) {
		int p = afterOp;
		while (p < s.length() && s.charAt(p) == ' ') p++;
		if (p < s.length() && s.charAt(p) == '|') {
			int close = s.indexOf('|', p + 1);
			if (close > p) {
				String lbl = cleanLabel(unquote(s.substring(p + 1, close).trim()));
				return new EdgeToken(style, arrowStart, arrowEnd, lbl, edgeId, tokenStartIdx, close + 1);
			}
		}
		return new EdgeToken(style, arrowStart, arrowEnd, existingLabel, edgeId, tokenStartIdx, afterOp);
	}

	// ---- Sequence Diagram ----

	private static Sequence parseSequence(List<String> lines) {
		Map<String, Participant> participants = new LinkedHashMap<>();
		List<SeqItem> items = new ArrayList<>();
		boolean autonumber = false;

		for (int i = 1; i < lines.size(); i++) {
			String s = lines.get(i);
			if (s.equalsIgnoreCase("autonumber")) {
				autonumber = true;
				continue;
			}
			String lower = s.toLowerCase(Locale.ROOT);
			if (SEQ_SKIP_KEYWORDS.contains(lower.split("\\s+", 2)[0])) {
				continue;
			}

			Matcher pm = SEQ_PARTICIPANT.matcher(s);
			if (pm.matches()) {
				boolean actor = pm.group(1).equalsIgnoreCase("actor");
				String id = pm.group(2).trim();
				String alias = pm.group(3) != null ? pm.group(3).trim() : id;
				participants.put(id, new Participant(id, alias, actor));
				if (participants.size() > MAX_NODES) return null;
				continue;
			}

			Matcher nm = SEQ_NOTE.matcher(s);
			if (nm.matches()) {
				String placement = nm.group(1).toLowerCase(Locale.ROOT);
				String targets = nm.group(2).trim();
				String text = cleanLabel(nm.group(3).trim()).replace('\n', ' ');
				String from = targets;
				String to = targets;
				int comma = targets.indexOf(',');
				if (comma > 0) {
					from = targets.substring(0, comma).trim();
					to = targets.substring(comma + 1).trim();
				}
				participants.putIfAbsent(from, new Participant(from, from, false));
				participants.putIfAbsent(to, new Participant(to, to, false));
				items.add(new SeqNote(placement, from, to, text));
				continue;
			}

			Matcher mm = SEQ_MESSAGE.matcher(s);
			if (mm.matches()) {
				String from = mm.group(1).trim();
				String op = mm.group(2);
				String to = mm.group(3).trim();
				if (to.startsWith("+") || to.startsWith("-")) {
					to = to.substring(1).trim();
				}
				String text = cleanLabel(mm.group(4).trim()).replace('\n', ' ');
				boolean dashed = op.startsWith("--");
				boolean cross = op.endsWith("x");
				boolean arrow = op.endsWith(">>") || op.endsWith(")");
				participants.putIfAbsent(from, new Participant(from, from, false));
				participants.putIfAbsent(to, new Participant(to, to, false));
				if (participants.size() > MAX_NODES) return null;
				items.add(new SeqMessage(from, to, text, dashed, arrow, cross));
				continue;
			}
		}

		if (participants.isEmpty() || items.isEmpty()) {
			return null;
		}
		return new Sequence(new ArrayList<>(participants.values()), items, autonumber);
	}

	// ---- Pie Chart ----

	private static Pie parsePie(List<String> lines) {
		String header = lines.get(0).trim();
		boolean showData = header.toLowerCase(Locale.ROOT).contains("showdata");
		String title = "";
		int titleIdx = header.toLowerCase(Locale.ROOT).indexOf("title ");
		if (titleIdx >= 0) {
			title = header.substring(titleIdx + 6).trim();
		}

		List<PieSlice> slices = new ArrayList<>();
		for (int i = 1; i < lines.size(); i++) {
			String s = lines.get(i);
			if (s.toLowerCase(Locale.ROOT).startsWith("title ")) {
				title = s.substring(6).trim();
				continue;
			}
			Matcher m = PIE_SLICE.matcher(s);
			if (m.matches()) {
				String label = m.group(1).trim();
				double val = Double.parseDouble(m.group(2));
				if (val > 0) {
					slices.add(new PieSlice(label, val));
				}
				if (slices.size() > MAX_NODES) return null;
			}
		}
		if (slices.isEmpty()) {
			return null;
		}
		return new Pie(title, showData, slices);
	}

	// ---- Helpers ----

	static String cleanLabel(String s) {
		if (s == null || s.isEmpty()) return "";
		// Mermaid markdown strings: "`**bold** text`"
		if (s.length() >= 2 && s.startsWith("`") && s.endsWith("`")) {
			s = s.substring(1, s.length() - 1).replace("**", "");
		}
		return s.replaceAll("(?i)<br\\s*/?>", "\n")
				.replace("&lt;", "<")
				.replace("&gt;", ">")
				.replace("&amp;", "&")
				.replace("&quot;", "\"");
	}

	static int indexOfWhitespace(String s) {
		for (int i = 0; i < s.length(); i++) {
			if (Character.isWhitespace(s.charAt(i))) return i;
		}
		return -1;
	}

	private static int findCommentStart(String s) {
		boolean inQuote = false;
		for (int i = 0; i < s.length() - 1; i++) {
			char c = s.charAt(i);
			if (c == '"') inQuote = !inQuote;
			if (!inQuote && c == '%' && s.charAt(i + 1) == '%') {
				return i;
			}
		}
		return -1;
	}

	private static List<String> splitStatements(String line) {
		return splitOutsideBrackets(line, ';');
	}

	static List<String> splitOutsideBrackets(String s, char sep) {
		List<String> parts = new ArrayList<>();
		StringBuilder cur = new StringBuilder();
		int depth = 0;
		boolean inQuote = false;
		for (int i = 0; i < s.length(); i++) {
			char c = s.charAt(i);
			if (c == '"') inQuote = !inQuote;
			if (!inQuote) {
				if (c == '[' || c == '(' || c == '{') depth++;
				else if ((c == ']' || c == ')' || c == '}') && depth > 0) depth--;
			}
			if (!inQuote && depth == 0 && c == sep) {
				parts.add(cur.toString());
				cur.setLength(0);
			} else {
				cur.append(c);
			}
		}
		parts.add(cur.toString());
		return parts;
	}

	static String unquote(String s) {
		if (s.length() >= 2 && ((s.startsWith("\"") && s.endsWith("\"")) || (s.startsWith("'") && s.endsWith("'")))) {
			return s.substring(1, s.length() - 1);
		}
		return s;
	}

}
