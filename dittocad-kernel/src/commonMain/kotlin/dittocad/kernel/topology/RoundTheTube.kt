package dittocad.kernel.topology

import dittocad.kernel.boolean.RegionTracer
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.OfNumber
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.monotoneRoot
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Vec3
import dittocad.kernel.math.bounds
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.hypot

/**
 * Whether [face], a face of a torus with loops, goes all the way round the tube and so lies in no one span of the
 * torus's parameters: a loop of it runs round the tube, as the ends of a ring turned part of a turn or cut through do,
 * or it has holes alone, as a ring with a notch cut in it does. Such a face is one face, worked out of its tiles
 * ([tubeTilesOf]).
 */
internal fun goesRoundTheTube(face: Face): Boolean = tubeSpan(face) === TubeSpan.Whole

internal sealed interface TubeSpan {
    object Plain : TubeSpan
    object Whole : TubeSpan
    class Cut(val around: Double, val across: Double) : TubeSpan
}

internal fun tubeSpan(face: Face): TubeSpan {
    val torus = face.surface as? Torus ?: return TubeSpan.Plain
    if (face.loops.isEmpty() || torus.major <= torus.minor) return TubeSpan.Plain
    // Round neither way: a hole where the face lies on its right, as drawn with the face facing the way the torus does.
    val sign = if (face.forward) 1.0 else -1.0
    var jumps = false
    var holes = true
    for (loop in face.loops) {
        val drawn = Unwrapped(torus)
        for (use in loop.coedges) for (step in 0 until EDGE_STEPS) drawn.add(sampleOf(use, step))
        drawn.close()
        if (abs(drawn.lastY - drawn.firstY) > PI) return TubeSpan.Whole
        jumps = jumps || drawn.crossesSeam
        holes = holes && abs(drawn.lastX - drawn.firstX) < PI && sign * drawn.turned < 0.0
    }
    return when {
        holes -> TubeSpan.Whole
        jumps -> cutAwayFrom(face, torus)
        else -> TubeSpan.Plain
    }
}

// One clear meridian puts the opposite side outside the patch. A clear parallel meets it and is outside too.
private fun cutAwayFrom(face: Face, torus: Torus): TubeSpan {
    val rim = face.edgeTree.bounds ?: return TubeSpan.Plain
    val axis = torus.frame.z
    val origin = torus.frame.origin
    val offset = rim.center - origin
    val back = axis * (offset dot axis) - offset
    if (back.length == 0.0 || rim.reachAlong(origin, back.normalized()) >= torus.major - torus.minor) return TubeSpan.Plain
    val around = torus.parameters(origin + back).x
    return when {
        rim.reachAlong(origin, -axis) < torus.minor -> TubeSpan.Cut(around, -PI / 2)
        rim.reachAlong(origin, axis) < torus.minor -> TubeSpan.Cut(around, PI / 2)
        else -> TubeSpan.Plain
    }
}

/**
 * Points on [torus] drawn in its parameters as they are added, each step between them taken the short way round, the
 * first again at the end ([close]), and what the steps sweep round the origin as they go: as lists of them worked it,
 * number for number, with no list made (1.9 GB of the RC buggy's collision search).
 */
private class Unwrapped(private val torus: Torus) {
    var firstX = 0.0
        private set
    var firstY = 0.0
        private set
    var lastX = 0.0
        private set
    var lastY = 0.0
        private set

    var crossesSeam = false
        private set

    /** The sum of each step's ends crossed, in turn. */
    var turned = 0.0
        private set

    private var start: Vec3? = null

    fun add(point: Vec3) {
        val uv = torus.parameters(point)
        if (start == null) {
            start = point
            firstX = uv.x
            firstY = uv.y
            lastX = uv.x
            lastY = uv.y
            return
        }
        val nextX = wrapped(uv.x, lastX - PI, TWO_PI)
        val nextY = wrapped(uv.y, lastY - PI, TWO_PI)
        if (abs(uv.y - nextY) > PI) crossesSeam = true
        turned += lastX * nextY - lastY * nextX
        lastX = nextX
        lastY = nextY
    }

    fun close() {
        start?.let { add(it) }
    }
}

/**
 * The tiles of a face that goes round its torus's tube ([goesRoundTheTube]): the face parted by the plane square to the
 * axis at a height its edges stand clear of, along the two circles the plane cuts the torus in, into what lies above
 * the plane and what below. Each part lies on the torus with the tube's seam off it, below the tube for the part
 * above and above it for the part below, as a whole torus's tiles do; a part in pieces is a tile for each.
 */
