package dittocad.kernel.construct

import dittocad.kernel.diagnostics.Failure
import dittocad.kernel.diagnostics.FailureException
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.exact.Predicates
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.between
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/** A curve of a drawing: between two of its corners, by index, or a circle standing alone. */
sealed interface Drawn {
    data class Line(val from: Int, val to: Int) : Drawn

    /** An arc around [centre], counterclockwise from corner [from] to corner [to]. */
    data class Arc(val from: Int, val to: Int, val centre: Vec2) : Drawn

    data class Circle(val centre: Vec2, val radius: Double) : Drawn

    /** Along [curve], a B-spline in the drawing's plane, from corner [from] at its first parameter to corner [to] at its last. */
    data class Curve(val from: Int, val to: Int, val curve: BSplineCurve) : Drawn
}

/**
 * A region of a drawing: its [profile], and whether the drawing swept as a whole fills it. From outside the drawing
 * inwards, regions are [filled] and empty by turns: an outline's inside is filled, a loop's inside that is a hole through
 * it, and a loop's inside that hole is filled again.
 */
class Region(val profile: Profile, val filled: Boolean)

/**
 * The regions [curves] bound, with their corners at [corners]. Curves joined at their corners make pieces of drawing;
 * every face a piece's curves close is a region, corners where three or more curves meet included, and a curve with a
 * free end bounds nothing and is passed over. A piece inside a region is a hole in it, and the faces of that piece are
 * regions too, however many pieces lie round them: the inside of every loop can be named and swept on its own. Curves
 * may meet only at the corners they share: two that cross bound nothing one could name, and fail at their place in model
 * space, through [frame], as does a drawing with no closed loop at all.
 */
object Regions {
    fun of(corners: List<Vec2>, curves: List<Drawn>, frame: Frame, memory: RegionMemory? = null): Outcome<List<Region>> = outcomeOf {
        requireFinite(corners, curves, frame)
        checkApart(corners, curves, frame, memory)
        val circles = curves.filterIsInstance<Drawn.Circle>().map {
            ProfileLoop.Round(it.centre, it.radius).let { round -> Drawing(listOf(round), round) }
        }
        nested(drawingsOf(corners, curves.filterNot { it is Drawn.Circle }, frame, circles.isEmpty()) + circles)
    }
}

/**
 * A drawing cut where its curves cross: [corners], the drawing's own first and then one for each crossing, and
 * [curves], each a piece of one of the drawing's between its corners, [from] giving which, by its place among them.
 * [crossings] names each new corner by the two curves that cross there, by their places, in the order the corners
 * were added.
 */
class Cut(val corners: List<Vec2>, val curves: List<Drawn>, val from: List<Int>, val crossings: List<Pair<Int, Int>>)

/**
 * [curves] with their corners at [corners], cut where any two cross: each
 * crossing a corner the pieces either side share, the corner there where one is within a millionth of the drawing's
 * size, else a new one. A curve with an end on another's middle cuts that one at its end. A circle crossed once is
 * also cut across from there, so it is always two pieces or more. Curves that lie on one another, on one line or one
 * circle, are cut at each other's ends, and the pieces they then share are one piece, kept once, whichever way each
 * ran. Nothing about curves that cross or lie on one another is an error.
 */
fun Regions.cut(corners: List<Vec2>, curves: List<Drawn>, memory: RegionMemory? = null): Cut {
    val size = curves.maxOfOrNull { extent(pieceOfDrawn(it, corners)) } ?: return Cut(corners, curves, curves.indices.toList(), emptyList())
    return cutWithin(corners, curves, memory, size * SIZE_MARGIN)
}

/** [Regions.cut], within [margin] of the whole drawing's size, which a part of it cut alone is given. */
internal fun cutWithin(corners: List<Vec2>, curves: List<Drawn>, memory: RegionMemory?, margin: Double): Cut {
    val pieces = curves.map { pieceOfDrawn(it, corners) }
    if (pieces.isEmpty()) return Cut(corners, curves, curves.indices.toList(), emptyList())
    val ends = curves.map(::endsOfDrawn)
    data class Found(val i: Int, val j: Int, val at: Vec2)
    // Where two curves touch at a corner they share, as a fillet's arc its line, their double root lands within the
    // square root of the drawing's error of it: that is the corner, no crossing.
    val touching = margin / sqrt(SIZE_MARGIN)
    // Only curves whose boxes meet can: a drawing of many shapes apart looks at each with its neighbours alone.
    val pairs = meetingPairs(pieces.map(::boxOf), margin)
    // Curves on one line or circle meet along a stretch, not at points: each is cut where the other ends on it.
    val laid = pairs.filter { (i, j) -> onOneCarrier(pieces[i], pieces[j], margin) }.toSet()
    val found = pairs.filterNot { it in laid }.flatMap { (i, j) ->
        RegionWork.pairs++
        val shared = (ends[i] intersect ends[j]).map { corners[it] }
        memory.keptMeetings(pieces[i], pieces[j], margin)
            .filter { it.x.isFinite() && it.y.isFinite() && shared.none { corner -> corner.distanceTo(it) <= touching } }
            .map { Found(i, j, it) }
    } + laid.flatMap { (i, j) ->
        RegionWork.pairs++
        ends[j].filter { within(pieces[i], corners[it], margin) }.map { Found(i, j, corners[it]) } +
            ends[i].filter { within(pieces[j], corners[it], margin) }.map { Found(i, j, corners[it]) }
    }
    // Each meeting is a corner: one there already, or a new one, and the curves it lies inside are cut there.
    val index = CornerIndex(corners, margin)
    val cuts = Array(curves.size) { LinkedHashSet<Int>() }
    val crossings = ArrayList<Pair<Int, Int>>()
    for (meeting in found) {
        val there = index.find(meeting.at)
        val at = if (there >= 0) {
            there
        } else {
            crossings += meeting.i to meeting.j
            index.add(meeting.at)
        }
        if (at !in ends[meeting.i]) cuts[meeting.i] += at
        if (at !in ends[meeting.j]) cuts[meeting.j] += at
    }
    // A circle crossed once is cut across from there too, at a corner of its own.
    curves.forEachIndexed { k, curve ->
        if (curve is Drawn.Circle && cuts[k].size == 1) {
            val at = curve.centre + (curve.centre - index.places[cuts[k].single()])
            cuts[k] += index.add(at)
        }
    }
    val split = once(curves.mapIndexed { k, curve -> splitAt(curve, cuts[k], index.places).map { it to k } }.flatten(), margin)
    return Cut(index.places, split.map { it.first }, split.map { it.second }, crossings)
}

/**
 * [pieces] with each piece that another before it already is left out: a line between the same two corners either way,
 * an arc between the same corners round the same centre, a circle round the same centre at the same radius, the
 * centres and radii within [margin]. Only pieces between the same corners are compared.
 */
