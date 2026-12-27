package dev.olaf.oscanner.core.ocr

/** Match an unambiguous stem to a measured line. Never invent a box or change a clear number. */
object QuestionAlignment {
    private val numbered = Regex("""^(?:第|Q)?[(（]?(\d{1,3})[.．、:：)）题]""")
    private val unclear = Regex("""^[IlBS0-9]{1,3}[.．、:：)）题]""")
    private fun key(text: String) = text.filter { it.isLetterOrDigit() }.lowercase().take(14)

    fun align(text: String, words: List<OcrWord>): List<OcrWord> {
        val stems = text.lineSequence().mapNotNull { line ->
            val clean = line.trimStart().trimStart('#', '*', ' ')
            val hit = numbered.find(clean) ?: return@mapNotNull null
            val stem = key(clean.drop(hit.value.length))
            if (stem.length < 10) return@mapNotNull null
            stem to hit.groupValues[1]
        }.take(500).toList()
        if (stems.size < 2 || words.isEmpty()) return words
        val unique = stems.groupBy { it.first }.mapNotNull { it.value.singleOrNull() }
        val result = words.toMutableList()
        val seen = mutableSetOf<String>()
        for (i in words.indices) {
            val first = words[i]
            if (first.left > 0.36f) continue
            val height = first.bottom - first.top
            if (height <= 0f) continue
            // PaddleReader returns consecutive words in reading order.
            val row = words.subList(i, minOf(words.size, i + 18)).takeWhile {
                kotlin.math.abs(it.top - first.top) < height * 0.65f && it.left >= first.left
            }
            val value = first.text.trimStart()
            val prefix = unclear.find(value)?.value.orEmpty()
            val stem = key(row.joinToString("") { it.text }.trimStart().drop(prefix.length))
            val match = unique.singleOrNull { stem.startsWith(it.first) } ?: continue
            if (!seen.add(match.first) || numbered.containsMatchIn(value)) continue
            if (i > 0) {
                val prev = words[i - 1]
                if (prev.left < first.left && kotlin.math.abs(prev.top - first.top) < height * 0.7f) continue
            }
            result[i] = first.copy(text = match.second + ". " + value.drop(prefix.length))
        }
        return result
    }
}
