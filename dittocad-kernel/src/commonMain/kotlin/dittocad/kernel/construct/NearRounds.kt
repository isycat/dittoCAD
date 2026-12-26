package dittocad.kernel.construct

import dittocad.kernel.blend.sampled
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.bending
import dittocad.kernel.geometry.splineBase
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.over
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.round

/**
 * A rounded edge a file holds as a free-form face, [face]: a ball of [radius] rolled between the faces beside it comes
 * within [off] millimetres of it all over, though no closer, so it is not read as a fillet ([Rounds]).
 */
class NearRound internal constructor(val off: Double, internal val round: Round) {
    val face: FaceName get() = round.face
    val radius: Double get() = round.radius
}

/** A body with free-form rounded edges made the fillets they stand for: [body], and those [made] so. */
class RoundsMade(val body: Body, val made: List<NearRound>)

/** The rounded edges a file holds as free-form faces ([NearRound]): found, and made the exact fillets they stand for. */
object NearRounds {
    /**
     * The free-form faces of [body] within [upTo] millimetres of a fillet and not read as one, each no longer read than
     * its sides are faces of their own: a face between two free-form ones follows them, not a ball, and one that turns
     * further round than it runs along its edge, or on from a straight free-form wall, is the outline of a letter or a
     * tooth, not an edge rounded.
     */
    fun of(body: Body, upTo: Double, tolerance: Tolerance = Tolerance.DEFAULT): List<NearRound> {
        val freeForm = body.faces.filter { it.surface.splineBase != null && it.ball == null }
        if (freeForm.isEmpty()) return emptyList()
        val read = Rounds.withSwept(body, tolerance.over(body)).flatMapTo(LinkedHashSet()) { it.chain + it.face }
        return freeForm.filter { it.name !in read }.mapNotNull { NearBall(body, it, upTo, tolerance.over(body)).nearest() }
    }

    /**
     * [body] with the faces [near] a fillet ([of]) made exactly that fillet, the corners they share made to meet them, as
     * far as each leaves the solid sound and smooth where it was: one that would not stays as the file has it, with those
     * it meets.
     */
    fun exact(body: Body, near: List<NearRound>, tolerance: Tolerance = Tolerance.DEFAULT): RoundsMade =
        groups(body, near).fold(RoundsMade(body, emptyList())) { so, group ->
            together(so.body, group, tolerance)?.let { RoundsMade(it, so.made + group) } ?: so
        }

    /** [near] in groups, each of rounds that share a corner, or run on into one another. */
    private fun groups(body: Body, near: List<NearRound>): List<List<NearRound>> {
        val reach = near.associateWith { ends(body, it).mapTo(LinkedHashSet()) { face -> face.name } }
        val left = LinkedHashSet(near)
        return generateSequence { left.firstOrNull() }.map { first ->
            val group = generateSequence(listOf(first)) { held ->
                val names = held.flatMapTo(LinkedHashSet()) { reach.getValue(it) + it.face }
                val more = left.filter { it !in held && (it.face in names || cornersOf(body, it).any(names::contains)) }
                (held + more).takeIf { more.isNotEmpty() }
            }.last()
            group.also { left -= it.toSet() }
        }.toList()
    }

    /** The faces across the ends of [near]'s face. */
    private fun ends(body: Body, near: NearRound): List<Face> {
        val face = body.faceCalled(near.face) ?: return emptyList()
        return face.edges.filter { it !in near.round.rails }.mapNotNull { edge -> body.facesOn(edge).firstOrNull { it !== face } }
    }

    /** The file's patches in the corners at [near]'s ends. */
    private fun cornersOf(body: Body, near: NearRound): List<FaceName> =
        ends(body, near).filter { it.surface.splineBase != null && it.edges.size == BallAnew.SIDES }.map { it.name }

