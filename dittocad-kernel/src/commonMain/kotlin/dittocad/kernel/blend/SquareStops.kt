package dittocad.kernel.blend

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.halfSpaceBox
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.facesSince
import dittocad.kernel.topology.over

/**
 * This body with the inside corner along [edge] filled by a ball of [radius] rolled over the whole of it, flat and square
 * to the edge at each end, where nothing past the end holds the ball. An end square to the ball's path ([stoppedFlat])
 * leans out over a rim that curves away from the edge, as an outer bearing race's does. Null where a face goes on past
 * an end, the ball leaves one before it, or a side of the wedge stands past its face.
 */
internal fun Body.stoppedSquare(edge: Edge, radius: Double, name: String, asked: Tolerance): Body? {
    val tolerance = asked.over(this)
    val ends = listOf(edge.startVertex to "low", edge.endVertex to "high")
    if (!ends.all { (end) -> fallsAwayPast(edge, end, tolerance) }) return null
    return outcomeOf {
        val stopped = stopsOf(edge, Section.Round(radius), name, tolerance)?.takeUnless(StoppedBall::short) ?: return@outcomeOf null
        val square = ends.fold(stopped.wedge(name, tolerance)) { wedge, (end, tag) ->
            Booleans.subtract(wedge, edge.beyond(end, wedge.bounds to radius, "$name.$tag", tolerance), tolerance).orFail()
        }
        Booleans.union(this, square, tolerance).orFail().takeIf { made ->
            made.facesSince(this).none { face -> SIDES.any { face.name.value.startsWith(name + it) } } &&
                BodyCheck.wholeSince(made, listOf(this), tolerance)
        }
    }.orNull()
}

/** What the sides of a wedge along its two faces are called after the fillet. */
private val SIDES = listOf(".first", ".second")

/** Whether every other face at the [end] of [edge] falls away from the way the edge runs out there. */
private fun Body.fallsAwayPast(edge: Edge, end: Vertex, tolerance: Tolerance): Boolean {
    val beside = facesOn(edge)
    val rims = edgesEnding(end).filter { it !== edge && facesOn(it).any { face -> face in beside } }
    val past = rims.flatMap(::facesOn).distinct() - beside.toSet()
    return past.isNotEmpty() && past.all { (it.normalAt(end.position) dot edge.awayFrom(end)) < -tolerance.angular }
}

/** The space past this edge's [end], square to it, over [bounds] and a margin. */
private fun Edge.beyond(end: Vertex, bounds: Pair<Aabb, Double>, name: String, tolerance: Tolerance): Body =
    halfSpaceBox(Plane(Frame.fromZ(end.position, -awayFrom(end))), true, bounds, name, tolerance)
        ?: fail(FailureKind.UNSUPPORTED_GEOMETRY, "a fillet's end cannot be cut square to its edge", listOf(end.position))
