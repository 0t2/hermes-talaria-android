package me.zerot2.talaria.chat

/**
 * Formulas inside a line of prose: `$x^2$` and `\(x^2\)`. They are not drawn; they are **said in
 * plain characters** where the characters exist (x², α ≤ β, √2, a/b), which a line of text can
 * hold as it is. A formula that cannot be said that way stays as its source, which is at least
 * exact. Formulas on lines of their own (`$$…$$`) are drawn, elsewhere.
 *
 * Code is left alone, and so is a dollar sign that is money.
 */
fun inlineMathAsText(markdown: String): String {
    if ('$' !in markdown && "\\(" !in markdown) return markdown
    var fence: String? = null
    return markdown.split('\n').joinToString("\n") { line ->
        val trimmed = line.trim()
        val open = fence
        when {
            open != null -> {
                if (trimmed.startsWith(open) && trimmed.all { it == open[0] }) fence = null
                line
            }
            MATH_FENCE.containsMatchIn(line) -> {
                fence = MATH_FENCE.find(line)!!.groupValues[1]
                line
            }
            // Outside code spans only: the pieces between backticks at even positions.
            else -> line.split('`').mapIndexed { index, piece -> if (index % 2 == 0) rewriteMath(piece) else piece }.joinToString("`")
        }
    }
}

private fun rewriteMath(text: String): String {
    val bracketed = PAREN_MATH.replace(text) { match -> mathAsText(match.groupValues[1])?.let(::forMarkdown) ?: match.value }
    return DOLLAR_MATH.replace(bracketed) { match ->
        val source = match.groupValues[1]
        // "$5" is a price. A formula has a letter or a command in it.
        if (source.none { it.isLetter() || it == '\\' }) match.value else mathAsText(source)?.let(::forMarkdown) ?: match.value
    }
}

/** A star in a formula is a star, not the start of emphasis. */
private fun forMarkdown(text: String): String = text.replace("*", "\\*")

/**
 * [latex] in plain characters, or null when it has something they cannot say: a command this
 * does not know, or a raised or lowered letter there is no character for.
 */
fun mathAsText(latex: String): String? = MathReader(latex.trim()).read()

private class MathReader(private val source: String) {
    private var at = 0

    fun read(): String? {
        val text = sequence(until = null) ?: return null
        return if (at == source.length) text.trim().replace(Regex(" {2,}"), " ").ifEmpty { null } else null
    }

    /** Reads up to [until] (not consumed), or to the end. */
    private fun sequence(until: Char?): String? {
        val out = StringBuilder()
        while (at < source.length && source[at] != until) {
            val char = source[at]
            when {
                char == '\\' -> out.append(command() ?: return null)
                char == '^' || char == '_' -> {
                    at++
                    val raised = argument() ?: return null
                    val letters = if (char == '^') SUPER else SUB
                    // A prime is already raised.
                    if (char == '^' && raised.all { it == '′' }) out.append(raised) else out.append(raised.map { letters[it] ?: return null }.joinToString(""))
                }
                char == '{' -> out.append(group() ?: return null)
                char == '}' -> return null
                char == '\'' -> {
                    out.append('′')
                    at++
                }
                char == '~' -> {
                    out.append(' ')
                    at++
                }
                char == '-' -> {
                    out.append('−')
                    at++
                }
                else -> {
                    out.append(char)
                    at++
                }
            }
        }
        return out.toString()
    }

    /** `{…}`, without its braces. */
    private fun group(): String? {
        if (at >= source.length || source[at] != '{') return null
        at++
        val inside = sequence(until = '}') ?: return null
        if (at >= source.length) return null
        at++
        return inside
    }

    /** What follows `^`, `_` or a command: a group, a command, or one character. */
    private fun argument(): String? = when {
        at >= source.length -> null
        source[at] == '{' -> group()
        source[at] == '\\' -> command()
        else -> source[at++].toString()
    }

