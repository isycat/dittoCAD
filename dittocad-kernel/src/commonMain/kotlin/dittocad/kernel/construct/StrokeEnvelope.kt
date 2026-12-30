package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.asSpline
import dittocad.kernel.geometry.splitAt
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

private fun Vec2.here() = Vec3(x, y, 0.0)

internal class WallStroke(val a: Vec2, val b: Vec2, val radius: Double) {
    val size = a.distanceTo(b)
    private val way = if (size > 0.0) (b - a) * (1.0 / size) else Vec2(0.0, 0.0)
    val bounds = Aabb.of(listOf(a.here(), b.here())).grown(radius)
    private val ends = listOf(Traced.Round(a, radius), Traced.Round(b, radius))
    private val lines = if (size == 0.0) {
        emptyList()
    } else {
        val n = Vec2(-way.y, way.x) * radius
        listOf(Traced.Line(a + n, way), Traced.Line(a - n, way))
    }
    val curves: List<Traced> = ends.distinct() + lines

    fun tangentPoints(trace: Traced): List<Vec2> = when {
        trace == ends.first() -> lines.map { it.point }
        trace == ends.last() -> lines.map { it.point + way * size }
        else -> emptyList()
    }

    fun distance(point: Vec2): Double {
        val t = ((point - a) dot way).coerceIn(0.0, size)
        return point.distanceTo(a + way * t)
    }

    fun inside(point: Vec2, trace: Traced?): Boolean {
        val t = (point - a) dot way
        return when {
            t <= 0.0 -> trace != ends.first() && a.distanceTo(point) < radius
            t >= size -> trace != ends.last() && b.distanceTo(point) < radius
            else -> trace !in lines && (a + way * t).distanceTo(point) < radius
        }
    }
}

internal class Border(val trace: Traced, val length: Double) {
    fun coveredBy(stroke: WallStroke): List<ClosedFloatingPointRange<Double>> {
        val meetings = ArrayList<Double>()
        meetings.add(0.0)
        meetings.add(length)
        for (curve in stroke.curves) {
            if (curve == trace) continue
            for (p in crossings(curve, trace)) {
                val t = parameter(p)
                if (t > 0.0 && t < length) meetings.add(t)
            }
        }
        for (p in stroke.tangentPoints(trace)) {
            val t = parameter(p)
            if (t > 0.0 && t < length) meetings.add(t)
        }
        meetings.sort()
        val covered = ArrayList<ClosedFloatingPointRange<Double>>()
        for (i in 0 until meetings.lastIndex) {
            val a = meetings[i]
            val b = meetings[i + 1]
            if (b > a && stroke.inside(point((a + b) / 2), trace)) covered.add(a..b)
        }
        return covered
    }

    fun point(t: Double): Vec2 = when (trace) {
        is Traced.Line -> trace.point + trace.direction * t
        is Traced.Round -> trace.centre + Vec2(cos(t), sin(t)) * trace.radius
    }

    fun parameter(p: Vec2): Double = when (trace) {
        is Traced.Line -> (p - trace.point) dot trace.direction
        is Traced.Round -> (p - trace.centre).let { wrapped(atan2(it.y, it.x), 0.0, TWO_PI) }
    }
}

internal class SectionArc(private val curve: Border, val a: Double, val b: Double) {
    val from = curve.point(a)
    val to = curve.point(b)
    val middle = curve.point((a + b) / 2)

    fun piece() = SectionPiece(curve.trace, listOf(from, to), middle, emptyList())

    val bounds: Aabb = when (val trace = curve.trace) {
        is Traced.Line -> Aabb.of(listOf(from.here(), to.here()))
        is Traced.Round -> Aabb(trace.centre.here(), trace.centre.here()).grown(trace.radius)
    }

    fun distance(p: Vec2): Double {
        val at = curve.parameter(p)
        val t = if (curve.trace is Traced.Round && at < a) at + TWO_PI else at
        return if (t in a..b) curve.point(t).distanceTo(p) else minOf(from.distanceTo(p), to.distanceTo(p))
    }
}

internal class StrokeBoundary(private val strokes: List<WallStroke>, private val fit: Tolerance) {
    private val tree = BoxTree(strokes.map { it.bounds })
    private val owner = buildMap<Traced, WallStroke> {
        strokes.forEach { stroke ->
            stroke.curves.forEach { curve ->
                if (curve !in this || getValue(curve).size < stroke.size) put(curve, stroke)
            }
        }
    }

    fun outline(): List<SectionArc> = strokes.flatMap(::exposed)

    fun exposed(source: WallStroke): List<SectionArc> {
        val near = tree.overlapping(source.bounds, fit.linear).map(strokes::get)
        return source.curves.filter { owner[it] === source }.flatMap { trace ->
            val span = Border(trace, if (trace is Traced.Round) TWO_PI else source.size)
            visible(span, near)
        }
    }

    // Subtract the union of the covered intervals once, even where many strokes overlap.
    private fun visible(border: Border, near: List<WallStroke>): List<SectionArc> {
        val blocked = near.flatMap(border::coveredBy).sortedBy { it.start }
        val out = mutableListOf<SectionArc>()
        var until = 0.0
        for (interval in blocked) {
            if (interval.start > until) out += SectionArc(border, until, interval.start)
            until = maxOf(until, interval.endInclusive)
        }
        if (until < border.length) out += SectionArc(border, until, border.length)
        val spans = if (border.trace is Traced.Round) joined(border, out) else out
        return spans.flatMap { arc ->
            when {
                arc.from.distanceTo(arc.to) > fit.linear -> listOf(arc)
                border.trace !is Traced.Round || arc.b - arc.a <= TWO_PI / 2 -> emptyList()
                else -> halves(border, arc.a, arc.b)
            }
        }
    }

