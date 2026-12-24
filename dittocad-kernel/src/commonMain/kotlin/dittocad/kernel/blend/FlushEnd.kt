package dittocad.kernel.blend

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.math.Frame
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The chamfer of an edge, or a run of edges, whose two faces both run on smoothly into one flat face at its end, as the
 * rounds at the rim of a notch do, so that the angle between them falls to nothing there. Where both its sides come to that
 * flat face the bevel lies in it, and ends flush. At an end where the edge runs on into one not picked, it narrows to
 * nothing beside it.
 */
internal class FlushEnd(private val body: Body, private val ask: ChamferAsk) {
    private val fit = ask.fit
    private val near = max(fit.linear, body.fit)

    /** The chamfer of [edges], a run in its order, if it ends flush at an end of it. */
    fun made(edges: List<Edge>): Body? {
        val way = walked(edges) ?: return null
        val flats = listOf(way.first(), way.last()).map { flatAt(it, edges) }
        val pieces = if (flats.all { it == null }) null else piecesOf(edges, way, flats)
        val tool = pieces?.let { breaksOf(it, way, flats) }?.let { BevelRun(pieces, it, near).solid() } ?: return null
        val made = pieces.first().ctx.cut(body, tool).first.takeIf { BodyCheck.findingsSince(it, listOf(body), fit).isEmpty() }
        return made?.let { finished(it, pieces, way, flats) }
    }

    /** [made] with its chamfer run out past the end that is not flush, where it stops in a wall; null where a wall is left. */
    private fun finished(made: Body, pieces: List<BevelPiece>, way: List<Vertex>, flats: List<Face?>): Body? {
        val (first, last) = pieces.first() to pieces.last()
        return when {
            flats.first() == null -> ChamferCurveSweep(first.ctx).runOutPast(made, way.first(), first.to)
            flats.last() == null -> ChamferCurveSweep(last.ctx).runOutPast(made, way.last(), last.from)
            else -> made.takeIf { it.faces.none(ask::isWall) }
        }
    }

    /** The bevels along [edges], which pass the corners [way], from where the run stops at one of its ends to where it does at the other. */
    private fun piecesOf(edges: List<Edge>, way: List<Vertex>, flats: List<Face?>): List<BevelPiece>? {
        val run = edges.map { CarriedChamferContext(ask, it, body.facesOn(it)) }
        val from = stopOf(run.first(), way.first(), flats.first()) ?: return null
        val to = stopOf(run.last(), way.last(), flats.last()) ?: return null
        return run.mapIndexed { k, ctx ->
            BevelPiece(ctx, if (k == 0) from else ctx.edge.at(way[k]), if (k == run.lastIndex) to else ctx.edge.at(way[k + 1]))
        }
    }

    private fun breaksOf(pieces: List<BevelPiece>, way: List<Vertex>, flats: List<Face?>): List<BevelBreak>? {
        val joints = pieces.zipWithNext().mapIndexed { k, (one, next) -> jointAt(way[k + 1], one, next) }
        val breaks = listOf(breakAt(way.first(), flats.first(), pieces.first())) + joints + breakAt(way.last(), flats.last(), pieces.last())
        return breaks.filterNotNull().takeIf { it.size == breaks.size }
    }

    private fun Edge.at(end: Vertex): Double = if (end === startVertex) start else this.end

    /** The corners [edges] pass one after the other; null where they do not lead on from each other, or come round again. */
    private fun walked(edges: List<Edge>): List<Vertex>? {
        val first = edges.first()
        val next = edges.getOrNull(1)
        val start = if (next != null && (first.startVertex === next.startVertex || first.startVertex === next.endVertex)) {
            first.endVertex
        } else {
            first.startVertex
        }
        val way = edges.runningFold(start) { at, edge -> edge.otherEnd(at) ?: return null }
        return way.takeIf { it.distinct().size == it.size }
    }

    private fun Edge.otherEnd(at: Vertex): Vertex? = when (at) {
        startVertex -> endVertex
        endVertex -> startVertex
        else -> null
    }