    /**
     * [body] with the rounds of [group] made exact all at once; null where that makes no sound solid. The corners between
     * them move with their faces where they can, else are filled anew; an end runs on where the faces there cross, or not.
     */
    private fun together(body: Body, group: List<NearRound>, tolerance: Tolerance): Body? {
        val known = group.associate { it.face to it.round }
        val corners = group.flatMapTo(LinkedHashSet()) { cornersOf(body, it) }
        return listOf(corners, emptySet()).distinct().flatMap { moved -> WAYS.map { moved to it } }.firstNotNullOfOrNull { (moved, way) ->
            val (crossed, filling) = way
            val faces = moved + known.keys
            ResizedInPlace.of(
                body,
                faces,
                group.first().radius,
                tolerance,
                crossed,
                known = known,
                filling = filling,
            ).orNull()?.takeIf { made ->
                group.all { Rounds.roundOf(made, it.face, tolerance) != null } && smoothAs(made, body) &&
                    BodyCheck.soundSince(made, listOf(body), tolerance.over(body))
            }
        }
    }

    /** The ways a round's ends are made: run on across the faces there or not, the corners filled anew or moved. */
    private val WAYS = listOf(false to false, false to true, true to false, true to true)

    /** Whether [made] has a shallow crease between no two faces [body] has none between. */
    private fun smoothAs(made: Body, body: Body): Boolean {
        val creased = { one: Body, other: Body ->
            one.creasesSince(other).mapTo(LinkedHashSet()) { edge -> one.facesOn(edge).mapTo(LinkedHashSet()) { it.name } }
        }
        return creased(body, made).containsAll(creased(made, body))
    }
}

/** The ball that comes nearest [face], a free-form face of [body], rolled between two of the faces beside it; none more than [upTo] off. */
private class NearBall(body: Body, private val face: Face, private val upTo: Double, private val tolerance: Tolerance) {
    /** An edge of the face, the face across it, and the cosine of the angle between the two there. */
    private class Rail(val edge: Edge, val beside: Face, val level: Double)

    // A ball touches no face it stands square to or sharper: most edges of a free-form face are told by that.
    private val rails: List<Rail> = face.edges.mapNotNull { edge ->
        val beside = body.facesOn(edge).firstOrNull { it !== face } ?: return@mapNotNull null
        Rail(edge, beside, face.normalAtMiddleOf(edge) dot beside.normalAtMiddleOf(edge)).takeIf { it.level > 0.0 }
    }

    fun nearest(): NearRound? = if (face.loops.size > 1) {
        null
    } else {
        rails.flatMapIndexed { i, one -> rails.drop(i + 1).filter { it.beside !== one.beside }.map { one to it } }
            .filter { (one, other) -> listOf(one, other).any { it.beside.surface.splineBase == null } }
            .mapNotNull { (one, other) -> between(one, other) }.minByOrNull { it.off }
    }

    private fun on(p: Vec3): Vec3 = face.surface.run { point(parameters(p)) }

    private fun between(one: Rail, other: Rail): NearRound? {
        val bend = face.surface.bending(on((one.edge.midpoint + other.edge.midpoint) / 2.0)).takeIf { it.runs && it.sharpest != 0.0 }
        val about = bend?.let { 1.0 / abs(it.sharpest) }?.takeIf { runs(one, bend.along, it) && runs(other, bend.along, it) }
        return about?.let { Rolled(one, other, it).nearest() }
    }

