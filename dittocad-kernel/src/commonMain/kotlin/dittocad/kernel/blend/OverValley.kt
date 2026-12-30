package dittocad.kernel.blend

import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.locate
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.tan

/**
 * Where a fillet's ball, rolled along the outside corner [edge], would touch the face [over] only past its far border
 * [on], an inside corner where the next face rises from it, as a wall lower than the fillet is wide standing on a
 * countersink, or a knurl's tooth narrower than the ball: the ball keeps its radius and turns on that edge. Its centre
 * lies its radius from the edge and from what it touches across the corner; the blend runs from there to the edge,
 * where it meets the next face at an angle, and the face passed over is gone. Carried on down that face's surface
 * instead, the cut is a slit behind the next face.
 */
internal class OverValley(val edge: Edge, val over: Face, val on: Edge)

/**
 * The turns of the balls of [chosen] edges of this body, rolled at [size] ([OverValley]): for each outside corner whose ball
 * between its own two faces touches one past its border at every station along it, that face's one inside corner
 * running the whole way along the edge, apart from it. None where the next face cuts the round off instead
 * ([endsOnNext]), nor for an edge whose ball, turned so, still touches its other face past that one's border, or reaches
 * the next face itself within it: that ball rolls on the next face.
 */
internal fun Body.valleysTurnedOn(chosen: List<Edge>, size: Double, name: String, tolerance: Tolerance): List<OverValley> {
    val section = Section.Round(size)
    return chosen.flatMap { edge ->
        val users = usesOf[edge]?.takeIf { it.size == 2 && it.count { use -> use.second.forward } == 1 } ?: return@flatMap emptyList()
        if (!outside(edge, users)) return@flatMap emptyList()
        val reach = reachAcross(edge, users, size)
        val far = users.associate { (face, _) -> face to farCorners(edge, face, tolerance).filter { nearestTo(edge, it) < reach } }
        if (far.values.all { it.isEmpty() }) return@flatMap emptyList()
        val plain = outcomeOf { rollingBall(edge, users, section, name, tolerance) }.orNull() ?: return@flatMap emptyList()
        val turns = users.mapNotNull { (face, _) ->
            val passed = stationsAlong(edge).all { at -> face.locate(footOn(face, plain, at), tolerance) == Containment.OUTSIDE }
            val across = users.single { it.first !== face }.first
            val corner = far.getValue(face).singleOrNull()?.takeIf { passed } ?: return@mapNotNull null
            val next = facesOn(corner).single { it !== face }
            OverValley(edge, face, corner).takeIf { squareStep(face, across, next, tolerance) || !endsOnNext(edge, plain, across, next) }
        }
        val turned = turns.takeIf { it.isNotEmpty() }?.let { on ->
            outcomeOf { RollingBall(edge, users, section, name, tolerance, turning = on.associate { it.over to it.on }) }.orNull()
        }
        turns.takeIf { turned != null && rollsClear(turned, it, tolerance) }.orEmpty()
    }
}

// Across a square step the ordinary arc meets only the extension of the far wall below its foot.
private fun squareStep(face: Face, across: Face, next: Face, tolerance: Tolerance): Boolean {
    val shelf = face.surface as? Plane ?: return false
    val outer = across.surface as? Plane ?: return false
    val inner = next.surface as? Plane ?: return false
    return abs(shelf.frame.z dot outer.frame.z) <= tolerance.angular && (outer.frame.z cross inner.frame.z).length <= tolerance.angular
}

/** How far from [edge] across either face a ball of [size] touches it, as the faces' tangent planes at the edge's middle place it. */
private fun reachAcross(edge: Edge, users: List<Pair<Face, Coedge>>, size: Double): Double {
    val at = edge.midpoint
    val turn = acos((users[0].first.normalAt(at) dot users[1].first.normalAt(at)).coerceIn(-1.0, 1.0))
    return size * tan(turn / 2)
}

