package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.TaperedFlats
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.locate
import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class TaperedFlatsTest {
    private val fit = Tolerance.DEFAULT
    private val wall = 0.5

    private fun boss(): Body {
        val foot = Vec2(7.25, 1.0)
        val flank = listOf(
            Segment.LineTo(Vec2(3.8, 5.6)),
            Segment.ArcTo(Vec2(3.0, 6.0), Vec2(3.0, 5.0), true),
        )
        val radial = flank + listOf(Segment.LineTo(Vec2(0.0, 6.0)), Segment.LineTo(Vec2(0.0, 1.0)), Segment.LineTo(foot))
        val back = flank + listOf(
            Segment.LineTo(Vec2(-3.0, 6.0)),
            Segment.ArcTo(Vec2(-3.8, 5.6), Vec2(-3.0, 5.0), true),
            Segment.LineTo(Vec2(-7.25, 1.0)),
            Segment.LineTo(foot),
        )
        val frame = Frame(Vec3.Y * 10.0, Vec3.X, Vec3.Z)
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val end = Solids.revolve(Profile(ProfileLoop.Path(foot, radial)), frame, axis, PI, "end").orThrow()
        val stem = Solids.extrude(Profile(ProfileLoop.Path(foot, back)), frame, 10.0, "back").orThrow()
        val barrel = cylinder(sqrt(109.0), 24.0, Frame(Vec3.X * -12.0, Vec3.Y, Vec3.Z), "tube")
        return Booleans.union(Booleans.union(end, stem).orThrow(), barrel).orThrow()
    }

    @Test
    fun wallsStopOnTheInnerCylinderOnBothSidesOfTheBoss() {
        val part = boss()
        val flats = part.faces.filter { it.surface is Plane && it.edges.size == 3 }
        val counts = listOf(10, 1000).map { count ->
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 + it * 2.0), "box$it").faces }
            val group = Body(part.faces + far)
            var seen = 0
            val corners = TaperedFlats(wall, fit) { group.facesOn(it).also { seen++ } }
            val fills = assertNotNull(corners.joins(flats, emptySet()) { true })
            assertEquals(2, fills.size)
            for (fill in fills) {
                val x = if (fill.bounds.min.x > 0) 5.0 else -5.0
                assertTrue(BodyCheck.findings(fill, fit).isEmpty())
                assertEquals(Containment.INSIDE, fill.locate(Vec3(x, 9.8, 3.5), fit))
                assertEquals(Containment.OUTSIDE, fill.locate(Vec3(x, 9.0, 3.5), fit))
            }
            assertTrue(assertNotNull(corners.joins(flats, emptySet()) { false }).isEmpty())
            seen
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }
}
