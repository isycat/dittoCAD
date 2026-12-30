package dittocad.kernel.blend

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.hermitesThrough
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.concurrent.Volatile
import kotlin.math.max
import kotlin.math.min

/** The bevel along one edge of a run, [from] one place on it [to] another, on the way the run goes, over the lines [past] its ends. */
internal class BevelPiece(
    val ctx: CarriedChamferContext,
    val from: Double,
    val to: Double,
    private val past: List<BSplineCurve> = emptyList(),
) {
    val edge: Edge = ctx.edge
    val ahead: Boolean = from < to
    private val turns = EdgeTurns(ctx)
    private val setback = Setback(ctx.fit)

    /** The faces either side of the edge, those on one side of the run at the same place in the list. */
    val faces: List<Face> = if (ahead) listOf(ctx.first, ctx.second) else listOf(ctx.second, ctx.first)

    /** The bevel's surface between its [rails]. */
    fun surface(rails: List<Curve>): Surface {
        val (one, other) = rails
        if (one is BSplineCurve && other is BSplineCurve) {
            val across = one.points.zip(other.points) { p, q -> listOf(p, q) }
            return BSplineSurface(one.degree, 1, one.knots, listOf(0.0, 0.0, 1.0, 1.0), across)
        }
        val at = one.point(from)
        return Plane(Frame.fromZ(at, (one.derivative(from) cross (other.point(from) - at)).normalized()))
    }

    /** The way out of the body at the edge's middle, between its faces' own. */
    val outward: Vec3 get() = ctx.first.normalAt(edge.midpoint) + ctx.second.normalAt(edge.midpoint)

    /** Where the bevel's sides run on [faces], each by the edge's own parameter. */
    val rails: List<Curve> by lazy {
        val low = min(from, to)
        val high = max(from, to)
        val points = faces.map { face -> { t: Double -> sideOn(face, t) } }
        val curve = edge.curve
        if (curve is Line && faces.all { it.surface is Plane }) {
            return@lazy points.map { Line(it(low) - curve.direction * low, curve.direction) }
        }
        val step = turns.step(high - low, edge.curve.derivative((low + high) / 2).length)
        BevelPieceWork.railFits++
        hermitesThrough(
            points.map { point ->
                point to { t: Double ->
                    val (a, b) = max(low, t - step) to min(high, t + step)
                    (point(b) - point(a)) / (b - a)
                }
            },
            low,
            high,
            ctx.fit.linear,
            if (past.isEmpty()) emptyList() else listOf(edge.start, edge.end),
        )
    }

    /** The edge's curve, or past an end of it the line it is run on along. */
    private fun lineAt(t: Double): Curve = past.takeIf { t !in min(edge.start, edge.end)..max(edge.start, edge.end) }
        ?.firstOrNull { t in it.knots.first()..it.knots.last() } ?: edge.curve

    /** The bevel's two contact points on [faces] at [t], without fitting whole spline rails. */
    fun feetAt(t: Double): List<Vec3> = faces.map { sideOn(it, t) }

    /** How far the edge lies from the bevel at [t]. */
    fun depthAt(t: Double): Double {
        val at = lineAt(t).point(t)
        val (one, other) = faces.map { sideOn(it, t) - at }
        return (one cross other).length / (other - one).length
    }

    private fun sideOn(face: Face, t: Double): Vec3 {
        val line = lineAt(t)
        val at = line.point(t)
        val travel = line.derivative(t).normalized()
        val normal = face.normalAt(at)
        val into = if (face === ctx.first) normal cross travel else travel cross normal
        return setback.at(face, at, travel, into.normalized(), if (face === ctx.first) ctx.d1 else ctx.d2)
    }
}

/**
 * Where a run of bevels breaks, at [at], a corner of the body: the [borders] there between the faces its sides lie on, one
 * for each side with one. At an end of the run it comes to [flat], or without one stops square to the edge, and it may
 * stop [past] the corner, so far along that line.
 */
internal class BevelBreak(val at: Vertex, val borders: List<Curve?>, val flat: Face? = null, val past: Pair<BSplineCurve, Double>? = null) {
    /** The line past the corner along which the faces' surfaces go on, up to where the run stops square to it. */
    val shared: Pair<BSplineCurve, Double>? get() = past.takeIf { flat == null }
}

