package dittocad.kernel

import dittocad.kernel.check.boundedArea
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.curvatureBound
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.MESH_FAULT
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A fillet's corner as some files write it where the fillet is as large as the corner it turns: a patch of a
 * torus as wide as its tube, a rational B-spline of degree two each way whose last two rows of points are one point
 * each. Every quarter circle of it comes down to the one point on the axis, upright, so the derivatives cross to
 * nothing there, and for a way inside by less than rounding keeps of them.
 */
class ClosedPatchTest {
    private val radius = 5.0
    private val turn = 40.0 * PI / 180.0
    private val top = 12.0

    /** The corner whose arc at the top runs about [apex]. */
    private inner class Corner(val apex: Vec3) {
        val foot = apex - Vec3.Z * radius

        fun rim(angle: Double) = apex + Vec3(cos(angle), sin(angle), 0.0) * radius

        /** Row 0 the arc at the top, about the apex; row 1 the apex; row 2 the point on the axis the quarter circles end at. */
        val patch: BSplineSurface = run {
            val half = turn / 2
            val middle = apex + Vec3(cos(half), sin(half), 0.0) * (radius / cos(half))
            val across = listOf(1.0, cos(half), 1.0)
            val down = listOf(1.0, sqrt(0.5), 1.0)
            BSplineSurface(
                2,
                2,
                listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
                listOf(0.0, 0.0, 0.0, turn, turn, turn),
                listOf(listOf(rim(0.0), middle, rim(turn)), List(3) { apex }, List(3) { foot }),
                down.map { u -> across.map { v -> u * v } },
            )
        }

        /** The quarter circle from the point on the axis up to the top's arc at [angle], about the point under the arc's end. */
        fun quarter(angle: Double): Circle {
            val out = Vec3(cos(angle), sin(angle), 0.0)
            return Circle(Frame(rim(angle) - Vec3.Z * radius, -out, Vec3.Z), radius)
        }

        /** The patch's face, its quarter circles meeting at a corner at [corner]: the point they come down to, or beside it. */
        fun face(corner: Vec3 = foot): Face {
            val (low, from, to) = Triple(Vertex(corner), Vertex(rim(0.0)), Vertex(rim(turn)))
            val arc = Edge(Circle(Frame(apex, Vec3.X, Vec3.Y), radius), 0.0, turn, from, to)
            val up = Edge(quarter(0.0), 0.0, PI / 2, low, from)
            val down = Edge(quarter(turn), 0.0, PI / 2, low, to)
            return Face(patch, false, listOf(Loop(listOf(Coedge(up, true), Coedge(arc, true), Coedge(down, false)))), FaceName("corner"))
        }
    }

    private val corner = Corner(Vec3(3.0, -2.0, top))
    private val apex = corner.apex
    private val foot = corner.foot
    private val patch = corner.patch

    private fun rim(angle: Double) = corner.rim(angle)

    private fun quarter(angle: Double) = corner.quarter(angle)

    private fun face() = corner.face()

    @Test
    fun thePatchHasANormalWhereItsQuarterCirclesMeet() {
        listOf(0.0, 0.25, 0.5, 1.0).forEach { share ->
            val angle = turn * share
            val expected = (patch.point(Vec2(0.0, angle)) - apex).normalized()
            val normal = patch.normal(Vec2(1.0, angle))
            assertTrue((normal cross expected).length <= 1e-5, "the normal at the point, come to along $angle: $normal")
            val inside = patch.normal(Vec2(1.0 - 1e-9, angle))
            assertTrue((inside cross expected).length <= 1e-5, "the normal just inside along $angle: $inside")
        }
    }

