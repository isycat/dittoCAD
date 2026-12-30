package dittocad.kernel.blend

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.facesSince
import kotlin.concurrent.Volatile
import kotlin.math.PI

/**
 * Where a blend's cut goes on past the [ends] of its edges, which it stopped short at inside the solid: a straight one
 * as far as the solid goes on under it, and a turned one by its size [times] over.
 */
internal class CutOnward(private val ends: Set<Vertex> = emptySet(), val times: Int = 1, val held: Boolean = false) {
    /** Whether a cut goes on past no end: the first one made. */
    val isNone: Boolean get() = ends.isEmpty()

    operator fun contains(end: Vertex): Boolean = end in ends

    /**
     * On from the ends [left] standing too, twice as far round an arc; null where that is no further: each straight end
     * already goes on, and each arc half way round to its other end.
     */
    fun further(left: Set<Vertex>, wedges: List<Wedge>): CutOnward? {
        if (ends.isEmpty() && left.all { end -> wedges.any { it.runsAgain(end) } }) return CutOnward(left, times, held = true)
        if (held) return CutOnward(ends + left, 2 * times)
        val more = left.any { end -> end !in ends || wedges.any { it.runsAgain(end) } }
        return if (more) CutOnward(ends + left, 2 * times) else null
    }

    private fun Wedge.runsAgain(end: Vertex): Boolean {
        val circle = edge.curve as? Circle ?: return false
        val gap = 2 * PI - (edge.end - edge.start)
        return (edge.startVertex === end || edge.endVertex === end) && 2 * times * size / circle.radius < gap / 2
    }
}

/** The [edge] the line of straight [piece] runs on along past its [end], the part of the line its cut may go on over. */
internal class RunOn(val piece: Wedge, private val end: Vertex, private val edge: Edge) {
    /** Whether [face] of the blend reaches no further past the end than the edge there does, and the blend's size. */
    fun holds(face: Face): Boolean {
        val way = checkNotNull(edge.otherVertex(end)).position - end.position
        return face.edges.flatMap { listOf(it.startVertex, it.endVertex) }
            .all { ((it.position - end.position) dot way.normalized()) <= way.length + piece.size }
    }
}

/** Whether this wedge's cut can be carried on past its edge's ends, or held at them: along a line or round a circle. */
internal val Wedge.goesOn: Boolean get() = edge.curve is Line || edge.curve is Circle

/** What a swept section's two ends are named after the blend, along a line and round a circle. */
private val ENDS = setOf("bottom", "top", "start", "end")

/** Each of [wedges] with the end of its edge its cutter's own end is left standing at in [cut], its faces named after [blendName]. */
internal fun endsLeftBy(
    cut: Body,
    wedges: List<Wedge>,
    blendName: (Wedge) -> FaceName,
    faces: List<Face> = cut.faces,
): List<Pair<Wedge, Vertex>> {
    if (wedges.isEmpty() || faces.isEmpty()) return emptyList()
    val prefixes = wedges.map { it to "${blendName(it).value}." }
    return faces.flatMap { face ->
        CutOnwardWork.faceChecks++
        val name = face.name.value
        prefixes.mapNotNull { (wedge, blend) ->
            name.removePrefix(blend)
                .takeIf { it !== name && it.substringBefore('~') in ENDS }
                ?.let {
                    val end = listOf(wedge.edge.startVertex, wedge.edge.endVertex).minBy { face.bounds.center.distanceTo(it.position) }
                    wedge to end
                }
        }
    }.distinct()
}

/** The ends of [endsLeftBy] but for those at the split of an edge drawn in pieces, where a blend of one piece ends. */
internal fun Body.endsStanding(cut: Body, wedges: List<Wedge>, blendName: (Wedge) -> FaceName, tolerance: Tolerance) =
    endsLeftBy(cut, wedges.filterNot { it.concave }, blendName, cut.facesSince(this)).filterNot { (piece, end) ->
        splitsAt(piece, end, tolerance)
    }

/** Whether the edge of [piece] is one piece of an edge drawn in several, the next of them starting at [end] ([splitAt]). */
internal fun Body.splitsAt(piece: Wedge, end: Vertex, tolerance: Tolerance): Boolean =
    edgesEnding(end).any { it !== piece.edge && splitAt(piece.edge, it, end, tolerance) }

/**
 * Whether [cut], with convex [wedges] cut from this body, took past an end of one's edge some of the next edge on its
 * line, sharp or rounded, as that of the block across a groove: one between two faces of this body in line with the
 * edge's own, not both of them its own. The blends' faces are named after [blendName] of their wedge.
 */
internal fun Body.takesNext(cut: Body, wedges: List<Wedge>, blendName: (Wedge) -> FaceName, tolerance: Tolerance): Boolean =
    wedges.any { wedge ->
        val beside = facesAt[wedge.edge.startVertex].orEmpty() + facesAt[wedge.edge.endVertex].orEmpty()
        val reached = cut.facesCalled(blendName(wedge)).flatMap(cut::facesBeside).flatMapTo(LinkedHashSet()) { it.origins + it.name }
            .flatMap(::facesCalled)
        val (first, second) = listOf(wedge.first, wedge.second).map { own ->
            reached.filter { it.surface.coincidesWith(own.surface, tolerance, wedge.edge.midpoint) }
        }
        first.any { a -> second.any { b -> (a !in beside || b !in beside) && meetAlong(a, b) } }
    }

/** Whether [a] and [b] share an edge of this body, or a round lies between them. */
private fun Body.meetAlong(a: Face, b: Face): Boolean =
    facesBeside(a).let { round -> b in round || facesBeside(b).any { it.surface !is Plane && it in round } }

/** Counted face checks in [endsLeftBy], deterministic on every machine. */
internal object CutOnwardWork {
    @Volatile
    var faceChecks = 0L
}
