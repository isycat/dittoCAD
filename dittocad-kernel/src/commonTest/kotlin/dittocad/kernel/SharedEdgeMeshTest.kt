package dittocad.kernel

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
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
import kotlin.test.assertTrue

/**
 * An edge bounds two faces and is drawn as a line of its own: a mesh divides it once for all three. A file's long
 * fitted edge is dear to divide, and was divided for each face's budget, for each face's boundary and for its line
 * (the wabeco file, report 335). The work is counted in evaluations of the curve, the same on every machine.
 */
class SharedEdgeMeshTest {
    private class Strips(val curve: BSplineCurve, val below: Face, val above: Face)

    /** A flat strip either side of a long B-spline edge along x, from y = 0 up to it and from it up to y = 40. */
    private fun strips(): Strips {
        val curve = longCurve(PIECES)
        val (start, end) = listOf(curve.points.first(), curve.points.last()).map(::Vertex)
        val corner = { vertex: Vertex, y: Double -> Vertex(Vec3(vertex.position.x, y, 0.0)) }
        val line = { from: Vertex, to: Vertex ->
            (to.position - from.position).let { Edge(Line(from.position, it.normalized()), 0.0, it.length, from, to) }
        }
        val shared = Edge(curve, curve.from, curve.to, start, end)
        val (low, high) = listOf(0.0, 40.0).map { y -> corner(start, y) to corner(end, y) }
        val below = listOf(Coedge(line(low.first, low.second), true), Coedge(line(low.second, end), true), Coedge(shared, false)) +
            Coedge(line(start, low.first), true)
        val above = listOf(Coedge(shared, true), Coedge(line(end, high.second), true), Coedge(line(high.second, high.first), true)) +
            Coedge(line(high.first, start), true)
        val face = { name: String, uses: List<Coedge> -> Face(Plane(Frame.WORLD), true, listOf(Loop(uses)), FaceName(name)) }
        return Strips(curve, face("below", below), face("above", above))
    }

    private class Meshed(val mesh: BodyMesh, val evaluations: Long)

    /** The mesh of the first [faces] of the strips, and the evaluations of the edge's curve it took. */
    private fun meshed(faces: Int): Meshed {
        val strips = strips()
        val before = strips.curve.evaluations
        val mesh = Tessellator(0.02).mesh(Body(listOf(strips.below, strips.above).take(faces))).orThrow()
        return Meshed(mesh, strips.curve.evaluations - before)
    }

    @Test
    fun aSecondFaceOnAnEdgeAsksNothingMoreOfItsCurve() {
        val (one, two) = listOf(1, 2).map(::meshed)
        assertEquals(one.evaluations, two.evaluations, "the curve's evaluations with one face on the edge and with two")
    }

    @Test
    fun bothFacesAndTheEdgesLineRunThroughTheSamePoints() {
        val mesh = meshed(2).mesh
        val line = mesh.edges.single { it.edge.curve is BSplineCurve }.points
        assertTrue(line.size > PIECES / 2, "the long edge is drawn in many chords: ${line.size - 1}")
        mesh.faces.forEach { face ->
            val positions = face.positions.toSet()
            assertTrue(line.all { it in positions }, "${face.face.name} holds every point of the edge's line")
        }
    }

    private companion object {
        const val PIECES = 96
    }
}
