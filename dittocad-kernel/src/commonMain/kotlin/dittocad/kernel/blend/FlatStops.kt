package dittocad.kernel.blend

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.over
import kotlin.math.abs
import kotlin.math.round

/**
 * This body with the inside corner along [edge] filled by a ball rolled from end to end of it, the fillet flat at each
 * end, through the edge's end and the last points where the ball touches both faces. Where the ball stays on both
 * faces, only as far as the faces round those flat ends then run on to close over them. Where it leaves one over its
 * rim just as the edge ends there ([offRim]), as between a bearing's ball and its race, nothing past the rim holds the
 * ball, and the fillet stops flat. Null at an outside corner, or where the solid so made is not sound.
 */
internal fun Body.stoppedFlat(edge: Edge, section: Section.Round, name: String, asked: Tolerance, offRim: Boolean): Body? {
    val tolerance = asked.over(this)
    return outcomeOf {
        val stopped = stopsOf(edge, section, name, tolerance)?.takeIf { offRim || !it.short } ?: return@outcomeOf null
        val short = stopped.short
        val wedge = stopped.wedge(name, tolerance)
        val filled = Booleans.union(this, wedge, tolerance).orFail().takeIf { BodyCheck.wholeSince(it, listOf(this), tolerance) }
        if (filled == null || short) return@outcomeOf filled
        MadeUpEnds(this, listOf(edge), section.radius, name, tolerance).off(filled).takeUnless { it.showsCutter(this, name) }
    }.orNull()
}

/** The [ball] rolled along an edge that fills its inside corner, from [low] to [high] on its path. */
internal class StoppedBall(private val ball: RollingBall, private val low: Stop, private val high: Stop) {
    val short = low.short || high.short

    /** What the ball fills between its faces, ended flat square to its path. */
    fun wedge(name: String, tolerance: Tolerance): Body {
        val blend = FaceName(listOf(ball.first, ball.second).map { it.name.value }.sorted().joinToString("|", "$name[", "]"))
        return CarriedPipeWedge(ball, name, blend, tolerance, useSpline = false)
            .wedge(low.at, high.at, low.end.position to high.end.position)
    }
}

/** The ball of [section] rolled along [edge] with where it stops at each end; null at a closed edge or an outside corner. */
internal fun Body.stopsOf(edge: Edge, section: Section.Round, name: String, tolerance: Tolerance): StoppedBall? {
    if (edge.isClosed || facesOn(edge).size != 2) return null
    val uses = facesOn(edge).map { face -> face to face.loops.flatMap(Loop::coedges).first { it.edge === edge } }
    val ball = RollingBall(edge, uses, section, name, tolerance).takeUnless { it.convex } ?: return null
    val ends = listOf(edge.startVertex, edge.endVertex).mapNotNull { stopOf(ball, it, tolerance) }.sortedBy(Stop::at)
    return if (ends.size < 2) null else StoppedBall(ball, ends.first(), ends.last())
}

/** The fillet of the one of [edges] stopped flat where its ball leaves a face's rim, as [swept] along it said it does; null at any other. */
internal fun Body.offItsRim(edges: List<Edge>, section: Section, swept: Outcome<Body>, name: String, tolerance: Tolerance): Body? =
    edges.singleOrNull()?.takeIf { section is Section.Round && (swept as? Outcome.Failed)?.failure?.message == NOT_REACHING }
        ?.let { stoppedFlat(it, section as Section.Round, name, tolerance, offRim = true) }

/** Where on its path a ball last touches both faces on its way to the edge's [end], and whether that is [short] of the end. */
internal class Stop(val at: Double, val end: Vertex, val short: Boolean)

/**
 * Where a [ball] rolled along an edge of this body last touches both its faces on its way from the edge's middle to its
 * [end]: there, or where its contact with one crosses that face's rim before. Null where it does not touch
 * both in the middle, or crosses no rim.
 */
private fun Body.stopOf(ball: RollingBall, end: Vertex, tolerance: Tolerance): Stop? {
    val path = ball.path
    val middle = path.parameter(ball.edge.midpoint)
    val beside = { point: Vec3 -> path.parameter(point).let { at -> path.period?.let { at + it * round((middle - at) / it) } ?: at } }
    val at = beside(end.position)
    val leftAt = { t: Double ->
        listOf(ball.first, ball.second).filter { face ->
            face.locate(ball.contactOn(face).let { it.point(it.parameter(path.point(t))) }, tolerance) == Containment.OUTSIDE
        }
    }
    val left = leftAt(at)
    return when {
        leftAt(middle).isNotEmpty() -> null
        left.isEmpty() -> Stop(at, end, short = false)
        else -> left.map { face ->
            val rims = face.edges.filter { it !== ball.edge && (it.startVertex === end || it.endVertex === end) }
            val over = rims.singleOrNull()?.let { rim -> facesOn(rim).singleOrNull { it !== face } } ?: return null
            beside(crossingNear(ball.contactOn(face), over.surface, path.point(at), ball.size, tolerance))
        }.minBy { abs(it - middle) }.let { Stop(it, end, short = true) }
    }
}
