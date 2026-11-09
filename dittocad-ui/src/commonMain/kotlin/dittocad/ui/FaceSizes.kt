package dittocad.ui

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.locate
import dittocad.numbers.Notation
import dittocad.viewport.Annotation
import dittocad.viewport.FaceKey
import kotlin.math.PI
import kotlin.math.abs

/** Which sizes a picked face shows where no definition drives them: its main ones, or each edge's own. */
enum class FaceSizes { OVERALL, EVERY_EDGE }

/**
 * A flat face's main sizes, measured on its own edges, never a size of what it came from. Its straight edges are
 * grouped by the way they run and its arcs by their circle; each group counts for as much of the outline as it takes,
 * a straight group by its longest edge, a circle by its arcs' length. The groups that count for at least half as much
 * as the first, two at most, are its main sizes: usually its two ways across, one where it is round. A straight one is
 * drawn on its longest edge, set off outwards in the face's plane, where [over] ranks its line best, then higher on
 * the screen, [up]. Null for a face that is not flat.
 */
fun mainSizes(key: FaceKey, over: (Vec3) -> Over, up: Vec3, notation: Notation): List<Annotation>? {
    val face = key.face
    val plane = face.surface as? Plane ?: return null
    val straight = face.edges.filter { it.curve is Line }.groupBy { edge ->
        val along = (edge.endVertex.position - edge.startVertex.position).normalized()
        face.edges.filter { it.curve is Line }.map { (it.endVertex.position - it.startVertex.position).normalized() }
            .first { abs(abs(it dot along) - 1) <= PARALLEL }.let { if (it.x + it.y + it.z < 0) -it else it }.rounded()
    }.values.map { group ->
        val longest = group.maxOf(::lengthOf)
        val options = group.filter { abs(lengthOf(it) - longest) <= longest * SAME }.map { edge ->
            Annotation.Span(edge.startVertex.position, edge.endVertex.position, outward(face, plane, edge), notation.length(longest))
        }
        longest to options
    }
    val round = face.edges.filter { it.curve is Circle }.groupBy { (it.curve as Circle).let { c -> c.frame.origin.rounded() to c.radius } }
        .values.map { arcs ->
            val circle = arcs.first().curve as Circle
            val sweep = arcs.sumOf { if (it.isClosed) 2 * PI else it.end - it.start }
            val size: Annotation = if (arcs.any { it.isClosed }) {
                val across = circle.frame.x * circle.radius
                Annotation.Span(
                    circle.frame.origin - across,
                    circle.frame.origin + across,
                    null,
                    "\u2300 ${notation.length(2 * circle.radius)}",
                )
            } else {
                Annotation.Radius(circle.frame.origin, arcs.maxBy { it.end - it.start }.midpoint, "R ${notation.length(circle.radius)}")
            }
            circle.radius * sweep to listOf(size)
        }
    val ranked = (straight + round).sortedByDescending { it.first }
    val first = ranked.firstOrNull()?.first ?: return emptyList()
    return ranked.filter { it.first >= first * SIGNIFICANT }.take(MOST).map { (_, options) -> best(options, over, up) }
}

/** Of [options], the one whose line [over] ranks best just beyond it, then the one set off higher on the screen. */
private fun best(options: List<Annotation>, over: (Vec3) -> Over, up: Vec3): Annotation = options.maxBy { size ->
    val span = size as? Annotation.Span
    val away = span?.away
    if (span == null || away == null) {
        0.0
    } else {
        val beyond = (span.from + span.to) * HALF + away * (span.from.distanceTo(span.to) * BEYOND_SHARE)
        over(beyond).rank * OVER_WEIGHT + (away dot up)
    }
}

/** The way out of flat [face] across [edge], in its [plane]. */
private fun outward(face: Face, plane: Plane, edge: Edge): Vec3 {
    val across = ((edge.endVertex.position - edge.startVertex.position) cross plane.frame.z).normalized()
    val probe = edge.midpoint + across * (lengthOf(edge) * PROBE)
    return if (face.locate(probe, Tolerance.DEFAULT) == Containment.OUTSIDE) across else -across
}

private fun lengthOf(edge: Edge) = edge.startVertex.position.distanceTo(edge.endVertex.position)

// A direction or a point rounded so that the same one, worked out twice, is one key.
private fun Vec3.rounded() = Vec3(round(x), round(y), round(z))

private fun round(value: Double) = kotlin.math.round(value / KEY) * KEY

private const val HALF = 0.5

// Edges this near parallel run one way; lengths this near, as a share, are one length.
private const val PARALLEL = 1e-9
private const val SAME = 1e-9

// A group counts as a main size when it counts for this share of the first; a face has at most this many.
private const val SIGNIFICANT = 0.5
private const val MOST = 2

// How far across an edge, as a share of its length, its outside is looked for; how finely keys are rounded.
private const val PROBE = 1e-3
private const val KEY = 1e-6
