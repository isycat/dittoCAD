package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.meeting
import dittocad.kernel.topology.over
import dittocad.kernel.topology.renamed
import kotlin.math.abs

/**
 * A rib with a full round over it, or a slot with a full round for its end, made wider by the whole of it: a solid of
 * its own, as wide as asked and ending on the flat faces the rib ends on, laid over the rib, or cut out over the slot.
 * It is for a rib whose own faces cannot be moved, as one that touches a boss along a line, their corner in common.
 */
internal class WidenedRound private constructor(
    private val body: Body,
    private val round: Face,
    private val axis: Cylinder,
    private val walls: List<Face>,
    private val tolerance: Tolerance,
) {
    private val fit = tolerance.over(body)
    private val reach = body.bounds.size.length

    /** Whether the round is over a rib, solid about its axis, and not a slot's, empty there. */
    private val rib = round.edges.first().midpoint.let { at -> (at - axis.frame.origin) dot round.normalAt(at) > 0.0 }

    /** A point on the axis beside the middle of the round's rail on the first wall. */
    private val middle = axis.frame.let { frame ->
        val at = railOn(walls[0]).midpoint
        frame.origin + frame.z * ((at - frame.origin) dot frame.z)
    }

    /** Across the rib, and out along it from the axis to the crown of the round. */
    private val across = (railOn(walls[0]).midpoint - middle).normalized()
    private val out = (axis.frame.z cross across).let { way ->
        val depth = walls[0].edges.sumOf { (it.midpoint - middle) dot way }
        if (depth > 0.0) way * -1.0 else way
    }

    private fun railOn(wall: Face): Edge = round.edges.first { it in wall.edges }

    /** [body] with the round at [radius], wider than it is; null where the rib is no plain one, or does not come out so. */
    fun made(radius: Double): Body? {
        val ends = if (radius > axis.radius) ends() ?: return null else return null
        val was = solid(axis.radius, ends)
        val left = if (rib) Booleans.subtract(was, body, fit) else Booleans.intersect(was, body, fit)
        if (!left.orFail().isEmpty) return null
        val wider = solid(radius, ends)
        val made = (if (rib) Booleans.union(body, wider, fit) else Booleans.subtract(body, wider, fit)).orFail()
        val now = listOf(walls[1], round, walls[0]).withIndex()
            .associate { (piece, face) -> side(piece) to face.name }
        val laid = now.keys.all { made.facesAnswering(it).isNotEmpty() }
        val gone = now.values.none { made.facesAnswering(it).isNotEmpty() }
        // A side that faces of the body part into pieces keeps their marks behind the wall's own name.
        val named = { name: FaceName -> now.entries.firstOrNull { (side, _) -> name == side || name.value.startsWith("$side~") } }
        return made.takeIf { laid && gone }
            ?.renamed { name -> named(name)?.let { (side, wall) -> FaceName(wall.value + name.value.removePrefix(side.value)) } ?: name }
            ?.takeIf { BodyCheck.wholeSince(it, listOf(body), tolerance.meeting(body)) }
    }

    /**
     * The flat faces the rib or slot ends on; null where a curved one bounds it, or one lies along its axis. A curved
     * face that stands out of the rib, as a boss on its side, does not bound it: the rib runs on inside.
     */
    private fun ends(): List<Pair<FaceName, Plane>>? {
        val own = walls + round
        val beside = own.flatMap { face ->
            face.loops.flatMap { it.coedges }.flatMap { use ->
                val at = use.edge.midpoint
                val along = use.edge.curve.derivative((use.edge.start + use.edge.end) / 2.0) * (if (use.forward) 1.0 else -1.0)
                val into = face.normalAt(at) cross along
                body.facesOn(use.edge).filter { it !in own }.map { other -> other to ((other.normalAt(at) dot into < 0.0) == rib) }
            }
        }
        if (beside.any { (other, bounds) -> bounds && other.surface !is Plane }) return null
        val flat = beside.mapNotNull { (other, _) -> (other.surface as? Plane)?.let { other.name to it } }.distinctBy { it.second }
        return flat.takeIf { planes -> planes.none { (_, end) -> abs(end.signedDistance(middle)) <= fit.linear } }
    }

    /** The rib or slot as wide as a round of [radius] makes it, between [ends]. */
    private fun solid(radius: Double, ends: List<Pair<FaceName, Plane>>): Body {
        val frame = Frame(middle, out, across)
        val from = frame.origin - frame.z * reach
        val section = ProfileLoop.Path(
            Vec2(-reach, -radius),
            listOf(
                Segment.LineTo(Vec2(0.0, -radius)),
                Segment.ArcTo(Vec2(0.0, radius), Vec2(0.0, 0.0), true),
                Segment.LineTo(Vec2(-reach, radius)),
                Segment.LineTo(Vec2(-reach, -radius)),
            ),
        )
        val bar = Solids.extrude(Profile(section), frame.copy(origin = from), 2 * reach, NAME, fit).orFail()
        return ends.fold(bar) { rest, (name, end) ->
            val way = if (end.signedDistance(middle) > 0.0) end.frame.z else end.frame.z * -1.0
            val foot = middle - way * ((middle - end.frame.origin) dot way)
            val size = 2 * bar.bounds.size.length
            val half = Frame.fromZ(foot, way).let { it.copy(origin = foot - (it.x + it.y) * (size / 2)) }
            val room = Solids.box(Vec3(size, size, size), HALF, half, fit).orFail()
            Booleans.intersect(rest, room.renamed { if (it == FLOOR) name else it }, fit).orFail()
        }
    }

    companion object {
        private const val NAME = "widened"
        private const val HALF = "half"
        private val FLOOR = FaceName("$HALF.${ExtrusionRoles.BOTTOM}")

        private fun side(piece: Int) = FaceName("$NAME.${ExtrusionRoles.side(0, piece)}")

        /** [round] of [body] to be widened with its two walls; null where its slot has more to it, or its walls lean. */
        fun of(body: Body, round: Face, tolerance: Tolerance): WidenedRound? {
            val axis = round.surface as? Cylinder ?: return null
            val fit = tolerance.over(body)
            val walls = (Slots.slotOf(body, round, fit) - round.name).mapNotNull { body.faceCalled(it) }
            val ways = walls.mapNotNull { (it.surface as? Plane)?.frame?.z }
            val level = walls.size == 2 && ways.size == 2 && (ways[0] cross ways[1]).length <= fit.angular
            return if (level) WidenedRound(body, round, axis, walls, tolerance) else null
        }
    }
}
