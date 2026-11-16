package dittocad.kernel.check

import dittocad.kernel.Tasks
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.isSearched
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.contactWith
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Where two edges of one face cross, on any surface and whatever curves the edges lie on. A face is a region of its
 * surface, so its edges meet only at corners: two that share no corner and cross make it none, however rightly each
 * edge is used and whatever area the loops add up to. An edge crosses another where it passes through the face on the
 * other side of that edge, from one side of that face's surface to the other, at a point of that edge: read off the
 * two faces' own surfaces, with no drawing of the face in its parameters, so a seam, a face that goes right round its
 * surface and a point the surface closes to need no care.
 *
 * Two edges whose boxes lie apart cannot cross and are not asked; [asked] counts the pairs that are. An edge whose
 * other face lies on a searched surface, a B-spline's, is not asked: each point of it would cost a search. Edges that
 * touch without crossing are not found.
 */
internal class EdgeCrossings(private val tolerance: Tolerance) {
    /** How many pairs of edges have been asked whether they cross: the work done with this. */
    var asked = 0L
        private set

    /** How many of those were sought along their curves: the pairs whose shared box the wall's surface passes through. */
    var sought = 0L
        private set

    /** The edges [first] and [second] of the face [on] crossing at [at], and the faces, [walls], that meet it along them. */
    class Crossing(val at: Vec3, val on: Face, val first: Edge, val second: Edge, val walls: List<Face>)

    /**
     * The first crossing of two edges of one of [faces], faces of [body]; null where no two cross. Where [tasks] are
     * given, the faces are asked side by side, all of them, and the crossing of the first in order is the one said, as
     * asked one after another; else each in turn, until one has a crossing.
     */
    fun of(body: Body, faces: List<Face> = body.faces, tasks: Tasks? = null, before: List<Body> = emptyList()): Crossing? {
        val beside = besideIn(body)
        val asks = faces.map { face ->
            {
                val walls = face.edges.map { beside(it, face)?.surface }
                if (face.isUncrossedWith(tolerance, walls)) {
                    Asked(null, 0L, 0L)
                } else {
                    val (known, work) = knownApart(face, before)
                    onFace(face, beside, known).also {
                        if (it.crossing == null) face.foundUncrossedWith(tolerance, walls)
                    }.let { Asked(it.crossing, it.asked + work.asked, it.sought + work.sought) }
                }
            }
        }
        val found = tasks?.all(asks) ?: asks.asSequence().map { it() }.takeWhileInclusive { it.crossing == null }.toList()
        asked += found.sumOf { it.asked }
        sought += found.sumOf { it.sought }
        return found.firstNotNullOfOrNull { it.crossing }
    }

    private fun besideIn(body: Body): (Edge, Face) -> Face? {
        val across = body.facesOf
        return { edge, face -> across.getValue(edge).firstOrNull { it !== face } }
    }

    /**
     * Whether two edges of [face] are known not to cross from a face of one of [before], the solids it was made from,
     * that holds both, has no two of its edges crossing, and had the surface beside the second that [face] has: whether
     * two edges cross turns on those two curves and that surface alone. A face a move rebuilds for one changed edge so
     * asks again only the pairs that edge is in. A face it was made from that no check asked at [tolerance], as a
     * file's checked at its own fit, is asked here once and kept: each step of a drag from it then gains by it. With
     * that, the pairs asked of those faces.
     */
    private fun knownApart(face: Face, before: List<Body>): Pair<(Edge, Edge, Surface?) -> Boolean, Asked> {
        val sources = before.flatMap { solid ->
            val besideThere = besideIn(solid)
            face.edges.flatMap { solid.facesOf[it].orEmpty() }.distinct().map { old -> source(old, besideThere) }
        }
        val work = Asked(null, sources.sumOf { it.asked }, sources.sumOf { it.sought })
        val found = sources.filter { it.uncrossed }.map { it.walls }
        if (found.isEmpty()) return Pair({ _, _, _ -> false }, work)
        return Pair({ first, second, wall ->
            found.any { walls -> first in walls && walls.containsKey(second) && walls[second] === wall }
        }, work)
    }

    /** A face a face was made from: the surface beside each of its edges, whether none of them cross, and the pairs asked to tell. */
    private class Source(val walls: Map<Edge, Surface?>, val uncrossed: Boolean, val asked: Long, val sought: Long)