    /** The flat face both faces of the one of [edges] at [end] run on into there, if they do, with no other edge there. */
    private fun flatAt(end: Vertex, edges: List<Edge>): Face? {
        val there = body.edgesEnding(end)
        val beside = body.facesOn(there.singleOrNull { it in edges } ?: return null)
        val flat = there.takeIf { it.size == 2 + 1 }?.flatMap(body::facesOn)?.distinct()?.singleOrNull { it !in beside }
        val size = max(ask.section.distance, ask.section.second)
        val smooth = max(smoothWithin(size, fit), body.fit / size)
        return flat?.takeIf {
            it.surface is Plane && beside.all { one -> one.normalAt(end.position).distanceTo(it.normalAt(end.position)) <= smooth }
        }
    }

    private fun bordersAt(at: Vertex, faces: List<Face>, edges: Collection<Edge>): List<Edge?> =
        faces.map { face -> body.edgesEnding(at).singleOrNull { it !in edges && face in body.facesOn(it) } }

    /** The break at [end] of [piece]: flush in [flat], or on a wall where the edge runs on into one not picked. */
    private fun breakAt(end: Vertex, flat: Face?, piece: BevelPiece): BevelBreak? =
        BevelBreak(end, bordersAt(end, piece.faces, listOf(piece.edge)), flat)
            .takeIf { null !in it.borders && (flat != null || piece.ctx.nextFrom(end) != null) }

    /** The break where the run goes on from [one] into [next] at [at]: a side with one face past it has no border there. */
    private fun jointAt(at: Vertex, one: BevelPiece, next: BevelPiece): BevelBreak? {
        val borders = one.faces.zip(next.faces) { a, b ->
            if (a === b) null else body.edgesEnding(at).singleOrNull { a in body.facesOn(it) && b in body.facesOn(it) } ?: return null
        }
        return BevelBreak(at, borders).takeIf { body.edgesEnding(at).size == 2 + borders.count { it != null } }
    }

    /**
     * Where on the edge of [ctx] the run stops at its [end]: where both its sides come to the [flat] face, whose borders lie
     * the distance off there, or without one at the edge's own end. Null where the two do not come to it together.
     */
    private fun stopOf(ctx: CarriedChamferContext, end: Vertex, flat: Face?): Double? {
        val edge = ctx.edge
        val own = edge.at(end)
        if (flat == null) return own
        val stops = bordersAt(end, listOf(ctx.first, ctx.second), listOf(edge)).zip(listOf(ctx.d1, ctx.d2)) { border, distance ->
            border?.let { stopOn(edge, it, distance, edge.start + edge.end - own to own) }
        }
        val (one, other) = stops
        return one?.takeIf { other != null && edge.curve.point(it).distanceTo(edge.curve.point(other)) <= near }
    }

    /** Where along [edge], over [span], [border], or the line it runs on along, lies [distance] off it. */
    private fun stopOn(edge: Edge, border: Edge, distance: Double, span: Pair<Double, Double>): Double? {
        // A straight border runs on past its end, where the faces beyond cut the bevel short.
        val past = if (border.curve is Line) distance * 2 else 0.0
        val (low, high) = min(border.start, border.end) - past to max(border.start, border.end) + past
        val further = { t: Double ->
            val level = Plane(Frame.fromZ(edge.curve.point(t), edge.curve.derivative(t).normalized()))
            curveSurfaceContact(border.curve, low, high, level, fit).parameters
                .minOfOrNull { border.curve.point(it).distanceTo(edge.curve.point(t)) }?.let { it - distance }
        }
        var (far, short) = span
        // Halving the way until its two ends are one number.
        while (true) {
            val half = (short + far) / 2
            if (half == short || half == far) return half.takeIf { abs(further(it) ?: return null) <= fit.linear }
            if ((further(half) ?: 1.0) > 0.0) far = half else short = half
        }
    }
}
