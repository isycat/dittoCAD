package dittocad.kernel.blend

import dittocad.kernel.diagnostics.Failure
import dittocad.kernel.diagnostics.FailureException
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.extendedTo
import dittocad.kernel.geometry.hasBorder
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.carriedBody
import kotlin.concurrent.Volatile

internal fun Outcome<Body>.retryAtEnds(body: Body, edges: List<Edge>, radius: Double, blend: (Body) -> Body): Body {
    if (this !is Outcome.Failed || failure.trace != null || !failure.isLiftableByContinuedEnds()) return orFail()
    val retry = outcomeOf {
        body.continuedEnds(edges, radius)?.let { grown ->
            ContinuedEndsWork.retried()
            blend(grown)
        }
    }
    if (retry is Outcome.Failed && retry.failure.trace != null) throw FailureException(retry.failure)
    return retry.orNull() ?: orFail()
}

private fun Failure.isLiftableByContinuedEnds(): Boolean = message != BALL_DOES_NOT_FIT_BY_ENDS &&
    !message.startsWith(BALL_DOES_NOT_FIT_BETWEEN) &&
    !message.startsWith(BALL_REACHES_BESIDE) &&
    message != RUNS_ON_UNBLENDED &&
    message != UNEQUAL_CORNER &&
    message != MORE_THAN_ONE_RIM

private const val BALL_DOES_NOT_FIT_BY_ENDS = "a blend's ball does not fit inside a curved face it rolls on"
private const val BALL_DOES_NOT_FIT_BETWEEN = "the fillet's ball does not fit between "
private const val BALL_REACHES_BESIDE = "the fillet is too large for this edge: its ball reaches "

/** End-continuation blend retries run after a failure ([retryAtEnds]): counted, never timed. */
internal object ContinuedEndsWork {
    @Volatile
    var retries: Long = 0L
        private set

    fun retried() {
        retries++
    }
}

/**
 * This, a fillet of [edges] of [body], or where it leaves a crease [body] did not have, the fillet of [body] with the
 * splines at its ends continued ([continuedEnds]), if that leaves none and lies no further off its faces than the file: a
 * file's spline trimmed right at a corner can hold the fillet's end only aslant.
 */
internal fun Body.smoothAtEnds(body: Body, edges: List<Edge>, radius: Double, blend: (Body) -> Body): Body {
    if (!CarriedCut.hasNewShallowAngle(body, this)) return this
    val grown = body.continuedEnds(edges, radius) ?: return this
    return outcomeOf { blend(grown) }.orNull()
        ?.takeIf { it.fit <= maxOf(body.fit, LOOSEST_FIT) && !CarriedCut.hasNewShallowAngle(body, it) } ?: this
}

internal fun Body.continuedEnds(edges: List<Edge>, radius: Double): Body? {
    val supports = edges.flatMapTo(mutableSetOf(), ::facesOn)
    val ends = edges.flatMap { listOf(it.startVertex, it.endVertex) }.groupingBy { it }.eachCount().filterValues { it == 1 }
    val adjoining = ends.keys.flatMap { vertex ->
        edgesEnding(vertex).flatMap(::facesOn).distinct().filter { it !in supports && it.surface is BSplineSurface }.map { it to vertex }
    }
    val changed = adjoining.groupBy({ it.first }, { it.second }).mapNotNull { (face, vertices) ->
        val surface = face.surface as BSplineSurface
        val corners = vertices.map { surface.parameters(it.position) }
        val grown = surface.continued(corners.map { it.x }, corners.map { it.y }, radius) ?: return@mapNotNull null
        face to listOf(Face(grown, face.forward, face.loops, face.name, face.origins))
    }.toMap()
    return changed.takeIf { it.isNotEmpty() }?.let { carriedBody(this, it, emptyList()) }
}

/**
 * This body with the faces beside [edge] that end at their borders run on [by] that much past them at both its ends. Only
 * rational B-splines are: those write arcs, which run on as the same round, where the polynomials of any other bend away
 * from the wall they follow. Null where a face is of another surface with borders; this body where none has any.
 */
