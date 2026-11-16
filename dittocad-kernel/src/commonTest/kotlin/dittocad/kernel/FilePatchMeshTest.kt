package dittocad.kernel

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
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
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private val QUADRATIC = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
private val STRAIGHT = listOf(0.0, 0.0, 1.0, 1.0)
private const val CHORD = 0.02

/** B-spline patches as a file's fillets bring them, meshed alone as the faces they are (the wabeco file, report 335). */
class FilePatchMeshTest {
    private fun triangles(face: Face): Int = Tessellator(CHORD).mesh(Body(listOf(face))).orThrow().faces.single().triangles.size / 3

    /**
     * A corner fillet's patch, three-sided: its last row of control points all but one point, a ten-thousandth of a
     * micron across and in no order. Its normals there turn right round within that distance, and the bend read from
     * them, which sizes the mesh, was without bound: the face asked for 1e14 points.
     */
    @Test
    fun aPatchWhoseSideAllButClosesToAPointMeshesAtItsOwnBend() {
        val tip = 1e-7
        val net = listOf(
            listOf(Vec3(1.0, 0.0, 0.0), Vec3(1.0, 1.0, 0.0), Vec3(0.0, 1.0, 0.0)),
            listOf(Vec3(1.0, 0.0, 1.0), Vec3(1.0, 1.0, 1.0), Vec3(0.0, 1.0, 1.0)),
            listOf(Vec3(tip, 0.0, 1.0), Vec3(-tip, tip, 1.0), Vec3(0.0, -tip, 1.0)),
        )
        val patch = BSplineSurface(2, 2, QUADRATIC, QUADRATIC, net)
        val bend = { least: Double -> (patch.strides(true, least) + patch.strides(false, least)).maxOf { it.bend } }
        assertTrue(bend(0.0) > 1e4, "between the tip's points the normal turns without measure: ${bend(0.0)}")
        assertTrue(bend(CHORD) < 100.0, "the patch's own bend: ${bend(CHORD)}")
        val (first, last, top) = listOf(net[0][0], net[0][2], Vec3(0.0, 0.0, 1.0)).map(::Vertex)
        val along = { curve: BSplineCurve, from: Vertex, to: Vertex -> Edge(curve, curve.from, curve.to, from, to) }
        val foot = along(BSplineCurve(2, QUADRATIC, net[0]), first, last)
        val left = along(BSplineCurve(2, QUADRATIC, net.map { it.first() }), first, top)
        val right = along(BSplineCurve(2, QUADRATIC, net.map { it.last() }), last, top)
        val loops = listOf(Loop(listOf(Coedge(foot, true), Coedge(right, true), Coedge(left, false))))
        val count = triangles(Face(patch, false, loops, FaceName("fillet")))
        assertTrue(count in 20..MOST_TRIANGLES, "the fillet takes $count triangles")
    }

    /** A band [width] wide round an arc of [radius] and [half] its angle each side, one rational piece, as a file writes a fillet. */
    private fun band(radius: Double, half: Double, width: Double): Face {
        val arc = { x: Double ->
            listOf(
                Vec3(x, radius * cos(half), -radius * sin(half)),
                Vec3(x, radius / cos(half), 0.0),
                Vec3(x, radius * cos(half), radius * sin(half)),
            )
        }
        val weights = listOf(1.0, cos(half), 1.0)
        val (near, far) = arc(0.0) to arc(width)
        val surface = BSplineSurface(2, 1, QUADRATIC, STRAIGHT, near.zip(far) { a, b -> listOf(a, b) }, weights.map { listOf(it, it) })
        val corners = listOf(near.first(), near.last(), far.last(), far.first()).map(::Vertex)
        val along = { curve: BSplineCurve, from: Vertex, to: Vertex -> Edge(curve, curve.from, curve.to, from, to) }
        val across = { from: Vertex, to: Vertex -> along(BSplineCurve(1, STRAIGHT, listOf(from.position, to.position)), from, to) }
        val nearArc = along(BSplineCurve(2, QUADRATIC, near, weights), corners[0], corners[1])
        val farArc = along(BSplineCurve(2, QUADRATIC, far, weights), corners[3], corners[2])
        val coedges = listOf(
            Coedge(nearArc, true),
            Coedge(across(corners[1], corners[2]), true),
            Coedge(farArc, false),
            Coedge(across(corners[3], corners[0]), false),
        )
        return Face(surface, true, listOf(Loop(coedges)), FaceName("band"))
    }

