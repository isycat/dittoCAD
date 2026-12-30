package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.closedUp
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.diagnostics.refusingFaults
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.editedOn
import dittocad.kernel.topology.facesCalledAll
import dittocad.kernel.topology.facesCalledAny
import dittocad.kernel.topology.over

/**
 * Faces taken out of a solid and the gap they leave closed by the faces round them, as Delete on a face of any solid does:
 * a fillet, with the chain it runs on into, gives back the sharp edges it rounded; a hole or a pocket whose rims are
 * openings in the faces round it is filled, those faces whole again; any other face closes to a point where the faces
 * round it meet, as a corner's small face does. What comes of it is a whole solid or a refusal, never a solid that is
 * not one (regression case 425).
 */
object Heals {
    /**
     * [body] without [faces]. Fillets among them come off with the chains they run on into. Where the fillets [alone]
     * are named, [faces] and the pieces that go with them, those come off first as they are, the rest of their chains left
     * as they lie ([Rounds.offAlone]); where they do not come off so, [faces] do as if none were named.
     */
    fun deleteFaces(
        body: Body,
        faces: Set<FaceName>,
        tolerance: Tolerance = Tolerance.DEFAULT,
        alone: Set<FaceName> = emptySet(),
    ): Outcome<Body> = withRoundTries {
        // The faces round the gap run on to close it, so they change too.
        val gone = body.facesCalledAll(faces)
        val changing = gone.flatMapTo(LinkedHashSet(gone), body::facesBeside)
        body.editedOn(changing, tolerance) { edit ->
            val stock = faces.singleOrNull()?.let(edit.body::faceCalled)?.let { band ->
                BandRounds(edit.body, edit.tolerance).continued(band)
            }
            withoutFaces(stock ?: edit.body, faces, edit.tolerance, alone)
        }
    }

    private fun withoutFaces(body: Body, faces: Set<FaceName>, tolerance: Tolerance, alone: Set<FaceName>): Outcome<Body> {
        val rounds = LocalRounds(body, tolerance)
        val fillets = alone.takeIf { it.isNotEmpty() && it.all { face -> rounds.leaderOf(face) == face } }
        // A whole chain comes off as chains do.
        val named = fillets?.takeIf { it.any { face -> Rounds.roundOf(body, face, tolerance)?.chain?.let(it::containsAll) == false } }
        val off = named?.let { outcomeOf { refusingFaults(it.toList(), FAULT) { Rounds.offAlone(body, it, tolerance) } }.orNull() }
        val made = off?.let { Outcome.Done(it) } ?: opened(body, faces, tolerance, rounds)
        return (if (made is Outcome.Done) Outcome.Done(MeetingRounds.closed(made.value, body, faces, tolerance)) else made).closedUp(body)
    }

    /** [deleted], or where that is refused for one face, it taken off as a fillet its body is not read to have ([Rounds.cornerOpened]). */
    private fun opened(body: Body, faces: Set<FaceName>, tolerance: Tolerance, rounds: LocalRounds): Outcome<Body> =
        deleted(body, faces, tolerance, rounds).let { made ->
            if (made is Outcome.Done) return made
            val off = faces.singleOrNull()?.let { face ->
                outcomeOf { refusingFaults(listOf(face), FAULT) { Rounds.cornerOpened(body, face, tolerance) } }.orNull()
            }
            off?.let { Outcome.Done(it) } ?: made
        }

    /**
     * [body] without [faces], none of them a fillet's, the faces round them run on until they meet; null where they close
     * no whole solid. [deleteFaces] without looking for fillets over the whole body first.
     */
    internal fun closedOver(body: Body, faces: Set<FaceName>, tolerance: Tolerance): Body? = outcomeOf {
        val worked = tolerance.over(body)
        refusingFaults(faces.toList(), FAULT) { filled(body, faces, worked) ?: closed(body, faces, tolerance, worked) }
    }.orNull()

    /**
     * Resolves whether a requested face belongs to a fillet (itself, or a corner ball in an adjacent fillet's chain)
     * locally via [Rounds.roundOf] rather than scanning every face of [body].
     */
    private class LocalRounds(private val body: Body, tolerance: Tolerance) {
        private val worked = tolerance.over(body)
        private val cache = LinkedHashMap<FaceName, FaceName?>()

        fun leaderOf(name: FaceName): FaceName? = cache.getOrPut(name) {
            val face = body.faceCalled(name) ?: return@getOrPut null
            if (face.surface is Plane) return@getOrPut null
            if (Rounds.roundOf(body, name, worked) != null) return@getOrPut name
            val adjacent = body.facesBeside(face).filter { it.surface !is Plane }
            val direct = adjacent.firstNotNullOfOrNull { other ->
                Rounds.roundOf(body, other.name, worked)?.takeIf { name in it.chain }?.face
            }
            direct ?: adjacent.flatMap(body::facesBeside).distinct()
                .filter { it !== face && it.surface !is Plane }
                .firstNotNullOfOrNull { other -> Rounds.roundOf(body, other.name, worked)?.takeIf { name in it.chain }?.face }
        }
    }

