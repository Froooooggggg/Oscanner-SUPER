package dev.olaf.oscanner.core.data

import dev.olaf.oscanner.core.pdf.PdfWord
import kotlin.math.abs

/** Choose a low-ink gutter only when both margins have independent numbered questions. */
internal object QuestionColumns {
    private val prefix = Regex("""^(?:第|Q)?[(（]?(\d{1,3})\s*[.．、:：)）题]""")
    private data class Start(val box: PdfWord, val n: Int)

    fun split(words: List<PdfWord>): List<Questions.Part>? {
        val starts = words.mapNotNull { w ->
            val n = prefix.find(w.text.trimStart())?.groupValues?.get(1)?.toIntOrNull() ?: return@mapNotNull null
            if (n in 1..999) Start(w, n) else null
        }
        fun margin(min: Float, max: Float): List<Start> {
            val pool = starts.filter { it.box.left in min..max }
            return pool.map { s -> pool.filter { abs(it.box.left - s.box.left) < .045f } }
                .maxByOrNull { it.size }.orEmpty().sortedBy { it.box.top }
        }
        val left = margin(0f, .29f)
        val right = margin(.38f, .74f)
        if (left.isEmpty() || right.isEmpty()) return null
        val rightEdge = right.map { it.box.left }.sorted()[right.size / 2]
        val candidates = (32..68).map { it / 100f }.filter { rightEdge - it in -.006f..0.125f }
        fun crosses(x: Float) = words.count { it.left < x - .006f && it.right > x + .006f }
        val gutter = candidates.minByOrNull { crosses(it) + abs(rightEdge - .035f - it) } ?: return null
        if (crosses(gutter) > maxOf(1, words.size / 16)) return null
        if (left.size == 1 && right.size == 1 &&
            (abs(left[0].box.top - right[0].box.top) > .2f || right[0].n != left[0].n + 1)) return null
        fun column(a: Float, b: Float, anchors: List<Start>): List<Questions.Part> {
            val local = words.filter { (it.left + it.right) / 2 in a..b && it.right - it.left <= b - a + .02f }
                .map { it.copy(left = (it.left - a) / (b - a), right = (it.right - a) / (b - a)) }
            if (local.size < 2) return emptyList()
            val parts = if (anchors.size == 1) {
                val start = anchors.single()
                listOf(Questions.Part(0, start.n, (start.box.top - .006f).coerceAtLeast(0f), 1f))
            } else Questions.suggestions(local)
            return parts.map { it.copy(left = a, right = b) }
        }
        val first = column(0f, gutter, left)
        val second = column(gutter, 1f, right)
        return if (first.isEmpty() || second.isEmpty()) null else first + second
    }
}
