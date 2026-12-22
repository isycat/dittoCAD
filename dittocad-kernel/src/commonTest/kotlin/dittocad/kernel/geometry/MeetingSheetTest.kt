package dittocad.kernel.geometry

import dittocad.kernel.assertNear
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class MeetingSheetTest {
    private val plane = Plane(Frame(Vec3.ZERO, Vec3.X, Vec3.Z))
    private val start = Vec2(0.5, 0.5)

    // The two feet lie in z = 0, with a gap between x = -1 and x = 0.
    private fun foldedStrip() = BSplineSurface(
        1,
        1,
        listOf(0.0, 0.0, 1.0, 2.0, 3.0, 4.0, 5.0, 5.0),
        listOf(0.0, 0.0, 1.0, 1.0),
        listOf(
            Vec3.ZERO,
            Vec3.X,
            Vec3(1.0, 0.0, 1.0),
            Vec3(-2.0, 0.0, 1.0),
            Vec3(-2.0, 0.0, 0.0),
            -Vec3.X,
        ).map { listOf(it - Vec3.Y, it + Vec3.Y) },
    )

    @Test
    fun crossingTheGapKeepsThePointWithoutTheFirstSheetsParameters() {
        val strip = foldedStrip()
        val from = strip.point(start)
        val target = strip.point(Vec2(4.5, 0.5))
        val local = strip.parametersNear(target, start, Double.POSITIVE_INFINITY, kept = false)
        assertNear(1.5, strip.point(local).distanceTo(target))
        val ways = listOf(
            Meeting(strip, plane) to OnSheets(from, first = start),
            Meeting(plane, strip) to OnSheets(from, second = start),
        )
        ways.forEach { (meeting, beside) ->
            val found = assertNotNull(meeting.projectionOnSheets(target, Vec3.X, beside))
            assertNear(target, found.point)
            assertNull(found.first)
            assertNull(found.second)
            assertNear(target, strip.point(strip.parameters(found.point)))
        }
    }

    @Test
    fun followingTheFirstSheetToItsBorderKeepsItsParametersWithoutSearchingTheSpread() {
        val strip = foldedStrip()
        val meeting = Meeting(strip, plane)
        val beside = OnSheets(strip.point(start), first = start)
        val before = strip.searches
        val found = assertNotNull(meeting.projectionOnSheets(Vec3.ZERO, Vec3.X, beside))
        assertNear(Vec3.ZERO, found.point)
        assertNear(found.point, strip.point(assertNotNull(found.first)))
        assertEquals(before, strip.searches)
    }
}
