package dittocad.kernel.construct

import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.gradient
import dittocad.kernel.math.Transform
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.LOOSEST_FIT
import kotlin.math.abs

/**
 * [piece], a sliver a file cut from the end of the round [whole], made anew as all of that round is. The sliver may end
 * a hair short of a face the round runs between, one of [sides], on the face beyond it: its edge there goes with the round.
 */
internal class PieceAnew(val whole: RoundAnew, private val piece: Face, private val sides: List<Face>, private val tolerance: Tolerance) :
    RoundAnew {
    override val face: FaceName get() = piece.name

    /** The two arcs across the round the sliver lies between, its longest edges. */
    private val arcs: List<Edge> = piece.edges.sortedByDescending { it.startVertex.position.distanceTo(it.endVertex.position) }.take(2)

    override fun touches(face: Face): Boolean = whole.touches(face) || endsBeside(face)

    /** Whether the sliver runs along [face], none of those its round runs between. */
    fun endsBeside(face: Face): Boolean = !whole.touches(face) && face.edges.any { it in piece.edges && it !in arcs }

    override fun made(placing: RoundAnew.Placing): RoundAnew.Made = Sliver(whole.made(placing), placing)

    private inner class Sliver(private val made: RoundAnew.Made, private val placing: RoundAnew.Placing) : RoundAnew.Made by made {
        override fun touching(edge: Edge, beside: Face, on: Surface): Curve {
            if (whole.touches(beside)) return made.touching(edge, beside, on)
            return carried(edge, on) ?: sides.minBy { abs(it.surface.signedDistance(edge.midpoint)) }
                .let { side -> made.touching(edge, side, placing.surfaceOf(side)) }
        }

        /** [edge]'s curve taken to where the round's own points beside it go, laid on [on]; null where it then leaves [on]. */
        private fun carried(edge: Edge, on: Surface): Curve? = made.ruling(edge.midpoint)?.origin?.let { at ->
            val by = at - on.gradient(at) * on.signedDistance(at) - edge.midpoint
            edge.curve.transformed(Transform.translation(by)).takeIf { curve ->
                listOf(edge.start, edge.end).all { abs(on.signedDistance(curve.point(it))) <= maxOf(tolerance.linear, LOOSEST_FIT) }
            }
        }
    }
}
