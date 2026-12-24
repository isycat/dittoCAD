package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.RoundIntersections
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.edgesMeeting
import dittocad.kernel.topology.locate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class RoundIntersectionsTest {
    private val fit = Tolerance.DEFAULT
    private val thickness = 0.5

    private fun corner(from: Double, radius: Double, floor: Double, top: Double): Profile {
        val foot = Vec2(from, floor)
        val sides = listOf(
            Segment.LineTo(Vec2(radius, floor)),
            Segment.LineTo(Vec2(radius, top - 1.0)),
            Segment.ArcTo(Vec2(radius - 1.0, top), Vec2(radius - 1.0, top - 1.0), true),
            Segment.LineTo(Vec2(from, top)),
            Segment.LineTo(foot),
        )
        return Profile(ProfileLoop.Path(foot, sides))
    }

    private fun post(): Body {
        val frame = Frame(Vec3.ZERO, Vec3.Y, Vec3.Z)
        val vertical = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val barrel = Solids.revolve(corner(0.0, 10.0, 0.0, 4.0), frame, vertical, TWO_PI, "barrel").orThrow()
        val stem = Solids.extrude(corner(2.0, 6.0, 1.0, 3.75), frame.copy(origin = Vec3.X * 2.0), 10.0, "stem").orThrow()
        return Booleans.union(stem, barrel).orThrow()
    }

    @Test
    fun aStraightAndACircularRoundMeetWhereBothWallsTurn() {
        val part = post()
        val local = part.faces.filter { it.surface is Cylinder }
        val counts = listOf(10, 1000).map { count ->
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 + it * 2.0), "box$it").faces }
            val group = Body(part.faces + far)
            val ends = RoundIntersections(thickness, fit, group)
            var seen = 0
            val joins = ends.joins(local, emptySet()) { vertex ->
                val at = vertex.position
                val near = group.edgesMeeting(Aabb(at, at), fit.linear)
                seen += near.size
                near.any { it.distanceTo(at) <= fit.linear }
            }
            val fill = assertNotNull(joins).single()
            assertTrue(BodyCheck.findings(fill, fit).isEmpty())
            assertEquals(Containment.INSIDE, fill.locate(Vec3(7.9, 5.8, 3.0), fit))
            assertEquals(Containment.OUTSIDE, fill.locate(Vec3(8.0, 5.3, 3.0), fit))
            assertEquals(Containment.OUTSIDE, fill.locate(Vec3(7.2, 5.8, 3.0), fit))
            assertTrue(assertNotNull(ends.joins(local, emptySet()) { false }).isEmpty())
            seen
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }
}
