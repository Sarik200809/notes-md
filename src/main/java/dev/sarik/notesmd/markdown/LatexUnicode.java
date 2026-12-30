package dev.sarik.notesmd.markdown;

import java.util.HashMap;
import java.util.Map;

/**
 * Pure-Java converter from common LaTeX math commands to readable Unicode.
 */
public final class LatexUnicode {

	private static final Map<String, String> SYMBOLS = new HashMap<>();
	private static final Map<Character, Character> SUPERSCRIPTS = new HashMap<>();
	private static final Map<Character, Character> SUBSCRIPTS = new HashMap<>();
	private static final Map<Character, String> BLACKBOARD = new HashMap<>();

	static {
		// Lowercase Greek
		SYMBOLS.put("alpha", "α");
		SYMBOLS.put("beta", "β");
		SYMBOLS.put("gamma", "γ");
		SYMBOLS.put("delta", "δ");
		SYMBOLS.put("epsilon", "ϵ");
		SYMBOLS.put("varepsilon", "ε");
		SYMBOLS.put("zeta", "ζ");
		SYMBOLS.put("eta", "η");
		SYMBOLS.put("theta", "θ");
		SYMBOLS.put("vartheta", "ϑ");
		SYMBOLS.put("iota", "ι");
		SYMBOLS.put("kappa", "κ");
		SYMBOLS.put("lambda", "λ");
		SYMBOLS.put("mu", "μ");
		SYMBOLS.put("nu", "ν");
		SYMBOLS.put("xi", "ξ");
		SYMBOLS.put("pi", "π");
		SYMBOLS.put("varpi", "ϖ");
		SYMBOLS.put("rho", "ρ");
		SYMBOLS.put("varrho", "ϱ");
		SYMBOLS.put("sigma", "σ");
		SYMBOLS.put("varsigma", "ς");
		SYMBOLS.put("tau", "τ");
		SYMBOLS.put("upsilon", "υ");
		SYMBOLS.put("phi", "ϕ");
		SYMBOLS.put("varphi", "φ");
		SYMBOLS.put("chi", "χ");
		SYMBOLS.put("psi", "ψ");
		SYMBOLS.put("omega", "ω");

		// Uppercase Greek
		SYMBOLS.put("Gamma", "Γ");
		SYMBOLS.put("Delta", "Δ");
		SYMBOLS.put("Theta", "Θ");
		SYMBOLS.put("Lambda", "Λ");
		SYMBOLS.put("Xi", "Ξ");
		SYMBOLS.put("Pi", "Π");
		SYMBOLS.put("Sigma", "Σ");
		SYMBOLS.put("Upsilon", "Υ");
		SYMBOLS.put("Phi", "Φ");
		SYMBOLS.put("Psi", "Ψ");
		SYMBOLS.put("Omega", "Ω");

		// Operators & arithmetic
		SYMBOLS.put("times", "×");
		SYMBOLS.put("cdot", "·");
		SYMBOLS.put("div", "÷");
		SYMBOLS.put("pm", "±");
		SYMBOLS.put("mp", "∓");
		SYMBOLS.put("ast", "∗");
		SYMBOLS.put("star", "⋆");
		SYMBOLS.put("circ", "∘");
		SYMBOLS.put("bullet", "•");
		SYMBOLS.put("oplus", "⊕");
		SYMBOLS.put("otimes", "⊗");
		SYMBOLS.put("odot", "⊙");
		SYMBOLS.put("setminus", "∖");
		SYMBOLS.put("dagger", "†");
		SYMBOLS.put("ddagger", "‡");

		// Relations
		SYMBOLS.put("leq", "≤");
		SYMBOLS.put("le", "≤");
		SYMBOLS.put("geq", "≥");
		SYMBOLS.put("ge", "≥");
		SYMBOLS.put("neq", "≠");
		SYMBOLS.put("ne", "≠");
		SYMBOLS.put("approx", "≈");
		SYMBOLS.put("equiv", "≡");
		SYMBOLS.put("sim", "∼");
		SYMBOLS.put("simeq", "≃");
		SYMBOLS.put("cong", "≅");
		SYMBOLS.put("propto", "∝");
		SYMBOLS.put("ll", "≪");
		SYMBOLS.put("gg", "≫");
		SYMBOLS.put("perp", "⊥");
		SYMBOLS.put("parallel", "∥");
		SYMBOLS.put("mid", "∣");

		// Sets & logic
		SYMBOLS.put("forall", "∀");
		SYMBOLS.put("exists", "∃");
		SYMBOLS.put("nexists", "∄");
		SYMBOLS.put("in", "∈");
		SYMBOLS.put("notin", "∉");
		SYMBOLS.put("ni", "∋");
		SYMBOLS.put("subset", "⊂");
		SYMBOLS.put("supset", "⊃");
		SYMBOLS.put("subseteq", "⊆");
		SYMBOLS.put("supseteq", "⊇");
		SYMBOLS.put("cup", "∪");
		SYMBOLS.put("cap", "∩");
		SYMBOLS.put("emptyset", "∅");
		SYMBOLS.put("varnothing", "∅");
		SYMBOLS.put("land", "∧");
		SYMBOLS.put("wedge", "∧");
		SYMBOLS.put("lor", "∨");
		SYMBOLS.put("vee", "∨");
		SYMBOLS.put("lnot", "¬");
		SYMBOLS.put("neg", "¬");
		SYMBOLS.put("top", "⊤");
		SYMBOLS.put("bot", "⊥");
		SYMBOLS.put("therefore", "∴");
		SYMBOLS.put("because", "∵");
		SYMBOLS.put("implies", "⇒");
		SYMBOLS.put("iff", "⇔");

		// Arrows
		SYMBOLS.put("to", "→");
		SYMBOLS.put("rightarrow", "→");
		SYMBOLS.put("leftarrow", "←");
		SYMBOLS.put("leftrightarrow", "↔");
		SYMBOLS.put("Rightarrow", "⇒");
		SYMBOLS.put("Leftarrow", "⇐");
		SYMBOLS.put("Leftrightarrow", "⇔");
		SYMBOLS.put("uparrow", "↑");
		SYMBOLS.put("downarrow", "↓");
		SYMBOLS.put("mapsto", "↦");
		SYMBOLS.put("longrightarrow", "→");
		SYMBOLS.put("longleftarrow", "←");

		// Calculus & misc
		SYMBOLS.put("infty", "∞");
		SYMBOLS.put("partial", "∂");
		SYMBOLS.put("nabla", "∇");
		SYMBOLS.put("sum", "∑");
		SYMBOLS.put("prod", "∏");
		SYMBOLS.put("coprod", "∐");
		SYMBOLS.put("int", "∫");
		SYMBOLS.put("iint", "∬");
		SYMBOLS.put("iiint", "∭");
		SYMBOLS.put("oint", "∮");
		SYMBOLS.put("angle", "∠");
		SYMBOLS.put("triangle", "△");
		SYMBOLS.put("square", "□");
		SYMBOLS.put("hbar", "ℏ");
		SYMBOLS.put("ell", "ℓ");
		SYMBOLS.put("Re", "ℜ");
		SYMBOLS.put("Im", "ℑ");
		SYMBOLS.put("aleph", "ℵ");
		SYMBOLS.put("wp", "℘");
		SYMBOLS.put("degree", "°");
		SYMBOLS.put("prime", "′");
		SYMBOLS.put("dots", "…");
		SYMBOLS.put("ldots", "…");
		SYMBOLS.put("cdots", "⋯");
		SYMBOLS.put("vdots", "⋮");
		SYMBOLS.put("ddots", "⋱");
		SYMBOLS.put("langle", "⟨");
		SYMBOLS.put("rangle", "⟩");
		SYMBOLS.put("lceil", "⌈");
		SYMBOLS.put("rceil", "⌉");
		SYMBOLS.put("lfloor", "⌊");
		SYMBOLS.put("rfloor", "⌋");

		// Functions (printed upright without backslash)
		for (String fn : new String[] {
				"sin", "cos", "tan", "cot", "sec", "csc",
				"arcsin", "arccos", "arctan", "sinh", "cosh", "tanh",
				"log", "ln", "lg", "exp", "lim", "limsup", "liminf",
				"max", "min", "sup", "inf", "arg", "det", "dim", "gcd", "ker", "deg", "mod", "bmod"
		}) {
			SYMBOLS.put(fn, fn);
		}

		// Superscripts
		String supSrc = "0123456789+-=()nijk";
		String supDst = "⁰¹²³⁴⁵⁶⁷⁸⁹⁺⁻⁼⁽⁾ⁿⁱʲᵏ";
		for (int i = 0; i < supSrc.length(); i++) {
			SUPERSCRIPTS.put(supSrc.charAt(i), supDst.charAt(i));
		}

		// Subscripts
		String subSrc = "0123456789+-=()aeoxhklmnpstijruv";
		String subDst = "₀₁₂₃₄₅₆₇₈₉₊₋₌₍₎ₐₑₒₓₕₖₗₘₙₚₛₜᵢⱼᵣᵤᵥ";
		for (int i = 0; i < subSrc.length(); i++) {
			SUBSCRIPTS.put(subSrc.charAt(i), subDst.charAt(i));
		}

		BLACKBOARD.put('R', "ℝ");
		BLACKBOARD.put('N', "ℕ");
		BLACKBOARD.put('Z', "ℤ");
		BLACKBOARD.put('Q', "ℚ");
		BLACKBOARD.put('C', "ℂ");
		BLACKBOARD.put('P', "ℙ");
		BLACKBOARD.put('H', "ℍ");
	}