private fun once(pieces: List<Pair<Drawn, Int>>, margin: Double): List<Pair<Drawn, Int>> {
    val kept = LinkedHashMap<Any, ArrayList<Drawn>>()
    return pieces.filter { (piece, _) ->
        val alike = kept.getOrPut(onceKey(piece)) { ArrayList() }
        alike.none { samePiece(it, piece, margin) }.also { if (it) alike += piece }
    }
}

private data class LineBetween(val low: Int, val high: Int)

private data class ArcBetween(val from: Int, val to: Int)

private fun onceKey(piece: Drawn): Any = when (piece) {
    is Drawn.Line -> LineBetween(minOf(piece.from, piece.to), maxOf(piece.from, piece.to))
    is Drawn.Arc -> ArcBetween(piece.from, piece.to)
    is Drawn.Circle -> Drawn.Circle::class
    is Drawn.Curve -> piece
}

private fun samePiece(a: Drawn, b: Drawn, margin: Double): Boolean = when {
    a is Drawn.Line && b is Drawn.Line -> true
    a is Drawn.Arc && b is Drawn.Arc -> a.centre.distanceTo(b.centre) <= margin
    a is Drawn.Circle && b is Drawn.Circle -> a.centre.distanceTo(b.centre) <= margin && abs(a.radius - b.radius) <= margin
    else -> false
}

/** Whether [a] and [b] lie on one line, or on one circle, within [margin]: they then meet along a stretch, if at all. */
private fun onOneCarrier(a: Piece, b: Piece, margin: Double): Boolean = when {
    a is Piece.Straight && b is Piece.Straight -> offLine(a, b.from) <= margin && offLine(a, b.to) <= margin &&
        offLine(b, a.from) <= margin && offLine(b, a.to) <= margin
    a is Piece.Turn && b is Piece.Turn -> a.centre.distanceTo(b.centre) <= margin && abs(a.radius - b.radius) <= margin
    else -> false
}

/** How far [point] lies from the line [span] is on; unbounded where the span has no length. */
private fun offLine(span: Piece.Straight, point: Vec2): Double {
    val way = span.to - span.from
    val length = sqrt(way dot way)
    return if (length == 0.0) Double.POSITIVE_INFINITY else abs(way cross (point - span.from)) / length
}

/** Whether [point], on the line or circle of [piece], lies on the piece itself and more than [margin] from its ends. */
private fun within(piece: Piece, point: Vec2, margin: Double): Boolean = when (piece) {
    is Piece.Straight -> {
        val way = piece.to - piece.from
        val along = ((point - piece.from) dot way) / (way dot way)
        along > 0.0 && along < 1.0 && point.distanceTo(piece.from) > margin && point.distanceTo(piece.to) > margin
    }
    is Piece.Turn -> piece.full || (piece.reaches(point) && point.distanceTo(piece.from) > margin && point.distanceTo(piece.to) > margin)
    is Piece.Bend -> false
}

/**
 * Corners of a drawing indexed in cells twice [margin] wide so finding the first corner within [margin] of a crossing
 * checks only the nine cells around it, matching a linear search to the exact index.
 */
private class CornerIndex(initial: List<Vec2>, private val margin: Double) {
    val places = ArrayList(initial)
    private val origin = initial.firstOrNull() ?: Vec2(0.0, 0.0)
    private val cellSize = margin * 2.0
    private val maxCoord = Long.MAX_VALUE.toDouble() / 2.0
    private val cells = LinkedHashMap<Pair<Long, Long>, ArrayList<Int>>()
    private val overflow = ArrayList<Int>()

    init {
        initial.indices.forEach { file(it, initial[it]) }
    }

    fun find(at: Vec2): Int {
        var best = bestIn(overflow, at, -1)
        val center = cellOf(at) ?: return bestIn(places.indices, at, best)
        for (dx in -1..1) {
            for (dy in -1..1) {
                val bucket = cells[(center.first + dx) to (center.second + dy)] ?: continue
                best = bestIn(bucket, at, best)
            }
        }
        return best
    }

    fun add(at: Vec2): Int {
        val index = places.size
        places += at
        file(index, at)
        return index
    }

    private fun bestIn(indices: Iterable<Int>, at: Vec2, current: Int): Int {
        var best = current
        for (idx in indices) {
            RegionWork.cornerChecks++
            if ((best < 0 || idx < best) && places[idx].distanceTo(at) <= margin) best = idx
        }
        return best
    }

    private fun file(index: Int, at: Vec2) {
        val key = cellOf(at)
        if (key == null) overflow += index else cells.getOrPut(key) { ArrayList() } += index
    }

    private fun cellOf(at: Vec2): Pair<Long, Long>? {
        if (cellSize <= 0.0) return null
        val gx = (at.x - origin.x) / cellSize
        val gy = (at.y - origin.y) / cellSize
        if (!inRange(gx) || !inRange(gy)) return null
        return floor(gx).toLong() to floor(gy).toLong()
    }

    private fun inRange(value: Double): Boolean = value.isFinite() && abs(value) < maxCoord
}

internal fun pieceOfDrawn(curve: Drawn, corners: List<Vec2>): Piece = when (curve) {
    is Drawn.Line -> Piece.Straight(corners[curve.from], corners[curve.to])
    is Drawn.Arc -> Piece.Turn(corners[curve.from], corners[curve.to], curve.centre, counterclockwise = true, full = curve.from == curve.to)
    is Drawn.Circle -> (curve.centre + Vec2(curve.radius, 0.0)).let {
        Piece.Turn(it, it, curve.centre, counterclockwise = true, full = true)
    }
    is Drawn.Curve -> Piece.Bend(corners[curve.from], corners[curve.to], curve.curve)
}

internal fun endsOfDrawn(curve: Drawn): Set<Int> = when (curve) {
    is Drawn.Line -> setOf(curve.from, curve.to)
    is Drawn.Arc -> setOf(curve.from, curve.to)
    is Drawn.Circle -> emptySet()
    is Drawn.Curve -> setOf(curve.from, curve.to)
}

/** Every place [a] and [b] meet, ends included: straight spans' crossing, a span's end on the other, and any turn's meetings. */
private fun meetingsOf(a: Piece, b: Piece, margin: Double): List<Vec2> = when {
    a is Piece.Straight && b is Piece.Straight -> {
        val direction = a.to - a.from
        val other = b.to - b.from
        val across = direction cross other
        if (across == 0.0) {
            emptyList()
        } else {
            val t = ((b.from - a.from) cross other) / across
            val u = ((b.from - a.from) cross direction) / across
            val tolerance = margin / maxOf(sqrt(direction dot direction), sqrt(other dot other), margin)
            listOfNotNull(
                (a.from + direction * t).takeIf {
                    t >= -tolerance && t <= 1 + tolerance && u >= -tolerance && u <= 1 + tolerance
                },
            )
        }
    }
    else -> candidates(a, b).filter { near(a, it, margin) && near(b, it, margin) }
}

