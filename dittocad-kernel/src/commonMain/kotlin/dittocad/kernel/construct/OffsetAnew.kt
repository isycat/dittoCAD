package dittocad.kernel.construct

import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName

/**
 * Curved faces moved onto their offsets by [offset], each round that runs from them into a face that stays made anew
 * between the two where they then lie ([anew]): a boss made wider under the ring that rounds its foot, the ring rolled
 * again at its radius round the wider boss.
 */
internal class OffsetAnew(private val offset: OffsetMove, private val anew: List<RoundAnew>, private val tolerance: Tolerance) :
    SurfaceMove {
    private val rounds: Map<FaceName, RoundAnew> = anew.associateBy { it.face }

    // Each in turn, a round that runs between rounds made anew being made after them.
    private val made: Map<FaceName, RoundAnew.Made> by lazy {
        anew.fold(emptyMap()) { done, round -> done + (round.face to round.made(Placed(done))) }
    }

    /** Where the faces lie with the rounds [done] made anew: a face offset goes out along its normal, one that stays no way. */
    private inner class Placed(private val done: Map<FaceName, RoundAnew.Made>) : RoundAnew.Placing {
        override fun turned(face: Face): Boolean = done[face.name]?.turned == true

        override fun surfaceOf(face: Face): Surface = done[face.name]?.surface ?: offset.surfaceOf(face)

        override fun gone(face: Face, p: Vec3): Vec3 = done[face.name]?.gone(p) ?: (face.normalAt(p) * offset.distanceOf(face))
    }

    override fun surfaceOf(face: Face): Surface = made[face.name]?.surface ?: offset.surfaceOf(face)

    override fun distanceOf(face: Face): Double = made[face.name]?.distance ?: offset.distanceOf(face)

    override fun forwardOf(face: Face): Boolean = face.forward != (made[face.name]?.turned == true)

    override fun closesUp(face: Face): Boolean = offset.closesUp(face)

    override val flips: Boolean get() = offset.flips

    override val merges: Boolean get() = offset.merges

    /**
     * A smooth edge of a round made anew: along a face it runs between, where the two touch now; between two of its
     * pieces, or where it goes on as a round that stays, its section there. Any other is the offset's.
     */
    override fun smooth(edge: Edge, a: Face, b: Face, start: Vec3, end: Vec3): Curve {
        val (round, beside) = listOf(a to b, b to a).firstOrNull { (round, beside) -> round.name in made && rolledOn(round, beside) }
            ?: return (made[a.name] ?: made[b.name])?.section(edge, null) ?: offset.smooth(edge, a, b, start, end)
        return made.getValue(round.name).touching(edge, beside, surfaceOf(beside))
    }

    /**
     * A corner on a round made anew and a face it runs between lies on the line the two now touch along: where the edge
     * that face has with a third that stays crosses that line, as another round's rail does, or else where [p] lay along it. Of
     * two rounds there, one of them rolled along the other, the one rolled last says.
     */
    override fun cornerCarried(faces: List<Face>, p: Vec3): Vec3? {
        val anew = faces.filter { it.name in rounds }
        return anew.sortedBy { round -> anew.any { it !== round && rolledOn(it, round) } }.firstNotNullOfOrNull { round ->
            faces.firstOrNull { it !== round && rolledOn(round, it) }?.let { beside -> onRound(round, beside, faces, p) }
        }
    }

    /** Whether [round], made anew, runs along [beside]. */
    private fun rolledOn(round: Face, beside: Face): Boolean = rounds.getValue(round.name).touches(beside)

    /** The corner at [p] of [faces] where [round], made anew, touches [beside]. */
    private fun onRound(round: Face, beside: Face, faces: List<Face>, p: Vec3): Vec3 {
        val made = made.getValue(round.name)
        val rail = round.edges.firstOrNull { it in beside.edges }?.let { made.touching(it, beside, surfaceOf(beside)) }
        val kept = faces.filter { it !== round && it !== beside && it.name !in rounds && stays(it) && stays(beside) }
            .firstNotNullOfOrNull { third -> beside.edges.filter { it in third.edges }.minByOrNull { it.distanceTo(p) } }
        val crossing = kept?.let { edge -> rail?.let { crossingOf(it, edge.curve, p, tolerance) } }
        return crossing ?: made.footNear(p, surfaceOf(beside))
    }

    private fun stays(face: Face): Boolean = surfaceOf(face) == face.surface

    /** The offset's seams between pieces moved alike; none beside a round made anew, which says where its own edges lie. */
    override fun curveCarried(edge: Edge, a: Face, b: Face): Curve? =
        if (a.name in rounds || b.name in rounds) null else offset.curveCarried(edge, a, b)
}
