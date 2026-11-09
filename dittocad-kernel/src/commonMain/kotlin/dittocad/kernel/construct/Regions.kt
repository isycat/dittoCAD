package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.exact.Predicates
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** A curve of a drawing: between two of its corners, by index, or a circle standing alone. */
sealed interface Drawn {
    data class Line(val from: Int, val to: Int) : Drawn

    /** An arc around [centre], counterclockwise from corner [from] to corner [to]. */
    data class Arc(val from: Int, val to: Int, val centre: Vec2) : Drawn

    data class Circle(val centre: Vec2, val radius: Double) : Drawn
}

/**
 * The regions [curves] bound, with their corners at [corners]: each closed loop with the loops directly inside it as its
 * holes, and loops inside those holes regions of their own. Loops must be simple and apart: a corner one curve meets
 * leaves the drawing open, one that three or more meet branches it, and pieces that cross bound nothing one could name.
 * Each of those fails at its place in model space, through [frame].
 */
object Regions {
    fun of(corners: List<Vec2>, curves: List<Drawn>, frame: Frame): Outcome<List<Profile>> = outcomeOf {
        requireFinite(corners, curves, frame)
        val circles = curves.filterIsInstance<Drawn.Circle>().map { ProfileLoop.Round(it.centre, it.radius) }
        val loops = loopsOf(corners, curves.filterNot { it is Drawn.Circle }, frame) + circles
        checkApart(loops, frame)
        loops.filterIsInstance<ProfileLoop.Path>().firstOrNull { it.signedArea() == 0.0 }?.let { flat ->
            fail(
                FailureKind.INVALID_INPUT,
                "a loop encloses no area",
                at = listOf(lifted(frame, flat.start)),
                remedy = "spread its corners apart",
            )
        }
        nested(loops)
    }
}

private fun lifted(frame: Frame, at: Vec2): Vec3 = frame.toWorld(Vec3(at.x, at.y, 0.0))

