package dittocad.kernel.blend

import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.locate
import kotlin.math.abs

/**
 * One blend reaching a corner whose third face `z` turns away from it, as a pocket's round wall does from its flat wall
 * where the two meet in a concave upright, or runs on smoothly from one of its faces while its edge runs on into one
 * not blended, as a round wall from a corner's round: no edge of `z` there runs back over the blend, and one leaves the
 * corner away from it, and one of the blend's faces goes on past the corner under where it would run. The blend's contacts would cross `z`'s surface only past its edges, if at all, so the blend
 * cannot end on `z`. The edge has ended, and its blend ends with it, square to it, in a flat face across its section:
 * swept on, it would cut a groove along the face beyond for as long as the body goes on under it. Each contact ends on
 * that plane; where it ends on an edge of `z` the edge ends there too, and the face between the end and the corner is
 * `z`'s, else the contact's own face's. Null at any other corner.
 */
internal fun Corners.stoppedEnd(vertex: Vertex, ending: Ending, z: Face, onX: Edge, onY: Edge): Joint? {
    val into = leaving(ending.edge, vertex)
    val leaving = listOf(onX, onY).map { leaving(it, vertex) dot into }
    if (leaving.any { it > tolerance.angular } || leaving.none { it < -tolerance.angular }) return null
    val (x, y) = ending.first to ending.second
    val near = vertex.position
    // One of its faces goes on past the end, under where the blend would run: past an end where it leaves the body, as
    // round a convex corner's round, the blend runs on and is cut off further on.
    val past = near - into * ending.size
    val goesOn = listOf(x, y).count { face ->
        val onSurface = face.surface.point(face.surface.parameters(past))
        val follows = abs(face.surface.signedDistance(past)) <= tolerance.linear ||
            (((onSurface - near) dot -into) > 0.0 && onSurface.distanceTo(past) < (onSurface - near).length)
        follows && face.locate(onSurface, fit) != Containment.OUTSIDE
    }
    if (goesOn != 1) return null
    return outcomeOf {
        val plane = Plane(Frame.fromZ(near, into))
        val (endX, endY) = listOf(x, y).map { Vertex(crossingNear(ending.contactOn(it), plane, near, ending.size, tolerance)) }
        val sides = listOf(x to onX, y to onY).zip(listOf(endX, endY)).map { (faceAndEdge, end) ->
            val (face, edge) = faceAndEdge
            Triple(if (edge.distanceTo(end.position) <= fit.linear) z else face, edge, end)
        }
        if (sides.any { (onFace, _, end) -> onFace.locate(end.position, fit) == Containment.OUTSIDE }) return@outcomeOf null
        // Each end is joined to the corner along the face it lies on: a straight line on a flat one, on a round wall the
        // wall's own section by the end's plane, which a straight line would leave by as much as the wall bends over it.
        val toCorner = sides.map { (onFace, _, end) ->
            if (onFace.surface is Plane) {
                segment(end, vertex)
            } else {
                along(sectionNear(onFace.surface, plane, near, ending.size, tolerance, listOf(end.position, near)), end, vertex, near)
            }
        }
        val facesInto = sides.any { (onFace, _, _) ->
            onFace === z && abs(z.normalAt(near) dot into) > (z.normalAt(near) cross into).length
        }
        if (facesInto) return@outcomeOf null
        val section = sectionNear(ending.surface, plane, near, ending.size, tolerance, listOf(endX.position, endY.position))
        val cap = along(section, endX, endY, near)
        val forward = ((cap.midpoint - near) dot (x.normalAt(near) + y.normalAt(near))) < 0.0
        val capName = FaceName(listOf(x, y, z).map { it.name.value }.sorted().joinToString("|", "$name[", "].end"))
        val face = Face(plane, forward, listOf(closedLoop(listOf(cap) + toCorner, plane, forward)), capName)
        Joint(
            ends = sides.filter { (onFace) -> onFace === z }.associate { (_, edge, end) -> edge to end },
            contacts = mapOf((ending.edge to x) to endX, (ending.edge to y) to endY),
            links = sides.zip(toCorner).groupBy({ it.first.first }, { it.second }),
            blendEnds = mapOf(ending.edge to listOf(cap)),
            corners = listOf(face),
        )
    }.orNull()
}

/** The unit direction [edge] leaves [vertex] in. */
private fun leaving(edge: Edge, vertex: Vertex): Vec3 =
    if (vertex === edge.startVertex) edge.curve.derivative(edge.start).normalized() else -edge.curve.derivative(edge.end).normalized()
