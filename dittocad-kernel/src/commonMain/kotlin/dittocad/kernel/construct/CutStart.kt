package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.over
import dittocad.kernel.topology.spanAlong
import kotlin.concurrent.Volatile

internal object CutStartWork {
    @Volatile
    var targetFacesChecked = 0L
        internal set
}

/** Where a cut begins on a hollow face it touches: a bore's wall, from the plane tangent to it. */
object CutStart {
    /**
     * How far behind its start a cut by [tool], begun on the plane of [start] and going along its normal, has to begin
     * to open through the face of [target] that plane touches: the wall of a hollow rises on both sides of where the
     * plane touches it, so a cut begun there leaves the material between them over its start, and a cavity closed off.
     * Halfway from the top of that material to what stands over it across the hollow. Null where the cut opens as it is,
     * where the plane lies inside the material and touches nothing, and where what covers the start is more than the
     * hollow's own walls. A wall whose reach only a search would find, as a B-spline's, is not read.
     */
    fun behind(target: Body, tool: Body, start: Frame, tolerance: Tolerance = Tolerance.DEFAULT): Double? {
        val hollow = Hollow(target, start, tolerance)
        return tool.faces.filter(hollow::starts).filter(hollow::mayCover).mapNotNull { hollow.behind(it, tool) }.maxOrNull()
    }
}

/** [target] as a cut begun on the plane of [start], going along its normal, meets it. */
private class Hollow(private val target: Body, start: Frame, private val tolerance: Tolerance) {
    private val along = start.z
    private val level = start.origin dot along
    private val within = tolerance.over(target).linear

    /** Whether [cap], a face of the cut, lies on the plane it begins on. */
    fun starts(cap: Face): Boolean = cap.surface is Plane && cap.spanAlong(along)?.let(::isFlat) == true

    /** Whether some curved face near [cap] lies behind the plane and reaches it, as the wall of a hollow it touches does. */
    fun mayCover(cap: Face): Boolean = target.facesMeeting(cap.bounds, within).any { face ->
        CutStartWork.targetFacesChecked += 1L
        face.surface !is Plane && face.bounds.overlaps(cap.bounds, within) && face.spanAlong(along)?.let(::reaches) == true
    }

    /** [CutStart.behind] for the one start [cap] of [tool]. */
    fun behind(cap: Face, tool: Body): Double? {
        val (pocket, others) = columnOver(cap, tool)?.shells?.partition { shell -> shell.any { isPast(it) } } ?: return null
        val spans = pocket.flatten().filterNot { wall -> wall.origins.any { it.value.startsWith(COLUMN) } }.map { it.spanAlong(along) }
        val walls = spans.filterNotNull().filter { it.start <= level + within }
        val covered = null !in spans && walls.filter { it.endInclusive <= level + within }.let { it.isNotEmpty() && it.all(::reaches) }
        if (!covered) return null
        val top = level - walls.minOf { it.start }
        val across = others.flatten().mapNotNull { it.spanAlong(along)?.endInclusive }.maxOrNull()?.let { level - it }
        return (top + (across?.takeIf { it > top } ?: (top + top))) / 2
    }

    /** What the target has in the column through [cap]: as deep as [tool] goes, and out the other way past the whole target. */
    private fun columnOver(cap: Face, tool: Body): Body? = Prisms.outline(cap, tolerance).orNull()?.let { (drawn, profile) ->
        val out = maxOf(target.bounds.reachAlong(drawn.origin, -along), 0.0) + (target.bounds.max - target.bounds.min).length
        val deep = tool.bounds.reachAlong(drawn.origin, along)
        Prisms.of(drawn.copy(origin = drawn.origin - along * out), profile, -(out + deep), COLUMN, tolerance).orNull()
    }?.let { Booleans.intersect(target, it, tolerance).orNull() }

    private fun isPast(face: Face): Boolean = face.spanAlong(along)?.let { it.endInclusive > level + within } == true

    private fun isFlat(span: ClosedFloatingPointRange<Double>) = span.start >= level - within && span.endInclusive <= level + within

    private fun reaches(span: ClosedFloatingPointRange<Double>) =
        span.start < level - within && span.endInclusive in level - within..level + within

    private companion object {
        const val COLUMN = "column"
    }
}
