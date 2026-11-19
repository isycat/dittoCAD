package dittocad.kernel

import dittocad.kernel.boolean.Arrangement
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.over
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * A part seated against another, its top level with the other's, its rim a file's fitted curve that runs straight along
 * the other's side for a stretch and bends away at its ends, written a little off its faces (a blower fan's cowling over
 * the fan's housing). The rim lying along the side was met there at point after point, each taken as a crossing that
 * might slide along the rim its whole length; a curve across the top a millimetre and a half away was stopped at them,
 * and the intersection refused.
 */
class LooseRimAlongASideTest {
    @Test
    fun aPartWhoseLooseRimRunsAlongTheOthersSideIsIntersectedWhole() {
        val block = box(LONG, WIDE, DEEP, Vec3(0.0, 0.0, -DEEP), "block")
        val seated = loosened(seated())
        assertTrue(seated.looseness.isNotEmpty(), "the rim lies loose")
        val whole = MassProperties.of(seated).volume
        listOf(block to seated, seated to block).forEach { (target, tool) ->
            when (val met = Booleans.intersect(target, tool)) {
                is Outcome.Done -> assertNear(whole, MassProperties.of(met.value).volume, 1e-6, "what the two share")
                is Outcome.Failed -> fail("refused: ${met.failure}")
            }
        }
    }

    /** No curve across the top is stopped at a point of the rim it passes a millimetre and more away. */
    @Test
    fun noCurveStopsAtTheRimFromAfar() {
        val block = box(LONG, WIDE, DEEP, Vec3(0.0, 0.0, -DEEP), "block")
        val seated = loosened(seated())
        val far = Arrangement(block, seated, Tolerance.DEFAULT.over(block, seated)).loosened.filterValues { it > 1e-3 }
        assertTrue(far.isEmpty(), "curves stopped at ${far.map { (vertex, off) -> "${vertex.position} $off off" }}")
    }

    /** The rim meets the block's side where it comes onto it and where it leaves it, not at each place it was asked along the way. */
    @Test
    fun aRimRunningAlongASideMeetsItAtTheEndsOfTheStretch() {
        val side = Plane(Frame(Vec3.ZERO, Vec3.X, Vec3.Z))
        val met = curveSurfaceContact(RIM, 0.0, 4.0, side, Tolerance.DEFAULT).parameters
        assertEquals(2, met.size, "where the rim meets the side: ${met.map(RIM::point)}")
    }

    /**
     * A plate a millimetre thick under the block's top, between a rim that runs along the block's side y = 0 from x = 2 to 7
     * and bends inward to y = 0.5 at its ends, and a straight far side at y = 1.5.
     */
    private fun seated(): Body {
        val path = listOf(
            Segment.CurveTo(Vec2(9.0, 0.5), RIM),
            Segment.LineTo(Vec2(9.0, FAR)),
            Segment.LineTo(Vec2(1.0, FAR)),
            Segment.LineTo(Vec2(1.0, 0.5)),
        )
        return Solids.extrude(Profile(ProfileLoop.Path(Vec2(1.0, 0.5), path)), Frame(Vec3(0.0, 0.0, -1.0), Vec3.X, Vec3.Y), 1.0, "plate")
            .orThrow()
    }

    /** [plate] with its top rim written [STRAY] above where its faces meet, as a file's fitted edge may be. */
    private fun loosened(plate: Body): Body {
        val rim = plate.edges.single { it.curve is BSplineCurve && abs(it.midpoint.z) < 1e-9 }
        val curve = rim.curve as BSplineCurve
        val lifted = curve.copy(points = curve.points.map { it + Vec3(0.0, 0.0, STRAY) })
        val moved = Edge(lifted, rim.start, rim.end, rim.startVertex, rim.endVertex)
        val retraced = { loop: Loop -> Loop(loop.coedges.map { use -> if (use.edge === rim) Coedge(moved, use.forward) else use }) }
        return Body(plate.faces.map { Face(it.surface, it.forward, it.loops.map(retraced), it.name, it.origins) })
    }

    private companion object {
        const val LONG = 10.0
        const val WIDE = 4.0
        const val DEEP = 3.0
        const val FAR = 1.5
        const val STRAY = 3e-7

        /** The rim: straight along y = 0 from x = 2 to 7, bending inward to y = 0.5 at x = 1 and 9. */
        val RIM = BSplineCurve(
            3,
            listOf(0.0, 0.0, 0.0, 0.0, 1.0, 2.0, 3.0, 4.0, 4.0, 4.0, 4.0),
            listOf(1.0 to 0.5, 2.0 to 0.0, 3.0 to 0.0, 5.0 to 0.0, 7.0 to 0.0, 8.0 to 0.0, 9.0 to 0.5).map { (x, y) -> Vec3(x, y, 0.0) },
        )
    }
}
