package dittocad.drawing

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.MeshCorners
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign

/** How a line of a view is drawn: an edge or outline seen, an edge between faces that meet smoothly, or one hidden. */
enum class LineKind { VISIBLE, SMOOTH, HIDDEN }

/**
 * A round edge seen square, so drawn as the arc it is: about [centre] of [radius], counterclockwise in the view from
 * angle [from] to [to] in radians.
 */
data class SeenArc(val centre: Vec2, val radius: Double, val from: Double, val to: Double)

/**
 * A line of a view through [points], in millimetres of the part across and up from the view's middle, of [kind]; where
 * it is a round edge seen square, [arc] is the arc it is.
 */
data class ViewLine(val points: List<Vec2>, val kind: LineKind, val arc: SeenArc? = null) {
    /** This line moved [by] across and up the view. */
    fun moved(by: Vec2): ViewLine = copy(points = points.map { it + by }, arc = arc?.copy(centre = arc.centre + by))
}

/**
 * What a view of some bodies shows: its [lines], the [cuts], regions of the faces a section leaves, each its loops, and
 * what a dimension can be put on, [picks].
 */
class Projected(val lines: List<ViewLine>, val cuts: List<List<List<Vec2>>>, val picks: ViewPicks = ViewPicks.NONE)

/** What a projection makes: each body's [lines], and the [cuts] a section leaves, before they are placed in a view. */
internal class ProjectedBodies(val lines: Map<SeenSolid, List<ViewLine>>, val cuts: List<List<List<Vec2>>>)

/**
 * A solid as a drawing sees it: [solid] where it stands, its one copy, carried by [motion] (which may reflect) to where it
 * is in the part; null where it stands there. Two are the same where they are the same solid under the same motion.
 */
internal class SeenSolid(val solid: Body, val motion: Transform?) {
    private val back: Transform? = motion?.inverse()

    /** [point], of the solid where it stands, where it is in the part. */
    fun point(point: Vec3): Vec3 = motion?.point(point) ?: point

    /** [direction], of the solid where it stands, as it is in the part. */
    fun direction(direction: Vec3): Vec3 = motion?.direction(direction) ?: direction

    /** [point], in the part, where the solid stands. */
    fun back(point: Vec3): Vec3 = back?.point(point) ?: point

    /** [direction], in the part, as the solid stands. */
    fun backAlong(direction: Vec3): Vec3 = back?.direction(direction) ?: direction

    /** Whether it is a mirror image of its solid. */
    val reflects: Boolean get() = motion?.reflects == true

    /** A box round it in the part: its solid's box's corners carried there. */
    val bounds: Aabb by lazy {
        motion?.let { at -> boxOf(corners(solid.bounds).map(at::point)) } ?: solid.bounds
    }

    /** This with [solid] in place of its own, under the same motion. */
    fun with(solid: Body): SeenSolid = SeenSolid(solid, motion)

    override fun equals(other: Any?): Boolean = other is SeenSolid && other.solid === solid && other.motion == motion

    override fun hashCode(): Int = solid.hashCode() xor motion.hashCode()
}

/**
 * The lines of [bodies], each with its mesh, seen in [frame], in millimetres across and up from where the part's origin
 * is seen: each edge, its points on its exact curve, and where a curved face turns away from the reader its outline,
 * carried onto the exact surface; each split where faces in front of it start and stop hiding it. A face starts or stops
 * hiding a line only where another line crosses it in the view, so whether it is hidden is asked once between each two
 * crossings, on the exact faces, within [tolerance], and where that changes, narrowed down to within [tolerance]. Faces
 * of [cutFaces] are the cut a section leaves, outlined and given as regions.
 *
 * [kept] are the lines of the bodies of the last projection seen the same way. A body's lines depend only on the bodies
 * whose boxes in the view overlap its own, so those of a body kept are kept where no body that came or went overlaps it.
 */