/** [curve] cut at [cuts], corners among [places] inside it: a line in order along it, an arc or a circle round from its start. */
private fun splitAt(curve: Drawn, cuts: Set<Int>, places: List<Vec2>): List<Drawn> {
    if (cuts.isEmpty()) return listOf(curve)
    return when (curve) {
        is Drawn.Line -> {
            val way = places[curve.to] - places[curve.from]
            val along = cuts.sortedBy { (places[it] - places[curve.from]) dot way }
            (listOf(curve.from) + along + curve.to).zipWithNext { p, q -> Drawn.Line(p, q) }
        }
        is Drawn.Arc -> {
            val round = cuts.sortedBy { turnFrom(places[curve.from], places[it], curve.centre) }
            (listOf(curve.from) + round + curve.to).zipWithNext { p, q -> Drawn.Arc(p, q, curve.centre) }
        }
        is Drawn.Circle -> {
            val first = cuts.first()
            val round = cuts.sortedBy { turnFrom(places[first], places[it], curve.centre) }
            (round + round.first()).zipWithNext { p, q -> Drawn.Arc(p, q, curve.centre) }
        }
        is Drawn.Curve -> {
            val at = cuts.associateWith { curve.curve.parameter(flat(places[it])) }
            val along = cuts.sortedBy(at::getValue)
            val ends = listOf(curve.from) + along + curve.to
            val parameters = listOf(curve.curve.from) + along.map(at::getValue) + curve.curve.to
            parameters.zipWithNext().mapIndexed { k, (s, t) ->
                Drawn.Curve(ends[k], ends[k + 1], between(curve.curve, s, t, places[ends[k]], places[ends[k + 1]]))
            }
        }
    }
}

/**
 * [curve] from [s] to [t], its ends put exactly at [start] and [end], where the cuts of a drawing are: a rational
 * curve's piece weighed as it is.
 */
private fun between(curve: BSplineCurve, s: Double, t: Double, start: Vec2, end: Vec2): BSplineCurve {
    val piece = curve.between(s, t)
    val points = piece.points.toMutableList().apply {
        this[0] = flat(start)
        this[lastIndex] = flat(end)
    }
    return BSplineCurve(piece.degree, piece.knots, points, piece.weights)
}

private fun flat(at: Vec2) = Vec3(at.x, at.y, 0.0)

/** How far round counterclockwise from [start] [point] is, about [centre], from none up to a whole turn. */
private fun turnFrom(start: Vec2, point: Vec2, centre: Vec2): Double {
    val turn = atan2(point.y - centre.y, point.x - centre.x) - atan2(start.y - centre.y, start.x - centre.x)
    return (turn + 2 * PI) % (2 * PI)
}

/** A piece of drawing: the faces its curves close, each counterclockwise, and the outline round them all. */
internal class Drawing(val faces: List<ProfileLoop>, val outline: ProfileLoop)

/**
 * A part of a drawing's pieces: its [drawings] and its [circles], less every face a curve that still meets another
 * goes round; each such place, and each loop round no area, among its [problems]; and whether it closes nothing at all.
 */
internal class GroupFound(val problems: List<Failure>, val drawings: Outcome<List<Drawing>>, val circles: List<Drawing>, val open: Boolean)

/**
 * The loops of a part of a drawing, [cut] where its curves cross: whether its pieces still meet asked within [size].
 * Two pieces that still meet bound nothing one could name: the faces either goes round are left out, and every other
 * face is found as it is.
 */
internal fun loopsOf(cut: Cut, frame: Frame, memory: RegionMemory?, size: Double): GroupFound {
    val left = meetingsLeft(cut.corners, cut.curves, memory, size).toList()
    val stuck = left.flatMapTo(LinkedHashSet()) { listOf(it.first, it.second) }
    val circles = cut.curves.withIndex().filter { (k, curve) -> curve is Drawn.Circle && k !in stuck }.map { (_, curve) ->
        curve as Drawn.Circle
        ProfileLoop.Round(curve.centre, curve.radius).let { round -> Drawing(listOf(round), round) }
    }
    val drawn = cut.curves.indices.filterNot { cut.curves[it] is Drawn.Circle }
    val walked = outcomeOf {
        walk(cut.corners, drawn.map(cut.curves::get), drawn.indices.filterTo(LinkedHashSet()) { drawn[it] in stuck })
    }
    val problems = left.map { crossed(frame, it.third) } + when (walked) {
        is Outcome.Done -> walked.value.flat.map { enclosesNothing(frame, it) }
        is Outcome.Failed -> listOf(walked.failure)
    }
    val drawings = when (walked) {
        is Outcome.Done -> Outcome.Done(walked.value.drawings)
        is Outcome.Failed -> walked
    }
    return GroupFound(problems, drawings, circles, (drawings as? Outcome.Done)?.value?.isEmpty() == true && circles.isEmpty())
}

private fun lifted(frame: Frame, at: Vec2): Vec3 = frame.toWorld(Vec3(at.x, at.y, 0.0))

internal fun requireFinite(corners: List<Vec2>, curves: List<Drawn>, frame: Frame) {
    val centres = curves.flatMap {
        when (it) {
            is Drawn.Line -> emptyList()
            is Drawn.Arc -> listOf(it.centre)
            is Drawn.Circle -> listOf(it.centre)
            is Drawn.Curve -> it.curve.points.map { point -> Vec2(point.x, point.y) }
        }
    }
    val radii = curves.filterIsInstance<Drawn.Circle>().map { it.radius }
    if ((corners + centres).all(Vec2::isFinite) && radii.all(Double::isFinite)) return
    fail(
        FailureKind.INVALID_INPUT,
        "a position or size of the drawing is not a finite number",
        at = listOf(frame.origin),
        remedy = "check the sizes it is drawn with: a square root of a negative size, or one too large to hold, has no value",
    )
}

/** One way along a corner-to-corner curve: the curve, and whether it runs from its first corner to its second. */
private data class Way(val curve: Int, val forward: Boolean)

/**
 * The pieces of drawing [curves] make: curves with a free end are taken away, again and again, and what is left is
 * walked face by face, turning at each corner onto the next curve clockwise from the one arrived along. Walked so, each
 * face is gone round counterclockwise and the outline of each piece clockwise. With no curve left and [alone] (no circle
 * either), the drawing is open, which fails at a free end.
 */
private fun drawingsOf(corners: List<Vec2>, curves: List<Drawn>, frame: Frame, alone: Boolean): List<Drawing> {
    val walked = walk(corners, curves, emptySet())
    walked.flat.firstOrNull()?.let { throw FailureException(enclosesNothing(frame, it)) }
    if (walked.drawings.isEmpty() && curves.isNotEmpty() && alone) {
        fail(
            FailureKind.OPEN_BOUNDARY,
            "the drawing is open",
            at = listOf(lifted(frame, corners[freeEnd(curveEnds(curves))])),
            remedy = "close a loop of its curves",
        )
    }
    return walked.drawings
}

