package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.gradient
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.interiorPoints
import dittocad.kernel.topology.over
import dittocad.kernel.topology.renamed
import kotlin.math.abs

/**
 * A straight fillet in a corner brought to a smaller [radius] on its own, as the one cut of what the smaller fillet
 * leaves free: the material between the fillet as it is and the smaller one, run on past the fillet's ends along its axis
 * under the faces beside it there, which it cuts, until it leaves the body or comes to a flat face that stands across it.
 * Used where the faces round the fillet's end do not meet the smaller one at one corner, as where the next fillet goes on
 * at a slant, so that no move of the fillet's own edges closes it.
 */
internal class NarrowedRound(
    private val body: Body,
    private val face: Face,
    private val round: Round,
    private val radius: Double,
    private val tolerance: Tolerance,
) {
    private val was = face.surface as? Cylinder
    private val along = was?.frame?.z ?: Vec3(0.0, 0.0, 1.0)

    /**
     * The body with the fillet at [radius]; null where the fillet is no straight one in a corner between flat and
     * cylindrical faces that run along it, where it does not get smaller, and where the cut leaves a wall of its own.
     */
    fun result(): Body? {
        val profile = section() ?: return null
        val own = spanOf(face.edges.flatMap { listOf(it.startVertex.position, it.endVertex.position) })
        val reach = body.bounds.size.length
        val whole = cutWithin(profile, own, own.start - reach, own.endInclusive + reach) ?: return null
        val across = whole.faces.mapNotNull { stopAt(it) }
        val from = across.filter { it.second > 0.0 && it.first <= own.start + tolerance.linear }.maxOfOrNull { it.first }
        val until = across.filter { it.second < 0.0 && it.first >= own.endInclusive - tolerance.linear }.minOfOrNull { it.first }
        val cut = if (from == null && until == null) {
            whole
        } else {
            cutWithin(profile, own, from ?: (own.start - reach), until ?: (own.endInclusive + reach)) ?: return null
        }
        val made = Booleans.subtract(body, cut, tolerance).orFail()
        return named(made)
    }

    /**
     * [made] with the smaller fillet's face called as the fillet, and a face the cut only reaches, as the one it stops at,
     * called as before; null where the cut leaves any face but the fillet's that lies on none of the body's.
     */
    private fun named(made: Body): Body? {
        val before = body.faces.mapTo(LinkedHashSet()) { it.name }
        val kept = made.faces.mapTo(LinkedHashSet()) { it.name }
        val laid = made.faces.filter { it.name !in before }
        val margin = maxOf(tolerance.linear, body.strayMost)
        val on = laid.associateWith { new ->
            val at = new.interiorPoints().first()
            body.facesMeeting(new.bounds, margin).filter { it.surface.coincidesWith(new.surface, tolerance, at) }
        }
        val smaller = laid.singleOrNull { on.getValue(it).isEmpty() }
            ?.takeIf { new -> (new.surface as? Cylinder)?.let { abs(it.radius - radius) <= tolerance.linear } == true } ?: return null
        val names =
            on.mapNotNull { (new, old) -> old.singleOrNull { it.name !in kept }?.let { new.name to it.name } }.toMap() +
                (smaller.name to face.name)
        return made.renamed { names[it] ?: it }
    }

    /** Where a flat [side] of the cut stands across the fillet's axis, and which way along it the body's face there looks; null for any other. */
    private fun stopAt(side: Face): Pair<Double, Double>? {
        if (side.surface !is Plane) return null
        val inner = side.edges.first().startVertex.position
        val normal = side.normalAt(inner)
        if ((normal cross along).length > tolerance.angular) return null
        return at(inner) to (normal dot along)
    }

    /** The one piece of the body within [profile] from [start] to [end] along the axis that lies beside the fillet's [own] stretch. */
    private fun cutWithin(profile: Pair<Profile, Vec3>, own: ClosedFloatingPointRange<Double>, start: Double, end: Double): Body? {
        val frame = sectionFrame(profile.second).let { it.copy(origin = it.origin + along * (start - at(it.origin))) }
        val prism = Solids.extrude(profile.first, frame, end - start, face.name.value, tolerance).orFail()
        return Booleans.intersect(body, prism, tolerance).orFail().pieces(tolerance).singleOrNull { piece ->
            val span = spanOf(piece.vertices.map { it.position })
            span.start < own.endInclusive && span.endInclusive > own.start
        }
    }

    private fun at(point: Vec3): Double = point dot along

    private fun spanOf(points: List<Vec3>): ClosedFloatingPointRange<Double> = points.map(::at).let { it.min()..it.max() }

    private fun sectionFrame(centre: Vec3): Frame = checkNotNull(was).frame.x.let { x -> Frame(centre, x, along cross x) }

    /**
     * Square to the axis, what lies between the two rolling balls' rails: from the smaller ball's rail on one side along
     * that side to the larger one's, over the smaller ball's centre to the other side, and back round the smaller ball.
     * With it, the smaller ball's centre.
     */
    private fun section(): Pair<Profile, Vec3>? {
        val large = was?.takeIf { !round.arc.convex && radius < it.radius } ?: return null
        val sides = listOf(round.sides.first, round.sides.second).map { side ->
            side.singleOrNull()?.let(body::faceCalled)?.surface?.takeIf(::runsAlong) ?: return null
        }
        val middle = face.edges.map { at(it.midpoint) }.average()
        val stood = large.frame.origin + along * (middle - at(large.frame.origin))
        val centre = BallBetween(sides[0], sides[1], tolerance.linear).standing(stood, radius)?.centre ?: return null
        val frame = sectionFrame(centre)
        val flat = { point: Vec3 -> (point - centre).let { Vec2(it dot frame.x, it dot frame.y) } }
        val rail = { ball: Vec3, on: Surface -> flat(ball - on.gradient(ball) * on.signedDistance(ball)) }
        val (now, then) = sides.map { rail(centre, it) } to sides.map { rail(stood, it) }
        val run = { from: Vec2, to: Vec2, on: Surface ->
            (on as? Cylinder)?.let { flat(it.frame.origin) }?.let { Segment.ArcTo(to, it, turnsLeft(from - it, to - it)) }
                ?: Segment.LineTo(to)
        }
        val outline = listOf(
            run(now[0], then[0], sides[0]),
            Segment.LineTo(flat(centre)),
            Segment.LineTo(then[1]),
            run(then[1], now[1], sides[1]),
            Segment.ArcTo(now[0], flat(centre), turnsLeft(now[1], now[0])),
        )
        return Profile(ProfileLoop.Path(now[0], outline)) to centre
    }

    private fun turnsLeft(from: Vec2, to: Vec2): Boolean = from.x * to.y - from.y * to.x > 0.0

    private fun runsAlong(side: Surface): Boolean = when (side) {
        is Plane -> abs(side.frame.z dot along) <= tolerance.angular
        is Cylinder -> (side.frame.z cross along).length <= tolerance.angular
        else -> false
    }

    companion object {
        /** [name] of [body] at [radius] as one cut, where that is a sound body; null elsewhere. */
        fun of(body: Body, name: FaceName, radius: Double, tolerance: Tolerance): Body? {
            val face = body.faceCalled(name) ?: return null
            val round = Rounds.roundOf(body, name, tolerance) ?: return null
            return NarrowedRound(body, face, round, radius, tolerance.over(body)).result()
                ?.takeIf { BodyCheck.newFindings(it, listOf(body), tolerance.over(body)).isEmpty() }
        }
    }
}