private fun requireFinite(corners: List<Vec2>, curves: List<Drawn>, frame: Frame) {
    val centres = curves.mapNotNull {
        when (it) {
            is Drawn.Line -> null
            is Drawn.Arc -> it.centre
            is Drawn.Circle -> it.centre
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

/** Every loop the corner-to-corner curves close, each walked from the first curve not yet in a loop. */
private fun loopsOf(corners: List<Vec2>, curves: List<Drawn>, frame: Frame): List<ProfileLoop.Path> {
    val ends = curves.map { curve ->
        when (curve) {
            is Drawn.Line -> curve.from to curve.to
            is Drawn.Arc -> curve.from to curve.to
            is Drawn.Circle -> error("circles stand alone")
        }
    }
    val meeting = ends.flatMapIndexed { index, (from, to) -> listOf(from to index, to to index) }.groupBy({ it.first }, { it.second })
    meeting.forEach { (corner, met) ->
        when {
            met.size == 1 -> fail(
                FailureKind.OPEN_BOUNDARY,
                "the drawing is open: one curve ends here",
                at = listOf(lifted(frame, corners[corner])),
                remedy = "join the curve's end to another curve, or remove it",
            )
            met.size > 2 -> fail(
                FailureKind.INVALID_INPUT,
                "${met.size} curves meet at one corner; regions where loops branch are not built yet",
                at = listOf(lifted(frame, corners[corner])),
                remedy = "draw each region's boundary as its own loop",
            )
        }
    }
    return generateSequence(emptySet<Int>() to emptyList<ProfileLoop.Path>()) { (used, loops) ->
        val first = curves.indices.firstOrNull { it !in used } ?: return@generateSequence null
        val walked = walk(first, ends, meeting)
        val path = ProfileLoop.Path(corners[ends[first].first], walked.map { (index, forward) -> pieceOf(curves[index], forward, corners) })
        (used + walked.map { it.first }) to (loops + path)
    }.last().second
}

/**
 * The curves of the loop through curve [first], in order, each with whether it is walked from its first corner. Every
 * corner has two curves, so the walk comes back to where it started within as many steps as there are curves.
 */
private fun walk(first: Int, ends: List<Pair<Int, Int>>, meeting: Map<Int, List<Int>>): List<Pair<Int, Boolean>> {
    val start = ends[first].first
    val steps = generateSequence(Triple(first, true, ends[first].second)) { (curve, _, corner) ->
        if (corner == start) return@generateSequence null
        val next = meeting.getValue(corner).first { it != curve }
        val forward = ends[next].first == corner
        Triple(next, forward, if (forward) ends[next].second else ends[next].first)
    }.take(ends.size).toList()
    if (steps.last().third != start) {
        fail(FailureKind.LIMIT_EXCEEDED, "a loop of the drawing did not close within its ${ends.size} curves")
    }
    return steps.map { (curve, forward, _) -> curve to forward }
}

private fun pieceOf(curve: Drawn, forward: Boolean, corners: List<Vec2>): Segment = when (curve) {
    is Drawn.Line -> Segment.LineTo(corners[if (forward) curve.to else curve.from])
    is Drawn.Arc -> Segment.ArcTo(corners[if (forward) curve.to else curve.from], curve.centre, counterclockwise = forward)
    is Drawn.Circle -> error("circles stand alone")
}

/** A piece of a loop on its own: a straight span, or a turn around a centre from one point to another. */
private sealed interface Piece {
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
        }
    }
}

/**
 * Fails where two pieces of the loops meet anywhere but at the corner they share. Straight spans are decided exactly;
 * where a turn takes part, the meeting points are found in floating point and kept when they lie within a millionth of
 * the drawing's size of both pieces, until exact numbers decide them (plan §2).
 */
private fun checkApart(loops: List<ProfileLoop>, frame: Frame) {
    val pieces = loops.flatMapIndexed { loop, whole -> piecesOf(whole).mapIndexed { index, piece -> Triple(loop, index, piece) } }
    val size = pieces.maxOfOrNull { (_, _, piece) -> extent(piece) } ?: return
    pieces.forEachIndexed { i, (loopA, indexA, a) ->
        pieces.drop(i + 1).forEach { (loopB, indexB, b) ->
            val count = if (loopA == loopB) piecesOf(loops[loopA]).size else 0
            val adjacent = loopA == loopB && (abs(indexA - indexB) == 1 || abs(indexA - indexB) == count - 1)
            meeting(a, b, adjacent, size * SIZE_MARGIN)?.let { at ->
                fail(
                    FailureKind.INVALID_INPUT,
                    "two curves of the drawing cross",
                    at = listOf(lifted(frame, at)),
                    remedy = "move them apart, or end them at a shared corner",
                )
            }
        }
    }
}

private fun extent(piece: Piece): Double = when (piece) {
    is Piece.Straight -> maxOf(abs(piece.from.x), abs(piece.from.y), abs(piece.to.x), abs(piece.to.y), 1.0)
    is Piece.Turn -> maxOf(abs(piece.centre.x), abs(piece.centre.y), 1.0) + piece.radius
}

/** Where [a] and [b] meet other than at a corner [adjacent] pieces share, or null where they do not. */
private fun meeting(a: Piece, b: Piece, adjacent: Boolean, margin: Double): Vec2? = when {
    a is Piece.Straight && b is Piece.Straight -> crossing(a, b, adjacent)
    else -> candidates(a, b).firstOrNull { point ->
        val shared =
            adjacent &&
                listOf(start(a), end(a)).any { corner ->
                    listOf(start(b), end(b)).any {
                        it.distanceTo(corner) <= margin &&
                            it.distanceTo(point) <= margin
                    }
                }
        !shared && near(a, point, margin) && near(b, point, margin)
    }
}

private fun start(piece: Piece): Vec2 = when (piece) {
    is Piece.Straight -> piece.from
    is Piece.Turn -> piece.from
}

private fun end(piece: Piece): Vec2 = when (piece) {
    is Piece.Straight -> piece.to
    is Piece.Turn -> piece.to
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

/** The points where the lines or circles under [a] and [b] meet. */
private fun candidates(a: Piece, b: Piece): List<Vec2> = when {
    a is Piece.Turn && b is Piece.Turn -> circleCircle(a.centre, a.radius, b.centre, b.radius)
    a is Piece.Turn && b is Piece.Straight -> lineCircle(b.from, b.to, a.centre, a.radius)
    a is Piece.Straight && b is Piece.Turn -> lineCircle(a.from, a.to, b.centre, b.radius)
    else -> emptyList()
}

private fun near(piece: Piece, point: Vec2, margin: Double): Boolean = when (piece) {
    is Piece.Straight -> {
        val direction = piece.to - piece.from
        val t = ((point - piece.from) dot direction) / (direction dot direction)
        t >= -margin && t <= 1 + margin && (piece.from + direction * t).distanceTo(point) <= margin
    }
    is Piece.Turn -> abs(point.distanceTo(piece.centre) - piece.radius) <= margin && piece.reaches(point)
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

/** The regions [loops] bound, by depth: a loop inside an even number of others bounds a region, its holes those directly inside it. */
private fun nested(loops: List<ProfileLoop>): List<Profile> {
    val containers = loops.map { inner -> loops.indices.filter { loops[it] !== inner && contains(loops[it], sample(inner)) } }
    val depth = containers.map { it.size }
    val parent = containers.map { found -> found.maxByOrNull { depth[it] } }
    return loops.indices.filter { depth[it] % 2 == 0 }.map { outer ->
        Profile(loops[outer], loops.indices.filter { parent[it] == outer && depth[it] == depth[outer] + 1 }.map { loops[it] })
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
        val polygon = pieces.count { piece -> crossesRay(start(piece), end(piece), point) } % 2 == 1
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

// How near, as a fraction of the drawing's size, a meeting point must be to both pieces to count where a turn takes part.
private const val SIZE_MARGIN = 1e-9
