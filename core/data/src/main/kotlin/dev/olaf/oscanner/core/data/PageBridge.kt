package dev.olaf.oscanner.core.data

import dev.olaf.oscanner.core.pdf.PdfWord

/** Link only consecutive numbers across adjacent pages, in upright reading coordinates. */
internal object PageBridge {
    fun continuation(previous: List<PageCut>, next: List<PageCut>, words: List<PdfWord>): PageCut? {
        val last = previous.lastOrNull { !it.continuation } ?: return null
        val first = next.firstOrNull { !it.continuation } ?: return null
        val number = last.number ?: return null
        if (first.number != number + 1 || previous.any(last::linked)) return null
        fun upright(c: PageCut) = PdfWord("",c.left,c.top,c.right,c.bottom).turned(c.turn)
        if (upright(last).bottom < .72f) return null
        val head = upright(first)
        if (head.top < .075f || head.left > .25f) return null
        val lead = words.filter {
            val center = (it.left+it.right)/2
            center in head.left..head.right && it.top >= .025f && it.bottom <= head.top+.002f &&
                it.text.isNotBlank() && !Regex("""^(第\s*\d+\s*页.*|\d{1,3}|.*试卷.*|.*答题卡.*)$""").matches(it.text.trim())
        }
        if (lead.isEmpty() || head.top-lead.maxOf { it.bottom } > .10f) return null
        if (lead.none { Regex("""^\s*[A-D][.．、)）]|[=+\-→]""").containsMatchIn(it.text) } &&
            lead.map { (it.top*100).toInt() }.distinct().size < 2) return null
        val box = PdfWord("",head.left,(lead.minOf { it.top }-.006f).coerceAtLeast(0f),head.right,head.top).turned(360-first.turn)
        return PageCut(first.pageId,first.render,box.left,box.top,box.right,box.bottom,first.turn,number,true,last.pageId)
    }
}
