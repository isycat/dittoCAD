package dittocad.kernel.blend

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.locate
import kotlin.math.abs

/**
 * Whether a concave [wedge]'s fill of this body, its edge ending at [vertex], [out] of it there, would end open beside a
 * wall that one of the wedge's faces runs on round into, as a groove's side into the round of its end: the corner is gone
 * past the edge, but the hollow the ball cannot reach goes on until the wall closes it.
 */
internal fun Body.runsOnBesideAWall(vertex: Vertex, wedge: Wedge, out: Vec3, tolerance: Tolerance): Boolean {
    val at = vertex.position
    val others = facesAt[vertex].orEmpty().filter { face -> face !== wedge.first && face !== wedge.second }
    val round = others.singleOrNull()?.takeIf { it.surface is Cylinder && !it.forward } ?: return false
    return abs(round.normalAt(at) dot out) <= tolerance.angular &&
        listOf(wedge.first, wedge.second).any { (it.normalAt(at) - round.normalAt(at)).length <= tolerance.angular }
}

/**
 * What of [beyond], the section of the fill [blend] swept on past its edge's [end], a vertex and the way out of the edge
 * there, lies in the hollow this body leaves there: the part that starts at the end. Null where neither the body nor the
 * surfaces of the faces [facing] the fill at the edge's other end close it, but leave the sweep's own end or a side of it
 * open.
 */
internal fun Body.hollowPast(beyond: Body, end: Pair<Vertex, Vec3>, facing: List<Face>, blend: String, tolerance: Tolerance): Body? {
    val (vertex, out) = end
    val at = vertex.position dot out
    val starts = { p: Vec3 -> abs((p dot out) - at) <= tolerance.linear }
    val part = Booleans.subtract(beyond, this, tolerance).orFail().shells.map { Body(it) }
        .filter { lump -> lump.edges.any { starts(it.startVertex.position) } }.flatMap { it.faces }
    val closed = part.filter { it.name.value.startsWith("$blend.") }.all { face ->
        val round = face.edges.map(Edge::midpoint)
        round.all(starts) || round.all { locate(it, tolerance) == Containment.BOUNDARY } ||
            facing.any { on -> round.all { abs(on.surface.signedDistance(it)) <= tolerance.linear } }
    }
    return Body(part).takeIf { part.isNotEmpty() && closed }
}

/**
 * The faces at [vertex], an end of a concave [wedge]'s edge, that run on round from the wedge's two faces past it,
 * [out] of the edge, as a pocket floor's fillets do from its walls under an upright: each round, the body outside its
 * cylinder, touching one of the wedge's faces along an edge from the vertex. Null unless every other face there is
 * such a round and each of the wedge's faces has one: the corner between the walls then runs on down between the rounds,
 * hollow where both are, and a
 * fill that stopped at the end would leave a flat shelf over that hollow.
 */
internal fun Body.runOnRounds(vertex: Vertex, wedge: Wedge, out: Vec3, tolerance: Tolerance): List<Face>? {
    val others = facesAt[vertex].orEmpty().filter { face -> face !== wedge.first && face !== wedge.second }
    val at = vertex.position
    val from = { face: Face, wall: Face -> (wall.normalAt(at) - face.normalAt(at)).length <= tolerance.angular }
    val round = { face: Face ->
        face.surface is Cylinder && !face.forward && abs(face.normalAt(at) dot out) <= tolerance.angular &&
            listOf(wedge.first, wedge.second).any { from(face, it) }
    }
    // Both walls run on round: where only one does, as a pocket's round back from its side, the other ends there.
    val both = listOf(wedge.first, wedge.second).all { wall -> others.any { from(it, wall) } }
    return others.takeIf { both && it.all(round) }
}
