package dittocad.viewport

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** The grid shows round the parts alone: eight times each one's circle, those near each other melted into one shape. */
class GroundFieldTest {
    private val part = GroundCircle(30.0, -20.0, 10.0)

    @Test
    fun aPartAloneHasAFieldEightTimesItsCircleFullOverItsInnerHalf() {
        val field = GroundField.of(part)
        for (turn in 0 until 16) {
            fun at(away: Double) = field.at(part.x + away * cos(turn * 0.4), part.y + away * sin(turn * 0.4))
            assertEquals(1f, at(0.0))
            assertEquals(1f, at(39.0), 0.01f)
            assertEquals(0.5f, at(60.0), 0.02f)
            assertEquals(0f, at(80.5), 0.01f)
            assertEquals(0f, at(500.0))
        }
    }

    @Test
    fun everyLoneFieldHasTheSameStrengthsHoweverLarge() =
        assertSame(GroundField.of(part).strengths, GroundField.of(GroundCircle(-3.0, 900.0, 4000.0)).strengths)

    @Test
    fun partsFarApartKeepTheirOwnFields() {
        val far = part.copy(x = part.x + 400.0)
        val both = GroundField.of(listOf(part, far))
        for (away in 0..100 step 5) {
            val own = GroundField.of(part).at(part.x, part.y + away)
            assertEquals(own, both.at(part.x, part.y + away), 0.03f, "$away from the first")
            assertEquals(own, both.at(far.x, far.y + away), 0.03f, "$away from the second")
        }
        assertEquals(0f, both.at(part.x + 200.0, part.y), "nothing between them")
    }

    @Test
    fun fieldsThatMeetFillTheWaistBetweenThemAndAreNoBrighter() {
        val near = part.copy(x = part.x + 150.0)
        val both = GroundField.of(listOf(part, near))
        val between = part.x + 75.0
        assertTrue(GroundField.of(part).at(between, part.y) < 0.05f, "either's own field is nearly out there")
        assertTrue(both.at(between, part.y) > 0.3f, "filled: ${both.at(between, part.y)}")
        assertEquals(0f, both.at(part.x + 75.0, part.y + 81.0), 0.02f, "but no further out than they reach")
        assertTrue(both.strengths.all { (it.toInt() and 0xff) <= 255 })
    }

    @Test
    fun theOrderOfThePartsAndPartsWithinAnothersFullFieldChangeNothing() {
        val parts = listOf(part, part.copy(x = 170.0), GroundCircle(90.0, 90.0, 4.0))
        val field = GroundField.of(parts)
        assertContentEquals(field.strengths, GroundField.of(parts.reversed()).strengths)
        assertContentEquals(field.strengths, GroundField.of(parts + part.copy(radius = 1.0)).strengths)
    }

    @Test
    fun manyPartsTogetherSwellItNoFurtherThanTheyReach() {
        val row = (0 until 40).map { GroundCircle(it * 12.0, 0.0, 10.0) }
        val field = GroundField.of(row)
        for (x in 0..460 step 20) {
            assertEquals(1f, field.at(x.toDouble(), 0.0), 0.02f)
            assertTrue(field.at(x.toDouble(), 84.0) < 0.03f, "at $x: ${field.at(x.toDouble(), 84.0)}")
            assertTrue(abs(field.at(x.toDouble(), 60.0) - field.at(x.toDouble(), -60.0)) < 0.03f)
        }
    }
}
