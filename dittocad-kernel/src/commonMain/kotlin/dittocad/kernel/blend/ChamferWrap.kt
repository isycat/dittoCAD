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
import dittocad.numbers.Message
import kotlin.math.abs

/**
 * A convex and a concave chamfer sharing face `s` at a corner of three planar faces, the concave one's other face `y`
 * square to the convex edge: the concave chamfer climbs over the convex one, as a concave fillet wraps a convex one.
 * The convex chamfer's plane meets `y` in a line, a concave edge of `y` after it; the concave chamfer runs on along that
 * line as a facet, the chamfer between `y` and the convex plane, meeting the concave chamfer's own plane in a mitre and
 * cut off by the convex edge's other face `x`. The third edge, between `x` and `y`, now ends at the facet: short of the
 * corner where that edge is convex, as at a step, and past it where it is concave, as at a post's foot. The facet keeps
 * the concave chamfer's distances: its own on `y`, and on the convex plane the one it has on `s`, which the convex plane
 * takes the place of; of two distances, it no longer leans evenly between `y` and the convex plane.
 */
internal fun Corners.chamferWrap(vertex: Vertex, convex: Sweep, concave: Sweep, s: Face, between: (Face, Face) -> Edge): Joint {
    val (x, y) = convex.other(s) to concave.other(s)
    val names = listOf(s, x, y).map(Face::name)
    val (alongY, alongCut) = concave.setbackOn(y) to concave.setbackOn(s)
    requireClimbable(vertex, convex, y, names)
    val cut = convex.surface as Plane
    val start = meet(planeOf(s), cut, planeOf(y))
    val run = (outwardNormal(y) cross cut.frame.z).normalized()
    val intoY = (outwardNormal(y) cross run).let { if (((vertex.position - start) dot it) > 0.0) it else -it }
    val intoCut = (cut.frame.z cross run).let { if ((it dot convex.towards(vertex)) < 0.0) it else -it }
    val onY = Line(start + intoY * alongY, run)
    val onCut = Line(start + intoCut * alongCut, run)
    val top = Vertex(meet(concave.contact(s), convex.contact(s), tolerance))
    val even = (outwardNormal(y) + cut.frame.z).normalized()
    val outward = if (alongY == alongCut) {
        even
    } else {
        (run cross (onCut.origin - onY.origin)).normalized().let { if ((it dot even) < 0.0) -it else it }
    }
    val at = Climb(
        convex to concave,
        listOf(s, x, y),
        between(x, y),
        Triple(top, Vertex(meet(concave.contact(y), onY, tolerance)), Vertex(meet(onCut, convex.contact(x), tolerance))),
        Plane(Frame.fromZ(top.position, outward)),
    )
    val past = (at.mitre.position - vertex.position) dot outwardNormal(x)
    if (abs(past) <= tolerance.linear) {
        fail(
            FailureKind.UNSUPPORTED_GEOMETRY,
            "chamfers whose corner facet narrows to a point on a face beside them are not built yet",
            listOf(vertex.position),
            names,
        )
    }
    return if (past > 0.0) facetPastX(vertex, at) else facetOnY(vertex, at, Vertex(crossing(onY, planeOf(x), tolerance)))
}

/**
 * The faces at a climbing facet and its corners: the convex and concave chamfers' sweeps, in [chamfers]; the face `s` they share, the
 * convex one's other face `x` and the concave one's `y`, in [faces]; the edge [g] between `x` and `y`; in [corners],
 * [top], where both chamfers leave `s`, [mitre], where the facet meets the concave chamfer on `y`, and [low], where it
 * meets the convex one on `x`; and the facet's [plane].
 */
private class Climb(
    val chamfers: Pair<Sweep, Sweep>,
    val faces: List<Face>,
    val g: Edge,
    val corners: Triple<Vertex, Vertex, Vertex>,
    val plane: Plane,
) {
    val top: Vertex get() = corners.first
    val mitre: Vertex get() = corners.second
    val low: Vertex get() = corners.third
    val convex: Sweep get() = chamfers.first
    val concave: Sweep get() = chamfers.second
    val s: Face get() = faces[0]
    val x: Face get() = faces[1]
    val y: Face get() = faces[2]
    val names: List<FaceName> get() = faces.map(Face::name)
}

