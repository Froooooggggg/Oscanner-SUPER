package dev.olaf.oscanner.core.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RuledGridTest {
    private val rules = (40..560 step 40).toList()

    private fun detect(peaks: List<Int>): List<Int>? {
        val rows = IntArray(600) { 60 }
        for (y in peaks) rows[y] = 320
        return RuledGrid.regularRules(rows, 400)
    }

    @Test fun regularTable() = assertEquals(rules, detect(rules))

    @Test fun ignoresDenseInkInsideRows() {
        assertEquals(rules, detect(rules + listOf(101, 337)))
    }

    @Test fun refusesMissingRulesAndShortTables() {
        assertNull(detect(rules - 160))
        assertNull(detect(rules.take(6)))
        assertNull(detect(emptyList()))
    }
}
