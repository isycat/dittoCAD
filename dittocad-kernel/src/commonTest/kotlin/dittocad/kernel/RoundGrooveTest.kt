package dittocad.kernel

import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.DeMorganShell
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.RoundGroove
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class RoundGrooveTest {
    private val fit = Tolerance.DEFAULT
    private val wall = 0.5

    private fun shaft(offset: Double): Body {
        val radius = 6.0 - offset
        val root = 3.0 - offset
        val shoulder = 1.5 + offset
        val end = 6.0 - offset
        val start = Vec2(0.0, -end)
        val profile = listOf(
            Segment.LineTo(Vec2(radius, -end)),
            Segment.LineTo(Vec2(radius, -shoulder)),
            Segment.LineTo(Vec2(3.5, -shoulder)),
            Segment.ArcTo(Vec2(root, -1.0), Vec2(3.5, -1.0), false),
            Segment.LineTo(Vec2(root, 1.0)),
            Segment.ArcTo(Vec2(3.5, shoulder), Vec2(3.5, 1.0), false),
            Segment.LineTo(Vec2(radius, shoulder)),
            Segment.LineTo(Vec2(radius, end)),
            Segment.LineTo(Vec2(0.0, end)),
            Segment.LineTo(start),
        )
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val frame = Frame(Vec3.ZERO, Vec3.X, Vec3.Z)
        return Solids.revolve(Profile(ProfileLoop.Path(start, profile)), frame, axis, TWO_PI, "shaft").orThrow()
    }

    @Test
    fun bothRoundedShouldersMeetTheOffsetPlanesAtTheirOriginalRadii() {
        val stock = shaft(0.0)
        val inside = shaft(wall)
        val hollow = assertNotNull(DeMorganShell.hollow(stock, wall, emptySet(), "shell", fit))
        assertNear(stock.properties.volume - inside.properties.volume, checkedProperties(hollow).volume)
        assertEquals(stock.faces.size + inside.faces.size, hollow.faces.size)
    }

    @Test
    fun onlyAClosedGrooveUsesBothTangentCircles() {
        val stock = shaft(0.0)
        val lands = stock.faces.filter { it.surface is Plane && it.loops.size == 2 }
        val plane = lands.first()
        val lip = plane.loops.minBy { (it.coedges.single().edge.curve as Circle).radius }
        val opened = RoundGroove(setOf(lands.last().name), wall, fit, stock::facesOn)
        assertFalse(opened.follows(plane, lip))
        val counts = listOf(10, 1000).map { count ->
            val boxes = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "box$it").faces }
            val body = Body(stock.faces + boxes)
            var seen = 0
            val groove = RoundGroove(emptySet(), wall, fit) { edge ->
                seen++
                body.facesOn(edge)
            }
            assertTrue(groove.follows(plane, lip))
            seen
        }
        assertEquals(listOf(6, 6), counts)
    }
}
