package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.exact.Predicates
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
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
 * The regions [curves] bound, with their corners at [corners]. Curves joined at their corners make pieces of drawing;
 * every face a piece's curves close is a region, corners where three or more curves meet included, and a curve with a
 * free end bounds nothing and is passed over. A piece inside a region is a hole in it, and pieces inside that hole are
 * regions of their own. Curves may meet only at the corners they share: two that cross bound nothing one could name, and
 * fail at their place in model space, through [frame], as does a drawing with no closed loop at all.
 */
object Regions {
    fun of(corners: List<Vec2>, curves: List<Drawn>, frame: Frame): Outcome<List<Profile>> = outcomeOf {
        requireFinite(corners, curves, frame)
        checkApart(corners, curves, frame)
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
 * also cut across from there, so it is always two pieces or more. Nothing about curves that cross is an error.
 */
fun Regions.cut(corners: List<Vec2>, curves: List<Drawn>): Cut {
    val pieces = curves.map { pieceOfDrawn(it, corners) }
    val margin = (pieces.maxOfOrNull(::extent) ?: return Cut(corners, curves, curves.indices.toList(), emptyList())) * SIZE_MARGIN
    val ends = curves.map(::endsOfDrawn)
    data class Found(val i: Int, val j: Int, val at: Vec2)
    // Where two curves touch at a corner they share, as a fillet's arc its line, their double root lands within the
    // square root of the drawing's error of it: that is the corner, no crossing.
    val touching = margin / sqrt(SIZE_MARGIN)
    val found = pieces.indices.flatMap { i ->
        pieces.indices.drop(i + 1).flatMap { j ->
            val shared = (ends[i] intersect ends[j]).map { corners[it] }
            meetingsOf(pieces[i], pieces[j], margin)
                .filter { it.x.isFinite() && it.y.isFinite() && shared.none { corner -> corner.distanceTo(it) <= touching } }
                .map { Found(i, j, it) }
        }
    }
    // Each meeting is a corner: one there already, or a new one, and the curves it lies inside are cut there.
    val start = Triple(corners, List(curves.size) { emptySet<Int>() }, emptyList<Pair<Int, Int>>())
    val (all, cuts, crossings) = found.fold(start) { (places, cutAt, named), meeting ->
        val there = places.indexOfFirst { it.distanceTo(meeting.at) <= margin }
        val (next, index, more) = if (there >=
            0
        ) {
            Triple(places, there, named)
        } else {
            Triple(places + meeting.at, places.size, named + (meeting.i to meeting.j))
        }
        val cutHere = cutAt.mapIndexed { k, set -> if ((k == meeting.i || k == meeting.j) && index !in ends[k]) set + index else set }
        Triple(next, cutHere, more)
    }
    // A circle crossed once is cut across from there too, at a corner of its own.
    val (withAcross, finalCuts) = curves.indices.fold(all to cuts) { (places, cutAt), k ->
        val curve = curves[k]
        if (curve is Drawn.Circle && cutAt[k].size == 1) {
            val at = curve.centre + (curve.centre - places[cutAt[k].single()])
            (places + at) to cutAt.mapIndexed { m, set -> if (m == k) set + places.size else set }
        } else {
            places to cutAt
        }
    }
    val split = curves.mapIndexed { k, curve -> splitAt(curve, finalCuts[k], withAcross).map { it to k } }.flatten()
    return Cut(withAcross, split.map { it.first }, split.map { it.second }, crossings)
}

private fun pieceOfDrawn(curve: Drawn, corners: List<Vec2>): Piece = when (curve) {
    is Drawn.Line -> Piece.Straight(corners[curve.from], corners[curve.to])
    is Drawn.Arc -> Piece.Turn(corners[curve.from], corners[curve.to], curve.centre, counterclockwise = true, full = curve.from == curve.to)
    is Drawn.Circle -> (curve.centre + Vec2(curve.radius, 0.0)).let {
        Piece.Turn(it, it, curve.centre, counterclockwise = true, full = true)
    }
}

private fun endsOfDrawn(curve: Drawn): Set<Int> = when (curve) {
    is Drawn.Line -> setOf(curve.from, curve.to)
    is Drawn.Arc -> setOf(curve.from, curve.to)
    is Drawn.Circle -> emptySet()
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
    }
}

/** How far round counterclockwise from [start] [point] is, about [centre], from none up to a whole turn. */
private fun turnFrom(start: Vec2, point: Vec2, centre: Vec2): Double {
    val turn = atan2(point.y - centre.y, point.x - centre.x) - atan2(start.y - centre.y, start.x - centre.x)
    return (turn + 2 * PI) % (2 * PI)
}

/** A piece of drawing: the faces its curves close, each counterclockwise, and the outline round them all. */
private class Drawing(val faces: List<ProfileLoop>, val outline: ProfileLoop)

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

/** One way along a corner-to-corner curve: the curve, and whether it runs from its first corner to its second. */
private data class Way(val curve: Int, val forward: Boolean)

/**
 * The pieces of drawing [curves] make: curves with a free end are taken away, again and again, and what is left is
 * walked face by face, turning at each corner onto the next curve clockwise from the one arrived along. Walked so, each
 * face is gone round counterclockwise and the outline of each piece clockwise. With no curve left and [alone] (no circle
 * either), the drawing is open, which fails at a free end.
 */
private fun drawingsOf(corners: List<Vec2>, curves: List<Drawn>, frame: Frame, alone: Boolean): List<Drawing> {
    val ends = curves.map { curve ->
        when (curve) {
            is Drawn.Line -> curve.from to curve.to
            is Drawn.Arc -> curve.from to curve.to
            is Drawn.Circle -> error("circles stand alone")
        }
    }
    val kept = generateSequence(curves.indices.toSet()) { left ->
        val degree = left.flatMap { listOf(ends[it].first, ends[it].second) }.groupingBy { it }.eachCount()
        val loose = left.filter { degree.getValue(ends[it].first) < 2 || degree.getValue(ends[it].second) < 2 }.toSet()
        (left - loose).takeIf { loose.isNotEmpty() }
    }.last()
    if (kept.isEmpty()) {
        if (curves.isNotEmpty() && alone) {
            fail(
                FailureKind.OPEN_BOUNDARY,
                "the drawing is open",
                at = listOf(lifted(frame, corners[freeEnd(ends)])),
                remedy = "close a loop of its curves",
            )
        }
        return emptyList()
    }
    val ways = kept.sorted().flatMap { listOf(Way(it, true), Way(it, false)) }
    fun from(way: Way) = if (way.forward) ends[way.curve].first else ends[way.curve].second
    fun to(way: Way) = if (way.forward) ends[way.curve].second else ends[way.curve].first
    val around = ways.groupBy(::from).mapValues { (corner, leaving) -> leaving.sortedBy { departure(it, curves, corners, corner) } }

    // Arrived at a corner along a way, the walk leaves on the way next clockwise from the one back.
    fun next(way: Way): Way {
        val leaving = around.getValue(to(way))
        val back = leaving.indexOf(Way(way.curve, !way.forward))
        return leaving[(back - 1 + leaving.size) % leaving.size]
    }
    val cycles = generateSequence(emptySet<Way>() to emptyList<List<Way>>()) { (used, found) ->
        val first = ways.firstOrNull { it !in used } ?: return@generateSequence null
        val cycle = generateSequence(first) { way -> next(way).takeIf { it != first } }.take(ways.size).toList()
        (used + cycle) to (found + listOf(cycle))
    }.last().second
    val paths = cycles.map { cycle ->
        ProfileLoop.Path(corners[from(cycle.first())], cycle.map { pieceOf(curves[it.curve], it.forward, corners) }) to cycle
    }
    paths.firstOrNull { it.first.signedArea() == 0.0 }?.let { (flat, _) ->
        fail(
            FailureKind.INVALID_INPUT,
            "a loop encloses no area",
            at = listOf(lifted(frame, flat.start)),
            remedy = "spread its corners apart",
        )
    }
    // A piece is the outline and the faces it reaches through the curves they share.
    val faces = paths.filter { it.first.signedArea() > 0.0 }
    return paths.filter { it.first.signedArea() < 0.0 }.map { (outline, cycle) ->
        val reached = generateSequence(cycle.map { it.curve }.toSet()) { joined ->
            val more = faces.map { it.second.map(Way::curve) }.filter { it.any(joined::contains) }.flatten().toSet() + joined
            more.takeIf { it.size > joined.size }
        }.last()
        Drawing(faces.filter { (_, face) -> face.any { it.curve in reached } }.map { it.first }, outline.reversed())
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
        is Drawn.Circle -> error("circles stand alone")
    }
    return atan2(direction.y, direction.x)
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
 * Fails where two curves meet anywhere but at a corner they share. Straight spans are decided exactly; where a turn
 * takes part, the meeting points are found in floating point and kept when they lie within a millionth of the
 * drawing's size of both curves, until exact numbers decide them (plan §2).
 */
private fun checkApart(corners: List<Vec2>, curves: List<Drawn>, frame: Frame) {
    val pieces = curves.map { curve ->
        when (curve) {
            is Drawn.Line -> Piece.Straight(corners[curve.from], corners[curve.to])
            is Drawn.Arc -> Piece.Turn(
                corners[curve.from],
                corners[curve.to],
                curve.centre,
                counterclockwise = true,
                full =
                curve.from == curve.to,
            )
            is Drawn.Circle -> (curve.centre + Vec2(curve.radius, 0.0)).let {
                Piece.Turn(it, it, curve.centre, counterclockwise = true, full = true)
            }
        }
    }
    val ends = curves.map { curve ->
        when (curve) {
            is Drawn.Line -> setOf(curve.from, curve.to)
            is Drawn.Arc -> setOf(curve.from, curve.to)
            is Drawn.Circle -> emptySet()
        }
    }
    val size = pieces.maxOfOrNull(::extent) ?: return
    pieces.forEachIndexed { i, a ->
        pieces.indices.drop(i + 1).forEach { j ->
            meeting(a, pieces[j], ends[i].any(ends[j]::contains), size * SIZE_MARGIN)?.let { at ->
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
private fun meeting(a: Piece, b: Piece, adjacent: Boolean, margin: Double): Vec2? {
    // Where a curve touches another at the corner they share, as a fillet's arc touches its lines, the two meetings
    // there are one double root, which a solved drawing's last digits split apart by up to the square root of their
    // error: within that of the shared corner, a meeting is the corner.
    val touching = margin / sqrt(SIZE_MARGIN)
    return when {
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

/**
 * The regions [drawings] bound, by depth: a drawing inside an even number of others gives a region of each of its
 * faces, with the outlines of the drawings directly inside that face as its holes.
 */
private fun nested(drawings: List<Drawing>): List<Profile> {
    val containers = drawings.map { inner ->
        drawings.indices.filter {
            drawings[it] !== inner &&
                contains(drawings[it].outline, sample(inner.outline))
        }
    }
    val depth = containers.map { it.size }
    val parent = containers.map { found -> found.maxByOrNull { depth[it] } }
    return drawings.indices.filter { depth[it] % 2 == 0 }.flatMap { outer ->
        val inside = drawings.indices.filter { parent[it] == outer && depth[it] == depth[outer] + 1 }
        drawings[outer].faces.map { face ->
            Profile(face, inside.filter { contains(face, sample(drawings[it].outline)) }.map { drawings[it].outline })
        }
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