/** The pieces of drawing a walk finds, and the start of each loop it went round that encloses no area, in its order. */
private class Walk(val drawings: List<Drawing>, val flat: List<Vec2>)

private fun enclosesNothing(frame: Frame, at: Vec2) =
    Failure(FailureKind.INVALID_INPUT, "a loop encloses no area", at = listOf(lifted(frame, at)), remedy = "spread its corners apart")

private fun crossed(frame: Frame, at: Vec2) = Failure(
    FailureKind.INVALID_INPUT,
    "two curves of the drawing cross",
    at = listOf(lifted(frame, at)),
    remedy = "move them apart, or end them at a shared corner",
)

private fun curveEnds(curves: List<Drawn>): List<Pair<Int, Int>> = curves.map { curve ->
    when (curve) {
        is Drawn.Line -> curve.from to curve.to
        is Drawn.Arc -> curve.from to curve.to
        is Drawn.Curve -> curve.from to curve.to
        is Drawn.Circle -> error("circles stand alone")
    }
}

/**
 * [drawingsOf]'s walk of [curves], leaving out each face one of the curves [stuck] lists goes round, and each loop round
 * no area.
 */
private fun walk(corners: List<Vec2>, curves: List<Drawn>, stuck: Set<Int>): Walk {
    val ends = curveEnds(curves)
    val kept = closedCurves(ends)
    if (kept.isEmpty()) return Walk(emptyList(), emptyList())
    val ways = kept.flatMap { listOf(Way(it, true), Way(it, false)) }
    fun from(way: Way) = if (way.forward) ends[way.curve].first else ends[way.curve].second
    fun to(way: Way) = if (way.forward) ends[way.curve].second else ends[way.curve].first
    val around = ways.groupBy(::from).mapValues { (corner, leaving) -> leaving.sortedBy { departure(it, curves, corners, corner) } }
    val position = LinkedHashMap<Way, Int>(ways.size)
    around.values.forEach { leaving -> leaving.forEachIndexed { idx, way -> position[way] = idx } }

    // Arrived at a corner along a way, the walk leaves on the way next clockwise from the one back.
    fun next(way: Way): Way {
        val leaving = around.getValue(to(way))
        val back = position.getValue(Way(way.curve, !way.forward))
        return leaving[(back - 1 + leaving.size) % leaving.size]
    }
    // Each way walked once, round the first cycle it lies on.
    val used = LinkedHashSet<Way>()
    val cycles = ways.mapNotNull { first ->
        first.takeIf { it !in used }?.let {
            generateSequence(first) { way -> next(way).takeIf { it != first } }.take(ways.size).toList().also(used::addAll)
        }
    }
    val paths = cycles.map { cycle ->
        ProfileLoop.Path(corners[from(cycle.first())], cycle.map { pieceOf(curves[it.curve], it.forward, corners) }) to cycle
    }
    val flat = paths.filter { it.first.signedArea() == 0.0 }.map { it.first.start }
    // A piece is the outline and the faces it reaches through the curves they share.
    return Walk(drawingsFrom(paths, curves.size, stuck), flat)
}

/** Curves in [ends] left after peeling every curve with a free end, in index order. */
private fun closedCurves(ends: List<Pair<Int, Int>>): List<Int> = CurvePeel(ends).kept()

private class CurvePeel(private val ends: List<Pair<Int, Int>>) {
    private val incident = LinkedHashMap<Int, ArrayList<Int>>()
    private val degree = LinkedHashMap<Int, Int>()
    private val alive = BooleanArray(ends.size) { true }
    private val queue = ArrayDeque<Int>()

    fun kept(): List<Int> {
        ends.forEachIndexed { i, (a, b) ->
            incident.getOrPut(a) { ArrayList() } += i
            degree[a] = (degree[a] ?: 0) + 1
            if (b != a) incident.getOrPut(b) { ArrayList() } += i
            degree[b] = (degree[b] ?: 0) + 1
        }
        degree.forEach { (corner, count) -> if (count < 2) queue.addLast(corner) }
        while (queue.isNotEmpty()) peel(queue.removeFirst())
        return ends.indices.filter { alive[it] }
    }

    private fun peel(corner: Int) {
        for (curve in incident[corner].orEmpty()) {
            if (!alive[curve]) continue
            alive[curve] = false
            RegionWork.peelSteps++
            val (a, b) = ends[curve]
            drop(a)
            drop(b)
        }
    }

    private fun drop(corner: Int) {
        val next = degree.getValue(corner) - 1
        degree[corner] = next
        if (next == 1) queue.addLast(corner)
    }
}

/**
 * The drawings [paths] make, of [count] curves: each outline, gone round clockwise, with the faces it reaches through
 * the curves they share. The curves each face goes round are one piece, and faces that share a curve are of one piece.
 */
private fun drawingsFrom(paths: List<Pair<ProfileLoop.Path, List<Way>>>, count: Int, stuck: Set<Int>): List<Drawing> {
    val faces = paths.filter { it.first.signedArea() > 0.0 }
    val named = faces.indices.filter { face -> faces[face].second.none { it.curve in stuck } }.toSet()
    val piece = IntArray(count) { it }
    fun root(of: Int): Int = if (piece[of] == of) of else root(piece[of]).also { piece[of] = it }
    faces.forEach { (_, face) -> face.zipWithNext { a, b -> piece[root(b.curve)] = root(a.curve) } }
    val facesOf = faces.indices.groupBy { root(faces[it].second.first().curve) }
    return paths.filter { it.first.signedArea() < 0.0 }.map { (outline, cycle) ->
        val reached = cycle.map { root(it.curve) }.toSet().flatMap { facesOf[it].orEmpty() }.sorted()
        Drawing(reached.filter { it in named }.map { faces[it].first }, outline.reversed())
    }
}

/** The first corner, in the curves' order, that only one curve reaches. */
private fun freeEnd(ends: List<Pair<Int, Int>>): Int {
    val degree = ends.flatMap { listOf(it.first, it.second) }.groupingBy { it }.eachCount()
    return ends.flatMap { listOf(it.first, it.second) }.first { degree.getValue(it) == 1 }
}

/** The angle [way] leaves [corner] at: along a line, or along an arc's tangent there, the way it turns. */
private fun departure(way: Way, curves: List<Drawn>, corners: List<Vec2>, corner: Int): Double {
    val at = corners[corner]
    val direction = when (val curve = curves[way.curve]) {
        is Drawn.Line -> corners[if (way.forward) curve.to else curve.from] - at
        is Drawn.Arc -> (at - curve.centre).let { radial -> if (way.forward) Vec2(-radial.y, radial.x) else Vec2(radial.y, -radial.x) }
        is Drawn.Curve -> if (way.forward) {
            curve.curve.derivative(curve.curve.from).let { Vec2(it.x, it.y) }
        } else {
            curve.curve.derivative(curve.curve.to).let { Vec2(-it.x, -it.y) }
        }
        is Drawn.Circle -> error("circles stand alone")
    }
    return atan2(direction.y, direction.x)
}

