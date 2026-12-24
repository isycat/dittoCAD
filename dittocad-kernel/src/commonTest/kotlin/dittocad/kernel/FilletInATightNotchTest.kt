package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The mouth of a small notch with a round bottom, in the bevelled rim of a disc, is rounded with a ball only just
 * smaller than the path it rolls along bends: that path bends at 0.506 mm. The round itself bends gently, and what it
 * meets is found as readily as at any other radius and whichever way the part is turned.
 */
class FilletInATightNotchTest {
    @Test
    fun aBallNearlyAsWideAsItsPathBendsIsRolledWhicheverWayThePartIsTurned() {
        for (turn in listOf(0.0, 30.0, 36.6, 201.3)) {
            val (part, mouth) = notchedDisc(turn)
            for ((radius, removed) in listOf(0.5 to 0.00725, 0.505 to 0.00741, 0.51 to 0.00757)) {
                val before = TracingWork.cells
                val made = Blends.fillet(part, mouth, radius, "round").orThrow()
                val at = "turned $turn, radius $radius"
                assertEquals(emptyList(), BodyCheck.newFindings(made, listOf(part), Tolerance.DEFAULT).map { it.message }, at)
                assertEquals(removed, checkedProperties(part).volume - checkedProperties(made).volume, 1e-5, at)
                assertTrue(TracingWork.cells - before < 1000, "$at: ${TracingWork.cells - before} cells searched")
            }
        }
    }

    /** The disc turned by [turn] degrees about its axis, and the three edges of the notch's mouth on the bevel. */
    private fun notchedDisc(turn: Double): Pair<Body, List<Edge>> {
        val ahead = turn * PI / 180
        val frame = Frame(Vec3.ZERO, Vec3(cos(ahead), sin(ahead), 0.0), Vec3(-sin(ahead), cos(ahead), 0.0))
        val centre = Vec2(15.1722, 0.0)
        val slant = sqrt(0.5)
        val (low, high) = centre + Vec2(-slant, -slant) * 0.3 to centre + Vec2(-slant, slant) * 0.3
        // The walls go on from the notch's round at 45 degrees to the disc's side.
        val rim = { from: Vec2, way: Vec2 ->
            val along = from.x * way.x + from.y * way.y
            from + way * (sqrt(along * along - from.x * from.x - from.y * from.y + 15.0 * 15.0) - along)
        }
        val (under, over) = rim(low, Vec2(slant, -slant)) to rim(high, Vec2(slant, slant))
        val origin = Vec2(0.0, 0.0)
        val outline = listOf(
            Segment.ArcTo(Vec2(-15.0, 0.0), origin, true),
            Segment.ArcTo(under, origin, true),
            Segment.LineTo(low),
            Segment.ArcTo(high, centre, false),
            Segment.LineTo(over),
        )
        val disc = Solids.extrude(Profile(ProfileLoop.Path(over, outline)), frame, 10.0, "disc").orThrow()
        val fromAxis = { edge: Edge -> hypot(edge.midpoint.x, edge.midpoint.y) }
        val top = disc.edges.filter { abs(it.midpoint.z - 10.0) < 1e-9 && abs(fromAxis(it) - 15.0) < 1e-9 }
        val bevelled = Blends.chamfer(disc, top, 0.5, "bevel").orThrow()
        val mouth = bevelled.edges.filter { edge ->
            val sides = bevelled.facesOn(edge).map { it.name.value }
            sides.any { it.startsWith("disc") } && sides.any { it.startsWith("bevel") } && edge.midpoint.z > 9.5 &&
                fromAxis(edge) in 14.7..14.9999
        }
        assertEquals(3, mouth.size)
        return bevelled to mouth
    }
}