/** How near [far] comes to [edge], from the stations along the edge. */
private fun nearestTo(edge: Edge, far: Edge): Double =
    stationsAlong(edge).minOf { at -> far.curve.point(far.curve.parameter(at)).distanceTo(at) }

/** Whether [edge] is an outside corner between its two [users]. */
private fun outside(edge: Edge, users: List<Pair<Face, Coedge>>): Boolean {
    val first = users.single { it.second.forward }.first
    val second = users.single { !it.second.forward }.first
    val at = edge.midpoint
    val along = edge.curve.derivative(edge.curve.parameter(at))
    return ((first.normalAt(at) cross along) dot second.normalAt(at)) < 0.0
}

/**
 * The inside corners of [face] that run along the whole of [edge], apart from it: each station of the edge has its
 * nearest point within one.
 */
private fun Body.farCorners(edge: Edge, face: Face, tolerance: Tolerance): List<Edge> {
    val ends = setOf(edge.startVertex, edge.endVertex)
    return face.edges.filter { far ->
        far !== edge && (edge.isClosed || (far.startVertex !in ends && far.endVertex !in ends)) &&
            facesOn(far).singleOrNull { it !== face }?.let { rises(face, it, far, tolerance) } == true &&
            (far.isClosed || stationsAlong(edge).all { far.curve.parameter(it) in minOf(far.start, far.end)..maxOf(far.start, far.end) })
    }
}

/** Whether [other] rises from [face] along the edge [between] them: an inside corner there. */
private fun rises(face: Face, other: Face, between: Edge, tolerance: Tolerance): Boolean {
    val use = face.loops.flatMap(Loop::coedges).firstOrNull { it.edge === between } ?: return false
    val at = between.midpoint
    val runs = between.curve.derivative(between.curve.parameter(at)).normalized() * (if (use.forward) 1.0 else -1.0)
    return ((face.normalAt(at) cross runs) dot other.normalAt(at)) > tolerance.angular
}

/**
 * Whether the round of [ball] ends on [next], the face beyond the one it passes over: its arc starts, where the ball
 * touches [across], in front of that face's surface, which then cuts the arc off, and the blend keeps its surface and
 * ends there. Behind it at every station, the surface cuts no arc and leaves no round.
 */
private fun endsOnNext(edge: Edge, ball: RollingBall, across: Face, next: Face): Boolean = stationsAlong(edge).any { at ->
    val from = footOn(across, ball, at)
    val foot = next.surface.point(next.surface.parameters(from))
    ((from - foot) dot next.normalAt(foot)) > 0.0
}

/** Where [ball], beside the point [at] of its edge, touches [face]'s surface. */
private fun footOn(face: Face, ball: RollingBall, at: Vec3): Vec3 =
    ball.path.point(ball.path.parameter(at)).let { centre -> face.surface.point(face.surface.parameters(centre)) }

/**
 * Whether [ball], turned as [turns] have it, touches each face it still rolls on within that face, and stays clear of
 * the face beyond each edge it turns on: where it would press into that face it rolls on it, and turns on nothing.
 */
private fun Body.rollsClear(ball: RollingBall, turns: List<OverValley>, tolerance: Tolerance): Boolean {
    val edge = ball.edge
    val over = turns.map { it.over }
    val centres = stationsAlong(edge).map { ball.path.point(ball.path.parameter(it)) }
    val rolledOn = listOf(ball.first, ball.second).filter { it !in over }
    val touches = rolledOn.all { face ->
        centres.all { face.locate(face.surface.point(face.surface.parameters(it)), tolerance) != Containment.OUTSIDE }
    }
    val clear = turns.all { turn ->
        val next = facesOn(turn.on).single { it !== turn.over }
        centres.all { centre ->
            val foot = next.surface.point(next.surface.parameters(centre))
            foot.distanceTo(centre) >= ball.size - tolerance.linear || next.locate(foot, tolerance) == Containment.OUTSIDE
        }
    }
    return touches && clear
}