	private LatexUnicode() {
	}

	private static final int MAX_DEPTH = 32;
	private static final ThreadLocal<Integer> DEPTH = ThreadLocal.withInitial(() -> 0);
	public static String convert(String latex) {
		int depth = DEPTH.get();
		if (depth >= MAX_DEPTH) return latex == null ? "" : latex;
		DEPTH.set(depth + 1);
		try { return convertBody(latex); } finally { DEPTH.set(depth); }
	}
	private static String convertBody(String latex) {
		if (latex == null || latex.isEmpty()) {
			return "";
		}
		StringBuilder out = new StringBuilder(latex.length());
		convertRange(latex, 0, latex.length(), out);
		// Collapse excess spaces
		return out.toString().replaceAll(" {2,}", " ").trim();
	}

	private static void convertRange(String s, int start, int end, StringBuilder out) {
		int i = start;
		while (i < end) {
			char c = s.charAt(i);
			if (c == '\\') {
				i++;
				if (i >= end) {
					break;
				}
				char next = s.charAt(i);
				if (!Character.isLetter(next)) {
					// Escaped punctuation or spacing command
					switch (next) {
						case ',', ';', ':', ' ' -> out.append(' ');
						case '!' -> {} // negative thin space
						case '\\' -> out.append('\n');
						case '{', '}', '%', '$', '&', '#', '_' -> out.append(next);
						case '|' -> out.append('‖');
						default -> out.append(next);
					}
					i++;
					continue;
				}
				int cmdStart = i;
				while (i < end && Character.isLetter(s.charAt(i))) {
					i++;
				}
				String cmd = s.substring(cmdStart, i);

				if (cmd.equals("frac") || cmd.equals("dfrac") || cmd.equals("tfrac")) {
					Arg a = readGroupOrToken(s, i, end);
					Arg b = readGroupOrToken(s, a.nextPos, end);
					i = b.nextPos;
					String num = convert(a.text);
					String den = convert(b.text);
					boolean wrapNum = needsParens(num);
					boolean wrapDen = needsParens(den);
					if (wrapNum) out.append('(');
					out.append(num);
					if (wrapNum) out.append(')');
					out.append('/');
					if (wrapDen) out.append('(');
					out.append(den);
					if (wrapDen) out.append(')');
					continue;
				}
				if (cmd.equals("sqrt")) {
					i = skipSpaces(s, i, end);
					String root = null;
					if (i < end && s.charAt(i) == '[') {
						int close = findMatching(s, i, end, '[', ']');
						if (close > i) {
							root = convert(s.substring(i + 1, close));
							i = close + 1;
						}
					}
					Arg arg = readGroupOrToken(s, i, end);
					i = arg.nextPos;
					if (root != null && !root.isEmpty()) {
						appendScript(out, root, SUPERSCRIPTS, '^');
					}
					String inner = convert(arg.text);
					out.append('√');
					if (inner.length() > 1) {
						out.append('(').append(inner).append(')');
					} else {
						out.append(inner);
					}
					continue;
				}
				if (cmd.equals("mathbb")) {
					Arg arg = readGroupOrToken(s, i, end);
					i = arg.nextPos;
					for (int k = 0; k < arg.text.length(); k++) {
						char ch = arg.text.charAt(k);
						out.append(BLACKBOARD.getOrDefault(ch, String.valueOf(ch)));
					}
					continue;
				}
				if (cmd.equals("text") || cmd.equals("textrm") || cmd.equals("mathrm")
						|| cmd.equals("mathbf") || cmd.equals("mathit") || cmd.equals("mathsf")
						|| cmd.equals("texttt") || cmd.equals("mathcal") || cmd.equals("operatorname")
						|| cmd.equals("boldsymbol") || cmd.equals("textbf") || cmd.equals("textit")) {
					Arg arg = readGroupOrToken(s, i, end);
					i = arg.nextPos;
					if (cmd.equals("text") || cmd.equals("textrm") || cmd.equals("texttt")
							|| cmd.equals("textbf") || cmd.equals("textit")) {
						out.append(arg.text);
					} else {
						out.append(convert(arg.text));
					}
					continue;
				}
				if (cmd.equals("hat") || cmd.equals("bar") || cmd.equals("overline") || cmd.equals("vec") || cmd.equals("tilde")) {
					Arg arg = readGroupOrToken(s, i, end);
					i = arg.nextPos;
					String inner = convert(arg.text);
					out.append(inner);
					if (!inner.isEmpty()) {
						switch (cmd) {
							case "hat" -> out.append('\u0302');
							case "bar", "overline" -> out.append('\u0304');
							case "vec" -> out.append('\u20D7');
							case "tilde" -> out.append('\u0303');
						}
					}
					continue;
				}
				if (cmd.equals("left") || cmd.equals("right") || cmd.equals("big") || cmd.equals("Big")
						|| cmd.equals("bigg") || cmd.equals("Bigg")) {
					i = skipSpaces(s, i, end);
					if (i < end && s.charAt(i) == '.') {
						i++; // invisible delimiter \left. or \right.
					}
					continue;
				}
				if (cmd.equals("quad") || cmd.equals("qquad")) {
					out.append(cmd.equals("quad") ? "\u2003" : "\u2003\u2003");
					continue;
				}
				if (cmd.equals("pmod")) {
					Arg arg = readGroupOrToken(s, i, end);
					i = arg.nextPos;
					out.append(" (mod ").append(convert(arg.text)).append(')');
					continue;
				}
				if (cmd.equals("begin") || cmd.equals("end")) {
					Arg env = readGroupOrToken(s, i, end);
					i = env.nextPos;
					continue;
				}

				String mapped = SYMBOLS.get(cmd);
				if (mapped != null) {
					out.append(mapped);
				} else {
					out.append(cmd);
				}
			} else if (c == '^' || c == '_') {
				Arg arg = readGroupOrToken(s, i + 1, end);
				i = arg.nextPos;
				String inner = convert(arg.text);
				if (c == '^') {
					appendScript(out, inner, SUPERSCRIPTS, '^');
				} else {
					appendScript(out, inner, SUBSCRIPTS, '_');
				}
			} else if (c == '{' || c == '}') {
				i++;
			} else if (c == '~') {
				out.append(' ');
				i++;
			} else {
				out.append(c);
				i++;
			}
		}
	}