/** The facet's corners [on] its plane, else refused; and the edge between `x` and `y` ending at [foot] before its own other end. */
private fun Corners.requireFits(vertex: Vertex, at: Climb, foot: Vertex, on: List<Vertex>) {
    if (on.any { abs(at.plane.signedDistance(it.position)) > tolerance.linear }) {
        fail(FailureKind.INVALID_RESULT, "a chamfer facet's corners do not lie in one plane", listOf(vertex.position), at.names)
    }
    // The third edge now ends at the facet: short of the corner where it is convex, past it where it is concave. It must
    // not pass its own other end.
    val far = if (at.g.startVertex === vertex) at.g.endVertex.position else at.g.startVertex.position
    if (((foot.position - far) dot (vertex.position - far)) <= 0.0) {
        val section = at.convex.section as Section.Flat
        fail(
            FailureKind.INVALID_INPUT,
            if (at.concave.section == section && section.even) {
                Message.say(
                    "chamfers of distance {} meeting at this corner reach past the end of an edge",
                    Message.Size.Length(section.distance),
                )
            } else {
                Message.of("chamfers of these distances meeting at this corner reach past the end of an edge")
            },
            listOf(vertex.position),
            at.names,
            fix = Message.of(if (section.even) "use a smaller distance" else "use smaller distances"),
        )
    }
}

private fun Corners.facetNamed(at: Climb, edges: List<Edge>): Face = Face(
    at.plane,
    true,
    listOf(closedLoop(edges, at.plane, true)),
    FaceName(at.faces.map { it.name.value }.sorted().joinToString("|", "$name[", "]")),
)

/** The facet meeting `y` along a wall from [Climb.mitre] down to [foot], where the edge between `x` and `y` now ends. */
private fun Corners.facetOnY(vertex: Vertex, at: Climb, foot: Vertex): Joint {
    requireFits(vertex, at, foot, listOf(at.mitre, foot, at.low))
    val seam = segment(at.top, at.mitre)
    val wall = segment(at.mitre, foot)
    val across = segment(foot, at.low)
    val end = segment(at.low, at.top)
    return Joint(
        ends = mapOf(at.g to foot),
        contacts = mapOf(
            (at.convex.edge to at.s) to at.top,
            (at.convex.edge to at.x) to at.low,
            (at.concave.edge to at.s) to at.top,
            (at.concave.edge to at.y) to at.mitre,
        ),
        links = mapOf(at.y to listOf(wall), at.x to listOf(across)),
        blendEnds = mapOf(at.convex.edge to listOf(end), at.concave.edge to listOf(seam)),
        corners = listOf(facetNamed(at, listOf(seam, wall, across, end))),
    )
}

/**
 * The climbing facet where the concave chamfer cuts `y` back so much more than the convex one cuts its faces that the
 * facet's corner on `y`, [Climb.mitre], lies past the convex edge's other face `x`: the facet never reaches `y`. It is
 * the triangle of [Climb.top], where its seam with the concave chamfer crosses `x`, and [Climb.low]; the concave
 * chamfer runs on to `x`, meeting it from there to where its contact on `y` reaches `x`, which is where the edge between
 * `x` and `y` now ends.
 */
private fun Corners.facetPastX(vertex: Vertex, at: Climb): Joint {
    val onX = planeOf(at.x)
    val seamEnd = Vertex(crossing(Line(at.top.position, (at.mitre.position - at.top.position).normalized()), onX, tolerance))
    val foot = Vertex(crossing(at.concave.contact(at.y), onX, tolerance))
    requireFits(vertex, at, foot, listOf(seamEnd, at.low))
    val seam = segment(at.top, seamEnd)
    val across = segment(seamEnd, at.low)
    val end = segment(at.low, at.top)
    val onward = segment(seamEnd, foot)
    return Joint(
        ends = mapOf(at.g to foot),
        contacts = mapOf(
            (at.convex.edge to at.s) to at.top,
            (at.convex.edge to at.x) to at.low,
            (at.concave.edge to at.s) to at.top,
            (at.concave.edge to at.y) to foot,
        ),
        links = mapOf(at.x to listOf(across, onward)),
        blendEnds = mapOf(at.convex.edge to listOf(end), at.concave.edge to listOf(seam, onward)),
        corners = listOf(facetNamed(at, listOf(seam, across, end))),
    )
}

/** The climbing facet is built where the concave chamfer's other face [y] is square to the convex edge. */
private fun Corners.requireClimbable(vertex: Vertex, convex: Sweep, y: Face, names: List<FaceName>) {
    if ((outwardNormal(y) cross convex.direction).length > tolerance.angular) {
        fail(
            FailureKind.UNSUPPORTED_GEOMETRY,
            "convex and concave chamfers meeting at a corner where the concave one's other face is not square to the convex edge are not built yet",
            listOf(vertex.position),
            names,
        )
    }
}