    /**
     * A file writes the corner where the quarter circles meet a little off the point they come down to, 0.06 µm on the
     * owner's door stop. The face is summed across that gap too, along which the patch's parameters have no rate, and
     * its area came to no number: the solid's volume was none either, and the delete audit took a delete beside the
     * corner for a body made wrong (regression case 425). Its area is the face's with the corner on the point.
     */
    @Test
    fun aFaceWhoseCornerLiesBesideThePointHasTheAreaItHasThere() {
        // At the origin the patch's derivatives there are nothing to the last bit, as on the door stop; elsewhere rounding.
        listOf(corner, Corner(Vec3.Z * radius)).forEach { at ->
            val exact = at.face().boundedArea()
            assertTrue(exact > 0.0, "the face's area: $exact")
            listOf(Vec3.X, Vec3(cos(turn / 2), sin(turn / 2), 0.0), Vec3(0.3, -0.4, 0.5).normalized()).forEach { way ->
                val loose = at.face(at.foot + way * LOOSE_CORNER).boundedArea()
                assertTrue(abs(loose - exact) <= 1e-6, "the corner at ${at.foot} off it along $way: $loose, where $exact")
            }
        }
    }

    /**
     * How sharply the patch bends is asked of every surface a cut is traced across. At the point its bend has no bound,
     * and the bound says that; it was a fault, "a zero vector has no direction", which stopped a delete on a file's
     * solid whose healing cut such a patch (regression case 425). Far from the point the bound is the tube's and a margin.
     */
    @Test
    fun thePatchsBendHasNoBoundAtThePointAndTheTubesAwayFromIt() {
        assertEquals(Double.POSITIVE_INFINITY, patch.curvatureBound(foot, 0.1), "at the point it closes to:")
        val far = patch.curvatureBound(rim(turn / 2), 0.01)
        assertTrue(far >= 1.0 / radius && far.isFinite(), "at the arc across from it: $far")
    }

    /**
     * A flat cut through the point the patch closes to that meets it nowhere else is that point alone, told in a few
     * cells: the search went on to its limit of two million, most of a minute of a delete on the reference solid (report
     * 425), and was then refused. A cut that passes beside the point is found, a twentieth or a hundredth of a millimetre off it as two millimetres off: the patches of the
     * surface's own parameters are halved towards the point, and those the cut crosses grow flat a little way short
     * of it. Cuts within a thousandth of where they were looked for were refused with those through the point.
     */
    @Test
    fun aCutThroughThePointAloneIsThatPointAndOneBesideItIsFound() {
        val region = Aabb(foot - Vec3(8.0, 8.0, 8.0), foot + Vec3(8.0, 8.0, 8.0))
        val tilted = Vec3(0.3, 0.2, 1.0).normalized()
        listOf(Frame(foot, Vec3.X, Vec3.Y), Frame.fromZ(foot, tilted)).forEach { frame ->
            val before = TracingWork.cells
            val found = intersect(Plane(frame), patch, Tolerance.DEFAULT, region)
            val cut = assertIs<SurfaceIntersection.Curves>(found, "the cut through ${frame.origin}: $found")
            assertTrue(cut.curves.isEmpty() && cut.crossings.single().distanceTo(foot) <= 1e-9, "the cut through the point: $cut")
            assertTrue(TracingWork.cells - before <= CELLS_AT_THE_POINT, "${TracingWork.cells - before} cells looked at")
        }
        val upright = Frame(foot + Vec3(0.3, 0.1, 0.0), Vec3.Z, Vec3(cos(turn / 2), sin(turn / 2), 0.0))
        val beside = listOf(Frame.fromZ(foot + Vec3.Z * 0.05, tilted), upright, Frame(foot + Vec3.Z * 2.0, Vec3.X, Vec3.Y))
        beside.forEach { frame ->
            val plane = Plane(frame)
            val before = TracingWork.cells
            val cut = assertIs<SurfaceIntersection.Curves>(intersect(plane, patch, Tolerance.DEFAULT, region), "the cut at ${frame.origin}")
            assertTrue(TracingWork.cells - before <= CELLS_BESIDE_CLOSE, "${TracingWork.cells - before} cells looked at")
            assertTrue(cut.curves.isNotEmpty(), "the cut at ${frame.origin} has a curve")
            cut.curves.map { assertIs<IntersectionCurve>(it) }.forEach { curve ->
                (0..SAMPLES).map { curve.point(curve.knots.last() * it / SAMPLES) }.forEach { p ->
                    val off = maxOf(abs(plane.signedDistance(p)), abs(patch.signedDistance(p)))
                    assertTrue(off <= 1e-9, "a curve's point at $p lies $off off a surface")
                }
            }
        }
    }