    /** Balls of [about] the radius the face bends at, rolled between the faces across [one] and [other]. */
    private inner class Rolled(private val one: Rail, private val other: Rail, private val about: Double) {
        private val ball = BallBetween(one.beside.surface, other.beside.surface, tolerance.linear)
        private val along: List<Vec3> = one.edge.sampled()
            .zip(other.edge.sampled().let { if (alike(one.edge, other.edge)) it else it.reversed() }) { p, q -> on((p + q) / 2.0) }

        // The centre is on the side the face bends to: in from an outside edge, out from an inside corner.
        private val convex = ((other.edge.midpoint - one.edge.midpoint) dot face.normalAtMiddleOf(one.edge)) < 0.0
        private val inside = along.map(::inward)

        // The places round its rim are worked out only for a face the ball lies near midway: most are told by those alone.
        private val rim by lazy { face.edges.flatMap { it.sampled() }.map { inward(on(it)) } }
        private val seen = inside.asSequence() + sequence { yieldAll(rim) }

        private fun inward(p: Vec3): Pair<Vec3, Vec3> = p to face.normalAt(p).let { if (convex) -it else it }

        /** How far the ball of [radius] lies from the one of [places] it lies furthest from; null, looked at no further, where that is more than [most]. */
        private fun off(radius: Double, most: Double, places: Sequence<Pair<Vec3, Vec3>> = seen): Double? =
            places.fold<Pair<Vec3, Vec3>, Double>(0.0) { so, (p, way) ->
                maxOf(so, ball.off(p, way, radius)?.takeIf { it <= most } ?: return null)
            }

        /** The radius of the ball through one of [places] that comes nearest them all, and how far off it lies, where nearer than [from]. */
        private fun through(places: List<Pair<Vec3, Vec3>>, from: Pair<Double, Double>?): Pair<Double, Double>? =
            places.fold(from) { best, (p, way) ->
                ball.radiusThrough(p, way, about)?.let { radius -> off(radius, best?.second ?: upTo)?.let { radius to it } } ?: best
            }

        /** The one through the middle tells most faces apart: one through a place [upTo] off lies as far off again elsewhere. */
        private fun nearMidway(): Boolean {
            val (p, way) = inside[inside.size / 2]
            return ball.radiusThrough(p, way, about)?.let { off(it, upTo + upTo, inside.asSequence()) } != null
        }

        fun nearest(): NearRound? {
            val fitted = if (nearMidway()) through(inside, null)?.let { through(rim, it) } else null
            val sweep = acos((face.normalAtMiddleOf(one.edge) dot face.normalAtMiddleOf(other.edge)).coerceIn(-1.0, 1.0))
            return fitted?.let { best -> drawn(best) { off(it, minOf(best.second + best.second, upTo)) } }
                ?.takeIf { (radius, off) -> off < radius && along.first().distanceTo(along.last()) >= radius * sweep }
                ?.let { (radius, off) ->
                    val sides = setOf(one.beside.name) to setOf(other.beside.name)
                    NearRound(off, Round(face.name, sides, Arc(radius, sweep, convex), setOf(one.edge, other.edge), setOf(face.name)))
                }
        }
    }

    /**
     * The radius the face was drawn with, going by the one [fitted] to it, and how far off it lies by [offAt]: the one of
     * the fewest decimals whose ball lies off the fitted one by no more than the face does.
     */
    private fun drawn(fitted: Pair<Double, Double>, offAt: (Double) -> Double?): Pair<Double, Double> = generateSequence(0) {
        it + 1
    }.map { places -> "1e-$places".toDouble() }.takeWhile { it > tolerance.linear }.firstNotNullOfOrNull { step ->
        (round(fitted.first / step) * step).takeIf { it > 0.0 }?.let { radius -> offAt(radius)?.let { radius to it } }
    } ?: fitted

    private fun alike(one: Edge, other: Edge): Boolean =
        ((one.endVertex.position - one.startVertex.position) dot (other.endVertex.position - other.startVertex.position)) > 0.0

    /**
     * Whether [rail] may be where a ball of about the radius [about], rolled [along], touches the face beside it: an edge
     * that runs more along than across, turning there by no more than a ball [upTo] off would, off no straight free-form wall.
     */
    private fun runs(rail: Rail, along: Vec3, about: Double): Boolean {
        val way = rail.edge.derivativeAtMiddle()
        val length = way dot along
        if (abs(length) < (way - along * length).length) return false
        // A ball sunk by a depth into a face turns from it by the angle whose cosine is one less that depth in radii.
        return rail.level >= 1.0 - 2.0 * upTo / about && !straight(rail.beside, along)
    }

    /** Whether [wall] is a free-form face straight all [along]: its edges turn off that way by no more than [upTo] over its own size. */
    private fun straight(wall: Face, along: Vec3): Boolean = wall.surface.splineBase != null &&
        wall.edges.all { abs(wall.normalAtMiddleOf(it) dot along) * wall.bounds.size.length <= upTo }

    private fun Edge.derivativeAtMiddle(): Vec3 = curve.derivative((start + end) / 2.0).normalized()
}
