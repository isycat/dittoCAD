package dittocad.kernel.blend

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.hermitesThrough
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.facesSince
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * The chamfer of an edge, or a run of edges, whose two faces both run on smoothly into one flat face at its end, as the
 * rounds at the rim of a notch do, so that the angle between them falls to nothing there. Where both its sides come to that
 * flat face the bevel lies in it, and ends flush: short of the edge's end, or past it where the flat face lies ahead of the
 * edge. At an end where the edge runs on into one not picked, it narrows to nothing beside it, and at one where the edge
 * ends on other faces it goes on to them.
 */
internal class FlushEnd(private val body: Body, private val ask: ChamferAsk) {
    private val fit = ask.fit
    private val near = max(fit.linear, body.fit)

    /** The chamfer of [edges], a run in its order, if it ends flush at an end of it. */
    fun made(edges: List<Edge>): Body? {
        val way = walked(edges) ?: return null
        val flats = listOf(way.first(), way.last()).map { flatAt(it, edges) }.takeIf { all -> all.any { it != null } } ?: return null
        val run = edges.map { CarriedChamferContext(ask, it, body.facesOn(it)) }
        val stops = stopsOf(run, way, flats) ?: return null
        val pieces = piecesOf(run, way, stops)
        val tool = breaksOf(pieces, way, stops)?.let { BevelRun(pieces, it, near).solid() } ?: return null
        val made = run.first().cut(body, tool).first.takeIf { BodyCheck.findingsSince(it, listOf(body), fit).isEmpty() }
        return made?.let { finished(it, pieces, way, stops) }
    }

    /** Where [run] stops at its first and its last end, each in its one of [flats] if it has one. */
    private fun stopsOf(run: List<CarriedChamferContext>, way: List<Vertex>, flats: List<Face?>): List<Stop>? {
        val first = stopOf(run.first(), way.first(), flats.first()) ?: return null
        val last = stopOf(run.last(), way.last(), flats.last()) ?: return null
        return listOf(first, last)
    }

    /** Where a run stops at an end of it: at [t] of its edge there, in [flat] if it comes to one, over [past] beyond the edge's own end. */
    private class Stop(val t: Double, val flat: Face?, val past: BSplineCurve?) {
        /** Whether the edge runs on there into one not picked, beside which the chamfer is still to be run out. */
        val runsOn: Boolean get() = flat == null && past == null
    }

    /** [made] with its chamfer run out past the end that is not flush, where it stops in a wall; null where a wall is left. */
    private fun finished(made: Body, pieces: List<BevelPiece>, way: List<Vertex>, stops: List<Stop>): Body? {
        val (first, last) = pieces.first() to pieces.last()
        return when {
            stops.first().runsOn -> ChamferCurveSweep(first.ctx).runOutPast(made, way.first(), first.to)
            stops.last().runsOn -> ChamferCurveSweep(last.ctx).runOutPast(made, way.last(), last.from)
            else -> made.takeIf { it.facesSince(body).none(ask::isWall) }
        }
    }

    /** The bevels along [edges], which pass the corners [way], from where the run stops at one of its ends to where it does at the other. */
    private fun piecesOf(run: List<CarriedChamferContext>, way: List<Vertex>, stops: List<Stop>): List<BevelPiece> =
        run.mapIndexed { k, ctx ->
            val from = stops.first().takeIf { k == 0 }
            val to = stops.last().takeIf { k == run.lastIndex }
            BevelPiece(ctx, from?.t ?: ctx.edge.at(way[k]), to?.t ?: ctx.edge.at(way[k + 1]), listOfNotNull(from?.past, to?.past))
        }

