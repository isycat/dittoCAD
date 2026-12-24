package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.NormalSteps
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.RailCheck
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.written
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.LOOSEST_FIT
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** How many stretches an edge is gauged over against its face. */
private const val POINTS = 60

class SplineSheetsTest {
    private val fit = Tolerance(linear = LOOSEST_FIT)

    private fun rounded(): Pair<Body, Face> {
        val blank = box(20.0, 10.0, 10.0)
        val corner = blank.edges.single { it.midpoint.distanceTo(Vec3(0.0, 0.0, 5.0)) <= fit.linear }
        val upright = Blends.fillet(blank, listOf(corner), 3.0, "upright").orThrow()
        val top = assertNotNull(upright.faceCalled(FaceName("box.top")))
        val rounded = Blends.fillet(upright, top.edges, 1.0, "top").orThrow()
        val fillet = rounded.faces.single { it.surface is Torus }
        val spline = (fillet.surface as Torus).written(fillet.edges.first().midpoint, fillet.forward)
        val cap = Face(spline, true, fillet.loops, fillet.name, fillet.origins)
        return Body(rounded.faces.map { if (it === fillet) cap else it }) to cap
    }

    @Test
    fun offsetFollowsTheQuarterOfATorus() {
        val (body, cap) = rounded()
        val edit = NormalSteps(body, cap, fit)
        assertNull(edit.moved(-1.0))
        for (d in listOf(0.5, -0.5)) {
            val result = assertNotNull(edit.moved(d))
            val radius = 1.0 + d
            // Each section sweeps a quarter turn at its own distance from the axis.
            val volume = PI / 2 * (PI / 2 * (radius * radius - 1) + (radius * radius * radius - 1) / 3)
            assertNear(volume, result.properties.volume - body.properties.volume, fit.linear)
            assertTrue(BodyCheck.findingsSince(result, listOf(body), fit).isEmpty())
            assertEquals(body.faces.size + cap.edges.size, result.faces.size)
            val moved = assertNotNull(result.faceCalled(cap.name))
            assertTrue(moved.surface is OffsetSurface)
            assertTrue(moved.edges.all { result.facesOn(it).size == 2 })
        }
    }

    /** How far the edges of the offset [cap] of a solid held to [fit] stand off it at most, its walls fitted as closely as [made]. */
    private fun strayOfOffset(body: Body, cap: Face, made: Tolerance): Double {
        val result = assertNotNull(NormalSteps(body, cap, fit, made).moved(0.5))
        val moved = assertNotNull(result.faceCalled(cap.name))
        return moved.edges.maxOf { edge ->
            val step = (edge.end - edge.start) / POINTS
            (0..POINTS).maxOf { abs(moved.surface.signedDistance(edge.curve.point(edge.start + step * it))) }
        }
    }

    @Test
    fun theWallsOfALooseSolidsOffsetAreFittedAsCloselyAsAsked() {
        val (body, cap) = rounded()
        val asked = Tolerance(linear = LOOSEST_FIT / 100)
        assertTrue(strayOfOffset(body, cap, fit) > asked.linear)
        assertTrue(strayOfOffset(body, cap, asked) <= asked.linear)
    }

    @Test
    fun theRimReadsOnlyItsNeighbours() {
        val (body, cap) = rounded()
        for (count in listOf(10, 1000)) {
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "far$it").faces }
            val model = Body(body.faces + far)
            var seen = 0
            val change = NormalSteps(model, cap, fit) {
                seen++
                model.facesOn(it)
            }
            val result = assertNotNull(change.moved(0.5))
            assertEquals(cap.edges.size, seen)
            assertSame(far.last(), result.faceCalled(far.last().name))
        }
    }

    @Test
    fun fitAtBothEndsAndTheMiddleDoesNotCertifyTheRest() {
        val both = listOf(0.0, 0.0, 1.0, 1.0)
        val a = listOf(Vec3.ZERO, Vec3.Y)
        val plane = BSplineSurface(1, 1, both, both, listOf(a, a.map { it + Vec3.X }))
        val check = RailCheck(OffsetSurface(plane, 1.0), Tolerance.DEFAULT.linear)
        val knots = List(4) { 0.0 } + List(4) { 1.0 }
        val rail = BSplineCurve(3, knots, List(4) { Vec3.X * (it / 3.0) })
        fun panel(amount: Double, top: Boolean): BSplineSurface {
            val offsets = listOf(0.0, amount, -amount, 0.0)
            val rows = rail.points.zip(offsets) { p, d ->
                if (top) listOf(p, p + Vec3.Z * (1.0 + d)) else listOf(p + Vec3.Y * d, p + Vec3.Z)
            }
            return BSplineSurface(3, 1, knots, both, rows)
        }
        assertTrue(check.fits(rail, panel(0.0, true)))
        assertFalse(check.fits(rail, panel(0.1, true)))
        assertFalse(check.fits(rail, panel(0.1, false)))
    }
}
