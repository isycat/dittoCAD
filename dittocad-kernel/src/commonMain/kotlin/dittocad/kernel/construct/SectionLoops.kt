package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.sqrt

/** What one face cuts in a plane it crosses square on: a line or a circle there. */
internal sealed interface Traced {
    /** The point of the trace nearest [p]. */
    fun nearest(p: Vec2): Vec2

    data class Line(val point: Vec2, val direction: Vec2) : Traced {
        override fun nearest(p: Vec2): Vec2 = point + direction * ((p - point) dot direction)
    }

    data class Round(val centre: Vec2, val radius: Double) : Traced {
        override fun nearest(p: Vec2): Vec2 = (p - centre).let { centre + it * (radius / it.length) }
    }
}

/**
 * A piece of a section: the [trace] some [faces] cut, between [ends] as their edges put them (none for a whole circle),
 * and a point [inner] of the faces' own, which says which way round a circle the piece runs.
 */
internal class SectionPiece(val trace: Traced, val ends: List<Vec2>, val inner: Vec2, val faces: List<FaceName>) {
    /** This piece standing for [other]'s faces too. */
    fun with(other: SectionPiece) = SectionPiece(trace, ends, inner, faces + other.faces)
}

/** A loop of a section: its [path], and the faces each of its pieces stands for. */
internal class SectionLoop(val path: ProfileLoop.Path, val faces: List<List<FaceName>>)

/** Corner proximity and loop walk checks in [SectionLoops]: work, counted and never timed. */
internal object SectionLoopsWork {
    var cornerChecks = 0L
    var walkChecks = 0L
}

/**
 * The closed loops the pieces a solid's faces cut in a plane make: points within [linear] of each other are one, lines
 * within [angular] of each other's direction run alike, and [where] puts a point of the plane in the model, to say
 * where a section fails.
 */
internal class SectionLoops(private val linear: Double, private val angular: Double, private val where: (Vec2) -> Vec3) {
    /** [pieces] with those that stand for one piece, as the halves of a face a file splits, made one. */
    fun merged(pieces: List<SectionPiece>): List<SectionPiece> {
        val kept = ArrayList<SectionPiece>(pieces.size)
        for (piece in pieces) {
            val same = kept.indexOfFirst { it.trace.sameAs(piece.trace) && it.ends.sameAs(piece.ends) }
            if (same < 0) kept += piece else kept[same] = kept[same].with(piece)
        }
        return kept
    }

    /** The corners [pieces]' ends meet at, each with the pieces that reach it. */
    fun corners(pieces: List<SectionPiece>): List<Pair<Vec2, List<Int>>> = indexedCorners(pieces).first

    private fun indexedCorners(pieces: List<SectionPiece>): Pair<List<Pair<Vec2, List<Int>>>, List<List<Int>>> {
        val grid = CornerGrid(linear, pieces.firstOrNull { it.ends.isNotEmpty() }?.ends?.first() ?: Vec2(0.0, 0.0))
        for (piece in pieces) {
            for (end in piece.ends) {
                if (grid.firstNear(end) < 0) grid.add(end)
            }
        }
        val incident = List(grid.places.size) { ArrayList<Int>(2) }
        val links = pieces.mapIndexed { pieceIndex, piece ->
            piece.ends.map { end ->
                var first = -1
                grid.forEachNear(end) { cornerIdx ->
                    if (first < 0 || cornerIdx < first) first = cornerIdx
                    val bucket = incident[cornerIdx]
                    if (bucket.lastOrNull() != pieceIndex) bucket += pieceIndex
                }
                first
            }
        }
        return grid.places.mapIndexed { idx, corner -> corner to incident[idx] } to links
    }

    /**
     * The closed loops [pieces] make: each whole circle one of its own, the rest joined end to end at corners two pieces
     * meet at, each corner where the traces that meet there cross.
     */
    fun loops(pieces: List<SectionPiece>): List<SectionLoop> {
        val (whole, joined) = pieces.partition { it.ends.isEmpty() }
        val (corners, links) = indexedCorners(joined)
        corners.firstOrNull { it.second.size != 2 }?.let { (at, meeting) ->
            fail(
                FailureKind.INVALID_INPUT,
                "${meeting.size} faces meet at one corner of its section, where a solid's faces meet in twos",
                at = listOf(where(at)),
                faces = meeting.flatMap { joined[it].faces },
            )
        }
        val placed = corners.map { (at, meeting) -> place(meeting.map { joined[it].trace }, at) }
        val visited = BooleanArray(joined.size)
        val walks = ArrayList<List<Walked>>()
        for (first in links.indices) {
            SectionLoopsWork.walkChecks++
            if (visited[first]) continue
            val walk = walked(first, links, corners)
            walk.forEach { visited[it.piece] = true }
            walks += walk
        }
        return whole.map(::circle) + walks.map { walk ->
            val segments = walk.map { step ->
                val to = placed[links[step.piece].single { it != step.from }]
                segmentTo(joined[step.piece], placed[step.from], to)
            }
            SectionLoop(ProfileLoop.Path(placed[walk.first().from], segments), walk.map { joined[it.piece].faces })
        }
    }