	private static void appendScript(StringBuilder out, String text, Map<Character, Character> map, char fallbackPrefix) {
		if (text.isEmpty()) {
			return;
		}
		boolean allMapped = true;
		for (int i = 0; i < text.length(); i++) {
			if (!map.containsKey(text.charAt(i))) {
				allMapped = false;
				break;
			}
		}
		if (allMapped) {
			for (int i = 0; i < text.length(); i++) {
				out.append(map.get(text.charAt(i)));
			}
		} else if (text.length() == 1) {
			out.append(fallbackPrefix).append(text);
		} else {
			out.append(fallbackPrefix).append('(').append(text).append(')');
		}
	}

	private static boolean needsParens(String s) {
		return s.length() > 1 && (s.contains(" ") || s.contains("+") || s.contains("-") || s.contains("/"));
	}

	private static int skipSpaces(String s, int i, int end) {
		while (i < end && Character.isWhitespace(s.charAt(i))) {
			i++;
		}
		return i;
	}

	private record Arg(String text, int nextPos) {
	}

	private static Arg readGroupOrToken(String s, int i, int end) {
		i = skipSpaces(s, i, end);
		if (i >= end) {
			return new Arg("", end);
		}
		if (s.charAt(i) == '{') {
			int close = findMatching(s, i, end, '{', '}');
			if (close > i) {
				return new Arg(s.substring(i + 1, close), close + 1);
			}
			return new Arg(s.substring(i + 1, end), end);
		}
		if (s.charAt(i) == '\\') {
			int j = i + 1;
			while (j < end && Character.isLetter(s.charAt(j))) {
				j++;
			}
			if (j == i + 1 && j < end) {
				j++;
			}
			return new Arg(s.substring(i, j), j);
		}
		return new Arg(s.substring(i, i + 1), i + 1);
	}

	private static int findMatching(String s, int openIdx, int end, char open, char close) {
		int depth = 0;
		for (int i = openIdx; i < end; i++) {
			char c = s.charAt(i);
			if (c == '\\' && i + 1 < end) {
				i++;
				continue;
			}
			if (c == open) {
				depth++;
			} else if (c == close) {
				depth--;
				if (depth == 0) {
					return i;
				}
			}
		}
		return -1;
	}

}
