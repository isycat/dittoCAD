package dittocad.kernel.blend

import dittocad.kernel.construct.Heals
import dittocad.kernel.construct.Round
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Wedges
import dittocad.kernel.construct.pairs
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.facesCalledAny

/**
 * Fillets or even chamfers of [picked] by [size], running round uprights rounded by less than that: no ball of the
 * blend's size rolls round such an upright's arc. The uprights' rounds come off with the chains they run on into, the
 * blend is made up to the sharp corner at its full size, and each round goes back after it, its ball rolling on from the
 * upright along the line where the blend's two sides meet. The corner is then one face smooth to both sides: between
 * fillets it is as wide as the round at its foot, smooth to it too, and narrows to a point; between chamfers it runs on
 * as a round of the same radius up to the face they end on. Where a blend may end on the arc ([endsOnArc]), picked with the
 * edge at one end of it alone, it runs out to the wall beyond, the round rolling on between it and that wall.
 */
internal class UprightsUnder(
    private val body: Body,
    private val picked: List<Edge>,
    private val size: Double,
    private val name: String,
    private val tolerance: Tolerance,
    private val endsOnArc: Boolean = false,
) {
    private val rounds: List<Round> = picked.mapNotNull(::swallowed).distinctBy(Round::face)

    /** The round smaller than the blend whose arc [edge] is, the blends either side of it picked with it; null elsewhere. */
    private fun swallowed(edge: Edge): Round? {
        if (edge.isClosed || edge.curve is Line) return null
        val (flat, others) = body.facesOn(edge).partition { it.surface is Plane }
        val onPlane = flat.singleOrNull()?.takeIf { insideArc(it, edge) } ?: return null
        val on = listOf(edge.startVertex, edge.endVertex).count { end ->
            picked.any { it !== edge && (it.startVertex === end || it.endVertex === end) && onPlane in body.facesOn(it) }
        }
        val goesOn = on == 2 || (on == 1 && endsOnArc)
        return others.singleOrNull()?.takeIf { goesOn }?.let { Rounds.roundOf(body, it.name, tolerance) }
            ?.takeIf { it.radius < size - tolerance.linear }
    }

    /** Whether [face] lies on the hollow side of its [edge], an arc of a circle or, on a leaning upright, of an ellipse. */
    private fun insideArc(face: Face, edge: Edge): Boolean {
        val use = face.loops.flatMap { it.coedges }.first { it.edge === edge }
        val at = edge.midpoint
        val along = edge.curve.derivative((edge.start + edge.end) / 2) * (if (use.forward) 1.0 else -1.0)
        return ((face.normalAt(at) cross along) dot ((edge.startVertex.position + edge.endVertex.position) / 2.0 - at)) > 0.0
    }

    /** The rounds with every round of the chains they run on into, which come off and go back with them. */
    private val taken: List<Round> = rounds.flatMap { round -> round.chain.mapNotNull { Rounds.roundOf(body, it, tolerance) } + round }
        .distinctBy(Round::face)

    /** The body blended so, [larger] making the blend of [size]; null where they run round no smaller round, or it is not made so. */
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
        val run = tangentChains(made, edges + ridges(made, edges)) { edge -> made.facesOn(edge).any { it.name !in had } }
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

    /**
     * The edges that run on over a chamfer from the ends of [uprights], where it meets the chamfer or the wall beside it:
     * such an edge turns off its upright, where the line two fillets meet in runs on from it. Of the edges there it lies
     * nearest straight on; a chamfer's foot, square to the upright or leaning with it, does not.
     */
    private fun ridges(made: Body, uprights: List<Edge>): List<Edge> {
        val away = { edge: Edge, from: Vertex ->
            if (edge.startVertex === from) edge.curve.derivative(edge.start).normalized() else -edge.curve.derivative(edge.end).normalized()
        }
        return uprights.filter { it.curve is Line }.flatMap { upright ->
            listOf(upright.startVertex, upright.endVertex).mapNotNull { end ->
                val opposed = made.edgesEnding(end).filter { it !== upright }.associateWith { away(it, end) dot away(upright, end) }
                opposed.minByOrNull { it.value }?.takeIf { it.value < -tolerance.angular }?.key
            }
        }
    }

    private fun sameBall(one: Face, other: Face): Boolean {
        val (ball, there) = (one.surface as? Sphere) to (other.surface as? Sphere)
        return ball != null && there != null && ball.frame.origin.distanceTo(there.frame.origin) <= tolerance.linear
    }
}
