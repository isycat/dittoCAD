package dittocad.kernel.blend

import dittocad.kernel.geometry.Circle
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import kotlin.math.PI

/**
 * Where a blend's cut goes on past the [ends] of its edges, which it stopped short at inside the solid: a straight one
 * as far as the solid goes on under it, and a turned one by its size [times] over.
 */
internal class CutOnward(private val ends: Set<Vertex> = emptySet(), val times: Int = 1, val held: Boolean = false) {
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

/** What a swept section's two ends are named after the blend, along a line and round a circle. */
private val ENDS = setOf("bottom", "top", "start", "end")

/** The ends of [wedges]' edges at which a cutter's own end is left standing in [cut], its faces named after [blendName]. */
internal fun endsLeft(cut: Body, wedges: List<Wedge>, blendName: (Wedge) -> FaceName): Set<Vertex> =
    endsLeftBy(cut, wedges, blendName).mapTo(LinkedHashSet()) { it.second }

/** Each of [wedges] with the end of its edge its cutter's own end is left standing at in [cut] ([endsLeft]). */
internal fun endsLeftBy(cut: Body, wedges: List<Wedge>, blendName: (Wedge) -> FaceName): List<Pair<Wedge, Vertex>> =
    wedges.flatMap { wedge ->
        val blend = "${blendName(wedge).value}."
        cut.faces.filter { it.name.value.startsWith(blend) && it.name.value.removePrefix(blend).substringBefore('~') in ENDS }
            .map { face -> listOf(wedge.edge.startVertex, wedge.edge.endVertex).minBy { face.bounds.center.distanceTo(it.position) } }
            .map { end -> wedge to end }
    }.distinct()
