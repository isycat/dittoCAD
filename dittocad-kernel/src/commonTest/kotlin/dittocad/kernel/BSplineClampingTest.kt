package dittocad.kernel

import dittocad.kernel.check.area
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.clamped
import dittocad.kernel.geometry.transposed
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val PIECES = 8
private const val HEIGHT = 5.0
private const val SAMPLES = 16
private const val CHORD = 0.02

/**
 * A wall written periodic round v, as a robot file writes its extrusions: a uniform cubic whose knots run three pieces
 * past its domain at either end, its last three control points its first three again. Clamped by knot insertion it is
 * the same surface over the same parameters, and its rows end where they start, so the kernel reads it closed.
 */
class BSplineClampingTest {
    private fun periodicWall(rational: Boolean): BSplineSurface {
        val ring = (0 until PIECES).map { i -> (2 * PI * i / PIECES).let { a -> Vec3(10 * cos(a), 7 * sin(a), 0.0) } }
        val wrapped = ring + ring.take(3)
        val knotsV = (-3..PIECES + 3).map { it.toDouble() / PIECES }
        val weights = if (rational) List(2) { List(wrapped.size) { j -> 1.0 + 0.25 * (j % PIECES % 2) } } else null
        return BSplineSurface(
            1,
            3,
            listOf(0.0, 0.0, 1.0, 1.0),
            knotsV,
            listOf(
                wrapped,
                wrapped.map {
                    it + Vec3(0.0, 0.0, HEIGHT)
                },
            ),
            weights,
        )
    }

    @Test
    fun aPeriodicWallClampedIsTheSameWallClosed() {
        listOf(false, true).forEach { rational ->
            val wall = periodicWall(rational)
            val clamped = wall.clamped()
            assertEquals(List(4) { 0.0 }, clamped.knotsV.take(4), "clamped at its start")
            assertEquals(List(4) { 1.0 }, clamped.knotsV.takeLast(4), "clamped at its end")
            assertTrue(clamped.net.all { row -> row.first().distanceTo(row.last()) <= 1e-12 }, "each row ends where it starts")
            (0..SAMPLES).forEach { k ->
                val uv = Vec2(k % 3 / 2.0, k.toDouble() / SAMPLES)
                assertNear(wall.point(uv), clamped.point(uv), 1e-12, "rational $rational at $uv")
            }
            val turned = clamped.transposed()
            assertNear(clamped.point(Vec2(0.3, 0.7)), turned.point(Vec2(0.7, 0.3)), 1e-12, "turned, the same point")
        }
    }

    /**
     * The wall clamped and turned closed along u, bounded by its two rims, is a face the kernel meshes and measures as it
     * does a cylinder's side: written closed along v, its rims laid flat crossed each other at the seam.
     */
    @Test
    fun theWallTurnedClosedAlongUMeshesAndMeasuresBetweenItsRims() {
        val wall = periodicWall(false).clamped()
        val rims = wall.net.map { row -> BSplineCurve(3, wall.knotsV, row) }.map { curve ->
            Vertex(curve.point(0.0)).let { at -> Edge(curve, 0.0, 1.0, at, at) }
        }
        // Turned, u runs round the wall and v up it, its normal inward: the face, turned against it, faces out.
        val face =
            Face(
                wall.transposed(),
                false,
                listOf(Loop(listOf(Coedge(rims[0], false))), Loop(listOf(Coedge(rims[1], true)))),
                FaceName("wall"),
            )
        val area = face.area()
        val mesh = Tessellator(CHORD).mesh(Body(listOf(face))).orThrow().faces.single()
        val meshed = (mesh.triangles.indices step 3).sumOf { i ->
            val (a, b, c) = (0..2).map { mesh.positions[mesh.triangles[i + it]] }
            ((b - a) cross (c - a)).length / 2.0
        }
        val perimeter = 2 * PI * 8.5
        assertTrue(area > 0.0 && abs(meshed - area) <= 2 * perimeter * CHORD, "the wall measures $area, its mesh $meshed")
    }
}
