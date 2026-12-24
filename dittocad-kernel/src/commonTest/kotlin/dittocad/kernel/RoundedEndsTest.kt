package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.RoundedEnds
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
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

class RoundedEndsTest {
    private val fit = Tolerance.DEFAULT
    private val thickness = 0.5

    private fun post(): Body {
        val foot = Vec2(-4.0, 1.0)
        val sides = listOf(
            Segment.LineTo(Vec2(1.0, 1.0)),
            Segment.LineTo(Vec2(1.0, 6.0)),
            Segment.ArcTo(Vec2(0.0, 7.0), Vec2(0.0, 6.0), true),
            Segment.LineTo(Vec2(-4.0, 7.0)),
            Segment.LineTo(foot),
        )
        val profile = Profile(ProfileLoop.Path(foot, sides))
        val stem = Solids.extrude(profile, Frame(Vec3.Z * 3.0, Vec3.X, Vec3.Y), 10.0, "stem").orThrow()
        val barrel = cylinder(10.0, 12.0, Frame(Vec3.X * -6.0, Vec3.Y, Vec3.Z), "tube")
        return Booleans.union(stem, barrel).orThrow()
    }

    @Test
    fun onlyTheStripInsideBothWallsFillsTheExposedEnd() {
        val part = post()
        val local = part.faces.filter { it.surface is Cylinder }
        val counts = listOf(10, 1000).map { count ->
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 + it * 2.0), "box$it").faces }
            val group = Body(part.faces + far)
            val ends = RoundedEnds(thickness, fit, group)
            var seen = 0
            val joins = ends.joins(local, emptySet()) { vertex ->
                val at = vertex.position
                val near = group.edgesMeeting(Aabb(at, at), fit.linear)
                seen += near.size
                near.any { it.distanceTo(at) <= fit.linear }
            }
            val fill = assertNotNull(joins).single()
            assertTrue(BodyCheck.findings(fill, fit).isEmpty())
            assertEquals(Containment.INSIDE, fill.locate(Vec3(0.6, 6.3, 7.5), fit))
            assertEquals(Containment.OUTSIDE, fill.locate(Vec3(0.3, 6.3, 7.5), fit))
            assertEquals(Containment.OUTSIDE, fill.locate(Vec3(0.6, 6.3, 7.0), fit))
            assertTrue(assertNotNull(ends.joins(local, emptySet()) { false }).isEmpty())
            seen
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }
}