internal class Projection(
    private val bodies: List<Pair<SeenSolid, BodyMesh>>,
    private val frame: ViewFrame,
    private val tolerance: Tolerance,
    private val hidden: Boolean,
    private val cutFaces: Set<Face> = emptySet(),
    private val kept: Map<SeenSolid, List<ViewLine>> = emptyMap(),
) {
    private val boxes = LinkedHashMap<SeenSolid, SeenBox>()
    private val outlines = LinkedHashMap<Pair<Face, SeenSolid>, Outline>()
    private val here = bodies.map { it.first }.toSet()

    /** The bodies whose lines are made again: those not kept, and those a body that came or went overlaps. */
    private val redo: Set<SeenSolid> = ((kept.keys - here) + here.filter { it !in kept }).let { changed ->
        here.filter { body -> body !in kept || changed.any { boxOf(it) overlaps boxOf(body) } }.toSet()
    }

    /** The bodies that may cross or hide those made again. */
    private val near = bodies.filter { (body, _) -> redo.any { boxOf(it) overlaps boxOf(body) } }
    private val occluders = Occluders(near.flatMap { (body, mesh) -> mesh.faces.map { it.face to body } }, frame, tolerance)

    /** How many faces were asked whether they hide a point: the work a view costs, with [looks], [asked] and [unsettled]. */
    val tests: Long get() = occluders.tests

    /** How many points were asked whether they are hidden. */
    var looks = 0L
        private set

    /** How many pairs of pieces of lines were asked whether they cross. */
    var asked = 0L
        private set

    /** How many points of curved faces' outlines could not be carried onto the exact surface, and are the mesh's. */
    val unsettled: Int get() = outlines.values.sumOf { it.unsettled }

    /** How many bodies' lines were made again rather than kept. */
    val redone: Int get() = redo.size

    /** Each body's lines, in the order of [bodies], and the regions of the cut. */
    fun project(): ProjectedBodies {
        val candidates = near.flatMap { (body, mesh) ->
            val facesOf = mesh.faces.flatMap { face -> face.face.edges.map { it to face.face } }.groupBy({ it.first }, { it.second })
            (
                mesh.edges.mapNotNull { line -> edgeCandidate(body, line.edge, line.points, facesOf[line.edge].orEmpty().distinct()) } +
                    mesh.faces.filter { it.face.surface !is Plane }.flatMap { outlineCandidates(body, it.positions, it.triangles, it.face) }
                ).map { body to it }
        }
        val crossings = Crossings(candidates.map { it.second.seen })
        val made = candidates.withIndex().filter { it.value.first in redo }.groupBy({ it.value.first }) { (index, candidate) ->
            candidate.second.drawn(runs(candidate.second, crossings.along(index)))
        }
        asked = crossings.asked
        val lines = bodies.associate { (body, _) -> body to if (body in redo) made[body].orEmpty().flatten() else kept.getValue(body) }
        val cuts = bodies.flatMap { (body, mesh) ->
            val lines = mesh.edges.associate { it.edge to it.points }
            mesh.faces.map { it.face }.filter { it in cutFaces }.map { face ->
                face.loops.map { loop ->
                    // Each loop runs as it would laid out: a mirror image's the other way round.
                    loop.coedges.flatMap { coedge ->
                        val points = lines.getValue(coedge.edge)
                        (if (coedge.forward) points else points.asReversed()).dropLast(1)
                    }.map { seen(body.point(it)) }.let { if (body.reflects) it.asReversed() else it }
                }
            }
        }
        return ProjectedBodies(lines, cuts)
    }

    private fun seen(point: Vec3): Vec2 = frame.seen(point, Vec3.ZERO)

    /** [body]'s box in the view, from its box's corners. */
    private fun boxOf(body: SeenSolid): SeenBox = boxes.getOrPut(body) { SeenBox.of(body.bounds, frame) }

    /**
     * A line a view may draw, before it is split where it is hidden: its points at positions 0, 1 and on along it, [at]
     * any position between, [seen] its points in the view, and [drawn] what it draws of its runs.
     */
    private class Candidate(
        val count: Int,
        val at: (Double) -> Vec3,
        val seen: List<Vec2>,
        val drawn: (List<Pair<List<Vec3>, LineKind>>) -> List<ViewLine>,
    )

    /**
     * The line [edge] makes through [points], between [faces]: none for a seam, where a closed face meets itself; drawn
     * thin where two faces meet smoothly and never hidden then; as its arc where it is a circle seen square.
     */
    private fun edgeCandidate(body: SeenSolid, edge: Edge, points: List<Vec3>, faces: List<Face>): Candidate? {
        if (faces.size < 2 && faces.none { it in cutFaces }) return null
        val smooth = faces.size == 2 && faces.none { it in cutFaces } && smoothBetween(edge, faces[0], faces[1])
        val circle = (edge.curve as? Circle)?.let { body.motion?.let(it::transformed) ?: it }
            ?.takeIf { abs(abs(it.frame.z dot frame.toward) - 1.0) <= SQUARE }
        val stations = stationsOf(edge, points)
        val at = { position: Double -> body.point(edge.curve.point(between(stations, position))) }
        val seen = stations.map { seen(body.point(edge.curve.point(it))) }
        return Candidate(stations.size, at, seen) { runs ->
            runs.filter { !(smooth && it.second == LineKind.HIDDEN) }.map { (run, kind) ->
                val shown = run.map { seen(it) }
                val drawnKind = if (smooth && kind == LineKind.VISIBLE) LineKind.SMOOTH else kind
                ViewLine(shown, drawnKind, circle?.let { arcOf(it, shown, edge.isClosed && runs.size == 1) })
            }
        }
    }

    /** The parameter [position] stands for along [stations]: a station's at a whole number, and straight between them. */
    private fun between(stations: List<Double>, position: Double): Double {
        val index = floor(position).toInt().coerceIn(0, stations.lastIndex - 1)
        return stations[index] + (stations[index + 1] - stations[index]) * (position - index)
    }

    /** The arc [circle] makes through [seen], its points in the view, counterclockwise in the view. */
    private fun arcOf(circle: Circle, seen: List<Vec2>, whole: Boolean): SeenArc {
        val centre = seen(circle.frame.origin)
        fun angle(at: Vec2) = (at - centre).let { atan2(it.y, it.x) }
        val start = angle(seen.first())
        val turned = seen.zipWithNext { a, b -> wrappedTurn(angle(b) - angle(a)) }.sum()
        val sweep = if (whole) TURN * sign(turned) else turned
        return SeenArc(centre, circle.radius, min(start, start + sweep), max(start, start + sweep))
    }

    private fun smoothBetween(edge: Edge, a: Face, b: Face): Boolean {
        val at = edge.midpoint
        return (a.normalAt(at) dot b.normalAt(at)) >= 1.0 - SMOOTH
    }

    /**
     * The outline of a curved face: where the sides between two of its mesh's triangles of which one faces the reader and
     * one does not say it runs, each point, and each point between, carried onto the exact surface.
     */
    private fun outlineCandidates(body: SeenSolid, positions: List<Vec3>, triangles: MeshCorners, face: Face): List<Candidate> {
        // Seen where the solid stands: under a mirror every triangle turns round, which changes no side between two.
        val toward = body.backAlong(frame.toward)
        val facing = BooleanArray(triangles.size / CORNERS) { triangle ->
            val (a, b, c) = (0 until CORNERS).map { positions[triangles[triangle * CORNERS + it]] }
            (((b - a) cross (c - a)) dot toward) > 0.0
        }
        val sides = LinkedHashMap<Long, Int>()
        val turning = ArrayList<Pair<Int, Int>>()
        for (triangle in 0 until triangles.size / CORNERS) {
            for (corner in 0 until CORNERS) {
                val from = triangles[triangle * CORNERS + corner]
                val to = triangles[triangle * CORNERS + (corner + 1) % CORNERS]
                val key = min(from, to).toLong() shl INDEX_BITS or max(from, to).toLong()
                val other = sides.remove(key)
                if (other == null) {
                    sides[key] = triangle
                } else if (facing[other] != facing[triangle]) {
                    turning += from to to
                }
            }
        }
        if (turning.isEmpty()) return emptyList()
        val outline = outlines.getOrPut(face to body) { Outline(face, toward) }
        return chained(turning).map { chain ->
            val standing = chain.map { outline.onto(positions[it]) }
            val points = standing.map(body::point)
            val at = { position: Double ->
                val index = floor(position).toInt().coerceIn(0, points.lastIndex - 1)
                val fraction = position - index
                if (fraction == 0.0) {
                    points[index]
                } else {
                    body.point(outline.onto(standing[index] + (standing[index + 1] - standing[index]) * fraction))
                }
            }
            Candidate(points.size, at, points.map { seen(it) }) { runs ->
                runs.map { (run, kind) -> ViewLine(run.map { seen(it) }, kind) }
            }
        }
    }

    /** [sides] joined end to end into as few lines as they make. */
    private fun chained(sides: List<Pair<Int, Int>>): List<List<Int>> {
        val at = LinkedHashMap<Int, MutableList<Int>>()
        sides.forEachIndexed { index, (a, b) ->
            at.getOrPut(a) { ArrayList() } += index
            at.getOrPut(b) { ArrayList() } += index
        }
        val used = BooleanArray(sides.size)
        fun extend(chain: MutableList<Int>) {
            while (true) {
                val end = chain.last()
                val next = at[end].orEmpty().firstOrNull { !used[it] } ?: return
                used[next] = true
                chain += sides[next].let { if (it.first == end) it.second else it.first }
            }
        }
        return sides.indices.mapNotNull { start ->
            if (used[start]) return@mapNotNull null
            used[start] = true
            val (a, b) = sides[start]
            val forward = mutableListOf(a, b).also(::extend)
            val backward = mutableListOf(b, a).also(::extend)
            backward.asReversed() + forward.drop(2)
        }
    }

    /**
     * The parameters along [edge]'s curve of [points], its polyline from the mesh, from its start to its end: the
     * polyline's points lie on the curve, so the line drawn keeps them, and every point between is taken on the curve.
     */
    private fun stationsOf(edge: Edge, points: List<Vec3>): List<Double> {
        val forward = points.first().distanceTo(edge.startVertex.position) <= points.first().distanceTo(edge.endVertex.position)
        val inner = (if (forward) points else points.asReversed()).map(edge::parameterOf)
        val stations = listOf(edge.start) + inner.drop(1).dropLast(1) + edge.end
        val ordered = stations.zipWithNext().all { (a, b) -> b >= a }
        val evenly = points.indices.map { edge.start + (edge.end - edge.start) * it / points.lastIndex }
        return (if (ordered) stations else evenly).let { if (forward) it else it.asReversed() }
    }

    /**
     * [candidate] split into runs seen and runs hidden at [crossings], positions along it where other lines cross it:
     * asked once between each two, and where the answer changes, narrowed down between the two places asked. Hidden runs
     * are dropped where they are not drawn.
     */
    private fun runs(candidate: Candidate, crossings: List<Double>): List<Pair<List<Vec3>, LineKind>> {
        val asked = crossings.zipWithNext { a, b -> (a + b) / 2 }
        val seen = { position: Double -> isSeen(candidate.at(position)) }
        val answers = asked.map(seen)
        // Where the answer changes between two places asked, and what it becomes.
        val changes = asked.indices.drop(1).filter { answers[it] != answers[it - 1] }
            .map { narrowed(candidate, asked[it - 1] to asked[it], crossings[it], answers[it - 1]) to answers[it] }
        val ends = listOf(0.0 to answers.first()) + changes + ((candidate.count - 1).toDouble() to answers.last())
        return ends.zipWithNext { (from, shown), (to, _) ->
            val inner = (floor(from).toInt() + 1..to.toInt()).filter { it > from && it < to }.map { candidate.at(it.toDouble()) }
            (listOf(candidate.at(from)) + inner + candidate.at(to)) to shown
        }.filter { it.first.size >= 2 && (it.second || hidden) }
            .map { (run, shown) -> run to if (shown) LineKind.VISIBLE else LineKind.HIDDEN }
    }

    /**
     * Where along [candidate], [between] two positions, being seen stops being [was], [near] the crossing in the view that says
     * where: first asked just either side of it, then halved till the two points either side are within the
     * tolerance of each other. The crossing itself where that is within the band a face's edge is taken to be, so a
     * straight line meets a face exactly.
     */
    private fun narrowed(candidate: Candidate, between: Pair<Double, Double>, near: Double, was: Boolean): Double {
        val (from, to) = between
        val at = candidate.at
        val seen = { position: Double -> isSeen(at(position)) }
        tailrec fun halve(low: Double, high: Double, left: Int): Pair<Double, Double> {
            val middle = (low + high) * HALF
            val settled = middle == low || middle == high || at(low).distanceTo(at(high)) <= tolerance.linear
            if (left == 0 || settled) return low to high
            return if (seen(middle) == was) halve(middle, high, left - 1) else halve(low, middle, left - 1)
        }
        val reach = (to - from) * tolerance.linear * NEAR / max(at(from).distanceTo(at(to)), tolerance.linear)
        val (before, after) = max(from, near - reach) to min(to, near + reach)
        val (low, high) = when {
            seen(before) != was -> halve(from, before, MOST_HALVINGS)
            seen(after) == was -> halve(after, to, MOST_HALVINGS)
            else -> halve(before, after, MOST_HALVINGS)
        }
        val middle = (low + high) * HALF
        return if (at(near).distanceTo(at(middle)) <= tolerance.linear * EDGE_BAND) near else middle
    }

    private fun isSeen(point: Vec3): Boolean {
        looks++
        return !occluders.hides(point)
    }

    private companion object {
        const val CORNERS = 3
        const val HALF = 0.5
        const val INDEX_BITS = 32
        const val MOST_HALVINGS = 64

        /** How many tolerances either side of a crossing visibility is first asked, before halving. */
        const val NEAR = 100.0

        /** How many tolerances wide a face's edge is taken to be: a point within one of it is on the edge, not inside. */
        const val EDGE_BAND = 2.0
        const val TURN = 2 * PI

        /** How near a circle's axis is to the line of sight, as 1 - |cos|, for it to be drawn as its arc. */
        const val SQUARE = 1e-9

        /** How near two faces' normals are, as 1 - cos, for the edge between them to be smooth. */
        const val SMOOTH = 1e-6

        fun wrappedTurn(angle: Double): Double = angle - TURN * floor((angle + TURN / 2) / TURN)
    }
}
