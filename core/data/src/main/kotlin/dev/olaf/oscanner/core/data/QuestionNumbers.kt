package dev.olaf.oscanner.core.data

import dev.olaf.oscanner.core.pdf.PdfWord
import kotlin.math.abs

/** Read numbering at the left of a worksheet, including prefixes joined to the stem by OCR. */
internal object QuestionNumbers {
    private val prefix = Regex("""^(?:第|Q)?[(（]?([0-9IlBS]{1,3})[.．、:：)）题]""")
    private val option = Regex("""^[A-D][.．、)）,，]""")
    private data class Anchor(val word: PdfWord, val number: Int, val fuzzy: Boolean)

    fun find(words: List<PdfWord>): List<Questions.Part> {
        val sorted = words.sortedBy { it.top }
        val hits = sorted.mapNotNull { word ->
            if (word.left > 0.36f) return@mapNotNull null
            val raw = prefix.find(Questions.clean(word.text))?.groupValues?.get(1) ?: return@mapNotNull null
            val n = raw.replace('B', '8').replace('S', '5').replace('I', '1').replace('l', '1').toIntOrNull()
                ?: return@mapNotNull null
            if (n == 0) return@mapNotNull null
            Anchor(word, n, raw.any { !it.isDigit() })
        }
        val reliable = hits.filterNot { it.fuzzy }
        if (reliable.size < 2) return emptyList()
        val margin = reliable.map { it.word.left }.sorted()[reliable.size / 2]
        val aligned = hits.filter { abs(it.word.left - margin) < 0.07f }
        val candidates = aligned.filterIndexed { i, a ->
            // Never trust a letter mistaken for a digit unless both neighbors corroborate it.
            !a.fuzzy || (aligned.getOrNull(i - 1)?.number == a.number - 1 &&
                aligned.getOrNull(i + 1)?.number == a.number + 1)
        }
        val anchors = candidates.filterIndexed { i, a ->
            val prev = candidates.getOrNull(i - 1)
            val next = candidates.getOrNull(i + 1)
            (prev != null && a.number - prev.number in 1..2) ||
                (next != null && next.number - a.number in 1..2)
        }
        if (anchors.size < 2) return emptyList()
        val heights = anchors.map { it.word.bottom - it.word.top }.sorted()
        val h = heights[heights.size / 2].coerceAtLeast(0.003f)
        val tops = anchors.map { a ->
            val row = sorted.filter { abs(it.top - a.word.top) < h * 0.75f }
            ((row.minOfOrNull { it.top } ?: a.word.top) - h * 0.15f).coerceAtLeast(0f)
        }
        return anchors.mapIndexed { i, a ->
            val next = tops.getOrNull(i + 1) ?: 1f
            val sectionEnd = anchors.getOrNull(i + 1)?.let { it.number <= a.number } ?: true
            // A tilted answer row and the next stem can overlap vertically at opposite
            // margins. Allow overlapping crops so neither line loses its descenders.
            val nextAnchor = anchors.getOrNull(i + 1)?.word?.top ?: 1f
            val content = sorted.filter { it.top >= a.word.top && it.top < nextAnchor }
            val lastOption = content.lastOrNull { option.containsMatchIn(it.text) }
            val end = if (lastOption != null) {
                val lastLine = content.filter { abs(it.top - lastOption.top) < h * 0.85f }
                val optionBottom = lastLine.maxOf { it.bottom } + h * 0.18f
                if (sectionEnd) minOf(next, optionBottom) else maxOf(next, optionBottom).coerceAtMost(1f)
            } else next
            Questions.Part(0, a.number, tops[i], end)
        }
    }
}
