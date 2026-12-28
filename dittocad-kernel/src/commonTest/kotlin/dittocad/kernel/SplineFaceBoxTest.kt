package dittocad.kernel

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.SplineWork
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.runOnPastBorders
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.locate
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A trimmed face on a curved B-spline surface, including one run on past its borders, is boxed to the clipped patch of
 * its own parameter range rather than the whole surface's control hull, and computing that box reads only the spans
 * overlapping the face.
 */
class SplineFaceBoxTest {
    private fun curvedSurface(spansU: Int, rational: Boolean = false): BSplineSurface {
        val countU = spansU + DEGREE
        val knotsU = List(DEGREE + 1) { 0.0 } + (1 until spansU).map(Int::toDouble) + List(DEGREE + 1) { spansU.toDouble() }
        val knotsV = List(DEGREE + 1) { 0.0 } + List(DEGREE + 1) { 1.0 }
        val net = (0 until countU).map { i ->
            val u = i.toDouble() / (countU - 1) * spansU
            (0..DEGREE).map { j ->
                val v = j.toDouble() / DEGREE
                val z = BUMP * sin(u) * (1.0 - (v - 0.5) * (v - 0.5))
                Vec3(u * SPAN_LENGTH, v * WIDTH, z)
            }
        }
        val weights = if (rational) {
            List(countU) { i -> List(DEGREE + 1) { j -> if (i % 2 == 1 && j == 1) RATIONAL_WEIGHT else 1.0 } }
        } else {
            null
        }
        return BSplineSurface(DEGREE, DEGREE, knotsU, knotsV, net, weights)
    }

    private fun trimmedFace(surface: BSplineSurface, u0: Double, u1: Double, v0: Double, v1: Double): Face {
        val p00 = Vertex(surface.point(Vec2(u0, v0)))
        val p10 = Vertex(surface.point(Vec2(u1, v0)))
        val p11 = Vertex(surface.point(Vec2(u1, v1)))
        val p01 = Vertex(surface.point(Vec2(u0, v1)))
        val edge = { a: Vertex, b: Vertex, at: (Double) -> Vec2 ->
            val pts = (0..DEGREE).map { k -> surface.point(at(k.toDouble() / DEGREE)) }
            val curve = BSplineCurve(DEGREE, List(DEGREE + 1) { 0.0 } + List(DEGREE + 1) { 1.0 }, pts)
            Edge(curve, 0.0, 1.0, a, b)
        }
        val e0 = edge(p00, p10) { s -> Vec2(u0 + (u1 - u0) * s, v0) }
        val e1 = edge(p10, p11) { s -> Vec2(u1, v0 + (v1 - v0) * s) }
        val e2 = edge(p11, p01) { s -> Vec2(u1 + (u0 - u1) * s, v1) }
        val e3 = edge(p01, p00) { s -> Vec2(u0, v1 + (v0 - v1) * s) }
        val loop = Loop(listOf(Coedge(e0, true), Coedge(e1, true), Coedge(e2, true), Coedge(e3, true)))
        return Face(surface, true, listOf(loop), FaceName("patch"))
    }

    @Test
    fun aTrimmedFaceOnAnExtendedCurvedSplineIsBoxedTightlyToItsPatch() {
        assertTightExtent(rational = false)
        assertTightExtent(rational = true)
    }

    private fun assertTightExtent(rational: Boolean) {
        val base = curvedSurface(4, rational)
        val extended = base.runOnPastBorders(RUN_ON_REACH, Tolerance.DEFAULT)
        val face = trimmedFace(extended, 1.2, 1.8, 0.25, 0.75)
        val extent = face.extent
        val hull = extended.hull
        assertTrue(extent.size.x < hull.size.x / 4.0, "clipped extent x (${extent.size.x}) stays well inside run-on hull (${hull.size.x})")
        assertTrue(extent.size.y < hull.size.y / 2.0, "clipped extent y (${extent.size.y}) stays well inside run-on hull (${hull.size.y})")
        val distant = Aabb(Vec3(-RUN_ON_REACH, 0.0, -WIDTH), Vec3(-1.0, WIDTH, WIDTH))
        assertTrue(hull.overlaps(distant), "the run-on hull reaches the distant box")
        assertTrue(!extent.overlaps(distant), "the trimmed face's extent stays clear of the distant box")
        val inside = (0..SAMPLES).flatMap { i ->
            (0..SAMPLES).map { j -> extended.point(Vec2(1.2 + 0.6 * i / SAMPLES, 0.25 + 0.5 * j / SAMPLES)) }
        }.filter { face.locate(it, Tolerance.DEFAULT) != Containment.OUTSIDE }
        assertTrue(inside.all { extent.contains(it, SLACK) }, "extent holds every interior point")
    }

    @Test
    fun boxingATrimmedFaceReadsOnlyLocalSpansRegardlessOfSurfaceSize() {
        val measure = { spans: Int ->
            val surface = curvedSurface(spans)
            val face = trimmedFace(surface, 1.2, 1.8, 0.25, 0.75)
            val before = SplineWork.boxControls
            val extent = face.extent
            (SplineWork.boxControls - before) to extent
        }
        val (controlsSmall, extentSmall) = measure(10)
        val (controlsLarge, extentLarge) = measure(1000)
        assertTrue(controlsSmall > 0L, "boxOver lifted local controls")
        assertEquals(controlsSmall, controlsLarge, "controls lifted do not grow from 10 spans to 1,000 spans")
        assertTrue(extentSmall.size.x < SPAN_LENGTH * 2.0, "extent stays local to one span")
        assertTrue(extentLarge.size.x < SPAN_LENGTH * 2.0, "1,000-span surface extent stays local to one span")
    }

    private companion object {
        const val DEGREE = 3
        const val SPAN_LENGTH = 2.0
        const val WIDTH = 4.0
        const val BUMP = 0.6
        const val RATIONAL_WEIGHT = 1.4
        const val RUN_ON_REACH = 20.0
        const val SAMPLES = 12
        const val SLACK = 1e-6
    }
}