    /**
     * A flat cut along one of the patch's side borders, which run into the point, or along a quarter circle between
     * them, is a curve from the arc at the top to the point, where it ends. A face beside such a corner moved in and
     * back out again lands its plane there, and the cut was refused with every cut through the point (the reference door
     * stop, faces beside its corner patch). Towards the point no step is proven but ever shorter ones: the walk ends
     * at the point once it heads for it.
     */
    @Test
    fun aCutAlongAQuarterCircleEndsAtThePoint() {
        val region = Aabb(foot - Vec3(8.0, 8.0, 8.0), foot + Vec3(8.0, 8.0, 8.0))
        listOf(0.0, turn / 3).forEach { angle ->
            val plane = Plane(Frame(foot, Vec3(cos(angle), sin(angle), 0.0), Vec3.Z))
            val before = TracingWork.cells
            val found = intersect(plane, patch, Tolerance.DEFAULT, region)
            val cut = assertIs<SurfaceIntersection.Curves>(found, "the cut along $angle: $found")
            assertTrue(TracingWork.cells - before <= CELLS_TO_THE_POINT, "${TracingWork.cells - before} cells looked at")
            val curve = cut.curves.single { it.point(it.parameter(foot)).distanceTo(foot) <= 1e-9 }
            assertTrue(cut.crossings.isEmpty(), "the point is the curve's end and no point alone: ${cut.crossings}")
            val (from, to) = curve.parameter(foot) to curve.parameter(rim(angle))
            val short = curve.point(to).distanceTo(rim(angle))
            assertTrue(short <= 1e-9, "the curve passes $short off the arc's end")
            (0..SAMPLES).map { curve.point(from + (to - from) * it / SAMPLES) }.forEach { p ->
                val off = maxOf(abs(plane.signedDistance(p)), p.distanceTo(quarter(angle).let { it.point(it.parameter(p)) }))
                assertTrue(off <= 1e-9, "the curve's point at $p lies $off off the plane or the quarter circle")
            }
        }
    }

    /**
     * A ray at the point the patch closes to, or just beside it, is answered: the patches about the point never grow
     * flat, and halving them went on until their size was nothing, 57,730 evaluations here and past the stack's depth on
     * a file's corner, which stopped every cut of that file. Halving ends well under the tolerance.
     */
    @Test
    fun aRayAtThePointThePatchClosesToIsAnswered() {
        val way = Vec3(0.2, 0.1, -1.0).normalized()
        val inward = Vec3(cos(turn / 2), sin(turn / 2), 0.0)
        listOf(foot, foot + inward * 1e-7, foot + inward * 1e-3).forEach { aim ->
            val before = patch.evaluations
            val met = curveSurfaceContact(Line(aim - way * RAY, way), 0.0, 2 * RAY, patch, Tolerance.DEFAULT).parameters
            assertTrue(patch.evaluations - before <= RAY_AT_POINT, "the ray at $aim took ${patch.evaluations - before} evaluations")
            assertTrue(met.size <= 1 && met.all { abs(it - RAY) <= 1e-2 }, "the ray at $aim meets the patch at $met")
        }
        val clear = foot + inward * 1.0
        val on = patch.point(patch.parameters(clear + Vec3.Z * 0.1))
        val met = curveSurfaceContact(Line(on - way * RAY, way), 0.0, 2 * RAY, patch, Tolerance.DEFAULT).parameters
        assertEquals(1, met.size, "the ray at $on, clear of the point: $met")
        assertNear(RAY, met.single(), 1e-6, "where it meets the patch")
    }

