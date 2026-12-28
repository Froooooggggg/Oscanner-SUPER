package dev.olaf.oscanner.core.data

import java.io.File

/** Separate from the retry checkpoint, which is first written when the worker starts. */
internal object ConfirmedPages {
    private fun snapshot(pages: Map<Long, Long>): String {
        require(pages.isNotEmpty())
        return pages.toSortedMap().entries.joinToString("\n") { (id, revision) -> "$id:$revision" }
    }

    fun save(dir: File, pages: Map<Long, Long>) = File(dir, "confirmed").writeText(snapshot(pages))

    fun verify(dir: File, pages: Map<Long, Long>) {
        val file = File(dir, "confirmed")
        check(file.isFile && file.readText() == snapshot(pages)) { "Page selection changed after confirmation" }
    }
}
