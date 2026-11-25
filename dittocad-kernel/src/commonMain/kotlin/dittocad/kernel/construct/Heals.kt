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
import dittocad.kernel.topology.FaceName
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

    /**
     * The faces of [body]'s fillets, each with a fillet it comes off with: itself, or for the ball where three meet one
     * of those. Found when first asked for: what one delete after another of the same body's faces reads.
     */
    private fun roundsOf(body: Body, tolerance: Tolerance): Lazy<Map<FaceName, FaceName>> = lazy {
        val rounds = Rounds.withSwept(body, tolerance.over(body))
        rounds.flatMap { round -> round.chain.map { it to round.face } }.toMap() + rounds.associate { it.face to it.face }
    }

    /** A fault of the kernel's own on the way is a delete refused and said as that ([FAULT]): whoever asks is told, and is not stopped. */
    private fun deleted(body: Body, faces: Set<FaceName>, tolerance: Tolerance, rounds: Lazy<Map<FaceName, FaceName>>) = outcomeOf {
        val missing = faces - body.faces.mapTo(HashSet()) { it.name }
        if (faces.isEmpty() || missing.isNotEmpty()) {
            val named = missing.joinToString { it.value }
            fail(FailureKind.INVALID_INPUT, "the faces $named to delete are not faces of the solid", faces = missing.toList())
        }
        val worked = tolerance.over(body)
        refusingFaults(faces.toList(), FAULT) {
            // Fillets come off as fillets where they can, each with its chain; one that cannot is a face like any other.
            val unrounded = faces.takeIf { asked -> asked.all { it in rounds.value } }?.let { asked ->
                // A fault on the way is that way refused, the others still to try.
                val whole = asked.mapTo(HashSet(), rounds.value::getValue)
                outcomeOf { refusingFaults(faces.toList(), FAULT) { Rounds.remove(body, whole, tolerance).orFail() } }
            }
            // A fillet off whose body is no whole solid, as one with a later fillet left standing over where it was, is
            // no delete: the later ones come off with it and go back ([relaid]).
            val sound = { made: Body -> BodyCheck.newFindings(made, listOf(body), worked).isEmpty() }
            val whole = unrounded?.takeIf { it.orNull()?.let(sound) == true }
            val healed =
                whole
                    ?: outcomeOf {
                        // A chamfer cut along its side closes only once the run the cut left comes off.
                        filled(body, faces, worked) ?: outcomeOf { closed(body, faces, tolerance, worked) }.let { tried ->
                            tried.orNull() ?: cutRun(body, faces, tolerance, worked) ?: tried.orFail()
                        }
                    }
            // A fillet under later ones is laid bare with those laid back before it is cut off flat under them.
            val refused = unrounded?.takeIf { it is Outcome.Failed } ?: healed
            healed.orNull() ?: unrounded?.let { relaid(body, faces, tolerance, worked) } ?: refused.orFail()
        }
    }

    /**
     * [body] without [faces], fillets that will not come off alone for those laid over them after: both come off and the
     * later ones are laid back on what is left; null where there are none over them or what that makes is no whole solid.
     */
    private fun relaid(body: Body, faces: Set<FaceName>, tolerance: Tolerance, worked: Tolerance): Body? =
        Rounds.removeFromUnder(body, faces, tolerance)?.orNull()?.takeIf { BodyCheck.soundSince(it, listOf(body), worked) }

    /**
     * [body] without the strip [faces], a chamfer a later face cut along its side: the run it cut comes off, the face it
     * still has a side on carried on flat across where it stood ([CutRuns]), and the rest closes as any strip does. Null
     * where it has no such run or what is left does not close to a whole solid.
     */
    private fun cutRun(body: Body, faces: Set<FaceName>, tolerance: Tolerance, worked: Tolerance): Body? {
        val first = body.faces.first { it.name in faces }
        if (Strips.chainOf(body, first).mapTo(HashSet()) { it.name } != faces) return null
        val cut = CutRuns.ofStrip(body, faces, tolerance) ?: return null
        // What is left of the strip closes along its sides; the ends the cut left close with it, as the strip's ends do.
        val beside = cut.body.facesOf
        val rails = cut.body.faces.filter { it.name in faces && it.name in cut.closing }.flatMapTo(HashSet()) { piece ->
            piece.edges.filter { edge -> beside.getValue(edge).any { it.name !in cut.closing } }
        }
        val made = if (cut.closing.isEmpty()) {
            cut.body
        } else {
            outcomeOf { Resurfacing(cut.body, Unrounding(cut.closing, rails), tolerance).result() }.orNull()
        }
        return made?.takeIf { BodyCheck.soundSince(it, listOf(body), worked) }
    }

    /** How a delete the kernel could not work out for a fault of its own is refused. */
    const val FAULT = "the delete could not be worked out, the kernel having stopped on a fault of its own"

    /**
     * The fewest faces found that can be deleted with [faces], where those alone cannot be: one face with the strip it
     * runs on into ([Strips]), as a chamfer with its turns round corners; fillets with the fillets laid over them after
     * ([Rounds.withLater]); else they, the faces round them a ring at a
     * time, and what each ring cuts off from the rest ([Neighbours]), until the gap heals and nothing else goes with
     * them. One wall of a pocket goes with the whole pocket, and the cap of a boss with the boss. Null where nothing
     * short of a whole shell heals.
     */
    fun wholeOf(body: Body, faces: Set<FaceName>, tolerance: Tolerance = Tolerance.DEFAULT): Set<FaceName>? {
        val beside = Neighbours(body)
        val rounds = roundsOf(body, tolerance)
        val picked = body.faces.filterTo(HashSet()) { it.name in faces }
        val rings = generateSequence(beside.withCutOff(picked)) { taken ->
            beside.withCutOff(beside.grown(taken)).takeIf { it.size > taken.size }
        }
        val strip = picked.singleOrNull()?.let { Strips.chainOf(body, it) }
        val later = Rounds.withLater(body, faces, tolerance).let { names -> body.faces.filterTo(HashSet()) { it.name in names } }
        return (sequenceOf(strip, later.ifEmpty { null }).filterNotNull() + rings).filter { it.size > picked.size }
            .takeWhile { taken -> body.shells.none(taken::containsAll) }
            .map { taken -> taken.mapTo(HashSet()) { it.name } }
            .firstOrNull { taken ->
                val left = (deleted(body, taken, tolerance, rounds) as? Outcome.Done)?.value
                // Two faces a delete joins into one are both still there, under the one's names.
                left != null && left.faces.size <= body.faces.size - taken.size &&
                    left.faces.flatMapTo(HashSet()) { it.origins }.containsAll(body.faces.mapTo(HashSet()) { it.name } - taken)
            }
    }

    /**
     * [body] without [faces], the faces round them brought to meet where they stood ([Resurfacing]): at a point, or along
     * the edge the sides of a strip meet on ([Strips]). Refused where they close no whole solid, as the first try found.
     */
    private fun closed(body: Body, faces: Set<FaceName>, tolerance: Tolerance, worked: Tolerance): Body {
        val taken = body.faces.filterTo(HashSet()) { it.name in faces }
        val tries = (sequenceOf(emptySet<Edge>()) + Strips.railsOf(body, taken).asSequence()).map { rails ->
            outcomeOf {
                val made = Resurfacing(body, Unrounding(faces, rails), tolerance).result()
                if (!BodyCheck.soundSince(made, listOf(body), worked)) {
                    fail(FailureKind.INVALID_RESULT, "the faces round them do not close the gap they leave", faces = faces.toList())
                }
                made
            }
        }
        return tries.firstOrNull { it is Outcome.Done }?.orFail() ?: tries.first().orFail()
    }

    /** [body] without [faces] where the faces round them close the gap with no new corner ([Fills]); null where they do not. */
    private fun filled(body: Body, faces: Set<FaceName>, tolerance: Tolerance): Body? =
        Fills(body, body.faces.filterTo(HashSet()) { it.name in faces }, tolerance).result()
            ?.takeIf { BodyCheck.soundSince(it, listOf(body), tolerance) }
}
