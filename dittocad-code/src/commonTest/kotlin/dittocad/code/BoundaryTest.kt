package dittocad.code

import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.code.units.Unit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

/** The structures every language and the window share: exact literals, maths read and written, controls. */
class BoundaryTest {
    @Test
    fun decimalsKeepTheTextTheyWereWrittenAs() {
        assertEquals("0.1", Decimal.of("0.1")?.text)
        assertEquals("1e-3", Decimal.of("1e-3")?.text)
        assertNull(Decimal.of("-1"), "a decimal carries no sign")
        assertNull(Decimal.of(".5"))
        assertNull(Decimal.of("1."))
    }

    @Test
    fun mathsReadsBackAsItIsWritten() {
        listOf("40 mm", "width / 2", "-(a + b) * 2", "a - (b - c)", "sqrt(area) + 1 in", "min(a, b) / (c * d)", "0.1 mm").forEach { text ->
            assertEquals(text, accepted(parseMaths(text)).toMaths())
        }
        assertEquals(
            Expression.Binary(Operator.PLUS, Expression.Literal(Decimal.of("0.1")!!, Unit.MILLIMETRE), Expression.Name("w")),
            accepted(parseMaths("0.1 mm + w")),
        )
    }

    @Test
    fun mathsThatDoesNotReadSaysWhere() {
        val text = "40 mm + * 2"
        val diagnostic = assertIs<Checked.Rejected>(parseMaths(text)).diagnostics.single()
        assertEquals("expected a value but found '*'", diagnostic.message)
        assertEquals("*", diagnostic.span.of(text))
        assertEquals("there is no function 'tan'", assertIs<Checked.Rejected>(parseMaths("tan(a)")).diagnostics.single().message)
    }

    @Test
    fun expressionsEvaluateWithTheirDimensions() {
        val values = mapOf("w" to Quantity.length(30.0))
        assertEquals(Quantity.length(15.0), value(accepted(parseMaths("w / 2")).evaluate(values::get)))
        assertEquals(Dimension.AREA, value(accepted(parseMaths("w * 2 mm")).evaluate(values::get)).dimension)
        assertEquals(
            "cannot add a length and an angle",
            assertIs<Evaluated.Failed>(accepted(parseMaths("w + 3 deg")).evaluate(values::get)).reason,
        )
        assertEquals("'h' is not defined", assertIs<Evaluated.Failed>(accepted(parseMaths("h")).evaluate(values::get)).reason)
    }

    @Test
    fun aBareNumberAddedToALengthIsWrittenInTheLengthsUnit() {
        val values = mapOf("t" to Quantity.length(20.0), "a" to Quantity.of(30.0, Unit.DEGREE), "n" to Quantity.number(2.0))
        val units = mapOf(Dimension.LENGTH to Unit.MILLIMETRE, Dimension.ANGLE to Unit.DEGREE)
        fun written(text: String) = accepted(parseMaths(text)).withUnitsWritten(values::get, units::get).toMaths()
        assertEquals("t + 5 mm", written("t + 5"))
        assertEquals("5 mm + t", written("5 + t"))
        assertEquals("t - 2.5 mm + 1 mm", written("t - 2.5 + 1"))
        assertEquals("2 * t - 1 mm", written("2 * t - 1"))
        assertEquals("-3 mm + t", written("-3 + t"))
        assertEquals("a + 15 deg", written("a + 15"))
        assertEquals("max(t, t + 3 mm)", written("max(t, t + 3)"))
        listOf("n + 1", "t * 2", "t / 4", "10 + 5", "t + 1 in", "h + 2", "t + (2 + 3)").forEach { kept ->
            assertEquals(kept, written(kept), "kept as written")
        }
        assertIs<Evaluated.Failed>(accepted(parseMaths("t + 5")).evaluate(values::get), "evaluating stays strict")
    }

    @Test
    fun aControlValueIsASignedNumberWithAUnit() {
        assertEquals(ControlValue(Decimal.of("2.5")!!, Unit.MILLIMETRE, negative = true), ControlValue.parse("-2.5 mm"))
        assertEquals("1 in", ControlValue.parse("1in").toString())
        assertNull(ControlValue.parse("2 mm + 1 mm"))
    }

    @Test
    fun theControlDrivingASizeIsTheLiteralOrTheParameterWrittenThere() {
        val size = ControlId("size")
        val literal = ControlId("block#0")
        val script = Script(
            Declarations(
                parameters = listOf(DeclaredParameter("size", Expression.Literal(Decimal.of("20")!!, Unit.MILLIMETRE, size), Span(0, 1))),
                bodies = listOf(
                    DeclaredBody(
                        "block",
                        Solid.Extrusion(
                            "block.box0",
                            Profile.Rectangle(Expression.Name("size"), Expression.Name("depth")),
                            Expression.Literal(Decimal.of("5")!!, Unit.MILLIMETRE, literal),
                        ),
                        Span(1, 2),
                    ),
                ),
            ),
            listOf(size, literal).map { Control(it, it.value, ControlValue(Decimal.of("1")!!, Unit.MILLIMETRE), Span(0, 1)) },
        )
        assertEquals(size, script.controlDriving("block.box0", Size.WIDTH)?.id)
        assertEquals(literal, script.controlDriving("block.box0", Size.HEIGHT)?.id)
        assertNull(script.controlDriving("block.box0", Size.DEPTH), "a model parameter sets it")
        assertNull(script.controlDriving("block.box0", Size.RADIUS), "a box has no radius")
    }

    private fun <T> accepted(checked: Checked<T>): T = assertIs<Checked.Accepted<T>>(checked).value

    private fun value(evaluated: Evaluated): Quantity = assertIs<Evaluated.Value>(evaluated).quantity
}
