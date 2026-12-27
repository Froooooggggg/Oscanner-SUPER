package dev.olaf.oscanner.core.pdf

/** Keep the original delimiters for correction and for unsupported Word constructs. */
object Formula {
    data class Span(val source: String, val latex: String? = null, val display: Boolean = false)
    private val pair = Regex("""\\\[([\s\S]+?)\\\]|\\\(([\s\S]+?)\\\)|\$\$([\s\S]+?)\$\$|(?<![\\$])\$([^\n$]+?)\$""")
    private val standalone = Regex("""(?m)^[ \t]*(?:[a-zA-Z0-9_{}^()+*/= .-]{0,50})\\(?:frac|dfrac|sqrt|sum|int|begin|lim|left|mathrm|alpha|beta|theta)\b[^\n]*$""")
    fun spans(text: String): List<Span> = buildList {
        var pos = 0
        fun plain(value: String) {
            var at = 0
            for (hit in standalone.findAll(value)) {
                if (hit.range.first > at) add(Span(value.substring(at, hit.range.first)))
                add(Span(hit.value, hit.value.trim(), true))
                at = hit.range.last + 1
            }
            if (at < value.length) add(Span(value.substring(at)))
        }
        for (hit in pair.findAll(text)) {
            plain(text.substring(pos, hit.range.first))
            val group = (1..4).first { hit.groups[it] != null }
            add(Span(hit.value, hit.groupValues[group], group == 1 || group == 3))
            pos = hit.range.last + 1
        }
        plain(text.substring(pos))
    }

    /** Keep multi-line display formulas in one Word paragraph. */
    fun paragraphs(text: String): List<String> {
        val lines = mutableListOf<String>()
        val current = StringBuilder()
        for (span in spans(text)) {
            if (span.latex != null) current.append(span.source)
            else span.source.lines().forEachIndexed { i, part ->
                if (i != 0) {
                    lines.add(current.toString())
                    current.clear()
                }
                current.append(part)
            }
        }
        lines.add(current.toString())
        return lines
    }

    fun hasMath(text: String) = pair.containsMatchIn(text) || standalone.containsMatchIn(text)
    fun word(latex: String): String? {
        if (latex.length !in 1..4096) return null
        return runCatching { "<m:oMath>" + Parser(latex).sequence(0) + "</m:oMath>" }.getOrNull()
    }

    private val symbols = mapOf(
        "perp" to "⊥", "parallel" to "∥", "nparallel" to "∦", "sim" to "∼",
        "rightleftharpoons" to "⇌", "leftrightharpoons" to "⇋", "longrightarrow" to "⟶",
        "leftrightarrow" to "↔", "uparrow" to "↑", "downarrow" to "↓", "rightarrowtail" to "↣",
        "leftarrow" to "←", "Longrightarrow" to "⟹", "therefore" to "∴", "because" to "∵",
        "leqslant" to "⩽", "geqslant" to "⩾", "cong" to "≅", "degree" to "°",
        "lvert" to "|", "rvert" to "|", "vert" to "|", "Vert" to "‖", "mid" to "∣",
        "subset" to "⊂", "subseteq" to "⊆", "supset" to "⊃", "emptyset" to "∅",
        "varphi" to "φ", "varepsilon" to "ε", "eta" to "η", "tau" to "τ", "xi" to "ξ",
        "!" to "", ":" to " ", "ldotp" to ".", "dots" to "…", "prime" to "′",
        "times" to "×", "div" to "÷", "cdot" to "·", "pm" to "±", "mp" to "∓",
        "le" to "≤", "leq" to "≤", "ge" to "≥", "geq" to "≥", "neq" to "≠", "ne" to "≠",
        "approx" to "≈", "equiv" to "≡", "infty" to "∞", "to" to "→", "rightarrow" to "→",
        "Rightarrow" to "⇒", "in" to "∈", "notin" to "∉", "cup" to "∪", "cap" to "∩",
        "angle" to "∠", "triangle" to "△", "circ" to "∘", "sum" to "∑", "int" to "∫",
        "prod" to "∏", "partial" to "∂", "ldots" to "…", "cdots" to "⋯",
        "sin" to "sin", "cos" to "cos", "tan" to "tan", "lim" to "lim", "log" to "log", "ln" to "ln",
        "quad" to "  ", "qquad" to "    ", "," to " ", ";" to " ", " " to " ", "%" to "%",
        "{" to "{", "}" to "}", "alpha" to "α", "beta" to "β", "gamma" to "γ", "delta" to "δ",
        "epsilon" to "ϵ", "theta" to "θ", "lambda" to "λ", "mu" to "μ", "sigma" to "σ", "rho" to "ρ",
        "omega" to "ω", "phi" to "ϕ", "pi" to "π", "Delta" to "Δ", "Omega" to "Ω", "Sigma" to "Σ"
    )

    private class Parser(private val s: String) {
        private var i = 0
        private fun skip() { while (i < s.length && s[i].isWhitespace()) i++ }
        private fun run(v: String) = "<m:r><m:t xml:space=\"preserve\">" +
            v.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;") + "</m:t></m:r>"