    private fun command(): String? {
        at++
        if (at >= source.length) return null
        // A backslash before a sign is that sign; before a space or a comma, a space.
        if (!source[at].isLetter()) {
            return when (val sign = source[at++]) {
                ',', ';', ':', ' ', '!' -> if (sign == '!') "" else " "
                '{', '}', '%', '$', '&', '#', '_' -> sign.toString()
                '|' -> "‖"
                else -> null
            }
        }
        val start = at
        while (at < source.length && source[at].isLetter()) at++
        val name = source.substring(start, at)
        // The space that ends a command's name is not part of the formula.
        if (at < source.length && source[at] == ' ') at++
        SYMBOLS[name]?.let { symbol ->
            return when {
                // A relation or an operation between two things stands apart from both, however it was typed.
                name in SPACED -> " $symbol "
                // A function's name is a word: it does not run into what it is applied to.
                name in FUNCTIONS && at < source.length && source[at] !in "({^_" -> "$symbol "
                else -> symbol
            }
        }
        return when (name) {
            "frac", "dfrac", "tfrac" -> {
                val top = argument() ?: return null
                val bottom = argument() ?: return null
                "${wrapped(top)}/${wrapped(bottom)}"
            }
            "sqrt" -> {
                if (at < source.length && source[at] == '[') return null
                "√${wrapped(argument() ?: return null)}"
            }
            "text", "mathrm", "mathit", "mathbf", "operatorname", "textbf", "textit", "mathsf" -> group()
            "mathbb" -> group()?.let { letter -> BLACKBOARD[letter] }
            "left", "right", "big", "Big", "bigl", "bigr", "displaystyle", "limits" -> ""
            "quad", "qquad" -> "  "
            "overline", "bar" -> argument()?.let { it + "̅" }
            "hat" -> argument()?.let { it + "̂" }
            "vec" -> argument()?.let { it + "⃗" }
            "dot" -> argument()?.let { it + "̇" }
            "tilde" -> argument()?.let { it + "̃" }
            else -> null
        }
    }

    /** A part of a fraction or a root: in brackets when it is more than one thing, so that a/2c is never read two ways. */
    private fun wrapped(text: String): String = if (text.length <= 1 || text.all { it.isDigit() }) text else "($text)"
}

// A dollar that opens a formula is not glued to a word or another dollar, and is followed by the formula at once; the
// one that closes it follows the formula at once and is not followed by a digit ("$5 and $10" is two prices).
private val DOLLAR_MATH = Regex("""(?<![\\$\w])\$(?![\s$])([^$\n]{1,160}?)(?<![\s\\])\$(?![\d$])""")
private val PAREN_MATH = Regex("""\\\((.{1,160}?)\\\)""")
private val MATH_FENCE = Regex("^ {0,3}(`{3,}|~{3,})")

private val SUPER = "0123456789+-−=()abcdefghijklmnoprstuvwxyzABDEGHIJKLMNOPRTUVW".zip("⁰¹²³⁴⁵⁶⁷⁸⁹⁺⁻⁻⁼⁽⁾ᵃᵇᶜᵈᵉᶠᵍʰⁱʲᵏˡᵐⁿᵒᵖʳˢᵗᵘᵛʷˣʸᶻᴬᴮᴰᴱᴳᴴᴵᴶᴷᴸᴹᴺᴼᴾᴿᵀᵁⱽᵂ").toMap() + mapOf('∘' to '°', '′' to '′', '∗' to '*', ' ' to ' ')
private val SUB = "0123456789+-−=()aehijklmnoprstuvx".zip("₀₁₂₃₄₅₆₇₈₉₊₋₋₌₍₎ₐₑₕᵢⱼₖₗₘₙₒₚᵣₛₜᵤᵥₓ").toMap() + mapOf(' ' to ' ', ',' to ',')

private val SPACED = setOf(
    "times", "cdot", "div", "pm", "mp", "le", "leq", "ge", "geq", "ne", "neq", "approx", "equiv", "sim", "simeq", "cong", "propto", "ll", "gg", "lt", "gt",
    "to", "rightarrow", "leftarrow", "leftrightarrow", "Rightarrow", "Leftarrow", "Leftrightarrow", "implies", "iff", "mapsto",
    "in", "notin", "ni", "subset", "subseteq", "supset", "supseteq", "cup", "cap", "setminus", "land", "wedge", "lor", "vee", "oplus", "otimes", "mid", "therefore", "because",
)
private val FUNCTIONS = setOf(
    "sin", "cos", "tan", "cot", "sec", "csc", "arcsin", "arccos", "arctan", "sinh", "cosh", "tanh", "log", "ln", "lg", "exp", "lim", "max", "min", "sup", "inf", "det", "dim",
    "gcd", "mod", "arg", "deg", "Pr",
)