internal fun tubeTilesOf(face: Face): List<Face> {
    val offset = partingOf(face)
    val parted = face.edges.associateWith { edge -> partedAt(edge, crossingsOf(edge, offset)) }
    return tubeTilesOf(face, parted::getValue)
}

/**
 * The tiles of [face], a face round its torus's tube ([goesRoundTheTube]), each of its edges in the pieces [parted]
 * gives: those its own parting plane cuts it in, and any other face's that shares the edge, so the faces still meet
 * along whole edges.
 */
internal fun tubeTilesOf(face: Face, parted: (Edge) -> List<Edge>): List<Face> {
    val torus = face.surface as Torus
    val frame = torus.frame
    val offset = partingOf(face)
    val level = offset(frame.origin) * -1.0
    val reach = torus.minor * cos(asin(level / torus.minor))
    val (outer, inner) = listOf(reach, -reach).map { Circle(frame.copy(origin = frame.origin + frame.z * level), torus.major + it) }
    val sign = if (face.forward) 1.0 else -1.0
    // Each crossing of the plane marked on the circle it lies on; a piece another face's plane parted off ends elsewhere.
    val marks = face.loops.flatMap(Loop::coedges).flatMap { use ->
        parted(use.edge).dropLast(1).filter { abs(offset(it.endVertex.position)) <= Tolerance.DEFAULT.linear }.map { piece ->
            val at = piece.endVertex
            val along = use.edge.curve.derivative(piece.end) * (if (use.forward) 1.0 else -1.0)
            val circle = if ((at.position - frame.origin).let { hypot(it dot frame.x, it dot frame.y) } > torus.major) outer else inner
            val left = (torus.normal(torus.parameters(at.position)) * sign) cross along
            circle to (at to ((circle.derivative(circle.parameter(at.position)) dot left) > 0.0))
        }
    }.groupBy({ it.first }, { it.second })
    val arcs = listOf(outer, inner).associateWith { arcsWithin(it, marks[it].orEmpty()) }
    val uses = face.loops.flatMap(Loop::coedges).flatMap { use ->
        parted(use.edge).let {
            if (use.forward) it.map { piece -> Coedge(piece, true) } else it.asReversed().map { piece -> Coedge(piece, false) }
        }
    }
    val (above, below) = uses.partition { offset(it.edge.curve.point((it.edge.start + it.edge.end) / 2)) > 0.0 }
    // Seen from outside, the outer circle run the way u rises has the part above on its left, the inner one the part below.
    val rims = { up: Boolean ->
        arcs.getValue(outer).map { Coedge(it, up == face.forward) } +
            arcs.getValue(inner).map { Coedge(it, up != face.forward) }
    }
    return listOf(above + rims(true) to -PI / 2, below + rims(false) to PI / 2).flatMap { (boundary, seam) ->
        val tile = torus.copy(seam = seam)
        RegionTracer(tile, face.forward, Tolerance.DEFAULT).trace(boundary, emptyList()).map { loops ->
            Face(tile, face.forward, loops, face.name, face.origins).also { it.isTile = true }
        }
    }
}

/** How far above the plane [face], a face round its torus's tube, is parted along a point lies. */
internal fun partingOf(face: Face): (Vec3) -> Double {
    val torus = face.surface as Torus
    val frame = torus.frame
    val heightOf = { p: Vec3 -> (p - frame.origin) dot frame.z }
    val level = levelClearOf(face.edges, heightOf, torus.minor)
    return { p -> heightOf(p) - level }
}

/** [edge] in the pieces [cuts], parameters along it in order, part it in: the edge itself where there are none. */
internal fun partedAt(edge: Edge, cuts: List<Double>): List<Edge> {
    if (cuts.isEmpty()) return listOf(edge)
    val vertices = cuts.map { Vertex(edge.curve.point(it)) }
    val ends = listOf(edge.start) + cuts + edge.end
    val corners = listOf(edge.startVertex) + vertices + edge.endVertex
    return ends.indices.drop(1).map { Edge(edge.curve, ends[it - 1], ends[it], corners[it - 1], corners[it]) }
}

/**
 * A height to part a face round a tube of [minor] radius at, of a few tried: the one [edges] stand clearest of, their
 * ends and the heights they turn back at, so the plane crosses each edge cleanly or not at all.
 */