    private fun source(old: Face, beside: (Edge, Face) -> Face?): Source {
        val walls = old.edges.map { beside(it, old)?.surface }
        val byEdge = old.edges.zip(walls).toMap()
        if (old.isUncrossedWith(tolerance, walls)) return Source(byEdge, true, 0L, 0L)
        val asked = onFace(old, beside) { _, _, _ -> false }
        if (asked.crossing == null) old.foundUncrossedWith(tolerance, walls)
        return Source(byEdge, asked.crossing == null, asked.asked, asked.sought)
    }

    /** What asking one face found: its first crossing, if any, and the pairs of its edges asked and sought. */
    private class Asked(val crossing: Crossing?, val asked: Long, val sought: Long)

    private fun onFace(face: Face, beside: (Edge, Face) -> Face?, known: (Edge, Edge, Surface?) -> Boolean): Asked {
        var asked = 0L
        var sought = 0L
        val edges = face.edges.distinct()
        val walls = edges.map { beside(it, face) }
        val crossing = edges.indices.firstNotNullOfOrNull { i ->
            val first = edges[i]
            val others = edges.indices.asSequence().filter { j ->
                j != i && apart(first, edges[j]) && !known(first, edges[j], walls[j]?.surface)
            }
            others.firstNotNullOfOrNull { j ->
                val second = edges[j]
                val wall = walls[j]?.takeIf { !it.surface.isSearched }
                wall?.let {
                    asked++
                    // A crossing lies on the surface within a tolerance, and within [ON] tolerances of the box the edges share.
                    if (misses(it.surface, first.bounds, second.bounds, tolerance.linear * (ON + 1.0))) return@let null
                    sought++
                    crossing(first, second, it)
                }?.let { Crossing(it, face, first, second, listOfNotNull(walls[i], wall)) }
            }
        }
        return Asked(crossing, asked, sought)
    }

    private fun <T> Sequence<T>.takeWhileInclusive(going: (T) -> Boolean): Sequence<T> = sequence {
        for (item in this@takeWhileInclusive) {
            yield(item)
            if (!going(item)) break
        }
    }

    /** Whether [first] and [second] share no corner and their boxes meet: only then can they cross away from a corner. */
    private fun apart(first: Edge, second: Edge): Boolean = !first.endsAt(second.startVertex) && !first.endsAt(second.endVertex) &&
        first.bounds.overlaps(second.bounds, tolerance.linear)

    private fun Edge.endsAt(vertex: Vertex) = startVertex === vertex || endVertex === vertex

    /**
     * A point where [first] passes through [wall] on [second], the edge [wall] ends on: within both edges, and from
     * one side of the wall to the other, which a touch is not.
     */
    fun crossing(first: Edge, second: Edge, wall: Face): Vec3? {
        val step = (first.end - first.start) * STEP
        val side = { at: Double -> wall.surface.signedDistance(first.curve.point(at)) }
        return first.contactWith(wall.surface, tolerance).parameters.firstNotNullOfOrNull { at ->
            val point = first.curve.point(at)
            val along = second.parameterOf(point)
            val margin = (second.end - second.start) * STEP
            val within = at - first.start > step && first.end - at > step &&
                second.curve.point(along).distanceTo(point) <= tolerance.linear * ON &&
                (second.isClosed || (along - second.start > margin && second.end - along > margin))
            point.takeIf { within && side(at - step) * side(at + step) < 0.0 }
        }
    }

    private companion object {
        /** How far from a crossing an edge is looked along, as a share of its span, to tell a crossing from a touch. */
        const val STEP = 1e-4

        /** How near an edge a crossing point lies to count as on it, in tolerances. */
        const val ON = 100.0
    }
}

/** The middle of a box, as a share of the way from its low corner to its high. */
private const val MIDDLE = 0.5

/**
 * Whether [surface] passes nowhere within [margin] of the box [a] and [b] share, where any crossing of two edges in
 * them lies: told without a search for the surfaces whose signed distance is a distance, changing no faster than the
 * point moves, so a box whose middle lies further from the surface than its corners do from its middle, and the
 * margin, holds none of it.
 */
internal fun misses(surface: Surface, a: Aabb, b: Aabb, margin: Double): Boolean {
    val measured = when (surface) {
        is Plane, is Cylinder, is Sphere, is Torus, is Cone -> true
        else -> false
    }
    if (!measured) return false
    val low = Vec3(max(a.min.x, b.min.x), max(a.min.y, b.min.y), max(a.min.z, b.min.z))
    val high = Vec3(min(a.max.x, b.max.x), min(a.max.y, b.max.y), min(a.max.z, b.max.z))
    val middle = (low + high) * MIDDLE
    return abs(surface.signedDistance(middle)) > middle.distanceTo(high) + margin
}
