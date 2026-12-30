package dittocad.kernel.check

import dittocad.kernel.Tasks
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.isSearched
import dittocad.kernel.geometry.signedDistance
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.box
import dittocad.kernel.topology.contactWith
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.locate
import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Where two edges of one face cross, on any surface and whatever curves the edges lie on. A face is a region of its
 * surface, so its edges meet only at corners: two that cross anywhere else make it none, however rightly each edge is used
 * and whatever area the loops add up to. An edge crosses another where it passes through the face on the other side of
 * that edge, from one side of that face's surface to the other, at a point of that edge: read off the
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
                    Asked(null, 0L, 0L, 0L)
                } else {
                    val (known, work) = knownApart(face, before)
                    onFace(face, beside, known).also {
                        if (it.crossing == null && !it.carried) face.foundUncrossedWith(tolerance, walls)
                    }.let { Asked(it.crossing, it.asked + work.asked, it.sought + work.sought, it.held + work.held) }
                }
            }
        }
        val found = tasks?.all(asks) ?: asks.asSequence().map { it() }.takeWhileInclusive { it.crossing == null }.toList()
        asked += found.sumOf { it.asked }
        sought += found.sumOf { it.sought }
        CheckWork.edges += found.sumOf { it.held }
        return found.firstNotNullOfOrNull { it.crossing }
    }

    private fun besideIn(body: Body): (Edge, Face) -> Face? {
        val across = body.facesOf
        return { edge, face -> across.getValue(edge).firstOrNull { it !== face } }
    }

    /**
     * What is known of [face]'s edges from the faces of [before], the solids it was made from, that hold two or more
     * of them ([Known]). A face a move rebuilds for one changed edge so asks again only the pairs that edge is in. A
     * face it was made from that no check asked at [tolerance], as a file's checked at its own fit, is asked here once
     * and kept: each step of a drag from it then gains by it. With that, the pairs asked of those faces.
     */
    private fun knownApart(face: Face, before: List<Body>): Pair<Known, Asked> {
        val sources = before.flatMap { solid ->
            val besideThere = besideIn(solid)
            // A face that holds one of the edges alone knows no pair of them.
            val holding = LinkedHashMap<Face, Int>()
            for (edge in face.edges) {
                for (old in solid.facesOf[edge].orEmpty()) holding[old] = (holding[old] ?: 0) + 1
            }
            holding.entries.mapNotNull { (old, count) -> if (count > 1) source(old, besideThere) else null }
        }
        val work = Asked(null, sources.sumOf { it.asked }, sources.sumOf { it.sought }, sources.sumOf { it.held })
        return Known(sources.filter { it.uncrossed }.map { it.walls }, before, tolerance) to work
    }

    /**
     * What faces a face was made from tell of its edges: each of [sources] the surface beside each edge of one that has
     * no two of its edges crossing. Two edges are known not to cross where one source holds both and had the surface
     * beside the second that the face has: whether two edges cross turns on those two curves and that surface alone.
     */
    private class Known(
        val sources: List<Map<Edge, Surface?>>,
        val before: List<Body> = emptyList(),
        val tolerance: Tolerance = Tolerance.DEFAULT,
    ) {
        fun apart(first: Edge, second: Edge, wall: Surface?): Boolean =
            sources.any { walls -> first in walls && walls.containsKey(second) && walls[second] === wall }

        /**
         * Whether two edges that cross at [at], with [walls] beside them, cross there because a solid the face was made
         * from passes through itself there: it holds a face on each wall's surface that [at] lies in, and the two share
         * no edge through it. A file's wall, thickened round a fillet tighter than it is thick, runs on through itself
         * so, and a cut across the two faces shows where; the crossing is the file's, and the cut carries it over as it is.
         */
        fun crossedBefore(at: Vec3, walls: List<Face>): Boolean = walls.size == 2 && before.any { solid ->
            val point = Aabb(at, at)
            val margin = maxOf(tolerance.linear, solid.strayMost)
            val near = solid.facesMeeting(point, margin)
            val (one, other) = walls.map { wall ->
                near.filter { it.surface === wall.surface && it.locate(at, tolerance) != Containment.OUTSIDE }
            }
            one.any { first -> other.any { second -> first.edges.none { it in second.edges && it.distanceTo(at) <= tolerance.linear } } }
        }

        /**
         * The places among [edges], with [walls] beside them, of those the widest source does not settle: it holds no
         * such edge, or held it beside another surface. Every pair it does not tell apart has one of them. Null with no source.
         */
        fun unsettled(edges: List<Edge>, walls: List<Face?>): List<Int>? = sources.maxByOrNull { it.size }?.let { widest ->
            edges.indices.filter { !widest.containsKey(edges[it]) || widest[edges[it]] !== walls[it]?.surface }
        }
    }

    /** A face a face was made from: the surface beside each of its edges, whether none of them cross, and the work it took to tell. */
    private class Source(val walls: Map<Edge, Surface?>, val uncrossed: Boolean, val asked: Long, val sought: Long, val held: Long)

    private fun source(old: Face, beside: (Edge, Face) -> Face?): Source {
        val walls = old.edges.map { beside(it, old)?.surface }
        val byEdge = old.edges.zip(walls).toMap()
        if (old.isUncrossedWith(tolerance, walls)) return Source(byEdge, true, 0L, 0L, 0L)
        val asked = onFace(old, beside, Known(emptyList()))
        if (asked.crossing == null) old.foundUncrossedWith(tolerance, walls)
        return Source(byEdge, asked.crossing == null, asked.asked, asked.sought, asked.held)
    }

    /**
     * What asking one face found: its first crossing, if any, the pairs of its edges asked and sought, and the edges
     * [held] against the rest to find the pairs whose boxes meet ([CheckWork.edges]).
     */
    private class Asked(val crossing: Crossing?, val asked: Long, val sought: Long, val held: Long, val carried: Boolean = false)

    private fun onFace(face: Face, beside: (Edge, Face) -> Face?, known: Known): Asked {
        var asked = 0L
        var sought = 0L
        var carried = false
        val rawEdges = face.edges
        val edges = rawEdges.distinct()
        val tree = if (edges.size == rawEdges.size) face.edgeTree else BoxTree(edges.map { it.box })
        val walls = edges.map { beside(it, face) }
        val unsettled = known.unsettled(edges, walls)?.takeIf { it.size * FEW <= edges.size }
        val crossing = meeting(edges, tree, unsettled).asSequence()
            .filter { (i, j) -> j != i && asked(edges[i], edges[j]) && !known.apart(edges[i], edges[j], walls[j]?.surface) }
            .firstNotNullOfOrNull { (i, j) ->
                val (first, second) = edges[i] to edges[j]
                val wall = walls[j]?.takeIf { !it.surface.isSearched }
                wall?.let {
                    asked++
                    // A crossing lies on the surface within a tolerance, and within [ON] tolerances of the box the edges share.
                    if (misses(it.surface, first.box, second.box, tolerance.linear * (ON + 1.0))) return@let null
                    sought++
                    val flatApart = face.surface is Plane && sharedCorners(first, second) == 0
                    crossing(first, second, it) ?: if (flatApart) circularCrossing(first, second, tolerance) else null
                }?.let { Crossing(it, face, first, second, listOfNotNull(walls[i], wall)) }
                    ?.takeUnless { met -> known.crossedBefore(met.at, met.walls).also { carried = carried || it } }
            }
        return Asked(crossing, asked, sought, (unsettled ?: edges).size.toLong(), carried)
    }

    /**
     * The pairs of [edges], by their places, whose boxes meet, in the order asking every pair takes them. Reuses
     * [tree] (cached on the face when its edges are distinct) so neither full-face checks nor unsettled-edge checks
     * rebuild box trees or linearly scan unrelated edges.
     */
    private fun meeting(edges: List<Edge>, tree: BoxTree, unsettled: List<Int>?): List<Pair<Int, Int>> {
        if (edges.size < 2) return emptyList()
        if (unsettled == null) {
            val found = ArrayList<Pair<Int, Int>>()
            tree.overlapping(tree, tolerance.linear) { a, b ->
                if (a != b) found.add(a to b)
                false
            }
            found.sortWith(PAIR_ORDER)
            return found
        }
        val found = LinkedHashSet<Pair<Int, Int>>()
        for (one in unsettled) {
            val near = tree.overlapping(edges[one].box, tolerance.linear)
            for (other in near) {
                if (other == one) continue
                EdgeCrossingsWork.boxOverlapChecks++
                found.add(one to other)
                found.add(other to one)
            }
        }
        return found.sortedWith(PAIR_ORDER)
    }

    private fun <T> Sequence<T>.takeWhileInclusive(going: (T) -> Boolean): Sequence<T> = sequence {
        for (item in this@takeWhileInclusive) {
            yield(item)
            if (!going(item)) break
        }
    }

    /**
     * Whether [first], whose box meets that of [second], can cross it away from a corner: they share no corner, or share
     * one and bend from each other and back. That is asked of a line and a circle or ellipse, whose crossings with a
     * wall are worked out in closed form; two lines from one corner never meet again.
     */
    private fun asked(first: Edge, second: Edge): Boolean = when (sharedCorners(first, second)) {
        0 -> true
        1 -> if (first.curve is Line) second.curve !is Line else first.curve is Circle || first.curve is Ellipse
        else -> false
    }

    private fun sharedCorners(first: Edge, second: Edge): Int {
        val a = first.startVertex
        val b = first.endVertex
        val c = second.startVertex
        val d = second.endVertex
        val aHit = if (a === c || a === d) 1 else 0
        val bHit = if (b !== a && (b === c || b === d)) 1 else 0
        return aHit + bHit
    }

    private fun Edge.cornersOn(other: Edge): List<Vertex> = listOf(startVertex, endVertex).distinct().filter { other.endsAt(it) }

    private fun Edge.endsAt(vertex: Vertex) = startVertex === vertex || endVertex === vertex

    /**
     * A point where [first] passes through [wall] on [second], the edge [wall] ends on: within both edges, and from
     * one side of the wall to the other, which a touch is not.
     */
    fun crossing(first: Edge, second: Edge, wall: Face): Vec3? {
        val step = (first.end - first.start) * STEP
        val side = { at: Double -> wall.surface.signedDistance(first.curve.point(at)) }
        // An edge's own end is told first: the second edge is asked nothing for the corner two edges share.
        val inside = first.contactWith(wall.surface, tolerance).parameters.filter { it - first.start > step && first.end - it > step }
        return inside.firstNotNullOfOrNull { at ->
            val point = first.curve.point(at)
            val along = second.parameterOf(point)
            val margin = (second.end - second.start) * STEP
            val within = second.curve.point(along).distanceTo(point) <= tolerance.linear * ON &&
                (second.isClosed || (along - second.start > margin && second.end - along > margin))
            point.takeIf { within && side(at - step) * side(at + step) < 0.0 && leftBefore(first, second, wall, at) }
        }
    }

    /**
     * Whether [first] has left [wall] on its way from the corner it shares with [second] to its crossing at [at]: half way
     * there it is further off than a crossing counts as on an edge, and further than it is at the corner. A corner a file
     * put beside its two curves has them cross next to it, coming nearer all the way; that is the corner itself.
     */
    private fun leftBefore(first: Edge, second: Edge, wall: Face, at: Double): Boolean = first.cornersOn(second).all { corner ->
        val from = if (corner === first.startVertex) first.start else first.end
        val off = { along: Double -> abs(wall.surface.signedDistance(first.curve.point(along))) }
        off((from + at) / 2.0) > max(tolerance.linear * ON, off(from))
    }

    private companion object {
        /** How far from a crossing an edge is looked along, as a share of its span, to tell a crossing from a touch. */
        const val STEP = 1e-4

        /** How near an edge a crossing point lies to count as on it, in tolerances. */
        const val ON = 100.0

        /** With up to one edge in this many unsettled, the pairs to ask are found from those edges and not by a sweep of all. */
        const val FEW = 8

        val PAIR_ORDER = compareBy<Pair<Int, Int>>({ it.first }, { it.second })
    }
}

