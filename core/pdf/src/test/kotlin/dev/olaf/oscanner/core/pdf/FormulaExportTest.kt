package dev.olaf.oscanner.core.pdf

import org.junit.Test
import org.junit.Assert.*

class FormulaExportTest {
    @Test fun chemistry() {
        val xml = checkNotNull(Formula.word("""2H_2+O_2\xlongequal[\mathrm{Pt}]{\text{加热}}2H_2O\uparrow\rightleftharpoons X"""))
        assertTrue(xml.contains("<m:limUpp>") && xml.contains("<m:limLow>") && xml.contains("⇌"))
    }

    @Test fun geometry() {
        val xml = checkNotNull(Formula.word("""\overrightarrow{AB}\perp CD,\quad EF\parallel\underline{GH}"""))
        assertTrue(xml.contains("<m:acc>") && xml.contains("⊥") && xml.contains("∥") && xml.contains("<m:bar>"))
        assertNull(Formula.word("""\xrightarrow[bad"""))
    }

    @Test fun detachedScriptsAndMultilineStructures() {
        for (source in listOf("_{2}", "^{-1}", "^{\\circ}")) {
            assertTrue(checkNotNull(Formula.word(source)).contains("<m:s"))
        }
        val cases = checkNotNull(Formula.word("""\begin{cases} a \\ b \end{cases}"""))
        assertTrue(cases.contains("<m:d>") && cases.contains("<m:mr>"))
        val array = checkNotNull(Formula.word("""x\xlongequal{\quad}\begin{array}{c} a \\ \hline b_{2} \end{array}"""))
        assertTrue(array.contains("<m:m>") && array.contains("<m:sSub>"))
        assertNull(Formula.word("""\begin{array}{c} a"""))
    }
}
