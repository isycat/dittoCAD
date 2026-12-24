package dittocad.kernel.blend

import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.math.Frame
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex

/** The two faces of a fillet of [section] ending at a vertex: the [side] it rolls on up to there, and the [wall] it leaves over its [rim] with [beyond]. */
private class RimBeside(val section: Section.Round, val side: Face, val wall: Face, val rim: Edge, val beyond: Face)

/**
 * A rolled fillet ending at [vertex] where the rim of its wall comes back along its edge and its side runs on smoothly into
 * a further face, as where a wall's rounded foot runs out onto a floor at the border the wall's end stands on: the ball
 * leaves the wall over the rim before it comes to the vertex. From there it turns on the rim and rolls on along the side,
 * and as the vertex lies on both, the fillet narrows to nothing there and the further face stays whole. Null at any other
 * vertex, or where the ball does not turn on the rim as far as there.
 */
internal fun Corners.rimRunOut(vertex: Vertex, ending: Ending, turns: List<Turn>, faces: List<Face>): Joint? =
    listOf(ending.first to ending.second, ending.second to ending.first)
        .firstNotNullOfOrNull { (side, wall) -> rimBeside(vertex, ending, turns, side, wall) }
        ?.let { outcomeOf { ranOut(vertex, ending, turns, faces, it) }.orNull() }

private fun Corners.rimBeside(vertex: Vertex, ending: Ending, turns: List<Turn>, side: Face, wall: Face): RimBeside? {
    val round = ending.section as? Section.Round ?: return null
    val (_, onward) = turns.across(side, ending.edge) ?: return null
    val (rim, beyond) = turns.across(wall, ending.edge) ?: return null
    val apart = outward(ending.edge, vertex).normalized() - outward(rim, vertex).normalized()
    return RimBeside(round, side, wall, rim, beyond).takeIf {
        onward !== beyond && touchingAt(side, onward, vertex.position, ending.size, fit) &&
            apart.length <= smoothWithin(ending.size, fit)
    }
}

/** The edge of [face] at the corner these turns go round other than [edge], and the face across it; null where there is no one such edge. */
private fun List<Turn>.across(face: Face, edge: Edge): Pair<Edge, Face>? {
    val next = singleOrNull { it.face === face }?.let { listOf(it.arriving.edge, it.leaving.edge) }?.singleOrNull { it !== edge }
    return singleOrNull { it.face !== face && (it.arriving.edge === next || it.leaving.edge === next) }
        ?.let { checkNotNull(next) to it.face }
}

private fun Corners.ranOut(vertex: Vertex, ending: Ending, turns: List<Turn>, faces: List<Face>, beside: RimBeside): Joint {
    val (edge, near) = ending.edge to vertex.position
    val (side, wall, rim) = Triple(beside.side, beside.wall, beside.rim)
    val onRim = Vertex(crossingNear(ending.contactOn(wall), beside.beyond.surface, near, ending.size, tolerance))
    val from = edge.parameterOf(onRim.position)
    val split = Vertex(edge.curve.point(from))
    val rest = if (vertex === edge.endVertex) {
        Edge(edge.curve, from, edge.end, split, vertex)
    } else {
        Edge(edge.curve, edge.start, from, vertex, split)
    }
    val uses = turns.flatMap { turn ->
        listOf(turn.arriving, turn.leaving).filter { it.edge === edge }.map { turn.face to Coedge(rest, it.forward) }
    }
    val ball = RollingBall(rest, uses, beside.section, name, tolerance, turning = mapOf(wall to rim))
    val centre = onRim.position + wall.normalAt(onRim.position) * (if (ball.convex) -ending.size else ending.size)
    val onSide = Vertex(side.surface.point(side.surface.parameters(centre)))
    val (toSide, toRim) = (onSide.position - centre) to (onRim.position - centre)
    val arc = along(Circle(Frame.fromZ(centre, toSide cross toRim, toSide), ending.size), onSide, onRim, near)
    val sideContact = along(ball.contactOn(side), onSide, vertex, rest.midpoint)
    val rimLeft = along(rim.curve, onRim, vertex, rest.midpoint)
    val loop = closedLoop(listOf(arc, sideContact, rimLeft), ball.surface, ball.surfaceForward)
    return Joint(
        ends = mapOf(rim to onRim),
        contacts = mapOf((edge to side) to onSide, (edge to wall) to onRim),
        links = mapOf(side to listOf(sideContact), beside.beyond to listOf(rimLeft)),
        blendEnds = mapOf(edge to listOf(arc)),
        corners = listOf(Face(ball.surface, ball.surfaceForward, listOf(loop), cornerName(faces))),
    )
}