private fun pieceOf(curve: Drawn, forward: Boolean, corners: List<Vec2>): Segment = when (curve) {
    is Drawn.Line -> Segment.LineTo(corners[if (forward) curve.to else curve.from])
    is Drawn.Arc -> Segment.ArcTo(corners[if (forward) curve.to else curve.from], curve.centre, counterclockwise = forward)
    is Drawn.Curve -> Segment.CurveTo(corners[if (forward) curve.to else curve.from], if (forward) curve.curve else curve.curve.reversed())
    is Drawn.Circle -> error("circles stand alone")
}

/** A piece of a loop on its own: a straight span, or a turn around a centre from one point to another. */
internal sealed interface Piece {
    data class Straight(val from: Vec2, val to: Vec2) : Piece

    data class Turn(val from: Vec2, val to: Vec2, val centre: Vec2, val counterclockwise: Boolean, val full: Boolean) : Piece {
        val radius: Double get() = from.distanceTo(centre)

        /** Whether [point], on this turn's circle, lies on the turn itself, its ends included. */
        fun reaches(point: Vec2): Boolean {
            if (full) return true
            val side = Predicates.orient2d(from, to, point)
            val turnsLeft = Predicates.orient2d(from, to, midpoint()) > 0
            return point == from || point == to || (side != 0 && (side > 0) == turnsLeft)
        }

        /** The turn's middle, on the side of the chord it bulges to. */
        fun midpoint(): Vec2 {
            val sweep = Segment.ArcTo(to, centre, counterclockwise).sweep(from)
            val middle = atan2(from.y - centre.y, from.x - centre.x) + sweep / 2
            return centre + Vec2(cos(middle), sin(middle)) * radius
        }
    }

    /** Along [curve] from [from] to [to], and the chords that follow it within a hair, to find where it meets others. */
    class Bend(val from: Vec2, val to: Vec2, val curve: BSplineCurve) : Piece {
        val chords: List<Vec2> = curve.knots.distinct().zipWithNext().flatMap { (a, b) ->
            (0 until CHORDS_PER_SPAN).map { k -> curve.point(a + (b - a) * k / CHORDS_PER_SPAN).let { Vec2(it.x, it.y) } }
        } + to

        /** The point of the curve nearest [point]. */
        fun nearest(point: Vec2): Vec2 = curve.point(curve.parameter(flat(point))).let { Vec2(it.x, it.y) }
    }
}

private fun piecesOf(loop: ProfileLoop): List<Piece> = when (loop) {
    is ProfileLoop.Round -> {
        val point = loop.centre + Vec2(loop.radius, 0.0)
        listOf(Piece.Turn(point, point, loop.centre, counterclockwise = true, full = true))
    }
    is ProfileLoop.Path -> loop.pieces.map { (from, segment) ->
        when (segment) {
            is Segment.LineTo -> Piece.Straight(from, segment.end)
            is Segment.ArcTo -> Piece.Turn(from, segment.end, segment.centre, segment.counterclockwise, full = from == segment.end)
            is Segment.CurveTo -> Piece.Bend(from, segment.end, segment.curve)
        }
    }
}

/**
 * Fails where two curves meet anywhere but at a corner they share. Straight spans are decided exactly; where a turn
 * takes part, the meeting points are found in floating point and kept when they lie within a millionth of the
 * drawing's size of both curves, until exact numbers decide them (plan §2).
 */
private fun checkApart(corners: List<Vec2>, curves: List<Drawn>, frame: Frame, memory: RegionMemory?) {
    meetingsLeft(corners, curves, memory, null).firstOrNull()?.let { throw FailureException(crossed(frame, it.third)) }
}

/** Each pair of [curves], by their places, that meet anywhere but at a corner they share, and one place they meet, in order. */
private fun meetingsLeft(
    corners: List<Vec2>,
    curves: List<Drawn>,
    memory: RegionMemory?,
    within: Double?,
): Sequence<Triple<Int, Int, Vec2>> {
    val pieces = curves.map { pieceOfDrawn(it, corners) }
    val ends = curves.map(::endsOfDrawn)
    val size = within ?: pieces.maxOfOrNull(::extent) ?: return emptySequence()
    return meetingPairs(pieces.map(::boxOf), size * SIZE_MARGIN).asSequence().mapNotNull { (i, j) ->
        RegionWork.pairs++
        memory.keptMeeting(pieces[i], pieces[j], ends[i].any(ends[j]::contains), size * SIZE_MARGIN)?.let { Triple(i, j, it) }
    }
}

/** The pairs of curves looked at for where they cross, and corner/peel steps: work, counted and never timed. */
internal object RegionWork {
    var pairs = 0L
    var cornerChecks = 0L
    var peelSteps = 0L
}

/**
 * Where the pairs of a drawing's pieces that are not both straight meet, kept from one finding of a sketch's regions to
 * the next: a drag step moves a few shapes, and every other such pair is as it was, so its meeting is taken, not found
 * again. It holds the pairs the last finding asked for and those of the one under way, no more; one sketch's, found on
 * one thread at a time.
 */
class RegionMemory {
    private var last = LinkedHashMap<Any, List<Vec2>>()
    private var next = LinkedHashMap<Any, List<Vec2>>()

    /** How many meetings of curved pieces were found rather than kept, over its life: work, counted and never timed. */
    var found = 0L
        private set

    /** Starts the next finding of the sketch's regions: what the last one asked for and this one does not is forgotten. */
    fun begin() {
        last = next
        next = LinkedHashMap()
        cuts.begin()
        loops.begin()
    }

    // Each part last cut, by the first of its curves: found again without building its key while all it holds is as it was.
    internal var seen = LinkedHashMap<Int, SeenPart>()

    // Each part of a drawing apart from the rest, cut, by all it was cut from; and its loops, by its cut and the size
    // they were looked for within.
    internal val cuts = Kept<GroupKey, GroupCutFound>()
    internal val loops = Kept<GroupLoopsKey, GroupFound>()

    /** How many parts of drawings apart from the rest were cut or looked round rather than kept, over its life: work, counted. */
    val groupsFound: Long get() = cuts.found + loops.found

    /** How many parts of drawings apart from the rest had what they are cut from written out again, over its life: work, counted. */
    var groupsKeyed = 0L
        internal set

    /** What one finding of a drawing's regions asked for, kept for the next: what the next does not ask for is forgotten. */
    internal class Kept<K : Any, V : Any> {
        private var last = LinkedHashMap<K, V>()
        private var next = LinkedHashMap<K, V>()

