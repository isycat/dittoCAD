package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.CheckWork
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Whether an edge passes through a face of its own shell is worked out, not sought point by point, where the face is
 * flat and the edge straight, round or a spline: its distance from the plane runs between its ends', swings about its
 * centre's, or lies between its control points'.
 * A machined plate of pockets, all straight edges and flat faces, is checked whole without one point along an edge asked
 * which side of a face it lies, though its edge and face pairs are weighed as before. The work is counted.
 */
class PiercingSidesWorkTest {
    private fun pocketed(): Body = (0 until POCKETS).fold(box(200.0, 40.0, 10.0, name = "plate")) { plate, at ->
        Booleans.subtract(plate, box(4.0, 4.0, 6.0, Vec3(8.0 * at + 4.0, 18.0, 5.0), "pocket$at")).orThrow()
    }.let { cut -> Body(cut.faces.map { Face(it.surface, it.forward, it.loops, it.name) }) }

    @Test
    fun aPlateOfPocketsAsksNoPointAlongAnEdge() {
        val plate = pocketed()
        val (pierced, sides) = CheckWork.pierced to CheckWork.sides
        assertTrue(BodyCheck.findings(plate, Tolerance.DEFAULT).isEmpty(), "the plate is sound")
        assertTrue(CheckWork.pierced > pierced, "its edges are weighed against its faces")
        assertEquals(0L, CheckWork.sides - sides, "points along edges asked which side of a face they lie")
    }

    /** A block whose back wall bulges along a spline: its spline edges are held against its flat faces without a point asked. */
    @Test
    fun aSplineEdgeAgainstFlatFacesAsksNoPoint() {
        val bulge = BSplineCurve(
            3,
            listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0),
            listOf(Vec3(40.0, 30.0, 0.0), Vec3(28.0, 38.0, 0.0), Vec3(12.0, 34.0, 0.0), Vec3(0.0, 30.0, 0.0)),
        )
        val outline = ProfileLoop.Path(
            Vec2(0.0, 0.0),
            listOf(
                Segment.LineTo(Vec2(40.0, 0.0)),
                Segment.LineTo(Vec2(40.0, 30.0)),
                Segment.CurveTo(Vec2(0.0, 30.0), bulge),
                Segment.LineTo(Vec2(0.0, 0.0)),
            ),
        )
        val block = Solids.extrude(Profile(outline), Frame.WORLD, 10.0, "block").orThrow()
        val fresh = Body(block.faces.map { Face(it.surface, it.forward, it.loops, it.name) })
        val (pierced, sides) = CheckWork.pierced to CheckWork.sides
        assertTrue(BodyCheck.findings(fresh, Tolerance.DEFAULT).isEmpty(), "the block is sound")
        assertTrue(CheckWork.pierced > pierced, "its edges are weighed against its faces")
        assertEquals(0L, CheckWork.sides - sides, "points along edges asked which side of a face they lie (128 when sampled)")
    }

    private companion object {
        const val POCKETS = 24
    }
}