    /** A fault of the kernel's own on the way is a delete refused and said as that ([FAULT]): whoever asks is told, and is not stopped. */
    private fun deleted(body: Body, faces: Set<FaceName>, tolerance: Tolerance, rounds: LocalRounds) = outcomeOf {
        val missing = faces.filterTo(LinkedHashSet()) { body.faceCalled(it) == null }
        if (faces.isEmpty() || missing.isNotEmpty()) {
            val named = missing.joinToString { it.value }
            fail(FailureKind.INVALID_INPUT, "the faces $named to delete are not faces of the solid", faces = missing.toList())
        }
        val worked = tolerance.over(body)
        refusingFaults(faces.toList(), FAULT) {
            // Fillets come off as fillets where they can, each with its chain; one that cannot is a face like any other.
            val whole = chainsOf(faces, rounds)
            // Their chains taken off from under the fillets laid over them, made once for both ways that ask it.
            val underLaid = lazy { whole?.let { Rounds.removeFromUnder(body, it, tolerance) } }
            val unrounded = asFillets(body, faces, whole, tolerance, underLaid)
            // A fillet off whose body is no whole solid, as one with a later fillet left standing over where it was, is
            // no delete: the later ones come off with it and go back ([relaid]).
            val laidBack = unrounded?.let { lazy { relaid(body, worked, underLaid) } }
            val soundAlone = unrounded?.takeIf { sound(it, body, worked) }
            val fromUnder = underLaid.isInitialized() && soundAlone != null && soundAlone.orNull() === underLaid.value?.orNull()
            val direct = whole?.takeIf { soundAlone != null && !fromUnder }
            val healed = (laidBackFirst(body, faces, tolerance, laidBack, direct) ?: soundAlone)
                ?: closeOrCut(body, faces, tolerance, worked)
            // A fillet under later ones is laid bare with those laid back before it is cut off flat under them; where
            // they will not go back, why not is why the delete is refused, as the way taken for such a fillet.
            val refused = unrounded?.takeIf { it is Outcome.Failed } ?: healed
            healed.orNull() ?: laidBack?.value?.orFail() ?: refused.orFail()
        }
    }

    // A chamfer cut along its side closes only once the run the cut left comes off.
    private fun closeOrCut(body: Body, faces: Set<FaceName>, tolerance: Tolerance, worked: Tolerance): Outcome<Body> = outcomeOf {
        filled(body, faces, worked) ?: outcomeOf { closed(body, faces, tolerance, worked) }.let { tried ->
            tried.orNull() ?: cutRun(body, faces, tolerance, worked) ?: tried.orFail()
        }
    }

    /** Whether [made] is a whole solid, finding nothing [body] did not. */
    private fun sound(made: Outcome<Body>, body: Body, worked: Tolerance): Boolean =
        made.orNull()?.let { BodyCheck.newFindings(it, listOf(body), worked).isEmpty() } == true

    /**
     * [laidBack] where it is made and later fillets lie over [faces] or end on them: one that only ends on them, as a
     * round stopped in a flat end on an earlier one, would be left stopped where nothing stops it, so it goes back as if
     * put on without them. Null where none does, or it will not go back so.
     */
    private fun laidBackFirst(
        body: Body,
        faces: Set<FaceName>,
        tolerance: Tolerance,
        laidBack: Lazy<Outcome<Body>?>?,
        direct: Set<FaceName>?,
    ): Outcome<Body>? {
        if (laidBack == null) return null
        if (direct != null) {
            return removeDirectFromUnder(body, direct, tolerance)
                ?.takeIf { it is Outcome.Done && BodyCheck.soundSince(it.value, listOf(body), tolerance.over(body)) }
        }
        return if (Rounds.withLater(body, faces, tolerance).isEmpty()) null else laidBack.value?.takeIf { it is Outcome.Done }
    }

    /**
     * [body] without the fillets that will not come off alone for those laid over them after, as [underLaid] took them
     * off: both come off and the later ones are laid back on what is left, or why they cannot be; null where there are
     * none over them or what that makes is no whole solid.
     */
    private fun relaid(body: Body, worked: Tolerance, underLaid: Lazy<Outcome<Body>?>): Outcome<Body>? = underLaid.value?.takeIf { laid ->
        laid.orNull()?.let { BodyCheck.soundSince(it, listOf(body), worked) } != false
    }

    /** The fillets [faces] each come off with ([LocalRounds]), or null where one of them is no fillet's face. */
    private fun chainsOf(faces: Set<FaceName>, rounds: LocalRounds): Set<FaceName>? {
        val leaders = LinkedHashSet<FaceName>()
        for (face in faces) leaders += rounds.leaderOf(face) ?: return null
        return leaders
    }

