package dittocad.kernel

import dittocad.kernel.check.area
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

private const val CHORD = 0.02

/** More points than a bow ten millimetres across and three straight sides can ask of a mesh this fine. */
private const val FEW = 300

/** No shorter than the bow, whose chords each leave out less than their length by the tolerance. */
private const val BOW_LENGTH = 14.0

/**
 * A cubic edge whose last two control points are one point, or all but one, comes to rest at its end: its speed there
 * is nothing, and its bend, the acceleration across the speed over the speed squared, is nothing over nothing. The
 * edge's chords were counted as NaN, and an edge creeping to its end a nanometre a step was asked for hundreds of
 * millions of chords: the bend near the end grows without bound while the length it bends over shrinks to nothing.
 */
class RestingCubicMeshTest {
    private fun line(from: Vertex, to: Vertex): Edge =
        (to.position - from.position).let { Edge(Line(from.position, it.normalized()), 0.0, it.length, from, to) }

    /** A face under a cubic bow from (0,0) to (10,0), its last control point [creep] mm short of its end. */
    private fun face(creep: Double): Face {
        val (start, end) = Vec3(0.0, 0.0, 0.0) to Vec3(10.0, 0.0, 0.0)
        val bow = BSplineCurve(
            3,
            List(4) { 0.0 } + List(4) { 1.0 },
            listOf(start, Vec3(3.0, 6.0, 0.0), end + Vec3(-creep, creep, 0.0), end),
        )
        val (a, b) = Vertex(start) to Vertex(end)
        val (c, d) = Vertex(Vec3(10.0, -5.0, 0.0)) to Vertex(Vec3(0.0, -5.0, 0.0))
        val loop =
            Loop(
                listOf(
                    Coedge(Edge(bow, 0.0, 1.0, a, b), true),
                    Coedge(line(b, c), true),
                    Coedge(line(c, d), true),
                    Coedge(line(d, a), true),
                ),
            )
        return Face(Plane(Frame(Vec3.ZERO, Vec3.Y, Vec3.X)), true, listOf(loop), FaceName("bow"))
    }

    private fun meshesInAFewChords(face: Face) {
        val mesh = Tessellator(CHORD).mesh(Body(listOf(face))).orThrow().faces.single()
        assertTrue(mesh.positions.size < FEW, "the face is meshed through ${mesh.positions.size} points")
        val meshed = (mesh.triangles.indices step 3).sumOf { i ->
            val (a, b, c) = (0..2).map { mesh.positions[mesh.triangles[i + it]] }
            ((b - a) cross (c - a)).length / 2.0
        }
        assertTrue(abs(meshed - face.area()) <= BOW_LENGTH * CHORD, "the mesh covers $meshed of the face's ${face.area()}")
    }

    @Test
    fun aCubicThatComesToRestAtItsEndIsMeshedInAFewChords() = meshesInAFewChords(face(0.0))

    @Test
    fun aCubicThatCreepsToItsEndIsMeshedInAFewChords() = meshesInAFewChords(face(1e-9))

    @Test
    fun aRestingCubicIsCountedSomeChords() {
        val bow =
            BSplineCurve(
                3,
                List(4) {
                    0.0
                } + List(4) { 1.0 },
                listOf(Vec3.ZERO, Vec3(3.0, 6.0, 0.0), Vec3(10.0, 0.0, 0.0), Vec3(10.0, 0.0, 0.0)),
            )
        val chords = bow.Chords(0.0, 1.0) { length, curvature -> length * curvature }.count
        assertTrue(chords.isFinite() && chords >= 1.0, "counted $chords chords")
    }
}
