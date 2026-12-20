package dittocad.code.kotlin

import dittocad.code.Checked
import dittocad.code.ControlId
import dittocad.code.ControlOrigin
import dittocad.code.ControlType
import dittocad.code.ControlValue
import dittocad.code.units.Dimension
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull

/**
 * Controls hold what their values are (regression case 114): measures in their units, whole and decimal numbers, truths
 * and enums' entries, by the type a `val` is written with or else by its value; set, each is written as Kotlin writes it.
 */
class TypedControlsTest {
    private val scripts = KotlinScripts()

    private val source = """
        enum class Style(val r: Int) { ROUND(5), SQUARE(2), CHAMFER(1), }
        val size by param(40.mm)
        val gap = 2.mm
        val turn = 15.deg
        val count = 3
        val ratio = 0.5
        val big: Long = 4
        val fine: Double = 2.5
        val rounded = true
        val style = Style.SQUARE
        val typed: Style = Style.ROUND
        val r = if (rounded) style.r.mm else 1.mm
        volume("b", box(size, r, gap * count))
    """.trimIndent()

    private val controls = accepted(scripts.run(source, emptyMap())).controls.filter { it.origin != ControlOrigin.LITERAL }

    private fun control(name: String) = controls.single { it.id == ControlId(name) }

    @Test
    fun eachControlHoldsWhatItsValueIs() {
        val choice = ControlType.Choice("Style", listOf("ROUND", "SQUARE", "CHAMFER"))
        assertEquals(
            listOf(
                "size" to ControlType.Measure(Dimension.LENGTH),
                "gap" to ControlType.Measure(Dimension.LENGTH),
                "turn" to ControlType.Measure(Dimension.ANGLE),
                "count" to ControlType.Whole,
                "ratio" to ControlType.DecimalNumber,
                "big" to ControlType.Whole,
                "fine" to ControlType.DecimalNumber,
                "rounded" to ControlType.Truth,
                "style" to choice,
                "typed" to choice,
            ),
            controls.map { it.id.value to it.type },
        )
        assertEquals(ControlValue.Entry("SQUARE"), control("style").value)
        assertEquals("Style.SQUARE", control("style").span.of(source))
        assertEquals(ControlValue.Entry("true"), control("rounded").value)
        assertEquals(ControlOrigin.VALUE, control("style").origin)
    }

    private fun refused(checked: Checked<String>) = assertIs<Checked.Rejected>(checked).diagnostics.single()

    @Test
    fun aControlIsSetAsKotlinWritesItsType() {
        fun set(name: String, value: ControlValue) = scripts.withControl(source, ControlId(name), value)
        fun line(written: String, name: String) = written.lines().single { it.startsWith("val $name ") }
        assertEquals("val style = Style.CHAMFER", line(accepted(set("style", ControlValue.Entry("CHAMFER"))), "style"))
        assertEquals("val rounded = false", line(accepted(set("rounded", ControlValue.Entry("false"))), "rounded"))
        assertEquals("val count = 5", line(accepted(set("count", assertNotNull(ControlValue.parse("5")))), "count"))
        assertEquals("val ratio = 3.0", line(accepted(set("ratio", assertNotNull(ControlValue.parse("3")))), "ratio"), "still a Double")
        assertEquals("val turn = 30.deg", line(accepted(set("turn", assertNotNull(ControlValue.parse("30 deg")))), "turn"))
        // What a control does not hold is refused, saying what it holds.
        assertEquals(
            "control 'count' holds a whole number, not a decimal number",
            refused(set("count", assertNotNull(ControlValue.parse("2.5")))).message,
        )
        assertEquals(
            "control 'style' holds one of Style's entries, ROUND, SQUARE, CHAMFER, not 'OVAL'",
            refused(set("style", ControlValue.Entry("OVAL"))).message,
        )
        assertEquals(
            "control 'rounded' holds true or false, not a whole number",
            refused(set("rounded", assertNotNull(ControlValue.parse("1")))).message,
        )
        // A choice set runs as written.
        accepted(scripts.run(accepted(set("style", ControlValue.Entry("ROUND"))), emptyMap()))
    }
}