    /**
     * [body] with the fillets [chains] taken off, each with its chain ([Rounds.remove]), [underLaid] what taking them off
     * from under those laid over them makes; null where [faces] are not all fillets'. A fault on the way is that way
     * refused, the others still to try.
     */
    private fun asFillets(
        body: Body,
        faces: Set<FaceName>,
        chains: Set<FaceName>?,
        tolerance: Tolerance,
        underLaid: Lazy<Outcome<Body>?>,
    ): Outcome<Body>? = chains?.let { whole ->
        outcomeOf { refusingFaults(faces.toList(), FAULT) { Rounds.remove(body, whole, tolerance, underLaid).orFail() } }
    }

    /**
     * [body] without the strip [faces], a chamfer a later face cut along its side: the run it cut comes off, the face it
     * still has a side on carried on flat across where it stood ([CutRuns]), and the rest closes as any strip does. Null
     * where it has no such run or what is left does not close to a whole solid.
     */
    private fun cutRun(body: Body, faces: Set<FaceName>, tolerance: Tolerance, worked: Tolerance): Body? {
        val first = body.facesCalledAny(faces).first()
        if (Strips.chainOf(body, first).mapTo(LinkedHashSet()) { it.name } != faces) return null
        val cut = CutRuns.ofStrip(body, faces, tolerance) ?: return null
        // What is left of the strip closes along its sides; the ends the cut left close with it, as the strip's ends do.
        val beside = cut.body.facesOf
        val rails = cut.body.facesCalledAny(faces).filter { it.name in cut.closing }.flatMapTo(LinkedHashSet()) { piece ->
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
        val rounds = LocalRounds(body, tolerance)
        val picked = body.facesCalledAny(faces).toCollection(LinkedHashSet())
        val rings = generateSequence(beside.withCutOff(picked)) { taken ->
            beside.withCutOff(beside.grown(taken)).takeIf { it.size > taken.size }
        }
        val strip = picked.singleOrNull()?.let { Strips.chainOf(body, it) }
        val later = Rounds.withLater(body, faces, tolerance).let { names -> body.facesCalledAny(names).toCollection(LinkedHashSet()) }
        return (sequenceOf(strip, later.ifEmpty { null }).filterNotNull() + rings).filter { it.size > picked.size }
            .takeWhile { taken -> body.shells.none(taken::containsAll) }
            .map { taken -> taken.mapTo(LinkedHashSet()) { it.name } }
            .firstOrNull { taken ->
                val left = (deleted(body, taken, tolerance, rounds) as? Outcome.Done)?.value
                // Two faces a delete joins into one are both still there, under the one's names.
                left != null && left.faces.size <= body.faces.size - taken.size &&
                    left.faces.flatMapTo(LinkedHashSet()) { it.origins }.containsAll(body.faces.mapTo(LinkedHashSet()) { it.name } - taken)
            }
    }

    /**
     * [body] without [faces], the faces round them brought to meet where they stood ([Resurfacing]): at a point, or along
     * the edge the sides of a strip meet on ([Strips]). Refused where they close no whole solid, as the first try found.
     */
    private fun closed(body: Body, faces: Set<FaceName>, tolerance: Tolerance, worked: Tolerance): Body {
        val taken = body.facesCalledAny(faces).toCollection(LinkedHashSet())
        val tries = (sequenceOf(emptySet<Edge>()) + Strips.railsOf(body, taken).asSequence()).map { rails ->
            val unround = {
                MoveWork.closings += 1
                outcomeOf { Resurfacing(body, Unrounding(faces, rails), tolerance).result() }
            }
            val key = RoundTries.UnroundingKey(body, faces, rails, emptyMap(), tolerance.over(body))
            val made = ambientRoundTries()?.body(key, unround) ?: unround()
            outcomeOf {
                val result = made.orFail()
                if (!BodyCheck.soundSince(result, listOf(body), worked)) {
                    fail(FailureKind.INVALID_RESULT, "the faces round them do not close the gap they leave", faces = faces.toList())
                }
                result
            }
        }
        // Each try works the faces out anew, so none is asked for twice: why the first failed is kept to be told.
        var first: Outcome<Body>? = null
        return (tries.onEach { first = first ?: it }.firstOrNull { it is Outcome.Done } ?: checkNotNull(first)).orFail()
    }

    /** [body] without [faces] where the faces round them close the gap with no new corner ([Fills]); null where they do not. */
    private fun filled(body: Body, faces: Set<FaceName>, tolerance: Tolerance): Body? =
        Fills(body, body.facesCalledAny(faces).toCollection(LinkedHashSet()), tolerance).result()
            ?.takeIf { BodyCheck.soundSince(it, listOf(body), tolerance) }
}