        fun sequence(depth: Int, end: Char = '}'): String = buildString {
            skip()
            while (i < s.length && s[i] != end) {
                // OCR often closes text mode before a chemical suffix, e.g. Na followed by _{2}.
                val base = if (s[i] in "^_") "<m:r><m:t/></m:r>" else atom(depth)
                var sub: String? = null
                var sup: String? = null
                skip()
                while (i < s.length && s[i] in "^_") {
                    if (s[i++] == '^') { require(sup == null); sup = atom(depth + 1) }
                    else { require(sub == null); sub = atom(depth + 1) }
                    skip()
                }
                if (sub == null && sup == null) append(base)
                else {
                    val type = if (sub == null) "sSup" else if (sup == null) "sSub" else "sSubSup"
                    append("<m:$type><m:e>$base</m:e>")
                    if (sub != null) append("<m:sub>$sub</m:sub>")
                    if (sup != null) append("<m:sup>$sup</m:sup>")
                    append("</m:$type>")
                }
            }
            if (depth == 0) require(i == s.length && isNotEmpty())
            else require(i < s.length && s[i++] == end)
        }

        private fun matrix(depth: Int): String {
            skip()
            val env = listOf("array","cases","matrix","pmatrix","bmatrix","aligned").first {
                s.startsWith("{$it}",i)
            }
            i += env.length+2
            skip()
            if (env == "array") {
                require(s[i++] == '{')
                val end = s.indexOf('}',i)
                require(s.substring(i,end).all { it in "clr| " })
                i = end+1
            }
            val stop = "\\end{$env}"
            val end = s.indexOf(stop,i)
            val rows = s.substring(i,end).split("\\\\").filter { it.isNotBlank() }.map { it.split('&') }
            require(rows.size in 1..64 && rows.all { it.size in 1..16 })
            i = end+stop.length
            val width = rows.maxOf { it.size }
            val body = rows.joinToString("") { row ->
                val cells = (0 until width).joinToString("") { col ->
                    val raw = row.getOrNull(col).orEmpty().trim().removePrefix("\\hline").trim()
                    val content = if (raw.isEmpty()) "" else Parser(raw+"}").sequence(depth+1)
                    "<m:e>$content</m:e>"
                }
                "<m:mr>$cells</m:mr>"
            }
            val matrix = "<m:m>$body</m:m>"
            val (left,right) = when (env) {
                "cases" -> "{" to ""
                "pmatrix" -> "(" to ")"
                "bmatrix" -> "[" to "]"
                else -> return matrix
            }
            return "<m:d><m:dPr><m:begChr m:val=\"$left\"/><m:endChr m:val=\"$right\"/></m:dPr><m:e>$matrix</m:e></m:d>"
        }

        private fun atom(depth: Int): String {
            skip()
            require(depth <= 40 && i < s.length)
            val c = s[i++]
            if (c == '{') return sequence(depth + 1)
            require(c !in "}^_&$" && !c.isSurrogate() && c.code >= 32)
            if (c != '\\') return run(c.toString())
            val start = i
            while (i < s.length && (s[i] in 'a'..'z' || s[i] in 'A'..'Z')) i++
            if (start == i) i++
            val name = s.substring(start, i)
            fun arg() = atom(depth + 1)
            return when (name) {
                "begin" -> matrix(depth)
                "frac", "dfrac", "tfrac" -> "<m:f><m:num>" + arg() + "</m:num><m:den>" + arg() + "</m:den></m:f>"
                "sqrt" -> {
                    skip()
                    val degree = if (s.getOrNull(i) == '[') {
                        val end = s.indexOf(']', ++i)
                        val d = s.substring(i, end)
                        require(d.toIntOrNull() != null)
                        i = end + 1
                        "<m:deg>" + run(d) + "</m:deg>"
                    } else "<m:radPr><m:degHide m:val=\"1\"/></m:radPr><m:deg/>"
                    "<m:rad>$degree<m:e>" + arg() + "</m:e></m:rad>"
                }
                "vec", "overrightarrow", "overleftarrow", "hat", "widehat", "dot", "bar" -> {
                    val accent = when (name) {
                        "overleftarrow" -> "←"
                        "hat", "widehat" -> "̂"
                        "dot" -> "̇"
                        "bar" -> "̅"
                        else -> "→"
                    }
                    "<m:acc><m:accPr><m:chr m:val=\"$accent\"/></m:accPr><m:e>"+arg()+"</m:e></m:acc>"
                }
                "underline", "overline" -> {
                    val pos = if (name == "underline") "bot" else "top"
                    "<m:bar><m:barPr><m:pos m:val=\"$pos\"/></m:barPr><m:e>"+arg()+"</m:e></m:bar>"
                }
                "xlongequal", "xrightarrow", "xleftarrow", "overset", "underset", "stackrel" -> {
                    skip()
                    val lower = if (name.startsWith("x") && s.getOrNull(i) == '[') {
                        i++
                        sequence(depth+1,']')
                    } else null
                    val label = arg()
                    val base = when (name) {
                        "xlongequal" -> run("＝")
                        "xrightarrow" -> run("⟶")
                        "xleftarrow" -> run("⟵")
                        else -> arg()
                    }
                    fun limit(type: String, body: String, value: String) =
                        "<m:$type><m:e>$body</m:e><m:lim>$value</m:lim></m:$type>"
                    val above = limit(if (name == "underset") "limLow" else "limUpp",base,label)
                    if (lower == null) above else limit("limLow",above,lower)
                }
                "displaystyle", "textstyle", "scriptstyle" -> ""
                "mathrm", "mathbf", "mathit", "mathsf", "boldsymbol", "mathcal", "textbf" -> arg()
                "text", "operatorname" -> {
                    skip()
                    require(s[i++] == '{')
                    val end = s.indexOf('}', i)
                    val text = s.substring(i, end)
                    require(text.none { it in "{\\" || it.code < 32 })
                    i = end + 1
                    run(text)
                }
                "left", "right" -> arg()
                else -> run(symbols.getValue(name))
            }
        }
    }
}