    private fun breaksOf(pieces: List<BevelPiece>, way: List<Vertex>, stops: List<Stop>): List<BevelBreak>? {
        val joints = pieces.zipWithNext().mapIndexed { k, (one, next) -> jointAt(way[k + 1], one, next) }
        val breaks = listOf(breakAt(way.first(), stops.first(), pieces.first())) + joints + breakAt(way.last(), stops.last(), pieces.last())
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

    /** The break at [end] of [piece], where it comes to [stop]. */
    private fun breakAt(end: Vertex, stop: Stop, piece: BevelPiece): BevelBreak? {
        val borders = if (stop.flat == null && stop.past != null) {
            val across = Plane(Frame.fromZ(stop.past.point(stop.t), stop.past.derivative(stop.t).normalized()))
            piece.faces.map { section(it.surface, across, fit) }
        } else {
            bordersAt(end, piece.faces, listOf(piece.edge)).map { it?.curve }
        }
        return BevelBreak(end, borders, stop.flat, stop.past?.to(stop.t)).takeIf { null !in borders }
    }

    /** The break where the run goes on from [one] into [next] at [at]: a side with one face past it has no border there. */
    private fun jointAt(at: Vertex, one: BevelPiece, next: BevelPiece): BevelBreak? {
        val borders = one.faces.zip(next.faces) { a, b ->
            if (a === b) return@zip null
            body.edgesEnding(at).singleOrNull { a in body.facesOn(it) && b in body.facesOn(it) }?.curve ?: return null
        }
        return BevelBreak(at, borders).takeIf { body.edgesEnding(at).size == 2 + borders.count { it != null } }
    }

    /**
     * Where the run stops at the [end] of the edge of [ctx]: where both its sides come to the [flat] face, whose borders lie
     * the distance off there, or without one at the edge's own end, or past it in the faces it ends on. Null where the two
     * sides do not come to the flat face together.
     */
    private fun stopOf(ctx: CarriedChamferContext, end: Vertex, flat: Face?): Stop? {
        if (flat != null) return stopIn(flat, ctx, end)
        val next = ctx.nextFrom(end) ?: return pastEnd(ctx, end)
        return sunkStop(ctx, end, next) ?: Stop(ctx.edge.at(end), null, null)
    }

    /**
     * The stop past the [end] of the edge of [ctx], where that bends too tightly to part from [next] by the chamfer's size:
     * on round its own bend to where the bevel has sunk under the line [next] starts along.
     */
    private fun sunkStop(ctx: CarriedChamferContext, end: Vertex, next: Edge): Stop? {
        val (edge, turns) = ctx.edge to EdgeTurns(ctx)
        val at = edge.at(end)
        val own = turns.at(edge.curve, at, min(edge.start, edge.end), max(edge.start, edge.end))
        val bend = Bend.onwards(Turning(own.at, -edge.awayFrom(end), own.curvature)).takeIf { turns.leaving(own, next, end) == null }
        return bend?.let {
            val length = it.sunkBy(BevelPiece(ctx, edge.start, edge.end).depthAt(at))
            runOnShared(ctx, end, length) { by -> it.carried(end.position, by).let { on -> on to it.direction(on) } }
        }
    }

    /** The stop in [flat], whose borders at the [end] of the edge of [ctx] lie the distance off it there; null where they do not. */
    private fun stopIn(flat: Face, ctx: CarriedChamferContext, end: Vertex): Stop? {
        val edge = ctx.edge
        val sides = listOf(ctx.first, ctx.second)
        val borders = bordersAt(end, sides, listOf(edge)).filterNotNull().takeIf { it.size == sides.size } ?: return null
        val own = edge.at(end)
        if (borders.all { (it.awayFrom(end) dot edge.awayFrom(end)) < -fit.angular }) return overFlat(ctx, end, flat, borders)
        val stops = borders.zip(listOf(ctx.d1, ctx.d2)) { border, distance ->
            stopOn(edge, border, distance, edge.start + edge.end - own to own)
        }.filterNotNull().takeIf { it.size == sides.size }
        return stops?.takeIf { (one, other) -> edge.curve.point(one).distanceTo(edge.curve.point(other)) <= near }
            ?.let { Stop(it.first(), flat, null) }
    }

    /** The stop where the edge of [ctx] goes straight on past its [end] over [flat] until both sides come to its [borders]. */
    private fun overFlat(ctx: CarriedChamferContext, end: Vertex, flat: Face, borders: List<Edge>): Stop? {
        val out = -ctx.edge.awayFrom(end)
        val (one, other) = borders.zip(listOf(ctx.d1, ctx.d2)) { border, distance ->
            val aside = border.awayFrom(end).let { it - out * (it dot out) }.normalized()
            val level = Plane(Frame.fromZ(end.position + aside * distance, aside))
            border.metAhead(level, distance).map { (it - end.position) dot out }.filter { it > 0.0 }.minOrNull() ?: return null
        }
        return if (abs(one - other) <= near) runOn(ctx, end, flat, one) { end.position + out * it } else null
    }

    /**
     * The stop past the [end] of the edge of [ctx], on the line its faces' surfaces go on to share, where what is taken off
     * or filled in lies all across beyond the faces the edge ends on, however they lean, by the chamfer's size.
     */
    private fun pastEnd(ctx: CarriedChamferContext, end: Vertex): Stop? {
        val out = -ctx.edge.awayFrom(end)
        val facing = body.facesAt[end].orEmpty().filter { it !== ctx.first && it !== ctx.second }
            .minOfOrNull { (it.normalAt(end.position) dot out) * (if (ctx.convex) 1.0 else -1.0) }
        if (facing == null || facing <= fit.angular) return null
        return runOnShared(ctx, end, ctx.size + ctx.size * sqrt(1.0 - facing * facing) / facing) { by -> end.position + out * by to out }
    }

    /** The stop [length] past the [end] of the edge of [ctx], on the line its faces' surfaces share near the places and ways [ahead]. */
    private fun runOnShared(ctx: CarriedChamferContext, end: Vertex, length: Double, ahead: (Double) -> Pair<Vec3, Vec3>): Stop? {
        val (one, other) = ctx.first.surface to ctx.second.surface
        // A B-spline's surface stops at its borders.
        if (one is BSplineSurface || other is BSplineSurface) return null
        val shared = EdgeRunOn(one, other, fit)
        return runOn(ctx, end, null, length) { by ->
            val (near, way) = ahead(by)
            shared.pointBy(near, way)
                ?: fail(FailureKind.UNSUPPORTED_GEOMETRY, "the faces beside an edge part past its end", listOf(end.position))
        }
    }

    /** The stop in [flat], or in none, [length] past the [end] of the edge of [ctx], over the line through [point], so far past it. */
    private fun runOn(ctx: CarriedChamferContext, end: Vertex, flat: Face?, length: Double, point: (Double) -> Vec3): Stop {
        val own = ctx.edge.at(end)
        val outward = if (own > (ctx.edge.start + ctx.edge.end) / 2) 1.0 else -1.0
        val speed = ctx.edge.curve.derivative(own).length * outward
        val stop = own + length / speed
        val step = EdgeTurns(ctx).step(abs(stop - own), abs(speed))
        val at = { t: Double -> point((t - own) * speed) }
        val (low, high) = min(own, stop) to max(own, stop)
        val slope = { t: Double -> (max(low, t - step) to min(high, t + step)).let { (a, b) -> (at(b) - at(a)) / (b - a) } }
        return Stop(stop, flat, hermitesThrough(listOf(at to slope), low, high, fit.linear).single())
    }

    /** Where this border, run on past its far end for [past] where it is straight, crosses [level]. */
    private fun Edge.metAhead(level: Plane, past: Double): List<Vec3> {
        val on = if (curve is Line) past * 2 else 0.0
        return curveSurfaceContact(curve, min(start, end) - on, max(start, end) + on, level, fit).parameters.map(curve::point)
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
