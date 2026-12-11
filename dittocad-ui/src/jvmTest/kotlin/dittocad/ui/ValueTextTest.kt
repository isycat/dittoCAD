package dittocad.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Every value is drawn one way wherever it shows (docs/ux-standards.md, "A value is drawn one way"): an angle with the
 * degree sign against its number, any other unit smaller, a narrow space before it. One piece draws it, [valueText],
 * through the app's own [Text], a value's box ([UnitStyling]) and the labels on the model; no file draws text past
 * them, and every divider is one of the two rules.
 */
class ValueTextTest {
    @Test
    fun anAngleReadsWithTheDegreeSign() {
        assertEquals("90°", valueText("90 deg").text)
        assertEquals("-12.5°, 0°", valueText("-12.5deg, 0 deg").text)
        assertEquals("width * 2 + 3°", valueText("width * 2 + 3 deg").text)
        assertEquals("10 degrees", valueText("10 degrees").text, "a word is left a word")
        assertEquals("90°", degreeSigned("90 deg"))
        assertEquals("rotated 90° about Z", degreeSigned("rotated 90 deg about Z"))
    }

    @Test
    fun aUnitIsSmallerThanItsNumberANarrowSpaceBefore() {
        val drawn = valueText("10 mm, 2.5 cm and 3 mm²")
        assertEquals("10${NARROW_SPACE}mm, 2.5${NARROW_SPACE}cm and 3${NARROW_SPACE}mm²", drawn.text)
        assertEquals(listOf("mm", "cm", "mm²"), smaller(drawn))
        assertEquals("1.5${NARROW_SPACE}rad", valueText("1.5rad").text, "a unit right after its number gets its space")
        assertEquals("90°", valueText("90 deg").text)
        assertEquals(emptyList(), smaller(valueText("90 deg")), "the degree sign is drawn as it is, against its number")
    }

    @Test
    fun wordsAfterANumberStayWords() {
        listOf("3 in the list", "2 more faces", "4 mmm", "A4 sheet", "10 m2", "x2 min").forEach {
            assertEquals(emptyList(), smaller(valueText(it)), it)
        }
        assertEquals("3 in the list", valueText("3 in the list").text)
    }

    @Test
    fun theDigitsEndingANameAreNoValue() {
        listOf("angle_45deg", "len_10mm", "bracket_10mm.step", "M8x1.25mm", "part2 mm").forEach {
            assertEquals(it, valueText(it).text, it)
            assertEquals(emptyList(), smaller(valueText(it)), it)
            assertEquals(it, degreeSigned(it), it)
        }
        assertEquals("angle_45deg + 5°", degreeSigned("angle_45deg + 5 deg"))
    }

    /** A box that holds words, as a name, styles only the units values are written in: "3 in the list" stays words. */
    @Test
    fun aBoxOfWordsKeepsInAWord() {
        assertEquals(emptyList(), smaller(UnitStyling(units = WRITTEN_UNITS).filter(AnnotatedString("Hole 2 in plate")).text))
        assertEquals(listOf("mm"), smaller(UnitStyling(units = WRITTEN_UNITS).filter(AnnotatedString("Plate 10 mm")).text))
    }

    /** A style over a value, as a search's lit words, runs on over what is written in it: the degree sign, the space. */
    @Test
    fun aStyleOverAValueRunsOnOverWhatIsWrittenInIt() {
        val lit = SpanStyle(background = Color.Yellow)
        val drawn = valueText(AnnotatedString("at 90 deg and 10 mm", listOf(AnnotatedString.Range(lit, 3, 19))))
        assertEquals("at 90° and 10${NARROW_SPACE}mm", drawn.text)
        val covered = drawn.spanStyles.filter { it.item == lit }.flatMap { (it.start until it.end).toList() }.toSet()
        assertEquals((3 until drawn.text.length).toSet(), covered, "lit from the 9 to the end, unbroken")
    }

    /** In a value's box each character stays where it was typed, so the caret and selection keep their places. */
    @Test
    fun aValuesBoxStylesItsUnitsInPlace() {
        listOf("10 mm", "12.5 in", "90°", "thickness + 5 mm", "1.5rad", "-3 cm").forEach { typed ->
            val drawn = UnitStyling().filter(AnnotatedString(typed))
            assertEquals(typed.length, drawn.text.length, typed)
            (0..typed.length).forEach { assertEquals(it, drawn.offsetMapping.originalToTransformed(it), typed) }
        }
        assertEquals("10${NARROW_SPACE}mm", UnitStyling().filter(AnnotatedString("10 mm")).text.text)
        assertEquals(listOf("in"), smaller(UnitStyling().filter(AnnotatedString("12.5 in")).text), "typed, an inch is a unit")
    }

    @Test
    fun noTextIsDrawnPastTheValueText() {
        val past = sources().flatMap { file ->
            val text = file.readText()
            buildList {
                if (file.name != "ValueText.kt" && MATERIAL_TEXT.containsMatchIn(text)) add("${file.name}: Material's Text")
                if (BASIC_TEXT.containsMatchIn(text)) add("${file.name}: BasicText")
                if (file.name !in OWN_WORDS) {
                    MEASURED.findAll(text).map { it.groupValues[1] }.filterNot(::styled)
                        .forEach { add("${file.name}: measured ${it.take(30)}") }
                }
            }
        }
        assertEquals(emptyList(), past, "draws text past valueText")
    }

    private fun styled(measured: String) = measured.startsWith("valueText(") || measured.startsWith("labelText(")

    @Test
    fun everyDividerIsOneOfTheRules() {
        val drawn = sources().filter { it.name != "Rules.kt" && DIVIDER.containsMatchIn(it.readText()) }.map { it.name }
        assertEquals(emptyList(), drawn, "draws a divider of its own, not Rule or UprightRule")
    }

    private fun smaller(text: AnnotatedString): List<String> =
        text.spanStyles.filter { it.item.fontSize == UNIT_SIZE }.map { text.text.substring(it.start, it.end) }

    private fun sources(): List<File> = SOURCES.map { File(it).canonicalFile }.filter { it.isDirectory }
        .flatMap { root -> root.walkTopDown().filter { it.isFile && it.name.endsWith(".kt") }.toList() }
        .also { assertTrue(it.size > 100, "found the interface's sources: ${it.size}") }

    private companion object {
        val SOURCES = listOf(
            "src/commonMain/kotlin",
            "src/jvmMain/kotlin",
            "src/wasmJsMain/kotlin",
            "../dittocad-web/src/wasmJsMain/kotlin",
            "../dittocad-desktop/src/main/kotlin",
        )
        val MATERIAL_TEXT = Regex("""import androidx\.compose\.material3\.Text\b(?!Field)|material3\.Text\(""")
        val BASIC_TEXT = Regex("""\bBasicText\(""")
        val MEASURED = Regex("""measurer\.measure\(\s*([^\n]*)""")
        val DIVIDER = Regex("""\b(Horizontal|Vertical)Divider\(""")

        // Text drawn on the model or a picture that is never a value: the view cube's words and axis letters, planes'
        // names, a drawing sheet's own text as it is printed, and a bug report's markup as the user wrote it.
        val OWN_WORDS = setOf("ViewCube.kt", "ReachView.kt", "SheetCanvas.kt", "MarkupPainter.kt")
    }
}