        var found = 0L
            private set

        fun begin() {
            last = next
            next = LinkedHashMap()
        }

        fun of(key: K, find: () -> V): V = next.getOrPut(key) { last[key] ?: find().also { found++ } }

        /** Keeps [value], found for [key] without asking, for the next finding. */
        fun keep(key: K, value: V) {
            next[key] = value
        }
    }

    internal fun of(key: Any, find: () -> List<Vec2>): List<Vec2> = next.getOrPut(key) { last[key] ?: find().also { found++ } }
}

private data class MeetingsOf(val a: Piece, val b: Piece, val margin: Double)

private data class MeetingOf(val a: Piece, val b: Piece, val adjacent: Boolean, val margin: Double)

/** Where [a] and [b] meet, as [meetingsOf] finds it, kept in this memory where either turns or bends. */
private fun RegionMemory?.keptMeetings(a: Piece, b: Piece, margin: Double): List<Vec2> =
    if (this == null || (a is Piece.Straight && b is Piece.Straight)) {
        meetingsOf(a, b, margin)
    } else {
        of(MeetingsOf(a, b, margin)) { meetingsOf(a, b, margin) }
    }

/** Where [a] and [b] meet other than at a shared corner, as [meeting] finds it, kept in this memory where either turns or bends. */
private fun RegionMemory?.keptMeeting(a: Piece, b: Piece, adjacent: Boolean, margin: Double): Vec2? =
    if (this == null || (a is Piece.Straight && b is Piece.Straight)) {
        meeting(a, b, adjacent, margin)
    } else {
        of(MeetingOf(a, b, adjacent, margin)) { listOfNotNull(meeting(a, b, adjacent, margin)) }.firstOrNull()
    }

/** The box round a piece, from its lowest corner to its highest. */
internal class PieceBox(val low: Vec2, val high: Vec2) {
    fun holds(at: Vec2) = at.x in low.x..high.x && at.y in low.y..high.y

    fun meets(other: PieceBox, margin: Double) = low.x <= other.high.x + margin && other.low.x <= high.x + margin &&
        low.y <= other.high.y + margin && other.low.y <= high.y + margin
}

/**
 * The pairs of [boxes], by index, the lower first, that meet within [margin], in order where [ordered]: swept along x,
 * so each box is tried only against those that reach as far along as it starts, never against every other.
 */
internal fun meetingPairs(boxes: List<PieceBox>, margin: Double, ordered: Boolean = true): List<Pair<Int, Int>> {
    val byStart = boxes.indices.sortedBy { boxes[it].low.x }
    val pairs = ArrayList<Pair<Int, Int>>()
    byStart.forEachIndexed { at, i ->
        for (k in at + 1 until byStart.size) {
            val j = byStart[k]
            if (boxes[j].low.x > boxes[i].high.x + margin) break
            if (boxes[i].meets(boxes[j], margin)) pairs += minOf(i, j) to maxOf(i, j)
        }
    }
    return if (ordered) pairs.sortedWith(compareBy({ it.first }, { it.second })) else pairs
}

private fun boxOfLoop(loop: ProfileLoop): PieceBox = when (loop) {
    is ProfileLoop.Round -> PieceBox(loop.centre - Vec2(loop.radius, loop.radius), loop.centre + Vec2(loop.radius, loop.radius))
    is ProfileLoop.Path -> piecesOf(loop).map(::boxOf).let { boxes ->
        PieceBox(Vec2(boxes.minOf { it.low.x }, boxes.minOf { it.low.y }), Vec2(boxes.maxOf { it.high.x }, boxes.maxOf { it.high.y }))
    }
}

internal fun boxOf(piece: Piece): PieceBox = when (piece) {
    is Piece.Straight -> PieceBox(
        Vec2(minOf(piece.from.x, piece.to.x), minOf(piece.from.y, piece.to.y)),
        Vec2(maxOf(piece.from.x, piece.to.x), maxOf(piece.from.y, piece.to.y)),
    )
    // The whole circle round a turn: a box no smaller than its arc, and as cheap.
    is Piece.Turn -> PieceBox(piece.centre - Vec2(piece.radius, piece.radius), piece.centre + Vec2(piece.radius, piece.radius))
    is Piece.Bend -> (piece.curve.points.map { Vec2(it.x, it.y) } + listOf(piece.from, piece.to)).let { at ->
        PieceBox(Vec2(at.minOf { it.x }, at.minOf { it.y }), Vec2(at.maxOf { it.x }, at.maxOf { it.y }))
    }
}

internal fun extent(piece: Piece): Double = when (piece) {
    is Piece.Straight -> maxOf(abs(piece.from.x), abs(piece.from.y), abs(piece.to.x), abs(piece.to.y), 1.0)
    is Piece.Turn -> maxOf(abs(piece.centre.x), abs(piece.centre.y), 1.0) + piece.radius
    is Piece.Bend -> piece.curve.points.maxOf { maxOf(abs(it.x), abs(it.y)) }.coerceAtLeast(1.0)
}

/** Where [a] and [b] meet other than at a corner [adjacent] pieces share, or null where they do not. */
private fun meeting(a: Piece, b: Piece, adjacent: Boolean, margin: Double): Vec2? {
    // Where a curve touches another at the corner they share, as a fillet's arc touches its lines, the two meetings
    // there are one double root, which a solved drawing's last digits split apart by up to the square root of their
    // error: within that of the shared corner, a meeting is the corner.
    val touching = margin / sqrt(SIZE_MARGIN)
    return when {
        onOneCarrier(a, b, margin) -> alongside(a, b, margin)
        a is Piece.Straight && b is Piece.Straight -> crossing(a, b, adjacent)
        else -> candidates(a, b).firstOrNull { point ->
            val shared =
                adjacent &&
                    listOf(start(a), end(a)).any { corner ->
                        listOf(start(b), end(b)).any {
                            it.distanceTo(corner) <= margin &&
                                it.distanceTo(point) <= touching
                        }
                    }
            !shared && near(a, point, margin) && near(b, point, margin)
        }
    }
}

/**
 * Where [a] and [b], on one line or circle, lie on one another by more than the corners they end at: an end of either
 * inside the other, or the middle of the two where they are one circle whole or the same piece.
 */
private fun alongside(a: Piece, b: Piece, margin: Double): Vec2? {
    val inside = listOf(start(b), end(b)).firstOrNull { within(a, it, margin) }
        ?: listOf(start(a), end(a)).firstOrNull { within(b, it, margin) }
    return inside ?: when {
        a is Piece.Turn && b is Piece.Turn && a.full && b.full -> start(a)
        a is Piece.Turn && b is Piece.Turn -> a.midpoint().takeIf { it.distanceTo(b.midpoint()) <= margin || within(b, it, margin) }
        a is Piece.Straight && b is Piece.Straight -> ((a.from + a.to) * (1 / 2.0)).takeIf { within(b, it, margin) }
        else -> null
    }
}

