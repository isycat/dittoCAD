package dittocad.kernel.blend

import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.sqrt

/**
 * A concave fillet's [wedge] where its ball would touch one of its two flat faces past that face's far edge, a
 * straight edge along the fillet's where the face turns out round the body, as a wall lower than the radius
 * (report 162): the ball rolls on the other face and over that edge. Its centre
 * lies its radius from the other face and from the edge; it touches the face it rolls on and passes through the
 * edge, and the face under it is gone. Where the ball would then touch the other face past its own far edge, it
 * rolls over both edges, its centre its radius from each. Null where neither face is so.
 */
internal fun overWall(wedge: Wedge, users: Map<Edge, List<Pair<Coedge, Face>>>, tolerance: Tolerance): Wedge? {
    val radius = wedge.size.takeIf { wedge.centre != null } ?: return null
    val start = wedge.start
    val along = (wedge.edge.curve as Line).direction
    val faces = listOf(wedge.first to wedge.onFirst, wedge.second to wedge.onSecond)
    return faces.firstNotNullOfOrNull { (wall, onWall) ->
        val (floor, onFloor) = faces.single { it.first !== wall }
        val up = (onWall - start).normalized()
        val top = farEdge(wedge, wall, up, users, tolerance)?.takeIf { it < (onWall - start).length - tolerance.linear }
            ?: return@firstNotNullOfOrNull null
        val out = (onFloor - start).normalized()
        // Square to the floor, away from it into the open: the side the ball's centre stands on.
        val open = (wedge.centre!! - start).let { it - out * (it dot out) - along * (it dot along) }.normalized()
        // The centre a out along the floor and the radius up from it, the radius from the edge's top at height h up the wall.
        val (cos, lean) = (out dot up) to (open dot up)
        val reach = top * top * cos * cos - top * top + 2 * radius * top * lean
        if (reach < 0.0) return@firstNotNullOfOrNull null
        val a = top * cos + sqrt(reach)
        val passing = start + up * top
        val depth = farEdge(wedge, floor, out, users, tolerance)?.takeIf { it < a - tolerance.linear }
        val (touching, centre) = if (depth == null) {
            (start + out * a).let { it to it + open * radius }
        } else {
            // Past the floor's far edge as well: the centre its radius from both edges, on the open side of the chord.
            val beyond = start + out * depth
            val chord = beyond - passing
            val square = (along cross chord).normalized().let { if ((it dot (open + up)) < 0.0) -it else it }
            val half = chord.length / 2
            beyond to ((passing + beyond) / 2.0 + square * sqrt(maxOf(radius * radius - half * half, 0.0)))
        }
        val contacts = if (wall === wedge.first) passing to touching else touching to passing
        Wedge(wedge.edge, wedge.first, wedge.second, contacts, radius, centre, concave = true)
    }
}

/**
 * How far up [face] from [wedge]'s edge, along [up], lies the nearest straight edge of the face along the fillet's
 * that turns out round the body: the face's far edge, where a ball rolling up it would roll over. Null where none.
 */
private fun farEdge(wedge: Wedge, face: Face, up: Vec3, users: Map<Edge, List<Pair<Coedge, Face>>>, tolerance: Tolerance): Double? {
    val along = (wedge.edge.curve as Line).direction
    return face.edges.filter { it !== wedge.edge }.mapNotNull { edge ->
        val line = edge.curve as? Line ?: return@mapNotNull null
        val height = (line.origin - wedge.start) dot up
        edge.takeIf {
            (line.direction cross along).length <= tolerance.angular && height > tolerance.linear &&
                turnsOut(edge, face, up, users, tolerance)
        }?.let { height }
    }.minOrNull()
}

/** Whether [edge] of [wall], at [up] from the wall's foot, is a convex edge: the face beyond turns out round the body there. */
private fun turnsOut(edge: Edge, wall: Face, up: Vec3, users: Map<Edge, List<Pair<Coedge, Face>>>, tolerance: Tolerance): Boolean {
    val at = edge.curve.point((edge.start + edge.end) / 2)
    val normal = wall.normalAt(at)
    val beyond = users[edge].orEmpty().map { it.second }.firstOrNull { it !== wall } ?: return false
    // The face beyond leans back from the wall's open side: its outward normal points up the wall.
    return (beyond.normalAt(at) dot up) > tolerance.angular && (beyond.normalAt(at) dot normal) < 1.0 - tolerance.angular
}
