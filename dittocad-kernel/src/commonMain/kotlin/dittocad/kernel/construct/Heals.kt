package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.diagnostics.refusingFaults
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.over

/**
 * Faces taken out of a solid and the gap they leave closed by the faces round them, as Delete on a face of any solid does:
 * a fillet, with the chain it runs on into, gives back the sharp edges it rounded; a hole or a pocket whose rims are
 * openings in the faces round it is filled, those faces whole again; any other face closes to a point where the faces
 * round it meet, as a corner's small face does. What comes of it is a whole solid or a refusal, never a solid that is
 * not one (owner report 425).
 */
object Heals {
    fun deleteFaces(body: Body, faces: Set<FaceName>, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<Body> =
        deleted(body, faces, tolerance, roundsOf(body, tolerance))

    /** The fillets of [body], found when first asked for: what one delete after another of the same body's faces reads. */
    private fun roundsOf(body: Body, tolerance: Tolerance): Lazy<Set<FaceName>> =
        lazy { Rounds.of(body, tolerance.over(body)).mapTo(HashSet()) { it.face } }

    /** A fault of the kernel's own on the way is a delete refused and said as that ([FAULT]): whoever asks is told, and is not stopped. */
    private fun deleted(body: Body, faces: Set<FaceName>, tolerance: Tolerance, rounds: Lazy<Set<FaceName>>) = outcomeOf {
        val missing = faces - body.faces.mapTo(HashSet()) { it.name }
        if (faces.isEmpty() || missing.isNotEmpty()) {
            val named = missing.joinToString { it.value }
            fail(FailureKind.INVALID_INPUT, "the faces $named to delete are not faces of the solid", faces = missing.toList())
        }
        val worked = tolerance.over(body)
        refusingFaults(faces.toList(), FAULT) {
            when {
                faces.all { it in rounds.value } -> Rounds.remove(body, faces, tolerance).orFail()
                else -> filled(body, faces, worked) ?: closed(body, faces, tolerance, worked)
            }
        }
    }

    /** How a delete the kernel could not work out for a fault of its own is refused. */
    const val FAULT = "the delete could not be worked out, the kernel having stopped on a fault of its own"

    /**
     * The fewest faces found that can be deleted with [faces], where those alone cannot be: they, the faces round them a
     * ring at a time, and what each ring cuts off from the rest ([Neighbours]), until the gap heals and nothing else goes
     * with them. One wall of a pocket goes with the whole pocket, and the cap of a boss with the boss. Null where
     * nothing short of a whole shell heals.
     */
    fun wholeOf(body: Body, faces: Set<FaceName>, tolerance: Tolerance = Tolerance.DEFAULT): Set<FaceName>? {
        val beside = Neighbours(body)
        val rounds = roundsOf(body, tolerance)
        val picked = body.faces.filterTo(HashSet()) { it.name in faces }
        val rings = generateSequence(beside.withCutOff(picked)) { taken ->
            beside.withCutOff(beside.grown(taken)).takeIf { it.size > taken.size }
        }
        return rings.filter { it.size > picked.size }
            .takeWhile { taken -> body.shells.none(taken::containsAll) }
            .map { taken -> taken.mapTo(HashSet()) { it.name } }
            .firstOrNull { taken ->
                val left = (deleted(body, taken, tolerance, rounds) as? Outcome.Done)?.value
                left?.faces?.size == body.faces.size - taken.size
            }
    }

    /** [body] without [faces], the faces round them brought to meet where they stood ([Resurfacing]): refused where they close no whole solid. */
    private fun closed(body: Body, faces: Set<FaceName>, tolerance: Tolerance, worked: Tolerance): Body {
        val made = Resurfacing(body, Unrounding(faces, emptySet()), tolerance).result()
        if (BodyCheck.findings(made, worked).isNotEmpty()) {
            fail(FailureKind.INVALID_RESULT, "the faces round them do not close the gap they leave", faces = faces.toList())
        }
        return made
    }

    /**
     * [body] without [faces] where each edge between them and the rest is on a loop of another face that holds nothing
     * else, an opening that face is whole without: a hole filled, a pocket or a boss's walls gone. Null where they are not.
     */
    private fun filled(body: Body, faces: Set<FaceName>, tolerance: Tolerance): Body? {
        val taken = body.faces.filterTo(HashSet()) { it.name in faces }
        val edges = taken.flatMapTo(HashSet()) { it.edges }
        val kept = body.faces.filterNot { it in taken }
        val openings = kept.flatMap { face -> openingsOf(face, edges).map { face to it } }
        val closed = openings.flatMapTo(HashSet()) { (_, loop) -> loop.coedges.map { it.edge } }
        val bordering = kept.flatMap { face -> face.edges.filter { it in edges } }
        if (openings.isEmpty() || bordering.any { it !in closed }) return null
        val gone: Map<Face, Set<Loop>> = openings.groupBy({ it.first }, { it.second }).mapValues { it.value.toSet() }
        val whole = Body(
            kept.map { face ->
                gone[face]?.let { loops -> Face(face.surface, face.forward, face.loops.filterNot { it in loops }, face.name, face.origins) }
                    ?: face
            },
        )
        return whole.takeIf { BodyCheck.findings(it, tolerance).isEmpty() }
    }

    /** The loops of [face] made of [edges] alone that are holes in it: the openings it is whole without. */
    private fun openingsOf(face: Face, edges: Set<Edge>): List<Loop> =
        face.loops.filter { loop -> loop.coedges.all { it.edge in edges } && BodyCheck.hole(face, loop) }
}