private fun start(piece: Piece): Vec2 = when (piece) {
    is Piece.Straight -> piece.from
    is Piece.Turn -> piece.from
    is Piece.Bend -> piece.from
}

private fun end(piece: Piece): Vec2 = when (piece) {
    is Piece.Straight -> piece.to
    is Piece.Turn -> piece.to
    is Piece.Bend -> piece.to
}

/** Where two straight spans cross or overlap, decided exactly; spans next to each other may share their corner only. */
private fun crossing(a: Piece.Straight, b: Piece.Straight, adjacent: Boolean): Vec2? {
    val abC = Predicates.orient2d(a.from, a.to, b.from)
    val abD = Predicates.orient2d(a.from, a.to, b.to)
    val cdA = Predicates.orient2d(b.from, b.to, a.from)
    val cdB = Predicates.orient2d(b.from, b.to, a.to)
    return when {
        abC == 0 && abD == 0 -> overlap(a, b, adjacent)
        adjacent || abC * abD > 0 || cdA * cdB > 0 -> null
        else -> {
            val direction = a.to - a.from
            val other = b.to - b.from
            a.from + direction * (((b.from - a.from) cross other) / (direction cross other))
        }
    }
}

/** Where two spans on one line overlap by more than a shared corner. */
private fun overlap(a: Piece.Straight, b: Piece.Straight, adjacent: Boolean): Vec2? {
    val direction = a.to - a.from
    fun along(point: Vec2) = (point - a.from) dot direction
    val (aLow, aHigh) = listOf(0.0, direction dot direction).let { it.min() to it.max() }
    val (bLow, bHigh) = listOf(along(b.from), along(b.to)).let { it.min() to it.max() }
    val low = maxOf(aLow, bLow)
    val high = minOf(aHigh, bHigh)
    return when {
        high > low -> a.from + direction * ((low + high) / 2 / (direction dot direction))
        high == low && !adjacent -> a.from + direction * (low / (direction dot direction))
        else -> null
    }
}

/**
 * The points where the lines or circles under [a] and [b] meet; where a bend takes part, where its chords meet the other,
 * each then put on the bend's curve, and on the other's where that is a bend too.
 */
private fun candidates(a: Piece, b: Piece): List<Vec2> = when {
    a is Piece.Bend -> chordsOf(a).flatMap { chord -> candidates(chord, b).filter { near(chord, it, CHORD_REACH) } }
        .map { meetingNear(a, b, it) }
    b is Piece.Bend -> candidates(b, a)
    a is Piece.Turn && b is Piece.Turn -> circleCircle(a.centre, a.radius, b.centre, b.radius)
    a is Piece.Turn && b is Piece.Straight -> lineCircle(b.from, b.to, a.centre, a.radius)
    a is Piece.Straight && b is Piece.Turn -> lineCircle(a.from, a.to, b.centre, b.radius)
    a is Piece.Straight && b is Piece.Straight -> {
        val direction = a.to - a.from
        val other = b.to - b.from
        val across = direction cross other
        if (across == 0.0) emptyList() else listOf(a.from + direction * (((b.from - a.from) cross other) / across))
    }
    else -> emptyList()
}

/**
 * Where [bend] meets [other] near [guess], a chord's meeting: found by Newton's method along the bend, and along the
 * other too where that is a bend, from the parameters nearest the guess, stopping where the two run parallel.
 */
private fun meetingNear(bend: Piece.Bend, other: Piece, guess: Vec2): Vec2 = when (other) {
    is Piece.Bend -> bendsMeeting(bend.curve, other.curve, guess)
    is Piece.Straight -> (other.to - other.from).let { way ->
        val unit = way * (1 / sqrt(way dot way))
        onto(bend.curve, guess) { point -> ((point - other.from) cross unit) to Vec2(unit.y, -unit.x) }
    }
    is Piece.Turn -> onto(bend.curve, guess) { point ->
        val out = point - other.centre
        val distance = sqrt(out dot out)
        (distance - other.radius) to out * (1 / distance)
    }
}

private fun pointOf(curve: BSplineCurve, t: Double) = curve.point(t).let { Vec2(it.x, it.y) }

private fun alongOf(curve: BSplineCurve, t: Double) = curve.derivative(t).let { Vec2(it.x, it.y) }

/** Where [a] and [b] meet near [guess], by Newton's method on both parameters; the guess where they run parallel. */
private fun bendsMeeting(a: BSplineCurve, b: BSplineCurve, guess: Vec2): Vec2 {
    var s = a.parameter(flat(guess))
    var t = b.parameter(flat(guess))
    var steps = NEWTON_STEPS
    while (steps-- > 0) {
        val gap = pointOf(a, s) - pointOf(b, t)
        val (da, db) = alongOf(a, s) to alongOf(b, t) * -1.0
        val det = da cross db
        if (det == 0.0) break
        s = (s - (gap cross db) / det).coerceIn(a.from, a.to)
        t = (t - (da cross gap) / det).coerceIn(b.from, b.to)
    }
    return pointOf(a, s)
}

/**
 * Where [curve] reaches the piece [off] measures near [guess]: [off] gives how far a point is off it, signed, and how that
 * changes as the point moves; Newton's method along the curve.
 */
private fun onto(curve: BSplineCurve, guess: Vec2, off: (Vec2) -> Pair<Double, Vec2>): Vec2 {
    var s = curve.parameter(flat(guess))
    var steps = NEWTON_STEPS
    while (steps-- > 0) {
        val (value, gradient) = off(pointOf(curve, s))
        val slope = gradient dot alongOf(curve, s)
        if (slope == 0.0) break
        s = (s - value / slope).coerceIn(curve.from, curve.to)
    }
    return pointOf(curve, s)
}

private fun chordsOf(bend: Piece.Bend): List<Piece.Straight> = bend.chords.zipWithNext { p, q -> Piece.Straight(p, q) }

private fun near(piece: Piece, point: Vec2, margin: Double): Boolean = when (piece) {
    is Piece.Straight -> {
        val direction = piece.to - piece.from
        val t = ((point - piece.from) dot direction) / (direction dot direction)
        t >= -margin && t <= 1 + margin && (piece.from + direction * t).distanceTo(point) <= margin
    }
    is Piece.Turn -> abs(point.distanceTo(piece.centre) - piece.radius) <= margin && piece.reaches(point)
    is Piece.Bend -> piece.nearest(point).distanceTo(point) <= margin
}

private fun lineCircle(from: Vec2, to: Vec2, centre: Vec2, radius: Double): List<Vec2> {
    val direction = to - from
    val offset = from - centre
    val a = direction dot direction
    val b = 2 * (offset dot direction)
    val c = (offset dot offset) - radius * radius
    val discriminant = b * b - 4 * a * c
    if (discriminant < 0) return emptyList()
    val root = sqrt(discriminant)
    return listOf((-b - root) / (2 * a), (-b + root) / (2 * a)).distinct().map { from + direction * it }
}

