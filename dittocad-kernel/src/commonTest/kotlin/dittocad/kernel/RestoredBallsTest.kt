package dittocad.kernel

import dittocad.kernel.blend.BlendWork
import dittocad.kernel.blend.Section
import dittocad.kernel.blend.VaryingSection
import dittocad.kernel.blend.rollingBall
import dittocad.kernel.blend.withRestoredBalls
import dittocad.kernel.diagnostics.DroppedException
import dittocad.kernel.diagnostics.stillWanted
import dittocad.kernel.diagnostics.whileStillWanted
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertSame

class RestoredBallsTest {
    private val stock = box(6.0, 4.0, 3.0)
    private val edge = stock.edges.first()
    private val uses = stock.usesOf.getValue(edge)
    private val section = Section.Round(0.5)
    private val fit = Tolerance.DEFAULT

    private fun roll() = rollingBall(edge, uses, section, "rim", fit)

    @Test
    fun nestedAttemptsRollOncePerPutBackRegardlessOfOtherBoxes() {
        for (count in listOf(10, 1_000)) {
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3(-2.0 * it, 0.0, 0.0), "other$it").faces }
            val sides = Body(stock.faces + others).usesOf.getValue(edge)
            val pair = sides.single { it.second.forward }.first to sides.single { !it.second.forward }.first
            fun carried() = assertNotNull(VaryingSection.rolled(edge, pair, section.radius, "rim", fit))
            val before = BlendWork.balls
            val expected = carried()
            roll()
            assertEquals(2L, BlendWork.balls - before)
            repeat(2) {
                val start = BlendWork.balls
                withRestoredBalls {
                    val ball = rollingBall(edge, sides.reversed(), section, "rim", fit)
                    val actual = withRestoredBalls { carried() }
                    assertSame(ball, roll())
                    assertEquals(expected.path, actual.path)
                    assertEquals(expected.surface, actual.surface)
                    assertEquals(expected.onFirst, actual.onFirst)
                    assertEquals(expected.onSecond, actual.onSecond)
                }
                assertEquals(1L, BlendWork.balls - start, "one roll with $count other boxes")
                assertNotSame(roll(), roll())
            }
        }
    }

    @Test
    fun eachReachSectionAndOrderedFacePairGetsItsOwnBall() {
        val opposite = uses.map { (face, use) -> face to use.copy(forward = !use.forward) }
        val before = BlendWork.balls
        withRestoredBalls {
            val original = roll()
            val extended = rollingBall(edge, uses, section, "rim", fit, pastEnds = 8.0)
            assertNotSame(original, extended)
            assertSame(extended, rollingBall(edge, uses, section, "rim", fit, pastEnds = 8.0))
            assertEquals(0.75, rollingBall(edge, uses, Section.Round(0.75), "rim", fit).size)
            val otherSide = rollingBall(edge, opposite, section, "rim", fit)
            assertSame(original.second, otherSide.first)
            assertSame(original.first, otherSide.second)
            assertNotSame(original, rollingBall(edge, uses, section, "other", fit))
            assertNotSame(original, rollingBall(edge, uses, section, "rim", fit.copy(linear = fit.linear / 2)))
            assertSame(original, roll())
        }
        assertEquals(6L, BlendWork.balls - before)
    }

    @Test
    fun cancellationDiscardsTheRolls() {
        val before = BlendWork.balls
        assertFailsWith<DroppedException> {
            withRestoredBalls {
                assertSame(roll(), roll())
                whileStillWanted({ false }) { stillWanted() }
            }
        }
        assertEquals(1L, BlendWork.balls - before)
        assertNotSame(roll(), roll())
        assertEquals(3L, BlendWork.balls - before)
    }

    @Test
    fun closedBandsKeepTheirOwnTopology() {
        val drum = cylinder(4.0, 3.0)
        val rim = drum.edges.first { it.isClosed }
        fun closed() = rollingBall(rim, drum.usesOf.getValue(rim), section, "rim", fit)
        withRestoredBalls { assertNotSame(closed(), closed()) }
    }
}
