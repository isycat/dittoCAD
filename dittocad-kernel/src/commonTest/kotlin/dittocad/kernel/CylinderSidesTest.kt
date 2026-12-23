package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.CylinderSides
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.TaperedRims
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.acos
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class CylinderSidesTest {
    private val t = 0.5
    private val fit = Tolerance.DEFAULT
    private val upper = Vec2(3.0, 4.0)
    private val lower = Vec2(3.0, -4.0)
    private val sweep = TWO_PI - 2 * acos(3.0 / 5.0)

    private fun lobes(): Body {
        val left = Segment.ArcTo(lower, Vec2(0.0, 0.0), true)
        val right = Segment.ArcTo(upper, Vec2(6.0, 0.0), true)
        val loop = ProfileLoop.Path(upper, listOf(left, right))
        return Solids.extrude(Profile(loop), Frame.WORLD, 4.0, "lobes").orThrow()
    }

    private fun among(part: Body, count: Int): Body {
        val boxes = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "box$it").faces }
        return Body(part.faces + boxes)
    }

    @Test
    fun twoOffsetArcsStillMeetOnTheBisector() {
        val part = lobes()
        val face = part.faces.first { it.surface is Cylinder }
        val cylinder = face.surface as Cylinder
        val at = if (cylinder.frame.origin.x < 3.0) upper else lower
        val start = cylinder.parameters(Vec3(at.x, at.y, 0.0)).x
        val counts = listOf(10, 1000).map { count ->
            val body = among(part, count)
            var seen = 0
            val sides = CylinderSides(emptySet(), fit) { edge ->
                seen++
                body.facesOn(edge)
            }
            val sector = assertNotNull(sides.on(face))
            val (from, length) = sector.span(start, sweep, t)
            assertNear(TWO_PI - 2 * acos(3.0 / (5.0 - t)), length)
            assertNear(start + sweep / 2, from + length / 2)
            assertNull(sector.opening(from, length, t, 0.0))
            seen
        }
        assertEquals(listOf(2, 2), counts)
    }

    @Test
    fun anOpenFlankStaysAtItsOriginalRadius() {
        val pair = lobes()
        val faces = pair.faces.filter { it.surface is Cylinder }.sortedBy { (it.surface as Cylinder).frame.origin.x }
        val (left, right) = faces
        val sides = CylinderSides(setOf(right.name), fit, pair::facesOn)
        val sector = assertNotNull(sides.on(left))
        val start = sector.cylinder.parameters(Vec3(upper.x, upper.y, 0.0)).x
        val profile = assertNotNull(sector.opening(start, sweep, t, 0.0))
        val cut = (profile.outer as ProfileLoop.Path).segments
        val inner = cut[2] as Segment.ArcTo
        val flank = cut.last() as Segment.ArcTo
        assertNear(5.0 - t, inner.end.distanceTo(inner.centre))
        assertNear(5.0, inner.end.distanceTo(flank.centre))
        assertNear(5.0, flank.end.distanceTo(flank.centre))
    }

    @Test
    fun groovesLeaveTheBevelBetweenTheOffsetEndAndShaft() {
        val section = listOf(Vec2(6.0, 0.0), Vec2(10.0, 0.0), Vec2(10.0, 7.5), Vec2(9.5, 8.0), Vec2(6.0, 8.0))
        val side = Frame(Vec3.ZERO, Vec3.X, Vec3.Z)
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val ring = Solids.revolve(Profile.polygon(section), side, axis, TWO_PI, "part").orThrow()
        val part = listOf(-10.0, 10.0).fold(ring) { solid, x ->
            val frame = Frame(Vec3(x, 0.0, -1.0), Vec3.X, Vec3.Y)
            Booleans.subtract(solid, cylinder(2.0, 10.0, frame, "groove$x")).orThrow()
        }
        val walls = part.faces.filter { it.surface is Cone }
        assertEquals(2, walls.size)
        val cone = walls.first().surface as Cone
        val counts = listOf(10, 1000).map { count ->
            val body = among(part, count)
            var seen = 0
            val rims = TaperedRims(emptySet(), fit) { edge ->
                seen++
                body.facesOn(edge)
            }
            val profile = assertNotNull(rims.interrupted(walls, cone, t))
            val path = profile.outer as ProfileLoop.Path
            val points = path.segments.map { it.end }
            val neck = points.single { it.x == 10.0 - t }
            assertNear(7.5 - t * (sqrt(2.0) - 1.0), cone.frame.origin.z + neck.y * cone.frame.z.z)
            assertNear(9.5 - t * (sqrt(2.0) - 1.0), points.minOf { it.x })
            seen
        }
        assertEquals(listOf(8, 8), counts)
        val opened = TaperedRims(setOf(walls.first().name), fit, part::facesOn)
        assertNull(opened.interrupted(walls, cone, t))
    }
}
