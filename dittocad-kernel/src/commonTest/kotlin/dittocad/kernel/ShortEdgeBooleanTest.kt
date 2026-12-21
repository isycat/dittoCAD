package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Boolean arrangements on solids with short edges or one-sided plane-to-B-spline tangencies:
 * - A solid's own short open edge must never collapse to a degenerate self-loop when arranged at a coarser file fit.
 * - A plane touching a quadratic ruled B-spline surface from one side does not cross it even when an interior control
 *   point of the B-spline pokes past the tangent plane.
 */
class ShortEdgeBooleanTest {
    @Test
    fun aShortOpenEdgeFarFromACutStaysWholeAtCoarseTolerance() {
        val bevel = 1e-5
        val outline = Profile.polygon(
            listOf(
                Vec2(0.0, 0.0),
                Vec2(20.0, 0.0),
                Vec2(20.0, 10.0 - bevel),
                Vec2(20.0 - bevel, 10.0),
                Vec2(0.0, 10.0),
            ),
        )
        val plate = Solids.extrude(outline, Frame.WORLD, 10.0, "plate").orThrow()
        val cut = box(5.0, 5.0, 14.0, Vec3(-1.0, -1.0, -2.0), "cut")
        val coarse = Tolerance(linear = 1e-3)
        val result = Booleans.subtract(plate, cut, coarse).orThrow()
        assertEquals(emptyList(), BodyCheck.findings(result, coarse), "valid solid with short edge preserved")
        val expected = checkedProperties(plate).volume - 4.0 * 4.0 * 10.0
        assertNear(expected, checkedProperties(result).volume, 1e-6, "volume after coarse-tolerance cut")
    }

    @Test
    fun aPlaneTouchingAQuadraticRuledBSplineFromOneSideDoesNotOsculate() {
        val arc = BSplineCurve(
            2,
            listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
            listOf(Vec3(20.0, 0.0, 0.0), Vec3(10.0, 2.0, 0.0), Vec3(0.0, 0.0, 0.0)),
        )
        val base = Profile(
            ProfileLoop.Path(
                Vec2(0.0, 0.0),
                listOf(
                    Segment.LineTo(Vec2(0.0, -4.0)),
                    Segment.LineTo(Vec2(20.0, -4.0)),
                    Segment.LineTo(Vec2(20.0, 0.0)),
                    Segment.CurveTo(Vec2(0.0, 0.0), arc),
                ),
            ),
        )
        val block = Solids.extrude(base, Frame.WORLD, 10.0, "block").orThrow()
        // At u = 0.5 the quadratic arc peaks at y = 1.0 while its middle control point sits at y = 2.0.
        // A hole cylinder starting at y = 1.0 and running along -Y has its entry cap plane tangent to the arc at y = 1.0.
        val holeFrame = Frame(Vec3(10.0, 1.0, 5.0), Vec3.X, Vec3.Z)
        val hole = Solids.cylinder(2.0, 3.0, "hole", holeFrame).orThrow()
        val cut = Booleans.subtract(block, hole).orThrow()
        assertEquals(emptyList(), BodyCheck.findings(cut), "tangent plane cap on curved B-spline leaves a valid solid")
        assertTrue(checkedProperties(cut).volume < checkedProperties(block).volume, "hole removes material")
    }
}