    /** 2D cell index of width `2 * linear` for O(1) corner deduplication and lookup with exact first-index match. */
    private class CornerGrid(private val linear: Double, private val origin: Vec2) {
        val places = ArrayList<Vec2>()
        private val cellSize = linear * 2.0
        private val maxCoord = Long.MAX_VALUE.toDouble() / 2.0
        private val cells = LinkedHashMap<Pair<Long, Long>, ArrayList<Int>>()
        private val overflow = ArrayList<Int>()

        fun firstNear(at: Vec2): Int {
            var best = -1
            forEachNear(at) { idx -> if (best < 0 || idx < best) best = idx }
            return best
        }

        fun forEachNear(at: Vec2, visit: (Int) -> Unit) {
            scan(overflow, at, visit)
            val center = cellOf(at)
            if (center == null) {
                scan(places.indices, at, visit)
                return
            }
            for (dx in -1..1) {
                for (dy in -1..1) {
                    val bucket = cells[(center.first + dx) to (center.second + dy)] ?: continue
                    scan(bucket, at, visit)
                }
            }
        }

        fun add(at: Vec2): Int {
            val index = places.size
            places += at
            val key = cellOf(at)
            if (key == null) overflow += index else cells.getOrPut(key) { ArrayList() } += index
            return index
        }

