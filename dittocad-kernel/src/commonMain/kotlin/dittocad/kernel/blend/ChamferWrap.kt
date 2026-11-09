package dittocad.kernel.blend

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import kotlin.math.abs

/**
 * A convex and a concave chamfer sharing face `s` at a corner of three planar faces, the concave one's other face `y`
 * square to the convex edge: the concave chamfer climbs over the convex one, as a concave fillet wraps a convex one.
 * The convex chamfer's plane meets `y` in a line, a concave edge of `y` after it; the concave chamfer runs on along that
 * line as a facet, the chamfer between `y` and the convex plane, meeting the concave chamfer's own plane in a mitre and
 * cut off by the convex edge's other face `x`. The third edge, between `x` and `y`, now ends at the facet: short of the
 * corner where that edge is convex, as at a step, and past it where it is concave, as at a post's foot.
 */
internal fun Corners.chamferWrap(vertex: Vertex, convex: Sweep, concave: Sweep, s: Face, between: (Face, Face) -> Edge): Joint {
    val (x, y) = convex.other(s) to concave.other(s)
    val names = listOf(s, x, y).map(Face::name)
    val distance = (convex.section as Section.Flat).distance
    requireClimbable(vertex, convex, concave, y, names)
    val cut = convex.surface as Plane
    val g = between(x, y)
    val start = meet(planeOf(s), cut, planeOf(y))
    val run = (outwardNormal(y) cross cut.frame.z).normalized()
    val intoY = (outwardNormal(y) cross run).let { if (((vertex.position - start) dot it) > 0.0) it else -it }
    val intoCut = (cut.frame.z cross run).let { if ((it dot convex.towards(vertex)) < 0.0) it else -it }
    val onY = Line(start + intoY * distance, run)
    val onCut = Line(start + intoCut * distance, run)
    val top = Vertex(meet(concave.contact(s), convex.contact(s), tolerance))
    val mitre = Vertex(meet(concave.contact(y), onY, tolerance))
    val foot = Vertex(crossing(onY, planeOf(x), tolerance))
    val low = Vertex(meet(onCut, convex.contact(x), tolerance))
    val outward = (outwardNormal(y) + cut.frame.z).normalized()
    val plane = Plane(Frame.fromZ(top.position, outward))
    if (listOf(mitre, foot, low).any { abs(plane.signedDistance(it.position)) > tolerance.linear }) {
        fail(FailureKind.INVALID_RESULT, "a chamfer facet's corners do not lie in one plane", listOf(vertex.position), names)
    }
    // The third edge now ends at the facet: short of the corner where it is convex, past it where it is concave. It must
    // not pass its own other end.
    val far = if (g.startVertex === vertex) g.endVertex.position else g.startVertex.position
    if (((foot.position - far) dot (vertex.position - far)) <= 0.0) {
        fail(
            FailureKind.INVALID_INPUT,
            "chamfers of distance $distance meeting at this corner reach past the end of an edge",
            listOf(vertex.position),
            names,
            remedy = "use a smaller distance",
        )
    }
    val seam = segment(top, mitre)
    val wall = segment(mitre, foot)
    val across = segment(foot, low)
    val end = segment(low, top)
    val facet = Face(
        plane,
        true,
        listOf(closedLoop(listOf(seam, wall, across, end), plane, true)),
        FaceName(listOf(s, x, y).map { it.name.value }.sorted().joinToString("|", "$name[", "]")),
    )
    return Joint(
        ends = mapOf(g to foot),
        contacts = mapOf((convex.edge to s) to top, (convex.edge to x) to low, (concave.edge to s) to top, (concave.edge to y) to mitre),
        links = mapOf(y to listOf(wall), x to listOf(across)),
        blendEnds = mapOf(convex.edge to listOf(end), concave.edge to listOf(seam)),
        corners = listOf(facet),
    )
}

/** The climbing facet is built where both chamfers have one distance and the concave one's other face [y] is square to the convex edge. */
private fun Corners.requireClimbable(vertex: Vertex, convex: Sweep, concave: Sweep, y: Face, names: List<FaceName>) {
    if (concave.section != convex.section) {
        fail(
            FailureKind.UNSUPPORTED_GEOMETRY,
            "convex and concave chamfers of different distances meeting at a corner are not built yet",
            listOf(vertex.position),
            names,
        )
    }
    if ((outwardNormal(y) cross convex.direction).length > tolerance.angular) {
        fail(
            FailureKind.UNSUPPORTED_GEOMETRY,
            "convex and concave chamfers meeting at a corner where the concave one's other face is not square to the convex edge are not built yet",
            listOf(vertex.position),
            names,
        )
    }
}