private val BLACKBOARD = mapOf("R" to "ℝ", "N" to "ℕ", "Z" to "ℤ", "Q" to "ℚ", "C" to "ℂ", "P" to "ℙ", "E" to "𝔼")

private val SYMBOLS: Map<String, String> = mapOf(
    "alpha" to "α", "beta" to "β", "gamma" to "γ", "delta" to "δ", "epsilon" to "ε", "varepsilon" to "ε", "zeta" to "ζ", "eta" to "η", "theta" to "θ", "vartheta" to "ϑ",
    "iota" to "ι", "kappa" to "κ", "lambda" to "λ", "mu" to "μ", "nu" to "ν", "xi" to "ξ", "pi" to "π", "rho" to "ρ", "sigma" to "σ", "tau" to "τ", "upsilon" to "υ",
    "phi" to "φ", "varphi" to "φ", "chi" to "χ", "psi" to "ψ", "omega" to "ω",
    "Gamma" to "Γ", "Delta" to "Δ", "Theta" to "Θ", "Lambda" to "Λ", "Xi" to "Ξ", "Pi" to "Π", "Sigma" to "Σ", "Phi" to "Φ", "Psi" to "Ψ", "Omega" to "Ω",
    "times" to "×", "cdot" to "·", "div" to "÷", "pm" to "±", "mp" to "∓", "ast" to "∗", "star" to "⋆", "circ" to "∘", "bullet" to "•",
    "le" to "≤", "leq" to "≤", "ge" to "≥", "geq" to "≥", "ne" to "≠", "neq" to "≠", "approx" to "≈", "equiv" to "≡", "sim" to "∼", "simeq" to "≃", "cong" to "≅",
    "propto" to "∝", "ll" to "≪", "gg" to "≫", "lt" to "<", "gt" to ">",
    "to" to "→", "rightarrow" to "→", "leftarrow" to "←", "leftrightarrow" to "↔", "Rightarrow" to "⇒", "Leftarrow" to "⇐", "Leftrightarrow" to "⇔", "implies" to "⟹",
    "iff" to "⟺", "mapsto" to "↦", "uparrow" to "↑", "downarrow" to "↓",
    "in" to "∈", "notin" to "∉", "ni" to "∋", "subset" to "⊂", "subseteq" to "⊆", "supset" to "⊃", "supseteq" to "⊇", "cup" to "∪", "cap" to "∩", "setminus" to "∖",
    "emptyset" to "∅", "varnothing" to "∅", "forall" to "∀", "exists" to "∃", "nexists" to "∄", "neg" to "¬", "lnot" to "¬", "land" to "∧", "wedge" to "∧", "lor" to "∨", "vee" to "∨",
    "infty" to "∞", "partial" to "∂", "nabla" to "∇", "sum" to "∑", "prod" to "∏", "int" to "∫", "oint" to "∮", "angle" to "∠", "perp" to "⊥", "parallel" to "∥",
    "ldots" to "…", "dots" to "…", "cdots" to "⋯", "vdots" to "⋮", "degree" to "°", "prime" to "′", "hbar" to "ℏ", "ell" to "ℓ", "Re" to "ℜ", "Im" to "ℑ", "aleph" to "ℵ",
    "langle" to "⟨", "rangle" to "⟩", "lfloor" to "⌊", "rfloor" to "⌋", "lceil" to "⌈", "rceil" to "⌉", "lbrace" to "{", "rbrace" to "}", "mid" to "|", "vert" to "|", "Vert" to "‖",
    "oplus" to "⊕", "otimes" to "⊗", "odot" to "⊙", "therefore" to "∴", "because" to "∵", "top" to "⊤", "bot" to "⊥", "vdash" to "⊢", "models" to "⊨",
    // Functions are written upright, as their names.
    "sin" to "sin", "cos" to "cos", "tan" to "tan", "cot" to "cot", "sec" to "sec", "csc" to "csc", "arcsin" to "arcsin", "arccos" to "arccos", "arctan" to "arctan",
    "sinh" to "sinh", "cosh" to "cosh", "tanh" to "tanh", "log" to "log", "ln" to "ln", "lg" to "lg", "exp" to "exp", "lim" to "lim", "max" to "max", "min" to "min",
    "sup" to "sup", "inf" to "inf", "det" to "det", "dim" to "dim", "gcd" to "gcd", "mod" to "mod", "arg" to "arg", "deg" to "deg", "Pr" to "Pr",
)
