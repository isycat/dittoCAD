package dittocad.kernel.blend

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.locate

/**
 * One blend ending at a corner of four faces where each of its faces runs on smoothly into a face beyond, across an edge
 * that leaves the corner square to the blend's edge or on ahead of it, never back over it, and its edge runs on into the edge between those
 * two, not blended, as a round's edge across the end of a cylinder runs on into a wider round's: no face there turns
 * across the blend to end it, and each face beyond meets its own only in touching. The blend stops square to its edge
 * in a flat face across its section, as [stoppedEnd] does where one face runs on; each contact ends on that plane, and
 * where it ends on the edge into the face beyond, the face between the end and the corner is that face's, else the
 * contact's own face's. Null at any other corner.
 */
internal fun Corners.runOnStop(vertex: Vertex, ending: Ending, turns: List<Turn>, faces: List<Face>): Joint? {
    val onward = runningOn(vertex, ending, turns, faces) ?: return null
    runOutBetween(vertex, ending, onward, between(turns, onward.first().third, onward.last().third))?.let { return it }
    val at = vertex.position
    val into = awayFrom(ending.edge, vertex)
    val plane = Plane(Frame.fromZ(at, into))
    val own = { face: Face -> face === ending.first || face === ending.second }
    val sides = onward.map { (face, border, beyond) ->
        val end = Vertex(crossingNear(ending.contactOn(face), plane, at, ending.size, tolerance))
        Triple(if (border.distanceTo(end.position) <= fit.linear) beyond else face, border, end)
    }
    val crossedBeyond = onward.zip(sides).any { (step, side) ->
        own(side.first) &&
            side.first.locate(side.third.position, fit) == Containment.OUTSIDE &&
            step.third.locate(side.third.position, fit) == Containment.INSIDE
    }
    if (crossedBeyond) return null
    // An end on the edge into the face beyond is joined to the corner along that edge, which lies in the plane there.
    val toCorner = sides.map { (onFace, border, end) ->
        when {
            !own(onFace) -> along(border.curve, end, vertex, at)
            onFace.surface is Plane -> segment(end, vertex)
            else -> along(sectionNear(onFace.surface, plane, at, ending.size, tolerance, listOf(end.position, at)), end, vertex, at)
        }
    }
    val (endX, endY) = sides.map { it.third }
    val cap = along(capSection(ending, plane, endX, endY), endX, endY, at)
    // The cap faces back along the blend where the blend took material away, the cap behind both faces, and on past it
    // where the blend added material.
    val facesOn = ((cap.midpoint - at) dot (ending.first.normalAt(at) + ending.second.normalAt(at))) < 0.0
    val capName = FaceName(faces.map { it.name.value }.sorted().joinToString("|", "$name[", "].end"))
    return Joint(
        ends = sides.filterNot { own(it.first) }.associate { (_, border, end) -> border to end },
        contacts = mapOf((ending.edge to ending.first) to endX, (ending.edge to ending.second) to endY),
        links = sides.zip(toCorner).groupBy({ it.first.first }, { it.second }),
        blendEnds = mapOf(ending.edge to listOf(cap)),
        corners = listOf(Face(plane, facesOn, listOf(closedLoop(listOf(cap) + toCorner, plane, facesOn)), capName)),
    )
}

/**
 * Each of [ending]'s faces with the edge it runs on smoothly across at [vertex] and the face beyond, where both do, each
 * edge leaving square to the blend's edge or ahead of it, and the edge between the two beyond is not blended; null
 * otherwise.
 */
private fun Corners.runningOn(vertex: Vertex, ending: Ending, turns: List<Turn>, faces: List<Face>): List<Triple<Face, Edge, Face>>? {
    val edges = turns.flatMap { listOf(it.arriving.edge, it.leaving.edge) }.distinct()
    val into = awayFrom(ending.edge, vertex)
    val onward = listOf(ending.first, ending.second).mapNotNull { face ->
        val border = edges.singleOrNull { edge -> edge !== ending.edge && turns.any { it.face === face && it.meets(edge) } }
        border?.takeIf { (awayFrom(it, vertex) dot into) >= -tolerance.angular }?.let { beyondOf(face, it, vertex, turns) }
    }
    val last = edges.filter { edge -> edge !== ending.edge && onward.none { it.second === edge } }
    val cornered = faces.size == CORNER_FACES + 1 && edges.size == faces.size && onward.size == 2
    return onward.takeIf { cornered && last.size == 1 && !isBlended(last.single()) }
}

/** [face] with [border] and the face across it, where that face runs on from [face] there smoothly; null otherwise. */
private fun beyondOf(face: Face, border: Edge, vertex: Vertex, turns: List<Turn>): Triple<Face, Edge, Face>? =
    turns.map(Turn::face).singleOrNull { it !== face && turns.any { t -> t.face === it && t.meets(border) } }
        ?.takeIf { (it.normalAt(vertex.position) - face.normalAt(vertex.position)).length <= SMOOTH }
        ?.let { Triple(face, border, it) }

/**
 * The curve [plane] cuts [ending]'s blend in between [endX] and [endY]: where the plane is square to a ball's path there,
 * that ball's own circle.
 */
private fun Corners.capSection(ending: Ending, plane: Plane, endX: Vertex, endY: Vertex): Curve {
    val at = plane.frame.origin
    val into = plane.frame.z
    val ball = (ending.surface as? Pipe)?.spine?.let { spine ->
        val u = spine.parameter(at)
        spine.point(u).takeIf { (spine.derivative(u).normalized() cross into).length <= tolerance.angular }
    }
    return ball?.let { Circle(Frame.fromZ(it, into), it.distanceTo(endX.position)) }
        ?: sectionNear(ending.surface, plane, at, ending.size, tolerance, listOf(endX.position, endY.position))
}

private fun Turn.meets(edge: Edge) = arriving.edge === edge || leaving.edge === edge

/** The unit direction [edge] leaves [vertex] in. */
private fun awayFrom(edge: Edge, vertex: Vertex): Vec3 =
    if (vertex === edge.startVertex) edge.curve.derivative(edge.start).normalized() else -edge.curve.derivative(edge.end).normalized()