internal fun Body.roundsRunOn(edge: Edge, by: Double): Body? {
    val run = facesOn(edge).filter { it.surface.hasBorder }.associateWith { face ->
        val round = (face.surface as? BSplineSurface)?.takeIf { it.weights != null } ?: return null
        val ends = listOf(edge.startVertex, edge.endVertex).map { round.parameters(it.position) }
        val on = round.ranOn(ends.map { it.x }, ends.map { it.y }, by) ?: round
        listOf(Face(on, face.forward, face.loops, face.name, face.origins))
    }
    return if (run.isEmpty()) this else carriedBody(this, run, emptyList())
}

// At a reentrant corner the ball centres meet past the foot of the wall, on its continuation.
internal fun BSplineSurface.pastFoot(start: Vec2, end: Vec2, reach: Double): BSplineSurface? = outcomeOf {
    when {
        singleRulingV() && start.y == end.y && spanU.joins(start.x, end.x) -> ranOn(listOf(start.x, end.x), emptyList(), reach)
        singleRulingU() && start.x == end.x && spanV.joins(start.y, end.y) -> ranOn(emptyList(), listOf(start.y, end.y), reach)
        else -> null
    }
}.orNull()

// A linear ruling continues without a pole if its homogeneous weights do not decrease past the end.
internal fun BSplineSurface.pastRuling(at: Vec2, other: Vec2, radius: Double): BSplineSurface? = when {
    at.x == other.x && singleRulingV() && spanV.joins(at.y, other.y) &&
        weights.orEmpty().all { growsToward(it.first(), it.last(), at.y == spanV.start) } -> ranOn(emptyList(), listOf(at.y), radius)
    at.y == other.y && singleRulingU() && spanU.joins(at.x, other.x) &&
        columnsGrow(weights.orEmpty(), at.x == spanU.start) ->
        ranOn(listOf(at.x), emptyList(), radius)
    else -> null
}

private fun BSplineSurface.singleRulingV(): Boolean = degreeV == 1 && net.first().size == 2

private fun BSplineSurface.singleRulingU(): Boolean = degreeU == 1 && net.size == 2

private fun ClosedFloatingPointRange<Double>.joins(a: Double, b: Double): Boolean =
    (a == start && b == endInclusive) || (a == endInclusive && b == start)

private fun columnsGrow(rows: List<List<Double>>, start: Boolean): Boolean =
    rows.isEmpty() || rows.first().indices.all { growsToward(rows.first()[it], rows.last()[it], start) }

private fun growsToward(first: Double, last: Double, start: Boolean): Boolean = if (start) first >= last else last >= first

/** This surface run on as [ranOn] does, where it is a polynomial one open both ways; null otherwise. */
internal fun BSplineSurface.continued(us: List<Double>, vs: List<Double>, radius: Double): BSplineSurface? =
    if (weights != null || periodU != null || periodV != null) null else ranOn(us, vs, radius)

/**
 * This surface run on by [radius] past its borders nearest [us] and [vs], by its end spans' own polynomials; null where it
 * has none to go past. A direction it closes on itself in has none.
 */
internal fun BSplineSurface.ranOn(us: List<Double>, vs: List<Double>, radius: Double): BSplineSurface? {
    val columns = net.first().indices.map { j -> BSplineCurve(degreeU, knotsU, net.map { it[j] }, weights?.map { it[j] }) }
    val along = if (periodU == null) columns.past(us, radius) else columns
    val rows = along.first().points.indices.map { i ->
        BSplineCurve(degreeV, knotsV, along.map { it.points[i] }, weights?.let { _ -> along.map { it.weights.orEmpty()[i] } })
    }
    val across = if (periodV == null) rows.past(vs, radius) else rows
    if (along === columns && across === rows) return null
    return copy(
        knotsU = along.first().knots,
        knotsV = across.first().knots,
        net = across.map { it.points },
        weights = weights?.let { across.map { it.weights.orEmpty() } },
    )
}

private fun List<BSplineCurve>.past(parameters: List<Double>, radius: Double): List<BSplineCurve> {
    val first = first()
    val ends = parameters.map { it - first.from > first.to - it }.distinct().sorted()
    return ends.fold(this) { curves, high ->
        val end = if (high) first.to else first.from
        val speed = curves.minOf { it.derivative(end).length }
        if (speed == 0.0) return@fold curves
        val target = end + (if (high) radius else -radius) / speed
        if (target.isFinite()) curves.map { it.extendedTo(target) } else curves
    }
}