    /**
     * A cut beside the point is found, in a few hundred cells. The patch's side borders end at the point, and the slope
     * leading off them there is nothing but rounding: the surface carried on past them lay any way at all, a millimetre
     * apart between neighbouring parameters, and the search halved it to its limit of cells or the stack's depth, which
     * refused moves of the faces beside such a corner on the reference door-stop STEP fixture.
     */
    @Test
    fun aCutBesideThePointIsFoundInAFewCells() {
        val region = Aabb(foot - Vec3(8.0, 8.0, 8.0), foot + Vec3(8.0, 8.0, 8.0))
        val tilted = Vec3(0.3, 0.2, 1.0).normalized()
        val cuts = listOf(
            Frame.fromZ(foot + Vec3.Z * 0.2, Vec3.Z),
            Frame.fromZ(foot - Vec3.Y * 0.2, Vec3.Y),
            Frame.fromZ(foot + Vec3(0.0, -0.5, 0.3), tilted),
        )
        cuts.forEach { frame ->
            val plane = Plane(frame)
            val before = TracingWork.cells
            val found = intersect(plane, patch, Tolerance.DEFAULT, region)
            val cut = assertIs<SurfaceIntersection.Curves>(found, "the cut through ${frame.origin}")
            assertTrue(TracingWork.cells - before <= CELLS_BESIDE, "${TracingWork.cells - before} cells looked at")
            assertTrue(cut.curves.isNotEmpty(), "the cut through ${frame.origin} has a curve")
        }
    }

    /**
     * Its area is the torus's own: the tube's radius times the distance from the axis, over a quarter of the tube and
     * the turn. The mesh keeps within its tolerance of the surface all the way to the point; its triangles beside the
     * point, where the surface turns round the axis without bound, lean, so its area is the surface's and a little more.
     */
    @Test
    fun thePatchIsMeshedToThePointItClosesTo() {
        val face = face()
        val chord = 0.01
        val mesh = assertIs<Outcome.Done<BodyMesh>>(Tessellator(chord).mesh(Body(listOf(face))), "the corner's mesh").value.faces.single()
        val triangles = mesh.triangles.asList().chunked(CORNERS).map { corners -> corners.map(mesh.positions::get) }
        val exact = turn * radius * radius * (PI / 2 - 1.0)
        assertNear(exact, face.boundedArea(), 1e-6, "the area the face bounds")
        val area = triangles.sumOf { (a, b, c) -> ((b - a) cross (c - a)).length / 2 }
        assertTrue(area >= exact * (1.0 - CLOSE) && area <= exact * (1.0 + LEANING), "the mesh's area $area of $exact")
        val strayed = triangles.maxOf { (a, b, c) -> ((a + b + c) / 3.0).let { it.distanceTo(patch.point(patch.parameters(it))) } }
        assertTrue(strayed <= chord, "the mesh strays $strayed mm")
        assertTrue(mesh.positions.any { it.distanceTo(foot) <= 1e-9 }, "the mesh reaches the point")
    }

    /** A face with no boundary at all is nothing a mesher was made for: what stops it is said of that face, and nothing is thrown. */
    @Test
    fun aFaultMeshingAFaceIsAFailureOfThatFace() {
        val broken = Face(Plane(Frame.WORLD), true, emptyList(), FaceName("broken"))
        val outcome = assertIs<Outcome.Failed>(Tessellator(0.01).mesh(Body(listOf(broken))))
        assertEquals(FailureKind.INVALID_RESULT, outcome.failure.kind)
        assertTrue(outcome.failure.message.startsWith(MESH_FAULT), outcome.failure.message)
        assertEquals(listOf(FaceName("broken")), outcome.failure.faces)
    }

    private companion object {
        // How far off the point a file writes the corner there, in millimetres: as the reference door-stop STEP fixture does.
        const val LOOSE_CORNER = 6e-8

        const val CORNERS = 3
        const val RAY = 3.0

        /** The most cells a cut beside the point looks at; the most measured is 274. */
        const val CELLS_BESIDE = 1000L

        /** The most evaluations a ray at the point takes; the most measured is 14,436. */
        const val RAY_AT_POINT = 20_000L

        /** The most cells a cut that meets the patch at the point alone looks at; the most measured is 36. */
        const val CELLS_AT_THE_POINT = 1000L

        /** The most cells a cut close beside the point looks at; the most measured is 11,314. */
        const val CELLS_BESIDE_CLOSE = 15_000L
        const val SAMPLES = 32

        /** The most cells a cut along a quarter circle to the point looks at; the most measured is 70,314. */
        const val CELLS_TO_THE_POINT = 90_000L

        /** How near the mesh's area comes to the surface's from below, and how far past it its leaning triangles take it. */
        const val CLOSE = 0.01
        const val LEANING = 0.05
    }
}
