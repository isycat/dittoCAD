package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.carriedPast
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.facesCalledAny
import dittocad.kernel.topology.over

/** A fillet rolled over an end of one taken off, that would leave a crease run on, goes: the two fillets beside it run on until they meet. */
internal class MeetingRounds(private val body: Body, private val gone: Face, private val under: FaceName, asked: Tolerance) {
    private val tolerance = asked.over(body)
    private val borders = RoundBorders(tolerance)
    private val runs = EdgeRuns(body, tolerance)
    private val gap = GapRim(body, gone, tolerance)

    /** The [fillet] between the face under both and [wall], its edge along each ending round the gap. */
    private inner class Beside(val fillet: Face, val wall: Face, val foot: Pair<Edge, Vertex>, val rail: Pair<Edge, Vertex>) {
        val surface: Surface = (fillet.surface as? BSplineSurface)
            ?.carriedPast(listOf(foot.second.position, rail.second.position), gone.bounds.size.length) ?: fillet.surface

        fun railOn(other: Surface, near: Vec3 = rail.second.position): Vec3 = runs.nearest(rail.first.curve, other, near) ?: unmet()
    }

    fun closed(): Body {
        val rim = gap.turns.firstOrNull { gap.beyond(it.first()).name == under } ?: unmet()
        val beside = rim.map(gap::beyond)
        val (one, wall) = (beside.getOrNull(1) ?: unmet()) to (beside.getOrNull(2) ?: unmet())
        val (facing, two) = beside.takeLast(2)
        if (beside != listOf(beside.first(), one, wall, facing, two)) unmet()
        val spokes = rim.indices.map { spoke(rim, beside, it) }
        val (last, first, second, sharp) = spokes
        return closed(sharp, Beside(one, wall, first, second), Beside(two, facing, last, spokes.last()))
    }

    private fun spoke(rim: List<Coedge>, beside: List<Face>, at: Int): Pair<Edge, Vertex> =
        gap.fan(rim[at].startVertex, beside[(at + rim.lastIndex) % rim.size], beside[at]).edges.singleOrNull() ?: unmet()

    private fun closed(sharp: Pair<Edge, Vertex>, one: Beside, two: Beside): Body {
        val from = sharp.first.run { if (startVertex === sharp.second) endVertex else startVertex }.position
        val stops = listOf(one to one.railOn(two.wall.surface), two to two.railOn(one.wall.surface))
        val (near, far) = stops.sortedBy { (_, stop) -> stop.distanceTo(from) }
        val (first, later) = near.first to far.first
        val tip = Vertex(near.second)
        val turn = if (far.second.distanceTo(tip.position) <= tolerance.linear) tip else Vertex(later.railOn(first.surface, far.second))
        val heel = Vertex(heel(first.foot.first, later.foot.first))
        val ends = listOf(sharp to tip, first.rail to tip, later.rail to turn, first.foot to heel, later.foot to heel)
        val added = LinkedHashMap<Face, MutableList<Edge>>()
        fun meet(face: Face, surface: Surface, start: Vertex, end: Vertex) {
            val crossed = borders.crossing(first.surface, surface, start, end)?.let { borders.between(it, start, end)?.edge }
            val edge = crossed ?: borders.touching(first.surface, surface, start, end) ?: unmet()
            listOf(first.fillet, face).forEach { added.getOrPut(it) { ArrayList() } += edge }
        }
        if (turn !== tip) meet(later.wall, later.wall.surface, tip, turn)
        meet(later.fillet, later.surface, turn, heel)
        return gap.rebuilt(
            ends.associate { (spoke, to) -> spoke.first to (runs.ended(spoke.first, spoke.second, to) ?: unmet()) },
            added,
            listOf(first, later).associate { it.fillet to it.surface },
        )
    }

    private fun heel(one: Edge, other: Edge): Vec3 {
        val at = curvesCrossing(one.curve, other.curve, gone.edges.first { body.faceOfName(under) in body.facesOn(it) }.midpoint)
        val off = listOf(one, other).maxOf { it.curve.point(it.curve.parameter(at)).distanceTo(at) }
        return at.takeIf { off <= tolerance.linear } ?: unmet()
    }

    companion object {
        /** [made], [body] without the fillets [taken], with each fillet that is creased run on over an end of theirs gone too. */
        fun closed(made: Body, body: Body, taken: Set<FaceName>, tolerance: Tolerance): Body {
            val worked = tolerance.over(body)
            val cache = LinkedHashMap<FaceName, Round?>()
            fun roundOf(name: FaceName): Round? = cache.getOrPut(name) {
                val face = body.faceCalled(name)
                if (face == null || face.surface is Plane) null else Rounds.roundOf(body, name, worked)
            }
            val off = taken.mapNotNull(::roundOf).flatMapTo(LinkedHashSet()) { it.chain }
            if (off.isEmpty()) return made
            val rolled = body.facesCalledAny(off).flatMap(body::facesBeside).distinct().filter { it.name !in off }
            return rolled.fold(made) { left, face ->
                val sides = roundOf(face.name)?.all().orEmpty()
                val under = (sides - off).singleOrNull()?.takeIf { sides.size > 1 } ?: return@fold left
                val along = body.facesBeside(face).filter { roundOf(it.name)?.all().orEmpty().contains(under) }
                val gone = left.faceCalled(face.name)?.takeIf { along.size == 2 && creased(left, body, it) } ?: return@fold left
                outcomeOf { MeetingRounds(left, gone, under, tolerance).closed() }.orNull()
                    ?.takeIf { BodyCheck.soundSince(it, listOf(body), worked) } ?: left
            }
        }

        private fun creased(made: Body, before: Body, face: Face): Boolean = made.creasesSince(before).any { it in face.edges }

        private fun Round.all(): Set<FaceName> = sides.first + sides.second
    }
}