    /**
     * A fillet a third of the way round a shaft of radius 24: its parameter runs twice as fast at the arc's middle as
     * at its ends. Where the arcs' chords stray a little past the tolerance, no point put inside the face parts a piece
     * of its boundary, and refinement, asked to, went on until it gave up.
     */
    @Test
    fun aFaceWhoseBoundaryChordsStrayIsRefinedOnlyInside() {
        val count = triangles(band(24.0, PI / 3, 1.5))
        assertTrue(count in 20..MOST_TRIANGLES, "the band takes $count triangles")
    }

    /**
     * A fillet of radius 2 along 60 mm of straight edge bends across itself and not at all along: its triangles run
     * its whole length. Cut as short along it as across, it took a thousand and more; a spiral groove of the wabeco
     * file took 65,000 a face.
     */
    @Test
    fun aFilletsTrianglesRunLongAlongIt() {
        val count = triangles(band(2.0, PI / 4, 60.0))
        assertTrue(count in 8..LONG_TRIANGLES, "the fillet takes $count triangles")
    }

    /**
     * A face over one piece of a strip [STRIP_WIDTH] wide, eight pieces long, straight along where the face lies. With
     * [curled] the strip's far end rolls up tightly, three pieces on from the face.
     */
    private fun onStrip(curled: Boolean): Face {
        val straight = (0..10).map { Vec3(2.0 * it, 0.0, 0.0) }
        val curl = listOf(Vec3(14.0, 0.0, 0.0), Vec3(14.05, 0.0, 0.05), Vec3(14.0, 0.0, 0.1), Vec3(13.9, 0.0, 0.1))
        val low = if (curled) straight.take(7) + curl else straight
        val high = low.map { it + Vec3(0.0, STRIP_WIDTH, 0.3 * it.x) }
        val strip = BSplineSurface(1, 3, STRAIGHT, cubicKnots(8), listOf(low, high))
        val sides = listOf(low, high).map { BSplineCurve(3, cubicKnots(8), it) }
        val corners = sides.flatMap { side -> listOf(side.point(1.0), side.point(2.0)) }.map(::Vertex)
        val across = { from: Vertex, to: Vertex ->
            BSplineCurve(1, STRAIGHT, listOf(from.position, to.position)).let { Edge(it, it.from, it.to, from, to) }
        }
        val coedges = listOf(
            Coedge(across(corners[0], corners[2]), true),
            Coedge(Edge(sides[1], 1.0, 2.0, corners[2], corners[3]), true),
            Coedge(across(corners[1], corners[3]), false),
            Coedge(Edge(sides[0], 1.0, 2.0, corners[0], corners[1]), false),
        )
        return Face(strip, true, listOf(Loop(coedges)), FaceName("strip"))
    }

    /**
     * A file's face can be a hundredth of its surface. Its chart was drawn by the sharpest bend anywhere on the surface,
     * so a strip that rolls up tightly far from the face cut the face's triangles as short as the roll's.
     */
    @Test
    fun aFaceOnPartOfAStripMeshesAtItsOwnPartsBend() {
        val (alone, beside) = triangles(onStrip(curled = false)) to triangles(onStrip(curled = true))
        assertTrue(alone in 2..LONG_TRIANGLES, "the face on a strip straight all along takes $alone triangles")
        assertEquals(alone, beside, "the triangles of the same face on a strip that rolls up far from it")
    }

    private companion object {
        const val STRIP_WIDTH = 5.0

        /** Either face within a fiftieth of a millimetre takes some hundreds of triangles; many times that is a mesh gone astray. */
        const val MOST_TRIANGLES = 20_000

        /** Six chords round the fillet's quarter turn, each a strip of a few long triangles. */
        const val LONG_TRIANGLES = 200
    }
}
