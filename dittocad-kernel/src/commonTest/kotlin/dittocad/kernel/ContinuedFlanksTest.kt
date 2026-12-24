package dittocad.kernel

import dittocad.kernel.construct.ContinuedFlanks
import dittocad.kernel.construct.FlankTurn
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.math.atan2
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ContinuedFlanksTest {
    private val fit = Tolerance.DEFAULT
    private val direction = Vec3(0.8, 0.6, 0.0)
    private val offset = Vec3(0.3, -0.4, 0.0)
    private val centre = Vec3.Y * 0.625
    private val radius = 1.125
    private val length = (sqrt(17.0) - 3.0) / 8.0

    private fun sheet(): OffsetSurface {
        val net = listOf(0.0, 0.5, 1.0).map { listOf(direction * it, direction * it + Vec3.Z) }
        val knots = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        return OffsetSurface(BSplineSurface(2, 1, knots, listOf(0.0, 0.0, 1.0, 1.0), net), 0.5)
    }

    @Test
    fun theTangentRunsOnlyToTheFirstCircleContact() {
        val tube = Cylinder(Frame.WORLD.copy(origin = centre), radius)
        val before = sheet()
        val turn = FlankTurn(tube, before, fit)
        val a = -Vec3.Y * 0.5
        val after = assertNotNull(turn.continued(a, offset, Vec3.ZERO))
        assertNear(-direction * length, after.step)
        assertNear(offset + after.step, after.surface.point(Vec2(after.surface.base.spanU.start, 0.0)))
        val at = Vec2(0.5, 0.5)
        assertNear(before.point(at), after.surface.point(at))
        assertNear(before.normal(at), after.surface.normal(at))
        assertNull(turn.continued(a, a, Vec3.ZERO))
        assertNull(FlankTurn(tube, before.copy(distance = -0.5), fit).continued(a, offset, Vec3.ZERO))
    }

    private fun outline(): Body {
        val start = Vec2(0.0, -0.5)
        val path = listOf(
            Segment.LineTo(Vec2(0.0, 0.0)),
            Segment.LineTo(Vec2(0.3, -0.4)),
            Segment.LineTo(Vec2(1.1, 0.2)),
            Segment.LineTo(Vec2(1.1, -2.0)),
            Segment.LineTo(Vec2(-radius, -2.0)),
            Segment.LineTo(Vec2(-radius, centre.y)),
            Segment.ArcTo(start, Vec2(0.0, centre.y), true),
        )
        return Solids.extrude(Profile(ProfileLoop.Path(start, path)), Frame.WORLD, 1.0, "core").orThrow()
    }

    private fun core(): Body {
        val raw = outline()
        val sheet = sheet()
        val side = raw.faces.single { face ->
            face.bounds.size.z > fit.linear && face.edges.any { it.midpoint.distanceTo(offset + direction * 0.5) <= fit.linear }
        }
        val replacement = Face(sheet, false, side.loops, side.name)
        return Body(raw.faces.map { if (it === side) replacement else it })
    }

    @Test
    fun theTwoPlanarReturnsLeaveOneSharedEdge() {
        val shape = core()
        val slot = cylinder(0.5, 1.0).faces.single { it.surface is Cylinder }
        val point = offset - direction * length
        val angle = atan2(point.x, centre.y - point.y)
        val area = (point.x * 0.5 + point.x * offset.y - point.y * offset.x + radius * radius * (angle - sin(angle))) / 2
        val counts = listOf(10, 1000).map { count ->
            val boxes = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "box$it").faces }
            val body = Body(shape.faces + boxes)
            var seen = 0
            val joins = ContinuedFlanks(body, 0.5, fit) { edge ->
                seen++
                body.facesOn(edge)
            }
            val made = assertNotNull(joins.trimmed(slot))
            assertEquals(body.faces.size - 2, made.faces.size)
            val part = Body(made.faces - boxes.toSet())
            assertNear(shape.properties.volume - area, checkedProperties(part).volume)
            seen
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }
}