        private fun scan(indices: Iterable<Int>, at: Vec2, visit: (Int) -> Unit) {
            for (idx in indices) {
                SectionLoopsWork.cornerChecks++
                if (places[idx].distanceTo(at) <= linear) visit(idx)
            }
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

    /** One step of a walk round a loop: along [piece], from corner [from]. */
    private class Walked(val piece: Int, val from: Int)

    private fun walked(first: Int, links: List<List<Int>>, corners: List<Pair<Vec2, List<Int>>>): List<Walked> =
        generateSequence(Walked(first, links[first].first())) { step ->
            val to = links[step.piece].single { it != step.from }
            val next = corners[to].second.single { it != step.piece }
            Walked(next, to).takeIf { next != first }
        }.toList()

    /** A whole circle's loop: two halves, from its point furthest along x. */
    private fun circle(piece: SectionPiece): SectionLoop {
        val round = piece.trace as? Traced.Round ?: fail(
            FailureKind.INVALID_INPUT,
            "a flat face of it meets no other face across its section",
            faces = piece.faces,
        )
        val (start, far) = Vec2(round.radius, 0.0).let { round.centre + it to round.centre - it }
        val path = ProfileLoop.Path(start, listOf(Segment.ArcTo(far, round.centre, true), Segment.ArcTo(start, round.centre, true)))
        return SectionLoop(path, listOf(piece.faces, piece.faces))
    }

    private fun Traced.sameAs(other: Traced): Boolean = when {
        this is Traced.Line && other is Traced.Line ->
            abs(direction cross other.direction) <= angular && other.nearest(point).distanceTo(point) <= linear
        this is Traced.Round && other is Traced.Round -> centre.distanceTo(other.centre) <= linear && abs(radius - other.radius) <= linear
        else -> false
    }

    private fun List<Vec2>.sameAs(other: List<Vec2>): Boolean =
        size == other.size && all { end -> other.any { it.distanceTo(end) <= linear } }

    /** Where the traces [meeting] at a corner cross, the crossing nearest [measured], where the edges put it. */
    fun place(meeting: List<Traced>, measured: Vec2): Vec2 {
        val (a, b) = meeting
        if (a.sameAs(b)) return a.nearest(measured)
        val found = touching(a, b) ?: crossings(a, b).minByOrNull { it.distanceTo(measured) }
        return found?.takeIf { it.distanceTo(measured) <= linear * FAR } ?: fail(
            FailureKind.INVALID_INPUT,
            "two faces meet where the surfaces they lie on do not cross",
            at = listOf(where(measured)),
        )
    }

    /** Where [a] and [b] touch without crossing, as a round face meets a face it runs into smoothly. */
    private fun touching(a: Traced, b: Traced): Vec2? = when {
        a is Traced.Line && b is Traced.Round -> touching(b, a)
        a is Traced.Round && b is Traced.Line -> b.nearest(a.centre).takeIf { abs(it.distanceTo(a.centre) - a.radius) <= linear }
        a is Traced.Round && b is Traced.Round -> {
            val apart = a.centre.distanceTo(b.centre)
            val outside = abs(apart - (a.radius + b.radius)) <= linear
            val inside = abs(apart - abs(a.radius - b.radius)) <= linear && apart > linear
            when {
                outside -> a.centre + (b.centre - a.centre) * (a.radius / apart)
                inside -> a.centre + (b.centre - a.centre) * ((if (a.radius > b.radius) a.radius else -a.radius) / apart)
                else -> null
            }
        }
        else -> null
    }

    /** The piece [piece]'s trace makes from [from] to [to]: a line, or the way round its circle that passes its inner point. */
    fun segmentTo(piece: SectionPiece, from: Vec2, to: Vec2): Segment = when (val trace = piece.trace) {
        is Traced.Line -> Segment.LineTo(to)
        is Traced.Round -> {
            val angle = { p: Vec2 -> atan2(p.y - trace.centre.y, p.x - trace.centre.x) }
            val sweep = wrapped(angle(to) - angle(from), 0.0, TWO_PI)
            Segment.ArcTo(to, trace.centre, wrapped(angle(piece.inner) - angle(from), 0.0, TWO_PI) < sweep)
        }
    }

    private companion object {
        // How far, in [linear]s, a crossing may lie from where a file's edges put the corner.
        const val FAR = 1e4
    }
}

/** Where [a] and [b] cross. */
internal fun crossings(a: Traced, b: Traced): List<Vec2> = when {
    a is Traced.Line && b is Traced.Line -> {
        val turn = a.direction cross b.direction
        if (turn == 0.0) emptyList() else listOf(a.point + a.direction * (((b.point - a.point) cross b.direction) / turn))
    }
    a is Traced.Round && b is Traced.Line -> crossings(b, a)
    a is Traced.Line && b is Traced.Round -> {
        val foot = a.nearest(b.centre)
        val half = b.radius * b.radius - foot.distanceTo(b.centre).let { it * it }
        if (half < 0.0) emptyList() else sqrt(half).let { listOf(foot + a.direction * it, foot - a.direction * it) }
    }
    a is Traced.Round && b is Traced.Round -> roundsCrossing(a, b)
    else -> emptyList()
}

private fun roundsCrossing(a: Traced.Round, b: Traced.Round): List<Vec2> {
    val apart = a.centre.distanceTo(b.centre)
    val toward = (b.centre - a.centre) * (1.0 / apart)
    val reach = (apart * apart + a.radius * a.radius - b.radius * b.radius) / (2 * apart)
    val half = a.radius * a.radius - reach * reach
    return if (apart == 0.0 || half < 0.0) {
        emptyList()
    } else {
        listOf(1.0, -1.0).map { side -> a.centre + toward * reach + Vec2(-toward.y, toward.x) * (sqrt(half) * side) }
    }
}

/**
 * The direction square to [axis] nearest the principal axis most nearly square to it, the first of [preferring] of
 * those alike, so a section lies plainly.
 */
internal fun squareTo(axis: Vec3, preferring: List<Vec3> = listOf(Vec3.Z, Vec3.Y, Vec3.X)): Vec3 {
    val principal = preferring.minBy { abs(it dot axis) }
    return (principal - axis * (principal dot axis)).normalized()
}

/**
 * The direction square to [axis] the longest straight edge of [faces] square to it runs in, within [angular], so the
 * section's sides lie along the sketch's axes as the solid was drawn; else [squareTo]. Turned to lie with [squareTo]'s
 * direction, or with the one square to both where it lies across it.
 */
internal fun alignedSquareTo(axis: Vec3, faces: List<Face>, angular: Double, preferring: List<Vec3>): Vec3 {
    val plain = squareTo(axis, preferring)
    val longest = faces.asSequence().flatMap { it.edges }.filter { it.curve is Line }
        .map { it.endVertex.position - it.startVertex.position }
        .filter { it.length > 0.0 && abs(it dot axis) <= angular * it.length }
        .maxByOrNull { it.length } ?: return plain
    val way = (longest - axis * (longest dot axis)).normalized()
    val against = if (abs(way dot plain) >= HALF_SQRT2) way dot plain else way dot (axis cross plain)
    return if (against < 0.0) way * -1.0 else way
}

/** Past this share of the length, two unit directions lie more with each other than across. */
private const val HALF_SQRT2 = 0.7071