private fun circleCircle(a: Vec2, ra: Double, b: Vec2, rb: Double): List<Vec2> {
    val distance = a.distanceTo(b)
    if (distance == 0.0 || distance > ra + rb || distance < abs(ra - rb)) return emptyList()
    val along = (distance * distance + ra * ra - rb * rb) / (2 * distance)
    val height = sqrt(maxOf(0.0, ra * ra - along * along))
    val unit = (b - a) * (1 / distance)
    val base = a + unit * along
    val square = Vec2(-unit.y, unit.x)
    return listOf(base + square * height, base - square * height).distinct()
}

/**
 * The regions [drawings] bound: each face of each drawing, with the outlines of the drawings directly inside that face
 * as its holes, filled where the drawing lies inside an even number of others.
 */
internal fun nested(drawings: List<Drawing>): List<Region> {
    // Only an outline whose box holds a point can hold it: a drawing of many shapes apart tries each with its own.
    if (drawings.isEmpty()) return emptyList()
    val boxes = BoxGrid(drawings.map { boxOfLoop(it.outline) })
    val samples = drawings.map { sample(it.outline) }
    val containers = drawings.indices.map { inner ->
        val at = samples[inner]
        boxes.holding(at).filter { it != inner && contains(drawings[it].outline, at) }
    }
    val depth = containers.map { it.size }
    val parent = containers.map { found -> found.maxByOrNull { depth[it] } }
    val children = drawings.indices.groupBy { parent[it] }
    return drawings.indices.flatMap { outer ->
        val inside = children[outer].orEmpty()
        val faces = drawings[outer].faces
        val filled = depth[outer] % 2 == 0
        val holesOf = holesByFace(faces, inside, drawings, samples)
        faces.mapIndexed { idx, face -> Region(Profile(face, holesOf[idx]), filled = filled) }
    }
}

private fun holesByFace(
    faces: List<ProfileLoop>,
    inside: List<Int>,
    drawings: List<Drawing>,
    samples: List<Vec2>,
): List<List<ProfileLoop>> {
    if (inside.isEmpty()) return List(faces.size) { emptyList() }
    if (faces.size == 1) {
        val face = faces.single()
        return listOf(inside.filter { contains(face, samples[it]) }.map { drawings[it].outline })
    }
    val grid = BoxGrid(faces.map(::boxOfLoop))
    val holes = List(faces.size) { ArrayList<ProfileLoop>() }
    for (child in inside) {
        val at = samples[child]
        for (faceIdx in grid.holding(at)) {
            if (contains(faces[faceIdx], at)) holes[faceIdx] += drawings[child].outline
        }
    }
    return holes
}

/**
 * [boxes] filed in the cells of a grid over them all, each in every cell it covers, so the boxes that may hold a point
 * are found from the point's own cell, not by trying every box.
 */
private class BoxGrid(private val boxes: List<PieceBox>) {
    private val low = Vec2(boxes.minOf { it.low.x }, boxes.minOf { it.low.y })
    private val high = Vec2(boxes.maxOf { it.high.x }, boxes.maxOf { it.high.y })
    private val side = ceil(sqrt(boxes.size.toDouble())).toInt().coerceAtLeast(1)
    private val cells = Array(side * side) { ArrayList<Int>() }

    init {
        boxes.forEachIndexed { index, box ->
            for (row in cell(box.low.y, low.y, high.y)..cell(box.high.y, low.y, high.y)) {
                for (column in cell(box.low.x, low.x, high.x)..cell(box.high.x, low.x, high.x)) cells[row * side + column] += index
            }
        }
    }

    private fun cell(at: Double, from: Double, to: Double): Int =
        if (to <= from) 0 else ((at - from) / (to - from) * side).toInt().coerceIn(0, side - 1)

    private val whole = PieceBox(low, high)

    /** The boxes, by index in order, that hold [at]. */
    fun holding(at: Vec2): List<Int> = if (whole.holds(at)) {
        cells[cell(at.y, low.y, high.y) * side + cell(at.x, low.x, high.x)].filter {
            boxes[it].holds(at)
        }
    } else {
        emptyList()
    }
}

private fun sample(loop: ProfileLoop): Vec2 = when (loop) {
    is ProfileLoop.Path -> loop.start
    is ProfileLoop.Round -> loop.centre + Vec2(loop.radius, 0.0)
}

/**
 * Whether [point] lies inside [loop]: inside the polygon of its corners, decided exactly, turned over once for every
 * arc's bulge between its chord and its arc that holds the point.
 */
private fun contains(loop: ProfileLoop, point: Vec2): Boolean = when (loop) {
    is ProfileLoop.Round -> point.distanceTo(loop.centre) < loop.radius
    is ProfileLoop.Path -> {
        val pieces = piecesOf(loop)
        // A bend is gone round by its chords, which lie within a hair of it.
        val polygon = pieces.flatMap { piece -> if (piece is Piece.Bend) chordsOf(piece) else listOf(piece) }
            .count { piece -> crossesRay(start(piece), end(piece), point) } % 2 == 1
        val bulges = pieces.filterIsInstance<Piece.Turn>().count { turn -> inBulge(turn, point) }
        polygon != (bulges % 2 == 1)
    }
}

/** Whether the span from [a] to [b] crosses the ray from [point] towards +x, half-open at its ends so corners count once. */
private fun crossesRay(a: Vec2, b: Vec2, point: Vec2): Boolean = when {
    a.y <= point.y && point.y < b.y -> Predicates.orient2d(a, b, point) > 0
    b.y <= point.y && point.y < a.y -> Predicates.orient2d(a, b, point) < 0
    else -> false
}

/** Whether [point] lies between [turn]'s chord and its arc. */
private fun inBulge(turn: Piece.Turn, point: Vec2): Boolean {
    if (turn.full) return point.distanceTo(turn.centre) < turn.radius
    val bulgeSide = Predicates.orient2d(turn.from, turn.to, turn.midpoint())
    val side = Predicates.orient2d(turn.from, turn.to, point)
    return side != 0 && side == bulgeSide && point.distanceTo(turn.centre) < turn.radius
}

// How many chords a bend is followed by in each span of its knots, to find where it meets other curves.
private const val CHORDS_PER_SPAN = 16

// How far past its ends, as a share of its length, a bend's chord is taken to reach: its neighbour's meeting is found by one of the two.
private const val CHORD_REACH = 1e-6

// How near, as a fraction of the drawing's size, a meeting point must be to both pieces to count where a turn takes part.
internal const val SIZE_MARGIN = 1e-9

// Newton's method doubles its digits each step: a dozen settle any start a chord gives.
private const val NEWTON_STEPS = 12
