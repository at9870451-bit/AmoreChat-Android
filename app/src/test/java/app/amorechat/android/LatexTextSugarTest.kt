package app.amorechat.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LatexTextSugarTest {
    @Test fun smallGreyInlineLatexBecomesStyledText() {
        val source = "前缀 \\( \\textcolor{#999999}{\\scriptsize 唔好縮，夾實我。} \\) 后缀"
        val prepared = LatexTextSugar.prepare(source)
        assertFalse(prepared.source.contains("\\textcolor"))
        val style = prepared.segments.values.single()
        assertEquals("唔好縮，夾實我。", style.text)
        assertEquals(0xFF999999.toInt(), style.color)
        assertEquals(0.75f, style.scale, 0.001f)
    }

    @Test fun escapedBracesAndTextCommandAreReadable() {
        val prepared = LatexTextSugar.prepare("""\( \textcolor{#FF0000}{\text{A\{B\}}} \)""")
        val style = prepared.segments.values.single()
        assertEquals("A{B}", style.text)
        assertEquals(0xFFFF0000.toInt(), style.color)
    }

    @Test fun unsupportedFormulaIsLeftForMarkwon() {
        val source = "\\(\\frac{1}{2}\\)"
        val prepared = LatexTextSugar.prepare(source)
        assertEquals(source, prepared.source)
        assertTrue(prepared.segments.isEmpty())
    }
}
