package dittocad.kernel.blend

import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * How the wedge of an outside edge narrows to nothing beside [next], the edge it runs on into past [end]: moved along that
 * edge, its section rises out of the body by the square of the way gone, and is out of it halfway along [next], or as far on
 * as the chamfer's [size] where that is nearer.
 */
internal class NarrowingBeside(private val next: Edge, private val end: Vertex, size: Double) {
    private val from = if (next.startVertex === end) next.start else next.end
    private val half = (next.start + next.end) / 2 - from
    private val speed = next.curve.derivative(from).length
    private val reach = min(size, abs(half) * speed)

    /** How far past the end the wedge goes: to where it has risen as far again as the edge lies from its bevel. */
    val past: Double = reach * sqrt(2.0)

    /** The section [by] past the end, whose own is [last], its first two corners on the bevel. */
    fun section(last: Triple<Vec3, Vec3, Vec3>, by: Double): Triple<Vec3, Vec3, Vec3> {
        val along = (last.second - last.first).normalized()
        val corner = end.position - last.first
        val depth = corner - along * (corner dot along)
        val on = next.curve.point(from + (if (half < 0.0) -by else by) / speed) - next.curve.point(from)
        return last.mapEach { it + on + depth * ((by / reach) * (by / reach)) }
    }
}

/** The faces the edge ends at whose surfaces, carried on, would cut the bevel narrower there: it runs on over them instead. */
internal fun CarriedChamferContext.facesAcrossTheBevel(): Set<Face> {
    val piece = BevelPiece(this, edge.start, edge.end)
    val near = max(fit.linear, body.fit)
    return listOf(edge.start to edge.startVertex, edge.end to edge.endVertex).flatMapTo(LinkedHashSet()) { (t, end) ->
        val at = body.facesAt[end].orEmpty().ifEmpty { return@flatMapTo emptyList() }
        val feet = piece.feetAt(t)
        at.filter { face -> feet.any { face.isPassedBy(it, near) } }
    }
}
