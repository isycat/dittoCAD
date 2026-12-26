package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex

/**
 * Where a corner's fill along the straight [edge] between [wall] and [flat] ends. Where [flat] runs on smoothly into a face
 * that meets [wall] too, the walls of the two meet on the plane the normals along their seam span, which leans where the
 * seam is not square to [edge]: a fill ending square there leaves a slit in the wall, or stands past the seam.
 */
internal class FillEnds(private val wall: Face, private val flat: Face, private val edge: Edge, private val fit: Tolerance) {
    private val run = (edge.curve as Line).direction
    private val along = run.normalized()

    /** The [fill] made along the edge, its ends on the seams there; [across] gives the face beyond an edge of [wall]. */
    fun ended(across: (Edge) -> Face?, fill: (Edge) -> Body?): Body? {
        val square = fill(edge) ?: return null
        val out = square.vertices.maxOf { ((it.position - edge.midpoint) cross along).length }
        val before = seamAt(edge.startVertex, -along, across)?.takeIf { it.lean(-along) * out > fit.linear }
        val after = seamAt(edge.endVertex, along, across)?.takeIf { it.lean(along) * out > fit.linear }
        val ends = listOfNotNull(before, after)
        if (ends.isEmpty()) return square
        val from = edge.start - (before?.lean(-along) ?: 0.0) * out / run.length
        val to = edge.end + (after?.lean(along) ?: 0.0) * out / run.length
        val long = fill(Edge(edge.curve, from, to, Vertex(edge.curve.point(from)), Vertex(edge.curve.point(to)))) ?: return null
        return ends.fold(long, ::cut)
    }

    private fun cut(fill: Body, end: Plane): Body {
        val beyond = halfSpaceBox(end, true, fill.bounds to fill.bounds.size.length, "seam", fit) ?: fail(
            FailureKind.UNSUPPORTED_GEOMETRY,
            "the corner of the walls behind ${wall.name} and ${flat.name} does not end on the seam beside it",
            faces = listOf(wall.name, flat.name),
        )
        return Booleans.subtract(fill, beyond, fit).orFail()
    }

    /** The plane the walls of [flat] and of the face it runs on into at [end] meet on, facing [away] from the edge. */
    private fun seamAt(end: Vertex, away: Vec3, across: (Edge) -> Face?): Plane? {
        val next = wall.edges.singleOrNull { it !== edge && it.endsAt(end) }?.let(across)
        val seam = next?.edges?.singleOrNull { it.endsAt(end) && it in flat.edges && it.curve is Line } ?: return null
        val span = ((seam.curve as Line).direction cross flat.normalAt(end.position)).normalized()
        val facing = if ((span dot away) < 0.0) -span else span
        return Plane(Frame.fromZ(end.position, facing))
            .takeIf { (facing dot away) > fit.angular && smoothAlong(seam, flat, next, fit) }
    }

    /** How far the plane runs along [away] for each step out from the edge. */
    private fun Plane.lean(away: Vec3): Double = (frame.z cross away).length / (frame.z dot away)

    private fun Edge.endsAt(vertex: Vertex): Boolean = startVertex === vertex || endVertex === vertex
}