/** What the bevels of [pieces], edges that run on into each other, take off or fill in, as one solid between [breaks]. */
internal class BevelRun(private val pieces: List<BevelPiece>, private val breaks: List<BevelBreak>, private val near: Double) {
    private val ctx = pieces.first().ctx
    private val ends: List<Vertex> = breaks.map { Vertex(it.at.position) }
    private val corners: List<Vertex> = breaks.zip(ends) { one, end -> one.shared?.let { (line, t) -> Vertex(line.point(t)) } ?: end }
    private val tips: List<List<Vertex>> = breaks.indices.map { k ->
        val (piece, t) = pieces.getOrNull(k)?.let { it to it.from } ?: (pieces.last() to pieces.last().to)
        piece.rails.map { Vertex(it.point(t)) }
    }
    private val edges: List<List<Edge>> = pieces.mapIndexed { k, piece ->
        val (one, other) = if (piece.ahead == piece.edge.start < piece.edge.end) ends[k] to ends[k + 1] else ends[k + 1] to ends[k]
        listOfNotNull(onward(k), Edge(piece.edge.curve, piece.edge.start, piece.edge.end, one, other), onward(k + 1))
    }
    private val along: List<List<Edge>> = pieces.mapIndexed { k, piece ->
        piece.rails.mapIndexed { i, rail ->
            val (one, other) = tips[k][i] to tips[k + 1][i]
            if (piece.ahead) Edge(rail, piece.from, piece.to, one, other) else Edge(rail, piece.to, piece.from, other, one)
        }
    }
    private val rungs: List<Edge> = tips.map { (a, b) -> line(a, b) }
    private val feet: List<List<Edge>> = breaks.mapIndexed { k, one ->
        one.borders.zip(tips[k]) { border, tip -> foot(border, corners[k], tip) }
    }

    /** Null where one bevel does not begin where the one before it ends. */
    fun solid(): Body? {
        val meets = pieces.dropLast(1).withIndex().all { (k, piece) ->
            piece.rails.zip(tips[k + 1]).all { (rail, at) -> rail.point(piece.to).distanceTo(at.position) <= near }
        }
        if (!meets) return null
        val sides = pieces.flatMapIndexed { k, piece -> piece.faces.mapIndexed { i, face -> side(k, i, face) } }
        return Body(pieces.mapIndexed(::bevel) + sides + cap(0) + cap(breaks.lastIndex), null)
    }

    private fun line(a: Vertex, b: Vertex): Edge {
        val way = b.position - a.position
        return Edge(Line(a.position, way.normalized()), 0.0, way.length, a, b)
    }

    /** The line the faces' surfaces share past the break [k], from the edge's own end there to the run's; null at any other break. */
    private fun onward(k: Int): Edge? = breaks[k].shared?.let { (line, t) -> along(line, ends[k], corners[k], corners[k].position) }

    /** The way from [at], a corner, to [tip] along [border] and past its end, or straight there without one. */
    private fun foot(border: Curve?, at: Vertex, tip: Vertex): Edge =
        border?.takeIf { it !is Line }?.let { along(it, at, tip, (at.position + tip.position) / 2.0) } ?: line(at, tip)

    private fun side(k: Int, i: Int, face: Face): Face {
        val loop = if (i == 0) {
            loop(corners[k], edges[k] + listOf(feet[k + 1][i], along[k][i], feet[k][i]))
        } else {
            loop(corners[k + 1], edges[k].reversed() + listOf(feet[k][i], along[k][i], feet[k + 1][i]))
        }
        return named(face.surface, face.forward == ctx.convex, loop, "flank$i")
    }

    private fun bevel(k: Int, piece: BevelPiece): Face {
        val surface = piece.surface(piece.rails)
        val middle = if (surface is Plane) Vec2(0.0, 0.0) else Vec2((piece.from + piece.to) / 2, 1.0 / 2)
        val outward = (surface.normal(middle) dot piece.outward) > 0.0
        return named(surface, outward != ctx.convex, loop(tips[k][0], listOf(along[k][0], rungs[k + 1], along[k][1], rungs[k])), "face")
    }

    private fun cap(k: Int): Face {
        val (left, right) = feet[k]
        val first = k == 0
        val loop = loop(corners[k], if (first) listOf(left, rungs[k], right) else listOf(right, rungs[k], left))
        // Short of the edge's end what is filled in goes on in the flat face, and past it lies on that.
        breaks[k].flat?.let { flat ->
            return Face(flat.surface, flat.forward != (ctx.convex == (breaks[k].past == null)), listOf(loop), flat.name, flat.origins)
        }
        val piece = if (first) pieces.first() else pieces.last()
        val (line, t) = breaks[k].shared ?: (piece.edge.curve to (if (first) piece.from else piece.to))
        val way = line.derivative(t).normalized() * (if (first == piece.ahead) -1.0 else 1.0)
        return named(Plane(Frame.fromZ(corners[k].position, way)), true, loop, if (first) "low" else "high")
    }

    /** The loop of [edges] from [start], run as round what an outside edge loses, or the other way round what an inside one is filled with. */
    private fun loop(start: Vertex, edges: List<Edge>): Loop {
        var at = start
        val uses = edges.map { edge ->
            val forward = edge.startVertex === at
            at = if (forward) edge.endVertex else edge.startVertex
            Coedge(edge, forward)
        }
        return Loop(if (ctx.convex) uses else uses.reversed().map { Coedge(it.edge, !it.forward) })
    }

    private fun named(surface: Surface, forward: Boolean, loop: Loop, part: String): Face {
        val name = FaceName("${ctx.name}.chamfer.$part")
        return Face(surface, forward, listOf(loop), name, setOf(name))
    }
}

/** Counted Hermite rail fits in [BevelPiece], deterministic on every machine. */
internal object BevelPieceWork {
    @Volatile
    var railFits = 0L
}
