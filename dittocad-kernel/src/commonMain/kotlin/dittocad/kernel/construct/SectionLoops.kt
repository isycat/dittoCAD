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

/**
 * The closed loops the pieces a solid's faces cut in a plane make: points within [linear] of each other are one, lines
 * within [angular] of each other's direction run alike, and [where] puts a point of the plane in the model, to say
 * where a section fails.
 */
internal class SectionLoops(private val linear: Double, private val angular: Double, private val where: (Vec2) -> Vec3) {
    /** [pieces] with those that stand for one piece, as the halves of a face a file splits, made one. */
    fun merged(pieces: List<SectionPiece>): List<SectionPiece> = pieces.fold(emptyList()) { kept, piece ->
        val same = kept.indexOfFirst { it.trace.sameAs(piece.trace) && it.ends.sameAs(piece.ends) }
        if (same < 0) kept + piece else kept.mapIndexed { i, one -> if (i == same) one.with(piece) else one }
    }

    /** The corners [pieces]' ends meet at, each with the pieces that reach it. */
    fun corners(pieces: List<SectionPiece>): List<Pair<Vec2, List<Int>>> = pieces.flatMap { it.ends }
        .fold(emptyList<Vec2>()) { kept, end -> if (kept.any { it.distanceTo(end) <= linear }) kept else kept + end }
        .map { corner -> corner to pieces.indices.filter { i -> pieces[i].ends.any { it.distanceTo(corner) <= linear } } }

    /**
     * The closed loops [pieces] make: each whole circle one of its own, the rest joined end to end at corners two pieces
     * meet at, each corner where the traces that meet there cross.
     */
    fun loops(pieces: List<SectionPiece>): List<SectionLoop> {
        val (whole, joined) = pieces.partition { it.ends.isEmpty() }
        val corners = corners(joined)
        corners.firstOrNull { it.second.size != 2 }?.let { (at, meeting) ->
            fail(
                FailureKind.INVALID_INPUT,
                "${meeting.size} faces meet at one corner of its section, where a solid's faces meet in twos",
                at = listOf(where(at)),
                faces = meeting.flatMap { joined[it].faces },
            )
        }
        val placed = corners.map { (at, meeting) -> place(meeting.map { joined[it].trace }, at) }
        val links = joined.map { piece -> piece.ends.map { end -> corners.indexOfFirst { it.first.distanceTo(end) <= linear } } }
        val walks = links.indices.fold(emptyList<List<Walked>>()) { found, first ->
            if (found.any { walk -> walk.any { it.piece == first } }) found else found + listOf(walked(first, links, corners))
        }
        return whole.map(::circle) + walks.map { walk ->
            val segments = walk.map { step ->
                val to = placed[links[step.piece].single { it != step.from }]
                segmentTo(joined[step.piece], placed[step.from], to)
            }
            SectionLoop(ProfileLoop.Path(placed[walk.first().from], segments), walk.map { joined[it.piece].faces })
        }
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