private fun levelClearOf(edges: List<Edge>, heightOf: (Vec3) -> Double, minor: Double): Double {
    if (edges.isEmpty()) return LEVELS[0] * minor
    val clearance = DoubleArray(LEVELS.size) { Double.POSITIVE_INFINITY }
    for (edge in edges) {
        recordHeight(clearance, minor, heightOf(edge.startVertex.position))
        recordHeight(clearance, minor, heightOf(edge.endVertex.position))
        recordEdgeTurns(edge, heightOf, clearance, minor)
    }
    var best = 0
    for (k in 1 until LEVELS.size) if (clearance[k] > clearance[best]) best = k
    return LEVELS[best] * minor
}

private fun recordHeight(clearance: DoubleArray, minor: Double, height: Double) {
    for (k in LEVELS.indices) {
        val gap = abs(height - LEVELS[k] * minor)
        if (gap < clearance[k]) clearance[k] = gap
    }
}

private fun recordEdgeTurns(edge: Edge, heightOf: (Vec3) -> Double, clearance: DoubleArray, minor: Double) {
    val span = edge.end - edge.start
    var prev = heightOf(edge.curve.point(edge.start))
    var curr = heightOf(edge.curve.point(edge.start + span / EDGE_STEPS))
    for (step in 2..EDGE_STEPS) {
        val next = heightOf(edge.curve.point(edge.start + span * step / EDGE_STEPS))
        if ((curr - prev) * (next - curr) <= 0.0) recordHeight(clearance, minor, curr)
        prev = curr
        curr = next
    }
}

/** Where along [edge] [offset] changes sign, in order. */
internal fun crossingsOf(edge: Edge, offset: (Vec3) -> Double): List<Double> {
    var at: OfNumber? = null
    val span = edge.end - edge.start
    var prevT = edge.start
    var prevV = offset(edge.startVertex.position)
    var found: MutableList<Double>? = null
    for (step in 1..EDGE_STEPS) {
        val t = edge.start + span * step / EDGE_STEPS
        val v = if (step == EDGE_STEPS) offset(edge.endVertex.position) else offset(edge.curve.point(t))
        if ((prevV > 0.0) != (v > 0.0)) {
            val f = at ?: OfNumber { u -> offset(edge.curve.point(u)) }.also { at = it }
            val out = found ?: ArrayList<Double>().also { found = it }
            out.add(monotoneRoot(f, prevT, t))
        }
        prevT = t
        prevV = v
    }
    return found ?: emptyList()
}

/**
 * The arcs of [circle] within a face whose boundary crosses it at [marks], each crossing with whether the circle, run
 * the way u rises, goes into the face there: from each such crossing to the next. A circle crossed nowhere lies in the
 * face whole, since no hole of a face round a tube reaches round it.
 */
private fun arcsWithin(circle: Circle, marks: List<Pair<Vertex, Boolean>>): List<Edge> {
    if (marks.isEmpty()) return listOf(Vertex(circle.point(0.0)).let { Edge(circle, 0.0, TWO_PI, it, it) })
    val sorted = marks.sortedBy { wrapped(circle.parameter(it.first.position), 0.0, TWO_PI) }
    return sorted.indices.filter { sorted[it].second }.map { index ->
        val (from, to) = sorted[index].first to sorted[(index + 1) % sorted.size].first
        val start = wrapped(circle.parameter(from.position), 0.0, TWO_PI)
        val end = wrapped(circle.parameter(to.position), start, TWO_PI).let { if (it - start < SMALL_TURN) it + TWO_PI else it }
        Edge(circle, start, end, from, to)
    }
}

/** The point [step] of [EDGE_STEPS] along [use], the way it runs, from its start. */
private fun sampleOf(use: Coedge, step: Int): Vec3 =
    use.edge.curve.point(use.startParameter + (use.endParameter - use.startParameter) * step / EDGE_STEPS)

/** Into how many steps an edge is looked at along. */
private const val EDGE_STEPS = 64

/** The heights a face round a tube may be parted at, as shares of the tube's radius. */
private val LEVELS = doubleArrayOf(0.0, 0.17, -0.17, 0.33, -0.33, 0.5, -0.5, 0.67, -0.67)

/** An arc from a crossing round to itself, shorter than this, is the whole circle. */
private const val SMALL_TURN = 1e-12
