package dittocad.kernel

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
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A file's straight edge written as a cubic B-spline, its control points in line to the last digit but one: it bends
 * by rounding alone, some 1e-15 to the millimetre. The turn of a chord on an arc so nearly straight rounded to
 * nothing, and the edge asked for chords without number: the wabeco file's solid of 531 faces ran out of memory
 * (report 335).
 */
class FileEdgeMeshTest {
    /** The edge's control points as the file gives them. */
    private val straight = BSplineCurve(
        3,
        listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0),
        listOf(
            Vec3(-149.08286386254676, 69.835, 39.5),
            Vec3(-149.38857590836452, 69.835, 33.666666666666664),
            Vec3(-149.69428795418224, 69.835, 27.83333333333333),
            Vec3(-150.0, 69.835, 22.0),
        ),
    )

    @Test
    fun aStraightEdgeWrittenAsABSplineIsOneChord() {
        val (top, foot, out) = listOf(straight.points.first(), straight.points.last(), Vec3(-140.0, 69.835, 30.0)).map(::Vertex)
        val line = { from: Vertex, to: Vertex ->
            (to.position - from.position).let { Edge(Line(from.position, it.normalized()), 0.0, it.length, from, to) }
        }
        val edges = listOf(Edge(straight, straight.from, straight.to, top, foot), line(foot, out), line(out, top))
        val face = Face(Plane(Frame(top.position, Vec3.X, Vec3.Z)), true, listOf(Loop(edges.map { Coedge(it, true) })), FaceName("side"))
        val mesh = Tessellator(0.02).mesh(Body(listOf(face))).orThrow()
        assertEquals(2, mesh.edges.first { it.edge.curve is BSplineCurve }.points.size, "the straight edge's points")
        assertEquals(1, mesh.faces.single().triangles.size / 3, "the face's triangles")
    }
}