    private fun halves(border: Border, a: Double, b: Double): List<SectionArc> {
        val mid = (a + b) / 2
        return listOf(SectionArc(border, a, mid), SectionArc(border, mid, b))
    }

    private fun joined(border: Border, arcs: List<SectionArc>): List<SectionArc> = when {
        arcs.isEmpty() || arcs.first().a != 0.0 || arcs.last().b != TWO_PI -> arcs
        arcs.size == 1 -> halves(border, 0.0, TWO_PI)
        else -> arcs.drop(1).dropLast(1) + SectionArc(border, arcs.last().a, arcs.first().b + TWO_PI)
    }
}

private class StrokePath(arcs: List<SectionArc>, frame: Frame, private val fit: Tolerance) {
    private val section = SectionLoops(fit.linear, fit.angular) { frame.toWorld(it.here()) }
    private val pieces = arcs.map { it.piece() }
    private val ends = pieces.flatMap { listOf(End(it, true), End(it, false)) }
    private val tree = BoxTree(ends.map { it.box })

    private data class End(val piece: SectionPiece, val first: Boolean) {
        val point = if (first) piece.ends.first() else piece.ends.last()
        val box = Aabb(point.here(), point.here())

        fun other() = End(piece, !first)
    }

    private fun neighbour(at: End): End? = tree.overlapping(at.box, fit.linear).map(ends::get).singleOrNull {
        it.piece !== at.piece && it.point.distanceTo(at.point) <= fit.linear
    }

    // Only the chord closing the mark runs through the bore. It stays clear of the cylindrical wall.
    fun joinedTo(bore: Traced.Round): ProfileLoop.Path? {
        val join = pieces.singleOrNull { it.trace == bore } ?: return null
        val links = ends.associateWith { neighbour(it) ?: return null }
        val start = End(join, true)
        val walk = generateSequence(links.getValue(start)) { at ->
            links.getValue(at.other()).takeUnless { it.piece === join }
        }.toList()
        return walk.takeIf { it.size == pieces.size - 1 }?.let { closed(it, start.other(), links) }
    }

    private fun closed(walk: List<End>, last: End, links: Map<End, End>): ProfileLoop.Path {
        val corners = (walk + last).map { at ->
            section.place(listOf(at.piece.trace, links.getValue(at).piece.trace), at.point)
        }
        val segments = walk.mapIndexed { i, at -> section.segmentTo(at.piece, corners[i], corners[i + 1]) }
        return ProfileLoop.Path(corners.first(), segments + Segment.LineTo(corners.first()))
    }
}

internal class StrokeEnvelope(private val frame: Frame, private val wall: Double, private val fit: Tolerance) {
    private fun flat(p: Vec3): Vec2 = frame.toLocal(p).let { Vec2(it.x, it.y) }

    fun path(edges: List<Edge>, bore: Traced.Round): ProfileLoop.Path? {
        val (lines, curves) = edges.partition { it.curve is Line }
        val strokes = lines.map { WallStroke(flat(it.startVertex.position), flat(it.endVertex.position), wall) }
        val hole = WallStroke(bore.centre, bore.centre, bore.radius)
        val active = strokes.filter { stroke ->
            val far = maxOf(stroke.a.distanceTo(bore.centre), stroke.b.distanceTo(bore.centre))
            far + wall > bore.radius
        } + hole
        if (curves.any { it.curve !is BSplineCurve && it.curve !is Ellipse }) return null
        val initial = StrokeBoundary(active, fit).outline()
        if (initial.isEmpty()) return null
        val extra = Coverage(active, initial)
        val more = curves.flatMap { extra.uncovered(it.curve.asSpline(it.start, it.end, fit.linear)) }
        val outside = if (more.isEmpty()) initial else StrokeBoundary(active + more, fit).outline()
        return StrokePath(outside, frame, fit).joinedTo(bore)
    }

    private inner class Coverage(private val strokes: List<WallStroke>, private val border: List<SectionArc>) {
        private val traces = BoxTree(border.map { it.bounds })
        private val pieces = BoxTree(strokes.map { it.bounds })

        // A hidden stretch cannot contribute. The hull of a remaining one must fit within resolution of its chord.
        fun uncovered(curve: BSplineCurve): List<WallStroke> {
            val box = Aabb.of(curve.points)
            val reach = box.size.length / 2
            val point = flat(box.center)
            val around = Aabb(point.here(), point.here())
            val nearby = traces.overlapping(around, wall + reach)
            val gap = nearby.minOfOrNull { border[it].distance(point) } ?: Double.POSITIVE_INFINITY
            val inside = pieces.overlapping(around, fit.linear).any { strokes[it].inside(point, null) }
            if (inside && gap - reach >= wall - fit.linear) return emptyList()
            val chord = WallStroke(flat(curve.point(curve.from)), flat(curve.point(curve.to)), wall)
            if (curve.points.all { chord.distance(flat(it)) <= fit.linear }) return listOf(chord)
            val cut = (curve.from + curve.to) / 2
            if (cut <= curve.from || cut >= curve.to) {
                fail(
                    FailureKind.UNSUPPORTED_GEOMETRY,
                    "the edge of the recess cannot be enclosed at its resolution",
                    listOf(box.center),
                )
            }
            val (left, right) = curve.splitAt(cut)
            return uncovered(left) + uncovered(right)
        }
    }
}
