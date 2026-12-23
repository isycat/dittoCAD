package dittocad.kernel.construct

import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face

/**
 * The faces of [body] that carry a fillet on past its ends and stay where it comes off alone: a fillet that goes on
 * round a corner of the wall it runs along, or a patch a file ends it in, meeting it smoothly across its end. Such
 * a face crosses nothing, and the wedge runs on under it: where the walls then meet inside the solid past the end,
 * their corner cuts off it what stood over the wedge, and where they do not, the wedge's end is left standing
 * and the fillet is refused as before.
 */
internal class CarriedRounds(private val body: Body, private val tolerance: Tolerance) {
    /** Whether [fillet] runs smoothly on into [other] across [edge], an end of it. */
    fun on(edge: Edge, fillet: Face, other: Face): Boolean = other !== fillet && smoothAlong(edge, fillet, other, tolerance)

    /**
     * How far past the low and the high end of [along], where [face], the straight fillet [round], lies along [axis],
     * the faces that carry it on there reach: nothing where none does.
     */
    fun past(round: Round, face: Face, axis: Frame, along: ClosedFloatingPointRange<Double>): Pair<Double, Double> {
        val off = round.chain + round.sides.first + round.sides.second
        val middle = (along.start + along.endInclusive) / 2
        val place = { point: Vec3 -> (point - axis.origin) dot axis.z }
        val reach = { high: Boolean ->
            face.edges.filter { it !in round.rails && (place(it.midpoint) > middle) == high }
                .flatMap { edge -> body.facesOf[edge].orEmpty().filter { it.name !in off && on(edge, face, it) } }
                .flatMap { it.edges.flatMap(Wedges::samples) }
                .maxOfOrNull { if (high) place(it) - along.endInclusive else along.start - place(it) }
                ?.coerceAtLeast(0.0) ?: 0.0
        }
        return reach(false) to reach(true)
    }
}
