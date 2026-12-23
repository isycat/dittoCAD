package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A chamfer along the inside edge of a groove cut across a round part, the groove narrower than the chamfer's distance
 * (buggy-hard 94188, 110832 and 125469, wabeco-hard 10792): the edge runs out to the part's round side at both ends, so
 * what the chamfer adds ends on that side, flush with it all across, shorter further out from the groove's wall. It was
 * refused, as what was added stopped square at the edge's ends.
 */
class InsideChamferEndsTest {
    private val radius = 10.0
    private val wall = 3.0
    private val floor = 5.0
    private val distance = 1.0
    private val width = 0.9
    private val upright = Frame(Vec3.ZERO, Vec3.X, Vec3.Y)

    @Test
    fun onAShaftItEndsOnTheRoundSide() = endsFlush(Solids.cylinder(radius, 10.0, "part").orThrow()) { radius }

    @Test
    fun onATaperedShaftItEndsOnTheCone() {
        val section = listOf(Vec2(0.0, 0.0), Vec2(radius + 1.0, 0.0), Vec2(radius - 1.0, 10.0), Vec2(0.0, 10.0))
        endsFlush(spun(Profile.polygon(section))) { z -> radius + 1.0 - z / floor }
    }

    @Test
    fun onABallItEndsOnTheBall() {
        val half = listOf(Segment.ArcTo(Vec2(0.0, radius), Vec2(0.0, 0.0), counterclockwise = true), Segment.LineTo(Vec2(0.0, -radius)))
        endsFlush(spun(Profile(ProfileLoop.Path(Vec2(0.0, -radius), half)))) { z -> sqrt(radius * radius - z * z) }
    }

    @Test
    fun onAShaftDrawnAsASplineItEndsOnTheSpline() = endsFlush(splined(seam = PI)) { radius }

    @Test
    fun itEndsAcrossTheSeamOfAClosedSpline() = endsFlush(splined(seam = atan2(sqrt(radius * radius - wall * wall), wall) - 0.01)) { radius }

    /** A notch in a step's floor at the end of its inside edge: the chamfer is not cut back to the notch's side all along. */
    @Test
    fun aNotchAtTheEndDoesNotTrimItAllAlong() {
        val cut = Solids.box(Vec3(20.0, 40.0, 20.0), "cut", Frame(Vec3(wall, -20.0, floor), Vec3.X, Vec3.Y)).orThrow()
        val notch = Solids.box(Vec3(20.0, 12.0, 2.0), "notch", Frame(Vec3(wall + width, 8.0, floor - 2.0), Vec3.X, Vec3.Y)).orThrow()
        val stepped = listOf(cut, notch).fold(splined(seam = PI)) { left, taken -> Booleans.subtract(left, taken).orThrow() }
        val edge = stepped.edges.single { abs(it.midpoint.x - wall) < 1e-9 && abs(it.midpoint.z - floor) < 1e-9 }
        val made = Blends.chamfer(stepped, listOf(edge), distance, "chamfer")
        val stepsBack = (made as? Outcome.Done)?.value?.faces.orEmpty().any { face ->
            (face.surface as? Plane)?.let { abs(abs(it.frame.z.x) - 1.0) < 1e-9 && abs(it.frame.origin.x - wall - width) < 1e-9 } == true &&
                face.edges.any { it.midpoint.z > floor + 1e-9 }
        }
        assertFalse(stepsBack, "a step along the chamfer's foot")
    }

    /** Chamfers the inside edge of a groove cut across [part], whose round side stands [reach] out at each height. */
    private fun endsFlush(part: Body, reach: (Double) -> Double) {
        val cut = Solids.box(Vec3(width, 40.0, 20.0), "cut", Frame(Vec3(wall, -20.0, floor), Vec3.X, Vec3.Y)).orThrow()
        val grooved = Booleans.subtract(part, cut).orThrow()
        val edge = grooved.edges.single { abs(it.midpoint.x - wall) < 1e-9 && abs(it.midpoint.z - floor) < 1e-9 }
        val made = assertIs<Outcome.Done<Body>>(Blends.chamfer(grooved, listOf(edge), distance, "chamfer"), "chamfered").value
        // At each point of the triangle the chamfer fills, as far as the groove's other wall, it runs from one side to the other.
        val added = integral(0.0, width) { out ->
            integral(0.0, distance - out) { up -> 2.0 * sqrt(reach(floor + up).let { it * it } - (wall + out) * (wall + out)) }
        }
        assertNear(checkedProperties(grooved).volume + added, checkedProperties(made).volume, 1e-6, "volume")
    }

    private fun spun(section: Profile): Body =
        Solids.revolve(section, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), 2 * PI, "part").orThrow()

    /** The shaft with its side a rational B-spline closed round it, its seam at the angle [seam]. */
    private fun splined(seam: Double): Body {
        val corner = sqrt(0.5)
        val points = (0..8).map { i ->
            val out = if (i % 2 == 0) radius else radius / corner
            (seam + i * PI / 4).let { Vec3(out * cos(it), out * sin(it), 0.0) }
        }
        val knots = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 2.0, 2.0, 3.0, 3.0, 4.0, 4.0, 4.0)
        val round = BSplineCurve(2, knots, points, List(9) { if (it % 2 == 0) 1.0 else corner })
        val start = points.first().let { Vec2(it.x, it.y) }
        val part = Solids.extrude(Profile(ProfileLoop.Path(start, listOf(Segment.CurveTo(start, round)))), upright, 10.0, "part").orThrow()
        assertTrue(part.faces.any { it.surface is BSplineSurface }, "a spline side")
        return part
    }

    private fun integral(from: Double, to: Double, of: (Double) -> Double): Double {
        val step = (to - from) / 64
        return (0..64).sumOf { i ->
            of(from + i * step) * (
                if (i == 0 || i == 64) {
                    1
                } else if (i % 2 == 1) {
                    4
                } else {
                    2
                }
                )
        } * step / 3
    }
}
