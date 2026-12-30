package dittocad.kernel.construct

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.gradient
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex

/**
 * Curved faces moved onto their offsets by [offset], each round that runs from them into a face that stays made anew
 * between the two where they then lie ([anew]): a boss made wider under the ring that rounds its foot, the ring rolled
 * again at its radius round the wider boss. [around] gives the faces at each corner.
 */
internal class OffsetAnew(
    private val offset: OffsetMove,
    private val anew: List<RoundAnew>,
    private val around: (Vertex) -> List<Face>,
    private val tolerance: Tolerance,
) : SurfaceMove {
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

        override fun cornerAt(vertex: Vertex): Vec3? = crossed(around(vertex), vertex.position)

        /**
         * Where two of the lines cross that the rounds made anew round the corner at [p] touch their walls along; null
         * where none do.
         */
        fun crossed(faces: List<Face>, p: Vec3): Vec3? {
            val near = p + (faces.map { gone(it, p) }.maxByOrNull { it.length } ?: return null)
            val lines = edgesAt(faces, p).mapNotNull { (edge, on) -> lineOf(edge, on.first, on.second) }
            return lines.flatMapIndexed { i, one -> lines.drop(i + 1).map { one to it } }
                .firstNotNullOfOrNull { (one, other) -> crossingOf(one, other, near, tolerance) }
        }

        /** The line [a] and [b] now touch along, where one is a round made anew along the other. */
        private fun lineOf(edge: Edge, a: Face, b: Face): Curve? = when {
            a.name in done && rounds[a.name] !is BallAnew && rolledOn(a, b) ->
                done.getValue(a.name).touching(edge, b, surfaceOf(b))
            b.name in done && rounds[b.name] !is BallAnew && rolledOn(b, a) ->
                done.getValue(b.name).touching(edge, a, surfaceOf(a))
            else -> null
        }
    }

    private val placed: Placed by lazy { Placed(made) }

    /** The edges two of [faces] share that end at [p], each with the two. */
    private fun edgesAt(faces: List<Face>, p: Vec3): List<Pair<Edge, Pair<Face, Face>>> {
        val byEdge = LinkedHashMap<Edge, MutableList<Face>>()
        for (face in faces) collectEdgesAt(face, p, byEdge)
        return byEdge.entries.mapNotNull { (edge, owners) ->
            owners.takeIf { it.size == 2 }?.let { (a, b) -> edge to (a to b) }
        }
    }

    private fun collectEdgesAt(face: Face, p: Vec3, byEdge: MutableMap<Edge, MutableList<Face>>) {
        val tol = tolerance.linear
        for (loop in face.loops) {
            for (use in loop.coedges) {
                val edge = use.edge
                if (edge.startVertex.position.distanceTo(p) > tol && edge.endVertex.position.distanceTo(p) > tol) continue
                val owners = byEdge.getOrPut(edge) { ArrayList(2) }
                if (face !in owners) owners.add(face)
            }
        }
    }

    /**
     * The corner at [p] of [faces] at one side of a round's end whose other side lies where two lines cross: where the
     * ball that touches its wall there touches the wall here.
     */
    private fun acrossEnd(faces: List<Face>, p: Vec3): Vec3? = edgesAt(faces, p).firstNotNullOfOrNull { (edge, on) ->
        val (one, other) = on
        val round = when {
            made[one.name]?.spine != null -> one
            made[other.name]?.spine != null -> other
            else -> null
        }?.takeUnless { rolledOn(one, other) || rolledOn(other, one) }
        val wall = round?.let { faces.firstOrNull { it !== one && it !== other && rolledOn(round, it) } }
        val far = if (edge.startVertex.position.distanceTo(p) >= edge.endVertex.position.distanceTo(p)) {
            edge.startVertex
        } else {
            edge.endVertex
        }
        wall?.let { placed.cornerAt(far) }?.let { corner ->
            val spine = checkNotNull(made.getValue(round.name).spine)
            val at = spine.point(spine.parameter(corner))
            surfaceOf(wall).let { at - it.gradient(at) * it.signedDistance(at) }
        }
    }

    /** The end of a round made anew through [corner]: [edge]'s circle, square to the round's middle line there. */
    private fun RoundAnew.Made.endAt(edge: Edge, corner: Vec3): Curve =
        (edge.curve as? Circle)?.takeIf { spine != null }?.let { sectionOf(it.frame, standsFor, corner) } ?: section(edge, null)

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
    override fun smooth(edge: Edge, a: Face, b: Face, start: Vec3, end: Vec3): Curve =
        touchingLine(edge, a, b) ?: (made[a.name] ?: made[b.name])?.endAt(edge, start) ?: offset.smooth(edge, a, b, start, end)

    /**
     * A corner on a round made anew lies where two lines the faces there touch along cross, or across the round's end from
     * such a corner; else on the line the round and a face it runs between now touch along: where the edge
     * that face has with a third that stays crosses that line, as another round's rail does, or else where [p] lay along it. Of
     * two rounds there, one of them rolled along the other, the one rolled last says.
     */
    override fun cornerCarried(faces: List<Face>, p: Vec3): Vec3? {
        if (faces.none { it.name in rounds }) return null
        (placed.crossed(faces, p) ?: acrossEnd(faces, p))?.let { return it }
        val anew = faces.filter { it.name in rounds }
        return anew.sortedBy { round -> anew.any { it !== round && rolledOn(it, round) } }.firstNotNullOfOrNull { round ->
            faces.firstOrNull { it !== round && rolledOn(round, it) }?.let { beside -> onRound(round, beside, faces, p) }
        }
    }

    /** Whether [round], made anew, runs along [beside]. */
    private fun rolledOn(round: Face, beside: Face): Boolean = rounds[round.name]?.touches(beside) == true

    /** The corner at [p] of [faces] where [round], made anew, touches [beside]. */
    private fun onRound(round: Face, beside: Face, faces: List<Face>, p: Vec3): Vec3 {
        val made = made.getValue(round.name)
        val besideEdges = beside.edges.toCollection(LinkedHashSet())
        val rail = round.edges.firstOrNull { it in besideEdges }?.let { made.touching(it, beside, surfaceOf(beside)) }
        val kept = if (stays(beside)) {
            faces.firstNotNullOfOrNull { third ->
                if (!isKeptThird(third, round, beside)) {
                    null
                } else {
                    third.edges.filter { it in besideEdges }.minByOrNull { it.distanceTo(p) }
                }
            }
        } else {
            null
        }
        val crossing = kept?.let { edge -> rail?.let { crossingOf(it, edge.curve, p, tolerance) } }
        return crossing ?: made.footNear(p, surfaceOf(beside))
    }

    private fun isKeptThird(third: Face, round: Face, beside: Face): Boolean =
        third !== round && third !== beside && third.name !in rounds && stays(third)

    private fun stays(face: Face): Boolean = surfaceOf(face) == face.surface

    /**
     * The line a round made anew touches a face it runs between along, where a file fitted the two there a little off
     * smooth; the offset's seams between pieces moved alike. None at any other edge of a round made anew: where the two
     * meet smoothly, [smooth] says.
     */
    override fun curveCarried(edge: Edge, a: Face, b: Face): Curve? = when {
        a.name !in rounds && b.name !in rounds -> offset.curveCarried(edge, a, b)
        smoothAlong(edge, a, b, tolerance) -> null
        else -> touchingLine(edge, a, b)
    }

    /** The line [a] and [b] now touch along, where one is a round made anew along the other. */
    private fun touchingLine(edge: Edge, a: Face, b: Face): Curve? = when {
        rolledOn(a, b) -> made.getValue(a.name).touching(edge, b, surfaceOf(b))
        rolledOn(b, a) -> made.getValue(b.name).touching(edge, a, surfaceOf(a))
        else -> null
    }
}
