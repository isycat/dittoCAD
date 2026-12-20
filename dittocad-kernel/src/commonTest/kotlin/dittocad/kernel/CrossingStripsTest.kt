package dittocad.kernel

import dittocad.kernel.construct.CrossingStrips
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.clearOrCrossesOnce
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class CrossingStripsTest {
    private val height = 4.0
    private val move = 1.5

    private fun blank(): Body {
        val start = Vec2(0.0, -1.0)
        val sides = listOf(
            Segment.LineTo(Vec2(1.0, -1.5)),
            Segment.LineTo(Vec2(3.0, -1.5)),
            Segment.LineTo(Vec2(3.0, 1.5)),
            Segment.LineTo(Vec2(1.0, 1.5)),
            Segment.LineTo(Vec2(0.0, 1.0)),
            Segment.LineTo(start),
        )
        return Solids.extrude(Profile(ProfileLoop.Path(start, sides)), Frame.WORLD, height, "plate").orThrow()
    }

    private fun select(body: Body) = body.faces.single { face -> face.edges.all { it.midpoint.x == 0.0 } }

    @Test
    fun theEndAdvancesPastBothShoulders() {
        val part = blank()
        val end = select(part)
        val moved = assertNotNull(CrossingStrips(part, end, Tolerance.DEFAULT).moved(-move))
        val expected = (3.0 - move) * 3.0 * height
        assertNear(expected, checkedProperties(moved).volume)
        assertEquals(part.faces.size - 2, moved.faces.size)
        val face = assertNotNull(moved.faceCalled(end.name))
        assertTrue(face.edges.all { abs(it.midpoint.x - move) <= Tolerance.DEFAULT.linear })
        val direct = Shells.shiftFace(part, end.name, Vec3.X * move).orThrow()
        assertNear(expected, checkedProperties(direct).volume)
        val solver = CrossingStrips(part, end, Tolerance.DEFAULT)
        assertNull(solver.moved(-0.5))
        assertNull(solver.moved(-3.0))
        assertNull(solver.moved(move))
    }

    @Test
    fun trimmedRailsCountOnlyCrossingsInsideTheEdge() {
        val knots = List(4) { 0.0 } + List(4) { 1.0 }
        val points = listOf(-9.0, 13.0, -13.0, 9.0).mapIndexed { i, h -> Vec3(i.toDouble(), h, 0.0) }
        val rail = BSplineCurve(3, knots, points)

        // The ordinate is 3(2t - 1)(4t - 1)(4t - 3).
        fun clear(a: Double, b: Double) = rail.clearOrCrossesOnce(a, b, Tolerance.DEFAULT) { it.y }
        assertFalse(clear(0.0, 1.0))
        assertTrue(clear(0.0, 0.125))
        assertTrue(clear(0.0, 0.375))
        assertTrue(clear(0.625, 0.375))
        assertFalse(clear(0.375, 0.625))
        assertFalse(clear(0.0, 0.25))
    }

    @Test
    fun unrelatedBoxesAddNoWallVisits() {
        val blank = blank()
        val end = select(blank)
        fun visits(count: Int): Int {
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "far$it").faces }
            val model = Body(blank.faces + others)
            var seen = 0
            val change = CrossingStrips(model, end, Tolerance.DEFAULT) { edge ->
                seen++
                model.facesOn(edge)
            }
            val made = assertNotNull(change.moved(-move))
            assertSame(others.last(), made.faceCalled(others.last().name))
            return seen
        }
        assertEquals(visits(10), visits(1000))
    }
}
