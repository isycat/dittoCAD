package dittocad.kernel.blend

import dittocad.kernel.construct.Heals
import dittocad.kernel.construct.Round
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Wedges
import dittocad.kernel.construct.pairs
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.facesCalledAny
import kotlin.math.abs

/**
 * Fillets of [picked] by [size], running round uprights rounded by less than that: no ball of the fillet's size rolls round
 * such an upright's arc. The uprights' rounds come off with the chains they run on into, the fillets are made up to the sharp corner at their full size, and
 * each round goes back after them, its ball rolling on from the upright along the line where the two fillets meet. The
 * corner is then one face, as wide as the round at its foot and narrowing to a point where the fillets' far sides meet,
 * smooth to the round and to both fillets.
 */
internal class UprightsUnder(
    private val body: Body,
    private val picked: List<Edge>,
    private val size: Double,
    private val name: String,
    private val tolerance: Tolerance,
) {
    private val rounds: List<Round> = picked.mapNotNull(::swallowed).distinctBy(Round::face)

    /** The round smaller than the blend whose arc [edge] is, the blends either side of it picked with it; null elsewhere. */
    private fun swallowed(edge: Edge): Round? {
        val arc = (edge.curve as? Circle)?.takeIf { !edge.isClosed && it.radius < size - tolerance.linear } ?: return null
        val (flat, others) = body.facesOn(edge).partition { it.surface is Plane }
        val onPlane = flat.singleOrNull()?.takeIf { insideArc(it, edge, arc) } ?: return null
        val goesOn = listOf(edge.startVertex, edge.endVertex).all { end ->
            picked.any { it !== edge && (it.startVertex === end || it.endVertex === end) && onPlane in body.facesOn(it) }
        }
        return others.singleOrNull()?.takeIf { goesOn }?.let { Rounds.roundOf(body, it.name, tolerance) }
            ?.takeIf { abs(it.radius - arc.radius) <= tolerance.linear }
    }

    /** Whether [face] lies on the centre's side of its [edge] along [arc]. */
    private fun insideArc(face: Face, edge: Edge, arc: Circle): Boolean {
        val use = face.loops.flatMap { it.coedges }.first { it.edge === edge }
        val at = edge.midpoint
        val along = edge.curve.derivative((edge.start + edge.end) / 2) * (if (use.forward) 1.0 else -1.0)
        return ((face.normalAt(at) cross along) dot (arc.frame.origin - at)) > 0.0
    }

    /** The rounds with every round of the chains they run on into, which come off and go back with them. */
    private val taken: List<Round> = rounds.flatMap { round -> round.chain.mapNotNull { Rounds.roundOf(body, it, tolerance) } + round }
        .distinctBy(Round::face)

    /** The body blended so, [larger] making the fillets of [size]; null where they run round no smaller round, or it is not made so. */
    fun made(larger: (Body, List<Edge>) -> Outcome<Body>): Body? {
        if (rounds.isEmpty()) return null
        val under = rounds.mapTo(LinkedHashSet(), Round::face)
        val off = taken.mapTo(LinkedHashSet(), Round::face)
        val sides = picked.map { edge -> body.facesOn(edge).map(Face::name) to edge }.filter { (faces, _) -> faces.none { it in under } }
        if (sides.any { (faces, _) -> faces.any { it in off } }) return null
        return Rounds.around(body, off, tolerance, Rounds.sharpAround(body, off, tolerance, Rounds.Taken.THESE)) { left ->
            outcomeOf {
                val bare = pointed(left)
                val own = sides.flatMap { (faces, edge) ->
                    Blends.edgesBetween(bare, faces.first(), faces.last()).filter { it.distanceTo(edge.midpoint) <= tolerance.linear }
                }.distinct()
                val sizes = taken.groupBy(Round::radius).entries.sortedByDescending { it.key }
                sizes.fold(larger(bare, own).orFail()) { made, (radius, back) -> back(bare, made, radius, back) }
            }
        }.orNull()
    }

    /** [off] with the flat a round of a corner sharper than its walls lie apart leaves taken off too, so the walls meet in an edge. */
    private fun pointed(off: Body): Body {
        val flats = taken.map { Wedges.endNameOf(it.face) }.filterTo(LinkedHashSet()) { off.faceCalled(it) != null }
        return if (flats.isEmpty()) off else Heals.deleteFaces(off, flats, tolerance).orFail()
    }

    /** [made] with [rounds] of one [radius] put back along their edges and on over the fillets, under their own names. */
    private fun back(bare: Body, made: Body, radius: Double, rounds: List<Round>): Body {
        val had = bare.faces.mapTo(LinkedHashSet(), Face::name)
        val edges = rounds.flatMap { it.pairs() }.flatMap { (one, other) -> Blends.edgesBetween(made, one, other) }.distinct()
        val run = tangentChains(made, edges) { edge -> made.facesOn(edge).any { it.name !in had } }
        val names = rounds.flatMap { round ->
            round.pairs().map { (one, other) -> listOf(one.value, other.value).sorted().joinToString("|", "$name[", "]") to round.face }
        }.toMap()
        val balls = body.facesCalledAny(rounds.flatMapTo(LinkedHashSet()) { it.chain }).filter { it.surface is Sphere }
        val rolled = Blends.fillet(made, run, radius, name, tolerance).orFail()
        val faces = rolled.faces.map { face ->
            val was = names[face.name.value.substringBefore('#')] ?: balls.firstOrNull { sameBall(it, face) }?.name
            was?.let { Face(face.surface, face.forward, face.loops, it, face.origins) } ?: face
        }
        return Body(faces, rolled.motion)
    }

    private fun sameBall(one: Face, other: Face): Boolean {
        val (ball, there) = (one.surface as? Sphere) to (other.surface as? Sphere)
        return ball != null && there != null && ball.frame.origin.distanceTo(there.frame.origin) <= tolerance.linear
    }
}