/** Counted overlap checks in [EdgeCrossings] for unsettled-edge scale tests. */
internal object EdgeCrossingsWork {
    @Volatile
    var boxOverlapChecks = 0L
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
    // Number by number, as the vectors work them: asked of every pair of edge pieces near a face.
    val hx = min(a.maxX, b.maxX)
    val hy = min(a.maxY, b.maxY)
    val hz = min(a.maxZ, b.maxZ)
    val mx = (max(a.minX, b.minX) + hx) * MIDDLE
    val my = (max(a.minY, b.minY) + hy) * MIDDLE
    val mz = (max(a.minZ, b.minZ) + hz) * MIDDLE
    val dx = mx - hx
    val dy = my - hy
    val dz = mz - hz
    return abs(surface.signedDistance(mx, my, mz)) > sqrt(dx * dx + dy * dy + dz * dz) + margin
}

// At a tangent wall the two arcs can cross without either changing sides of the other wall.
private fun circularCrossing(first: Edge, second: Edge, tolerance: Tolerance): Vec3? {
    val a = first.curve as? Circle ?: return null
    val b = second.curve as? Circle ?: return null
    val delta = b.frame.origin - a.frame.origin
    val axis = a.frame.z
    if ((axis cross b.frame.z).length > tolerance.angular || abs(delta dot axis) > tolerance.linear) return null
    val across = delta - axis * (delta dot axis)
    val d = across.length
    val reach = a.radius + b.radius
    val inside = abs(a.radius - b.radius)
    if (d >= reach - tolerance.linear || d <= inside + tolerance.linear) return null
    val along = across / d
    val middle = a.frame.origin + along * ((d + reach * ((a.radius - b.radius) / d)) / 2)
    val height = sqrt((reach - d) * (reach + d) * (d - inside) * (d + inside)) / (2 * d)
    val offset = (axis cross along) * height
    fun insideArc(edge: Edge, p: Vec3): Boolean {
        val on = edge.distanceTo(p) <= tolerance.linear
        val away = min(edge.startVertex.position.distanceTo(p), edge.endVertex.position.distanceTo(p)) > tolerance.linear
        return on && (edge.isClosed || away)
    }
    return listOf(middle + offset, middle - offset).firstOrNull { insideArc(first, it) && insideArc(second, it) }
}
