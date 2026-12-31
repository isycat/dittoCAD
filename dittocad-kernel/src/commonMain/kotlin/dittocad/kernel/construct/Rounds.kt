package dittocad.kernel.construct

import dittocad.kernel.blend.BallPastAxis
import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.CUTTER_FOLD_MESSAGE
import dittocad.kernel.blend.NOT_REACHING
import dittocad.kernel.blend.foldsCutter
import dittocad.kernel.blend.isOfLooseEdges
import dittocad.kernel.blend.withRestoredBalls
import dittocad.kernel.blend.withoutCutterFolds
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.boolean.coincident
import dittocad.kernel.boolean.oneSurface
import dittocad.kernel.boolean.withHalvesJoined
import dittocad.kernel.boolean.withSplitEdgesJoined
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.StoppedRounds
import dittocad.kernel.check.closedUp
import dittocad.kernel.diagnostics.Failure
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.failShort
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Border
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.circleThrough
import dittocad.kernel.geometry.splineBase
import dittocad.kernel.geometry.widened
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.edgesAround
import dittocad.kernel.topology.edgesMeeting
import dittocad.kernel.topology.editedOn
import dittocad.kernel.topology.facesAnsweringAny
import dittocad.kernel.topology.facesCalledAll
import dittocad.kernel.topology.facesCalledAny
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.facesSince
import dittocad.kernel.topology.meeting
import dittocad.kernel.topology.over
import dittocad.kernel.topology.withFaces
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sqrt

/**
 * A fillet of a body, however it was made, a file's as well as one of ours: the face [face] rounding the edge between
 * its two [sides], running smoothly into each along its rails, its cross-section an arc of [radius]. A side is the faces
 * on one surface it runs into, several where holes cut that surface in pieces. [chain] is every face of the fillet it
 * runs on into, a ball where three meet among them: they come off and go back together.
 */
class Round(
    val face: FaceName,
    val sides: Pair<Set<FaceName>, Set<FaceName>>,
    val arc: Arc,
    val rails: Set<Edge>,
    val chain: Set<FaceName>,
) {
    val radius: Double get() = arc.radius

    /**
     * The radius at which this fillet's middle lies [distance] out along its outward normal from where it lies now: its
     * middle stands a radius times `1 / cos(sweep / 2) - 1` from the sharp edge it rounds, nearer it for a smaller round
     * on an outside edge and further for a smaller one in an inside corner.
     */
    fun radiusMovedBy(distance: Double): Double = radius + (if (arc.convex) -distance else distance) / (1.0 / cos(arc.sweep / 2) - 1.0)

    /**
     * How far this fillet's middle lies from the sharp edge it rounds: moved that far towards it, out from an outside
     * edge or in from an inside corner, it has no radius left. A nearly flat fillet lies very near its edge.
     */
    val closesAt: Double get() = radius * (1.0 / cos(arc.sweep / 2) - 1.0)
}

/** Each face on one side of [this] fillet with each on the other: the edges it rounds lie between such pairs. */
internal fun Round.pairs(): List<Pair<FaceName, FaceName>> = sides.first.flatMap { a -> sides.second.map { b -> a to b } }

/**
 * The work of finding fillets, counted: how many faces were fitted as fillets along curved edges and as balls, and
 * how many times a body's fillets were read.
 */
object RoundWork {
    var restoredSides: Long = 0L
        internal set
    var returnedEdges: Long = 0L
        internal set
    var trimEdges: Long = 0L
        internal set
    var contactFaces: Long = 0L
        internal set
    var supportEdges: Long = 0L
        internal set
    var sweeps: Long = 0L
        internal set
    var balls: Long = 0L
        internal set
    var readings: Long = 0L
        internal set
    var orderSteps: Long = 0L
        internal set

    var mitreNeighbours: Long = 0L
        internal set

    var ridgeEnds: Long = 0L
        internal set

    /** How many times a face was read as a fillet of the faces it runs on into, not kept from the same ask before. */
    var roundsIn: Long = 0L
        internal set

    /** How many times fillets were taken off a body ([Rounds.remove]). */
    var removals: Long = 0L
        internal set

    /** How many times fillets were taken off from under those laid over them, and those laid back ([Rounds.removeFromUnder]). */
    var fromUnder: Long = 0L
        internal set

    /** How many times the faces beside fillets were closed over them, not kept from the same ask just before. */
    var closings: Long = 0L
        internal set

    /** How many times an in-place resize ran resurfacing ([ResizedInPlace]), not kept from the same try earlier in the edit. */
    var inPlaceTries: Long = 0L
        internal set

    /** How many resizes were made in place ([ResizedInPlace]). */
    var inPlace: Long = 0L
        internal set

    /** How many resizes could not be made in place, and took the rounds over them off and laid them back. */
    var notInPlace: Long = 0L
        internal set

    var rimPatches: Long = 0L
        internal set

    /** How many edges a face's reading as a fillet was checked at, to see the faces beside them stand as they did. */
    var edgesRechecked: Long = 0L
        internal set

    /** How many union-find steps [chainsOf] ran to group fillets into chains. */
    var chainSteps: Long = 0L
        internal set

    /** How many candidate fillet chains [RoundRemoval.endingOn] evaluated against removed fillets. */
    var endingChains: Long = 0L
        internal set

    /** How many times a resize fell back to in-place, apart, or grown tries after direct resizing failed. */
    var resizeFallbacks: Long = 0L
        internal set

    /** How many times putting fillets back built planar or ring wedges ([Wedges.rounded]). */
    var wedgePutTries: Long = 0L
        internal set
}

/** A fillet's cross-section: an arc of [radius] turning through [sweep] radians, round an outside edge where [convex]. */
data class Arc(val radius: Double, val sweep: Double, val convex: Boolean)

/**
 * Fillets found on any body and edited as fillets: taken off, the faces they rounded meeting again in the sharp edge
 * they rounded, and put back at another radius. A fillet is a cylinder whose rails run along its axis or a torus whose
 * rails run round its axis, each meeting one other face smoothly along each of its two rails; fillets of one radius that
 * run smoothly into each other, and the balls of that radius where they meet, are one chain.
 */
object Rounds {
    /** The fillets of [body]. */
    fun of(body: Body, tolerance: Tolerance = Tolerance.DEFAULT): List<Round> = RoundReading.of(body, tolerance, swept = false)

    /**
     * The fillets of [body], those along curved edges among them: a file's B-spline faces whose ends are arcs of one
     * radius square to them, each running smoothly into a face along either side ([Swept]). They come off as any
     * fillet does.
     */
    fun withSwept(body: Body, tolerance: Tolerance = Tolerance.DEFAULT): List<Round> = RoundReading.of(body, tolerance, swept = true)

    /** [face] of [body] as a fillet, one along a curved edge among them ([withSwept]), or null where it is not one. */
    fun roundOf(body: Body, face: FaceName, tolerance: Tolerance = Tolerance.DEFAULT): Round? = RoundReading.roundOf(body, face, tolerance)

    /**
     * [body] with the fillets [faces] taken off, each with the whole chain it runs on into: the faces each rounded meeting
     * again, as sharp as before it was rounded, every other face as it was and keeping its name. A face that is no fillet
     * is refused, saying which. A body's fillets are read once ([withSwept]), however many are taken off it in turn.
     * Fillets laid over them after that keep them from coming off alone come off with them and are laid back on what is
     * left ([removeFromUnder]), as they are where the faces are deleted ([Heals.deleteFaces]): [underLaid] is that, asked
     * only where they do not come off alone, and made once for a delete that asks it too.
     */
    fun remove(
        body: Body,
        faces: Set<FaceName>,
        tolerance: Tolerance = Tolerance.DEFAULT,
        underLaid: Lazy<Outcome<Body>?> = lazy { removeFromUnder(body, faces, tolerance) },
    ): Outcome<Body> = withRoundTries {
        RoundWork.removals++
        val worked = tolerance.over(body)
        val landed = LandsBetween(body, worked, RoundPutting::landName).putBack(faces) ?: body
        offJoinedRims(body, landed, faces, tolerance)
            ?: RoundRemoval.mitred(landed, faces, tolerance)
            ?: RoundRemoval.onRidge(landed, faces, tolerance)
            ?: offAloneOrUnder(body, landed, faces, tolerance, underLaid)
    }

    private fun offJoinedRims(body: Body, landed: Body, faces: Set<FaceName>, tolerance: Tolerance): Outcome<Body>? {
        val worked = tolerance.over(body)
        val joined = outcomeOf { landed.joinedRims(faces, worked) }.orNull() ?: return null
        // Patches that all come off as they stand leave the seams of the faces beside them where they were.
        return sequenceOf(landed to faces, joined.body to joined.names)
            .map { (from, picks) -> RoundRemoval.removeAmong(from, picks, tolerance) { withSwept(it, tolerance) } }
            .firstOrNull { made ->
                val left = made.orNull()
                left != null && joined.patches.all { left.faceCalled(it) == null } && BodyCheck.soundSince(left, listOf(body), worked)
            }
    }

    private fun offAloneOrUnder(
        body: Body,
        landed: Body,
        faces: Set<FaceName>,
        tolerance: Tolerance,
        underLaid: Lazy<Outcome<Body>?>,
    ): Outcome<Body> {
        val alone = RoundRemoval.removeAmong(landed, faces, tolerance) { withSwept(it, tolerance) }
        if (alone is Outcome.Done) return alone
        val worked = tolerance.over(body)
        return underLaid.value
            ?.takeIf { laid -> laid.orNull()?.let { BodyCheck.soundSince(it, listOf(body), worked) } == true }
            ?: faces.singleOrNull()?.let { BetweenBalls(body, tolerance).remove(it) }?.let { Outcome.Done(it) }
            ?: faces.singleOrNull()?.let { RoundedLip(body, tolerance).remove(it) }?.let { Outcome.Done(it) }
            ?: alone
    }

    /**
     * The fillets named [faces], each with its chain, and with them every fillet made after one of them that lies over
     * it, and so on up; empty where none lies over them, or one of [faces] is no fillet. A fillet under another cannot
     * come off alone and leave the later one as it is: that one rounds an edge of it.
     */
    fun withLater(body: Body, faces: Set<FaceName>, tolerance: Tolerance = Tolerance.DEFAULT): Set<FaceName> =
        RoundRemoval.withLater(body, faces, tolerance, endingOnLater = true)

    /**
     * [body] with the fillets [faces] taken off from under the fillets laid over them after: those come off first, and
     * each is laid back where both the faces it rounded are still there to meet. One that rounded an edge of a fillet
     * taken off has gone with it. Null where nothing lies over [faces].
     */
    fun removeFromUnder(body: Body, faces: Set<FaceName>, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<Body>? = withRoundTries {
        RoundRemoval.removeFromUnder(body, faces, tolerance, laidBack = true)
    }

    /**
     * [body] with its fillets [faces] at [radius], each with the whole chain it runs on into: taken off and put back, the
     * faces they round trimmed back to them anew, each face of them keeping its name. Blends laid over them after, as a
     * tray's floor round runs round the round of an inside corner, come off first, once for all of [faces], and go back
     * after them ([resizedUnder]). [alone] resizes [faces] alone: where a chain they run on into holds fillets not among
     * them, as a file's solid holds where one row rounded an edge and a later row of the same size the edges it meets,
     * those go back at their own radius after [faces], ending on them as they would on any fillet; a chain none of
     * [faces] is a fillet of, named by a ball or canal of it, is resized whole.
     */
    fun resize(
        body: Body,
        faces: Set<FaceName>,
        radius: Double,
        tolerance: Tolerance = Tolerance.DEFAULT,
        alone: Boolean = false,
    ): Outcome<Body> = withRoundTries {
        body.editedOn(body.facesCalledAll(faces), tolerance, Failure::isOfLooseEdges) { near ->
            outcomeOf {
                val (whole, asked) = halvesJoined(near.body, faces, near.tolerance)
                val own = if (alone) asked + runOverFillets(whole, asked, near.tolerance) else asked
                val grown = outcomeOf { grownPastThoseUnder(whole, own, radius, near.tolerance) }.orNull()
                val reach = if (alone) Reach.OWN else Reach.CHAIN
                val made = grown ?: resized(whole, own, radius, near.tolerance, reach)
                val over = LostCorners(made, whole).ranOnFrom(own)
                (if (over.isEmpty()) made else resized(whole, own + over, radius, near.tolerance, reach)).closedUp(near.body)
            }
        }
    }

    /**
     * The fillets [faces] roll on into over an edge where two larger fillets under them meet: one ball rolls both, so the one has
     * no size apart from the other, and left at the old one it could not go on from the new.
     */
    private fun runOverFillets(body: Body, faces: Set<FaceName>, tolerance: Tolerance): List<FaceName> =
        faces.mapNotNull { roundOf(body, it, tolerance) }.flatMap { round ->
            val beside = body.facesCalledAny(setOf(round.face)).flatMap(body::facesBeside).distinct().filter { it.name in round.chain }
            beside.mapNotNull { roundOf(body, it.name, tolerance) }.filter { on ->
                val sides = on.sides.first + on.sides.second
                val larger = { side: FaceName -> roundOf(body, side, tolerance)?.let { it.radius > on.radius } == true }
                sides.none { it in round.sides.first || it in round.sides.second } && sides.all(larger)
            }.map { it.face }
        }

    /** How much of the chains of the fillets asked a resize takes to the new radius. */
    private enum class Reach { CHAIN, OWN }

    /**
     * [body] with each fillet of [faces] that a file wrote in pieces parted along its length made one face, and the names
     * [faces] go by there: such a piece rounds between a wall and the piece beside it, or is no round at all, and no ball
     * of another radius rolls along a face of its own fillet.
     */
    private fun halvesJoined(body: Body, faces: Set<FaceName>, tolerance: Tolerance): Pair<Body, Set<FaceName>> {
        val halves = faces.mapNotNull(body::faceCalled).filter { face ->
            face.edges.any { edge ->
                runsAlong(face.surface, edge, tolerance) && body.facesOn(edge).any { it !== face && oneSurface(it.surface, face.surface) }
            }
        }
        val joined = if (halves.isEmpty()) body else body.withHalvesJoined(halves, tolerance)
        if (joined === body) return body to faces
        val now = faces.mapTo(LinkedHashSet()) { name -> joined.facesAnswering(name).first().name }
        return joined to now
    }

    /** Whether [edge] runs the way a fillet on [surface] does: along a cylinder's axis, or round a torus's. */
    private fun runsAlong(surface: Surface, edge: Edge, tolerance: Tolerance): Boolean {
        val way = when (surface) {
            is Cylinder -> surface.frame.z
            is Torus -> surface.frame.z cross (edge.midpoint - surface.frame.origin)
            else -> return false
        }
        val on = edge.curve.derivative((edge.start + edge.end) / 2.0)
        return (on.normalized() cross way.normalized()).length <= tolerance.angular
    }

    private fun resized(body: Body, faces: Set<FaceName>, radius: Double, tolerance: Tolerance, reach: Reach): Body =
        resizedAtTrims(body, faces, radius, tolerance)
            ?: FullRounds.resized(body, faces, radius, tolerance)
            ?: FullRounds.aboutTheirAxes(resizedAsFillets(body, faces, radius, tolerance, reach), body, faces, tolerance).let { made ->
                (if (reach == Reach.OWN) rolledAbout(made, body, faces, radius, tolerance) else null) ?: made
            }

    private fun resizedAsFillets(body: Body, faces: Set<FaceName>, radius: Double, tolerance: Tolerance, reach: Reach): Body =
        inPlace(body, faces, radius, tolerance, reach)
            ?: outcomeOf {
                resizedUnder(body, faces, radius, tolerance, reach)
                    ?: resizedUnderLaid(body, faces, radius, tolerance, reach)
                    ?: resizedDirect(body, faces, radius, tolerance, reach)
            }.let { made ->
                made.orNull()
                    ?: made.takeUnless { reach == Reach.CHAIN && it.ballDoesNotFit() }?.let {
                        RoundWork.resizeFallbacks++
                        fallbackResize(body, faces, radius, tolerance, reach)
                    }
                    ?: made.orFail()
            }

    private fun fallbackResize(body: Body, faces: Set<FaceName>, radius: Double, tolerance: Tolerance, reach: Reach): Body? = when (reach) {
        Reach.CHAIN -> inPlaceChain(body, faces, radius, tolerance)
        Reach.OWN -> resizedApart(body, faces, radius, tolerance)
    } ?: grownInPlace(body, faces, radius, tolerance) ?: when (reach) {
        Reach.CHAIN -> inPlaceChain(body, faces, radius, tolerance, runsOut = true)
        Reach.OWN -> soundInPlace(body, faces, radius, tolerance, runsOut = true)
            ?: soundInPlace(body, faces, radius, tolerance, refilling = true)
            ?: faces.singleOrNull()?.let { narrowed(body, it, radius, tolerance) }
    }

    /**
     * The fillets [faces] at a [radius] larger than that of the fillets they rolled on over: no ball of theirs rolls over
     * those any more, which run round them instead, as they would had [faces] been that large when they were made. All come
     * off, [faces] go back first, then those that lay under them, round them, and what else lay over those. Null where
     * [faces] roll over no smaller fillet, or no sound solid comes of it.
     */
    private fun grownPastThoseUnder(body: Body, faces: Set<FaceName>, radius: Double, tolerance: Tolerance): Body? {
        val beneath = faces.mapNotNull { roundOf(body, it, tolerance) }.flatMapTo(LinkedHashSet()) { round ->
            val sides = round.sides.first + round.sides.second
            val passed = sides.all { side -> roundOf(body, side, tolerance)?.radius?.let { it > round.radius && it < radius } == true }
            if (passed) sides else emptySet()
        }.ifEmpty { return null }
        val all = withSwept(body, tolerance)
        val asked = all.filter { it.face in faces }
        val order = RoundOrder(all)
        // Those that share a fillet laid over them run on into each other in a mitre once it is off, and come off together.
        val under = order.grownUnder(all.filter { it.face in beneath }, faces)
        val names = { rounds: List<Round> -> rounds.mapTo(LinkedHashSet()) { it.face } }
        val off = { from: Body, which: Set<FaceName> ->
            RoundRemoval.takenOff(from, which, tolerance, mode = RoundRemoval.Mode.NO_CURVED_WEDGE) { withSwept(it, tolerance) }
        }
        val lifted = off(body, names(asked + order.laidOver(under)))
        val bare = off(lifted.body, names(under))
        val first = asked.filter { round -> names(under).none { it in round.sides.first || it in round.sides.second } }
        val grown = RoundPutting.rounded(bare.body, body, listOf(first), radius, tolerance)
        val round = RoundPutting.rounded(grown, body, bare.chains, null, tolerance, about = names(first))
        val rest = lifted.chains.map { chain -> chain.filter { it.face !in faces } }.filter { it.isNotEmpty() }
        return RoundPutting.rounded(round, body, RoundRemoval.underFirst(rest), null, tolerance, meetingOnly = true)
            .takeIf { BodyCheck.soundSince(it, listOf(body), tolerance.over(body)) }
    }

    private fun resizedDirect(body: Body, faces: Set<FaceName>, radius: Double, tolerance: Tolerance, reach: Reach): Body {
        val all = withSwept(body, tolerance)
        // A fillet on the same line, past a slot, is resized with the one asked as a piece of it, but not where [faces] alone are.
        // They go back in the order they were laid in, whichever the body lists first.
        val chains = chainsOf(all, faces).flatMap { if (reach == Reach.OWN) listOf(it) else piecesOf(body, it, all, tolerance) }
            .distinctBy { chain -> chain.map { it.face } }.let(RoundRemoval::underFirst)
        val flat = chains.flatten()
        val named = { chain: List<Round> -> reach == Reach.OWN && chain.any { it.face in faces } }
        val asked = chains.map { chain -> if (named(chain)) chain.filter { it.face in faces } else chain }
        val excluded = flat.flatMapTo(LinkedHashSet()) { it.chain + it.face }
        BallFitCheck(body, all, tolerance.over(body)).requireFits(asked.flatten(), radius, excluded)
        val directBare = outcomeOf { RoundRemoval.removed(body, flat, tolerance, RoundRemoval.Mode.NO_CURVED_WEDGE) }
        val bare = (directBare.orNull() ?: bareOnceMore(body, flat, chains.size, reach, tolerance) ?: directBare.orFail())
            .withRetracedEdgesParted(tolerance.over(body))
            .withSplitEdgesJoined(tolerance.over(body))
        val rest = chains.filter(named).map { chain -> chain.filterNot { it.face in faces } }.filter { it.isNotEmpty() }
        if (rest.isEmpty()) {
            val put = { size: Double -> Sharp(bare, asked).rounded(body, size, tolerance) }
            return outcomeOf { bare.rolledOn(flat, radius, tolerance, put) }.orNull()
                ?: put(radius).trimmedRims(flat.mapTo(LinkedHashSet()) { it.face }, tolerance)
        }
        // Fillets of one chain left at their own radius meet those resized: all go back in one build, each at its radius,
        // so that where two of different radii meet they are cut by each other.
        val sized = rest.flatMap { chain -> retainedSizes(chain, tolerance) }.toMap() + asked.flatten().associate { it.face to radius }
        val together = outcomeOf { RoundPutting.rounded(bare, body, chains, null, tolerance, sized = sized) }
        return together.orNull() ?: rest.fold(RoundPutting.rounded(bare, body, asked, radius, tolerance)) { laid, chain ->
            RoundPutting.rounded(laid, body, listOf(chain), null, tolerance)
        }
    }

    /**
     * [body] with the whole chains [flat] off where they do not come off in one go and only some of their fillets are to
     * change size: their corners closed by what meets there, or as a delete of them takes them off ([remove]). Null where
     * neither makes a sound body.
     */
    private fun bareOnceMore(body: Body, flat: List<Round>, chainCount: Int, reach: Reach, tolerance: Tolerance): Body? {
        if (reach != Reach.OWN) return null
        val takenFaces = flat.mapTo(LinkedHashSet()) { it.face }
        val closed = if (chainCount <= 1) {
            null
        } else {
            RoundRemoval.removeFromUnder(body, takenFaces, tolerance, laidBack = true, mode = RoundRemoval.Mode.TOPOLOGICAL)
        }
        val sound = { made: Body -> BodyCheck.soundSince(made, listOf(body), tolerance.over(body)) }
        return closed?.orNull()?.takeIf(sound) ?: remove(body, takenFaces, tolerance).orNull()?.takeIf(sound)
    }

    /**
     * [faces] resized alone where they lie ([ResizedInPlace]), where that makes a sound body: nothing else taken off and
     * laid back. Null elsewhere, counted, and the rounds over them are taken off and laid back as before.
     */
    private fun inPlace(body: Body, faces: Set<FaceName>, radius: Double, tolerance: Tolerance, reach: Reach): Body? {
        if (reach != Reach.OWN) return null
        val sound = soundInPlace(body, faces, radius, tolerance)
        if (sound == null) RoundWork.notInPlace++ else RoundWork.inPlace++
        return sound
    }

    /**
     * [resize] of [faces] under the fillets a file's solid had laid over them after, as an upright round run on over the
     * round of a bend, its corner rounding the edge where the bend's rounds met: those come off first, each with its
     * whole chain, [faces] are read and resized on what is left, their chains whole again there, and they go back at
     * their own radii. Null where none lies over [faces].
     */
    private fun resizedUnderLaid(body: Body, faces: Set<FaceName>, radius: Double, tolerance: Tolerance, reach: Reach): Body? {
        val all = withSwept(body, tolerance)
        val asked = all.filter { round -> round.face in faces || round.chain.any(faces::contains) }.ifEmpty { return null }
        // One of [asked] laid over another is resized with it, not held at its own radius: it is not taken off first.
        val over = laidOver(all, asked).minus(asked.toSet()).ifEmpty { return null }
        val overFaces = over.mapTo(LinkedHashSet()) { it.face }
        val resizedAsked = if (reach == Reach.OWN) asked.filter { it.face in faces } else asked
        val excluded = overFaces + asked.flatMapTo(LinkedHashSet()) { it.chain + it.face }
        BallFitCheck(body, all, tolerance.over(body)).requireFits(resizedAsked, radius, excluded)
        val taken = RoundRemoval.takenOff(body, overFaces, tolerance, mode = RoundRemoval.Mode.NO_CURVED_WEDGE) {
            withSwept(it, tolerance)
        }
        val resized = resized(taken.body.withSplitEdgesJoined(tolerance.over(body)), faces, radius, tolerance, reach)
        return RoundPutting.rounded(resized, body, taken.chains, null, tolerance)
    }

    /**
     * [resize] of [faces] under the blends laid over them after: each whole, every face its name says it is of, the
     * balls and canals it turns corners with as well as its fillets, is deleted ([Heals]), [faces] resized, and each laid
     * back at its own radius on the edges between the faces its fillets rounded, under its own name, those under first.
     * Null where no blend lies over [faces]; refused where one laid over them is no fillet.
     */
    private fun resizedUnder(body: Body, faces: Set<FaceName>, radius: Double, tolerance: Tolerance, reach: Reach): Body? {
        val blends = blendsOver(body, faces).ifEmpty { return null }
        val radii = blends.map { (named, laid) ->
            laid.firstNotNullOfOrNull { roundOf(body, it.name, tolerance)?.radius } ?: fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "$named is laid over ${faces.joinToString {
                    it.value
                }} and is no fillet, so it cannot be laid back over it at another radius",
                faces = laid.map { it.name },
            )
        }
        val names = blends.flatMapTo(LinkedHashSet()) { (_, laid) -> laid.map { it.name } }
        // The edges the blends left their faces with, parted where they met each other, are whole again under them.
        val bare = Heals.deleteFaces(body, names, tolerance).orFail().withSplitEdgesJoined(tolerance.over(body))
        return blends.zip(radii).fold(resized(bare, faces, radius, tolerance, reach)) { made, (blend, size) ->
            val (named, laid) = blend
            val edges = laid.map { RoundPutting.sidesNamed(it.name.value.removePrefix("$named[")) }.filter { it.size == 2 }.distinct()
                .flatMap { sides -> sides.toList().let { (a, b) -> Blends.edgesBetween(made, FaceName(a), FaceName(b)) } }.distinct()
            Blends.fillet(made, edges, size, named, tolerance).orFail().let { rolled ->
                if (rolled.foldsCutter(made, named)) {
                    Blends.filletMade(made, edges, size, named, tolerance, resized = true).orFail()
                } else {
                    rolled
                }
            }
        }
    }

    /**
     * The blends laid over [faces] after them, each by its name with its faces, and those laid over them, in the order
     * they were laid: a blend's face is named for it with the faces it lies between, `name[side|side]`.
     */
    private fun blendsOver(body: Body, faces: Set<FaceName>): List<Pair<String, List<Face>>> {
        val blendOf = { of: Face -> of.name.value.substringBefore('[', "").takeIf { named -> named.isNotEmpty() } }
        val byBlend = body.faces.filter { blendOf(it) != null }.groupBy { checkNotNull(blendOf(it)) }
        val over = ArrayList<Pair<String, List<Face>>>()
        val under = faces.mapTo(LinkedHashSet()) { it.value }
        while (true) {
            val next = byBlend.entries.firstOrNull { (named, laid) ->
                over.none { it.first == named } && laid.none { it.name.value in under } &&
                    laid.any { RoundPutting.sidesNamed(it.name.value.removePrefix("$named[")).any(under::contains) }
            } ?: return over
            over += next.key to next.value
            under += next.value.map { it.name.value }
        }
    }

    /**
     * [body] with the ball [face], where three of its fillets meet at a corner, moved [distance] along its outward normal
     * at its middle: the whole chain at the radius whose ball lies there ([BallReach]). The ball is a sphere or a file's
     * patch set off from one ([BallAnew.sphereOf]). Null where [face] is no ball of a chain of fillets.
     */
    fun moveBall(body: Body, face: FaceName, distance: Double, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<Body>? {
        val ball = body.faceCalled(face) ?: return null
        val sphere = BallAnew.sphereOf(ball) ?: return null
        val rounds = if (ball.surface is Sphere) of(body, tolerance.over(body)) else withSwept(body, tolerance)
        val chain = rounds.filter { face in it.chain }.takeIf { it.isNotEmpty() } ?: return null
        return outcomeOf {
            val radius = BallReach.of(ball, sphere, chain, body, tolerance.over(body))?.radius(chain.first(), distance)
                ?: fail(
                    FailureKind.UNSUPPORTED_GEOMETRY,
                    "moving a ball whose fillets do not round three faces meeting at one corner is not built yet",
                    faces = listOf(face),
                )
            resize(body, setOf(chain.first().face), radius, tolerance).orFail()
        }
    }

    // A move can carry a wide round with its walls if the round cannot be taken off and put back.
    fun around(
        body: Body,
        faces: Set<FaceName>,
        tolerance: Tolerance = Tolerance.DEFAULT,
        sharp: Outcome<Sharp> = sharpAround(body, faces, tolerance),
        riding: Boolean = false,
        edit: (Body) -> Outcome<Body>,
    ): Outcome<Body> = outcomeOf {
        fun restored(bare: Sharp): Body {
            val made = RoundPutting.rounded(edit(bare.body).orFail(), body, bare.chains, null, tolerance, edgesGone = true)
            bare.chains.forEach { chain ->
                chain.firstOrNull { made.faceCalled(Wedges.endNameOf(it.face)) != null }?.let(RoundPutting::noEdge)
                chain.firstOrNull { RoundPutting.endsFlat(made, body, it) }?.let(RoundPutting::stopped)
            }
            return made
        }
        val whole = outcomeOf { restored(sharp.orFail()) }
        if (!riding || whole is Outcome.Done) return@outcomeOf whole.orFail()
        val narrow = sharpAround(body, faces, tolerance, Taken.NARROW)
        if (narrow === sharp) return@outcomeOf whole.orFail()
        val made = outcomeOf { restored(narrow.orFail()) }.orNull() ?: return@outcomeOf whole.orFail()
        val bare = sharp.orNull()
        if (bare != null && !WideRounds.rides(made, bare.body, bare.chains.flatten(), tolerance.over(body))) {
            return@outcomeOf whole.orFail()
        }
        made
    }

    /** A body with the fillets beside some of its faces taken off, and the [chains] that came off, to go back. */
    class Sharp internal constructor(val body: Body, internal val chains: List<List<Round>>) {
        internal fun rounded(was: Body, radius: Double, tolerance: Tolerance): Body =
            RoundPutting.rounded(body, was, chains, radius, tolerance)
    }

    // Narrow fillets come off while the wide ones move with the walls.
    enum class Taken { BESIDE, NARROW, THESE }

    /**
     * [body] with every fillet beside [faces] taken off, as [around] edits it: whatever the edit, so one made ready
     * serves every edit of those faces, as each trial move of a face's range; kept with the body, each step of a drag.
     * With [taken] [Taken.THESE], the fillets [faces] themselves come off, and only what came off with them goes back:
     * the edit makes them anew.
     */
    fun sharpAround(
        body: Body,
        faces: Set<FaceName>,
        tolerance: Tolerance = Tolerance.DEFAULT,
        taken: Taken = Taken.BESIDE,
    ): Outcome<Sharp> = when (taken) {
        Taken.BESIDE -> body.sharpAmong.of(faces to tolerance) { sharpened(body, faces, tolerance) }
        Taken.NARROW -> body.sharpAmong.of(Triple(faces, tolerance, taken)) { narrowed(body, faces, tolerance) }
        Taken.THESE -> outcomeOf {
            val all = withSwept(body, tolerance)
            val bare = offWith(body, all, all.filter { it.face in faces }, tolerance)
            Sharp(bare.body, bare.chains.map { chain -> chain.filter { it.face !in faces } }.filter { it.isNotEmpty() })
        }
    }

    private fun sharpened(body: Body, faces: Set<FaceName>, tolerance: Tolerance): Outcome<Sharp> = outcomeOf {
        MoveWork.readied++
        val all = withSwept(body, tolerance)
        offWith(body, all, all.filter { round -> faces.any { it in round.sides.first || it in round.sides.second } }, tolerance)
    }

    private fun narrowed(body: Body, faces: Set<FaceName>, tolerance: Tolerance): Outcome<Sharp> {
        val all = withSwept(body, tolerance)
        val beside = body.facesCalledAny(faces).flatMap(body::facesBeside).distinct()
            .mapNotNull { roundOf(body, it.name, tolerance) }
            .filter { round -> faces.any { it in round.sides.first || it in round.sides.second } }
        val narrow = beside.filterNot { Wedges.anyFull(body, listOf(it)) }
        if (narrow.isEmpty() || narrow.size == beside.size) return sharpAround(body, faces, tolerance)
        return outcomeOf { offWith(body, all, narrow, tolerance) }
    }

    /** [body] with the fillets [beside] taken off, each with its chain and with those laid over it, from among [all]. */
    private fun offWith(body: Body, all: List<Round>, beside: List<Round>, tolerance: Tolerance): Sharp {
        // A fillet laid over one beside the faces rounds an edge of it: it comes off first, and goes back after it. Only
        // those come off: where one of them comes off only with others laid back on what is left ([removeFromUnder]), the
        // edit has no sharp body to work on. Those others lie away from the faces, and taking them off and laying them
        // back cost seconds for a drag that was refused all the same.
        val held = (beside + RoundOrder(all).laidOver(beside)).distinct()
        val heldFaces = held.mapTo(LinkedHashSet()) { it.face }
        val chains = RoundRemoval.underFirst(chainsOf(all, heldFaces))
        val taken = when {
            held.size > beside.size ->
                RoundRemoval.takenOff(body, heldFaces, tolerance, laidBack = false, mode = RoundRemoval.Mode.NO_CURVED_WEDGE) {
                    withSwept(it, tolerance)
                }
            else -> Sharp(RoundRemoval.removed(body, chains.flatten(), tolerance, RoundRemoval.Mode.NO_CURVED_WEDGE), chains)
        }
        // An edge or a face that the fillets parted, its pieces meeting under them, is whole again, as it was before.
        val fine = tolerance.over(body)
        val outlined = taken.body.withoutSpurs(body).withoutFolds(body, fine).withMetFacesJoined(body, fine)
        return Sharp(outlined.withSplitEdgesJoined(fine, body), taken.chains)
    }

    /** How far apart two radii may be, as a share of either, for their fillets to be one: as nearly as a file writes an arc as a spline. */
    internal const val RADII = 1e-5
}

/** [Rounds.removeFromUnder] taking off only fillets laid over [faces] or ending directly on [faces], never cascading across unrelated runs. */
internal fun removeDirectFromUnder(body: Body, faces: Set<FaceName>, tolerance: Tolerance): Outcome<Body>? =
    RoundRemoval.removeDirectFromUnder(body, faces, tolerance)

/** Taking off the fillets a caller names and no more, the rest of their chains left standing. */
object RoundPieces {
    /**
     * [body] with exactly the fillets [faces] taken off, and with them the balls of their chains they end on: the faces
     * each rounded meet again as sharp as before, and the fillets they ran on into at those balls stay, each carried on
     * to where it now meets the next. Which fillets come off is the caller's to say; one that is no fillet is refused.
     */
    fun off(body: Body, faces: Set<FaceName>, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<Body> = outcomeOf {
        BetweenBalls(body, tolerance).removeNamedAtRing(faces)?.let { return@outcomeOf it }
        val all = Rounds.withSwept(body, tolerance)
        val given = chainsOf(all, faces).flatten().filter { it.face in faces }
        val fillets = all.mapTo(LinkedHashSet()) { it.face }
        val ends = faces.flatMapTo(LinkedHashSet()) { body.facesCalled(it).last().edges }
        val balls = given.flatMapTo(LinkedHashSet()) { it.chain }
            .filter { it !in fillets && it !in faces && body.facesCalled(it).lastOrNull()?.edges?.any(ends::contains) == true }
        val off = faces + balls
        RoundRemoval.removed(body, given.map { Round(it.face, it.sides, it.arc, it.rails, off) }, tolerance)
    }
}

internal fun liftLip(body: Body, chain: List<Round>, fit: Tolerance): Body = RoundRemoval.removed(body, chain, fit)

internal fun putLip(sharp: Body, body: Body, chain: List<Round>, fit: Tolerance): Body =
    RoundPutting.rounded(sharp, body, listOf(chain), null, fit, meetingOnly = true)

/** Taking fillets off a body, alone or from under fillets laid over them. */
private object RoundRemoval {
    fun mitred(body: Body, faces: Set<FaceName>, tolerance: Tolerance): Outcome<Body>? = outcomeOf {
        val made = RoundMitres(body, tolerance).removed(faces) ?: return null
        leftStopped(body, made)
        made
    }.takeIf { it is Outcome.Done && BodyCheck.soundSince(it.value, listOf(body), tolerance.over(body)) }

    fun onRidge(body: Body, faces: Set<FaceName>, tolerance: Tolerance): Outcome<Body>? = outcomeOf {
        val made = body.sharpRidge(faces, tolerance) ?: return null
        leftStopped(body, made)
        made
    }.takeIf { it is Outcome.Done && BodyCheck.soundSince(it.value, listOf(body), tolerance.over(body)) }

    /** [runsOn] where the fillets stay off, those rolled over them run on over the gap ([RolledOver]). */
    enum class Mode(val nested: Boolean, val curvedWedge: Boolean, val topological: Boolean, val runsOn: Boolean = false) {
        NORMAL(false, true, false, runsOn = true),
        CHAINS_TOGETHER(false, false, false, runsOn = true),
        NESTED(true, true, false),
        NO_CURVED_WEDGE(false, false, false),
        TOPOLOGICAL(false, false, true),
        NESTED_NO_CURVED_WEDGE(true, false, false),
    }

    /** [Rounds.remove] among the fillets [found] on a body, read anew on what each fillet taken off leaves. */
    fun removeAmong(
        body: Body,
        faces: Set<FaceName>,
        tolerance: Tolerance,
        laidBack: Boolean = true,
        mode: Mode = Mode.NORMAL,
        deleting: Set<FaceName> = emptySet(),
        found: (Body) -> List<Round>,
    ): Outcome<Body> = outcomeOf {
        takenOff(body, faces, tolerance, laidBack, mode, deleting, found).body.also { leftStopped(body, it) }
    }

    /**
     * [body] with the fillets [faces] taken off as [removeAmong] does, and the chains that came off, in the order they go
     * back: each as it was read when it came off, a chain under another read once that one was off, so that it holds
     * the fillets it was one with under it, as the rounds of a bend's rim that meet in mitres once the round laid over
     * their mitres is off (cut bench cup).
     */
    fun takenOff(
        body: Body,
        faces: Set<FaceName>,
        tolerance: Tolerance,
        laidBack: Boolean = true,
        mode: Mode = Mode.NORMAL,
        deleting: Set<FaceName> = emptySet(),
        found: (Body) -> List<Round>,
    ): Rounds.Sharp {
        val all = found(body)
        // A chain is listed from each of its fillets in turn: it is one chain however it is listed.
        val chains = chainsOf(all, faces).distinctBy { chain -> chain.mapTo(LinkedHashSet()) { it.face } }
        val asked = chains.flatten()
        val named = { rounds: List<Round> -> rounds.mapTo(LinkedHashSet()) { it.face } }
        // A fillet laid over another comes off before it, as it was put on after it: the one under it is then whole again.
        val first = laterThan(all, asked).flatMapTo(LinkedHashSet()) { it.chain + it.face }
        val over = asked.filter { it.face in first }
        val after = { earlier: Rounds.Sharp, rest: Set<FaceName> ->
            takenOff(earlier.body, rest, tolerance, laidBack, mode, deleting, found).let { later ->
                Rounds.Sharp(later.body, later.chains + earlier.chains)
            }
        }
        return when {
            over.isNotEmpty() && over.size < asked.size -> after(
                overOff(body, named(over), tolerance, laidBack to mode, found),
                named(asked) - first,
            )
            // Chains that will not come off at once come off one after another, each read anew on what the last left.
            chains.size > 1 ->
                outcomeOf {
                    val together = when {
                        mode.topological -> Mode.TOPOLOGICAL
                        mode.runsOn -> Mode.CHAINS_TOGETHER
                        else -> Mode.NO_CURVED_WEDGE
                    }
                    removed(body, asked, tolerance, together)
                }.orNull()?.let { Rounds.Sharp(it, underFirst(chains)) }
                    ?: after(
                        takenOff(body, named(chains.first()), tolerance, laidBack, mode, deleting, found),
                        named(chains.drop(1).flatten()),
                    )
            else -> Rounds.Sharp(removed(body, asked, tolerance, mode, deleting = deleting), chains)
        }
    }

    /**
     * [Rounds.withLater], those that end on a fillet laid over [faces] taken with them only where [endingOnLater]: a fillet
     * laid back as it was where it met them stays as it was where it ends on others too, and those need not come off.
     */
    fun withLater(body: Body, faces: Set<FaceName>, tolerance: Tolerance, endingOnLater: Boolean = true): Set<FaceName> {
        val index = RoundIndex(Rounds.withSwept(body, tolerance))
        val asked = index.askedFor(faces) ?: return emptySet()
        val base = index.whole(asked)
        val grown = generateSequence(base) { held ->
            val ending = endingOn(body, index, if (endingOnLater) held else base)
            index.whole(held + index.laterThan(held) + ending).takeIf { it.size > held.size }
        }.last()
        return if (grown.size > base.size) index.membersOf(grown) else emptySet()
    }

    /** [Rounds.removeFromUnder] taking off only fillets laid over [faces] or ending directly on [faces], never cascading across unrelated runs. */
    fun removeDirectFromUnder(body: Body, faces: Set<FaceName>, tolerance: Tolerance): Outcome<Body>? {
        val all = Rounds.withSwept(body, tolerance)
        val index = RoundIndex(all)
        val asked = index.askedFor(faces) ?: return null
        val base = index.whole(asked)
        val direct = index.whole(base + index.laterThan(base) + endingOn(body, index, base))
        if (direct.size <= base.size) return null
        val both = index.membersOf(direct)
        val under = index.membersOf(base)
        RoundWork.fromUnder++
        return outcomeOf {
            val sharp = removed(body, direct, tolerance, Mode.NO_CURVED_WEDGE).also { leftStopped(body, it) }
            putBack(sharp, body, over(all, both, under, sharp), under, tolerance)
        }
    }

    /**
     * [Rounds.removeFromUnder], the fillets laid over [faces] taken off as [Rounds.remove] does where [laidBack], else only as fillets
     * are ([removeAmong]).
     */
    fun removeFromUnder(
        body: Body,
        faces: Set<FaceName>,
        tolerance: Tolerance,
        laidBack: Boolean,
        mode: Mode = Mode.NO_CURVED_WEDGE,
    ): Outcome<Body>? {
        RoundWork.fromUnder++
        // Those ending on a fillet laid over [faces] come off with it first; where that fails, they stay as they are.
        val tried = listOf(true, false).map { withLater(body, faces, tolerance, endingOnLater = it) }.filter { it.isNotEmpty() }.distinct()
        val made = tried.map { both -> lazy { removeFromUnder(body, faces, both, tolerance, laidBack, mode) } }.ifEmpty { return null }
        return made.firstOrNull { it.value is Outcome.Done }?.value
            ?: (if (laidBack) removeDirectOver(body, faces, tried, tolerance) else null)
            ?: (if (laidBack) removeAloneUnder(body, faces, tolerance) else null)
            ?: made.first().value
    }

    /**
     * [body] with [faces]'s chains and only the individual strictly smaller later fillet faces whose own sides lie on
     * them taken off together, keeping unrelated faces of those later chains intact where they run on cleanly to
     * staying walls and leave no unrounded sharp edge between the staying wall and the removed chain's walls.
     */
    private fun removeDirectOver(body: Body, faces: Set<FaceName>, tried: List<Set<FaceName>>, tolerance: Tolerance): Outcome<Body>? {
        val all = Rounds.withSwept(body, tolerance)
        val asked = all.filter { round -> faces.any { it == round.face || it in round.chain } }
        if (faces.any { name -> asked.none { name == it.face || name in it.chain } }) return null
        val named = asked.mapTo(LinkedHashSet()) { it.face }
        val chained = asked.flatMapTo(LinkedHashSet()) { it.chain }
        val base = all.filter { it.face in named || it.face in chained || it.chain.any(named::contains) }
        val direct = directOver(all, base, chained)
        val closing = direct.mapTo(LinkedHashSet()) { it.face } + chained
        if (direct.size <= base.size || closing in tried) return null
        val rails = direct.flatMapTo(LinkedHashSet()) { it.rails }
        val wider = body.withWiderFaces(widenedBeside(body, direct, closing))
        val worked = tolerance.over(body)
        val over = direct.filter { it !in base }
        val baseWalls = base.flatMapTo(LinkedHashSet()) { it.sides.first + it.sides.second } - closing
        val unround = {
            outcomeOf { Resurfacing(wider, Unrounding(closing, rails), tolerance).result() }
        }
        val key = RoundTries.UnroundingKey(wider, closing, rails, emptyMap(), tolerance.over(wider))
        val resurfaced = ambientRoundTries()?.body(key, unround) ?: unround()
        return outcomeOf { resurfaced.orFail().also { leftStopped(body, it) } }
            .takeIf { made ->
                made is Outcome.Done &&
                    noExposedWallEdge(body, made.value, over, closing, baseWalls) &&
                    BodyCheck.soundSince(made.value, listOf(body), worked)
            }
    }

    /**
     * [removeFromUnder] where [faces]'s chain runs on into more fillets once those laid over it are off, as four fillets
     * round a face, parted by the smaller ones run on over their corners, meet in mitres under them: [faces]'s own chain
     * alone comes off then, the others it meets there running on, and what lay over them goes back. Null where it is no such chain.
     */
    private fun removeAloneUnder(body: Body, faces: Set<FaceName>, tolerance: Tolerance): Outcome<Body>? {
        val all = Rounds.withSwept(body, tolerance)
        val own = all.filter { it.face in faces || it.chain.any(faces::contains) }.flatMapTo(LinkedHashSet()) { it.chain + it.face }
        val base = all.filter { it.face in own }
        val over = laidOver(all, base).filter { it.face !in own }.ifEmpty { return null }
        return outcomeOf {
            val lifted = takenOff(body, over.mapTo(LinkedHashSet()) { it.face }, tolerance, mode = Mode.NO_CURVED_WEDGE) {
                Rounds.withSwept(it, tolerance)
            }
            val bare = Rounds.offAlone(lifted.body, own, tolerance) ?: return null
            RoundPutting.rounded(bare, body, underFirst(together(bare, lifted.chains, tolerance)), null, tolerance, meetingOnly = true)
        }
    }

    private fun directOver(all: List<Round>, base: List<Round>, chained: Set<FaceName>): List<Round> = generateSequence(base) { held ->
        val radiusOf = held.associate { it.face to it.radius }
        val over = all.filter { round ->
            round.face !in radiusOf && round.face !in chained &&
                (round.sides.first + round.sides.second).any { side ->
                    radiusOf[side]?.let { round.radius < it * (1.0 - Rounds.RADII) } == true
                }
        }
        if (over.isEmpty()) null else held + over
    }.last()

    private fun noExposedWallEdge(
        before: Body,
        after: Body,
        over: List<Round>,
        closing: Set<FaceName>,
        baseWalls: Set<FaceName>,
    ): Boolean = over.all { round ->
        ((round.sides.first + round.sides.second) - closing).all { stay ->
            val oldFace = before.faceOfName(stay) ?: return@all true
            val newFace = after.faceOfName(stay) ?: return@all true
            val oldBeside = before.facesBeside(oldFace).mapTo(LinkedHashSet()) { it.name }
            after.facesBeside(newFace).none { it.name in baseWalls && it.name !in oldBeside }
        }
    }

    /** [body] without [rounds], its other fillets as [found] reads them: those met at an end come off with their chains there. */
    fun removed(
        body: Body,
        rounds: List<Round>,
        tolerance: Tolerance,
        mode: Mode = Mode.NORMAL,
        found: List<Round>? = null,
        deleting: Set<FaceName> = emptySet(),
    ): Body {
        val tries = ambientRoundTries()
        val key = tries?.let { RoundTries.RemovedKey(body, rounds.map(Round::key), tolerance, mode, found != null, deleting) }
        val run = {
            outcomeOf {
                val rails = rounds.flatMap { it.rails }.toSet()
                val closing = rounds.flatMap { it.chain }.toSet()
                val parted = tries?.parted(body, closing) { body.withTouchedRailsParted(closing) }
                    ?: body.withTouchedRailsParted(closing)
                if (parted !== body) {
                    val split = Rounds.withSwept(parted, tolerance).filter { it.face in closing }
                    return@outcomeOf removed(parted, split, tolerance, mode, deleting = deleting)
                }
                earlyRemoval(body, rounds, closing to rails, tolerance, mode)?.let { return@outcomeOf it }
                val all = found ?: Rounds.withSwept(body, tolerance)
                val over = if (mode.runsOn) RolledOver(body, closing, all, WIDER, tolerance.over(body)) else null
                val wider = widenedBeside(body, rounds, closing, over?.surfaces.orEmpty())
                // The pieces of a chain's end that are no fillet are its own, and close with it.
                val ends = endPieces(body, rounds, chainsByFace(all)).mapTo(LinkedHashSet()) { it.name } +
                    PinchedPieces.of(body, rounds, tolerance)
                val rebuild = RoundTries.ClosingKey(body, closing + ends, rails, over?.tips.orEmpty(), wider, tolerance)
                val closed = rebuild.closedOver()
                // Fillets the faces round them cannot be carried across come off where their sides' surfaces meet again.
                val consumedKey =
                    RoundTries.FallbackKey(RoundTries.FallbackKind.CONSUMED, body, rounds.map(Round::key), closing, deleting, tolerance)
                closed.orNull() ?: fallbackRemoval(body, rounds, tolerance, mode, all)
                    ?: rememberedFallback(consumedKey) { ConsumedWalls(body, tolerance).removed(rounds, closing, deleting) }
                    ?: closed.orFail()
            }
        }
        return (if (key != null) tries.body(key, run) else run()).orFail()
    }

    private fun rememberedFallback(key: RoundTries.FallbackKey, compute: () -> Body?): Body? {
        val tries = ambientRoundTries() ?: return compute()
        return tries.optionalBody(key) { outcomeOf(compute) }.orFail()
    }

    /** [chains] ordered so that each comes after every chain one of its fillets rounds an edge of: as they were put on. */
    fun underFirst(chains: List<List<Round>>): List<List<Round>> {
        if (chains.size <= 1) return chains
        val owners = LinkedHashMap<FaceName, MutableList<Int>>()
        chains.forEachIndexed { idx, chain ->
            chain.forEach { round ->
                owners.getOrPut(round.face) { mutableListOf() } += idx
                round.chain.forEach { member -> owners.getOrPut(member) { mutableListOf() } += idx }
            }
        }
        val deps = chains.mapIndexed { idx, chain ->
            val needed = LinkedHashSet<Int>()
            chain.forEach { round ->
                (round.sides.first + round.sides.second).forEach { side ->
                    owners[side]?.forEach { owner -> if (owner != idx) needed += owner }
                }
            }
            needed
        }
        val inLeft = BooleanArray(chains.size) { true }
        val left = chains.indices.toMutableList()
        val ordered = ArrayList<List<Round>>(chains.size)
        while (left.isNotEmpty()) {
            val next = left.firstOrNull { index -> deps[index].none { inLeft[it] } } ?: left.first()
            ordered += chains[next]
            inLeft[next] = false
            left -= next
        }
        return ordered
    }

    private fun leftStopped(body: Body, made: Body) {
        val changed = made.facesSince(body)
        val candidates = LinkedHashSet<Face>(changed.size).apply {
            changed.forEach { face ->
                add(face)
                addAll(made.facesBeside(face))
            }
        }
        val stops = StoppedRounds.of(made, candidates).ifEmpty { return }
        val isGone = { name: FaceName -> made.faceCalled(name) == null && made.facesAnswering(name).isEmpty() }
        val stop = stops.firstOrNull { stop ->
            val was = body.facesCalled(stop.round.name).lastOrNull() ?: return@firstOrNull false
            val ends = StoppedRounds.ends(body, was)
            val reached = ends + ends.flatMap { end -> end.edges.flatMap(body::facesOn) }
            reached.any { isGone(it.name) } && body.facesCalled(stop.round.name).none { StoppedRounds.stoppedAt(body, it) != null }
        } ?: return
        val (a, b) = stop.sides.map { it.name.value }
        fail(
            FailureKind.INVALID_RESULT,
            "the fillet ${stop.round.name.value} would stop partway along the edge it rounds, $a and $b meeting sharply past " +
                "its end, where a fillet taken off stopped it",
            at = listOf(stop.at),
            faces = listOf(stop.round.name) + stop.sides.map { it.name },
        )
    }

    private fun overOff(
        body: Body,
        faces: Set<FaceName>,
        tolerance: Tolerance,
        how: Pair<Boolean, Mode>,
        found: (Body) -> List<Round>,
    ): Rounds.Sharp {
        val (laidBack, mode) = how
        val alone = outcomeOf { takenOff(body, faces, tolerance, laidBack, mode, found = found) }
        if (alone is Outcome.Done || !laidBack) return alone.orFail()
        val chains = chainsOf(found(body), faces).distinctBy { chain -> chain.mapTo(LinkedHashSet()) { it.face } }
        return removeFromUnder(body, faces, tolerance, laidBack = false)?.orNull()?.let { Rounds.Sharp(it, chains) } ?: alone.orFail()
    }

    private fun removeFromUnder(
        body: Body,
        faces: Set<FaceName>,
        both: Set<FaceName>,
        tolerance: Tolerance,
        laidBack: Boolean,
        mode: Mode = Mode.NO_CURVED_WEDGE,
    ): Outcome<Body> {
        val all = Rounds.withSwept(body, tolerance)
        val under = all.filter { round -> faces.any { it == round.face || it in round.chain } }
            .flatMapTo(LinkedHashSet()) { it.chain + it.face }
        return outcomeOf {
            val found = { made: Body -> Rounds.withSwept(made, tolerance) }
            val sharp = removeAmong(body, both, tolerance, laidBack, mode, under, found).orFail()
            putBack(sharp, body, over(all, both, under, sharp), under, tolerance)
        }
    }

    /** Those of [all] that came off [sharp], among [both] or not, and are to go back over [under]. */
    private fun over(all: List<Round>, both: Set<FaceName>, under: Set<FaceName>, sharp: Body): List<Round> =
        all.filter { it.face !in under && (it.face in both || sharp.faceOfName(it.face) == null) }

    private fun putBack(sharp: Body, body: Body, over: List<Round>, under: Set<FaceName>, tolerance: Tolerance): Body {
        // Chains read apart can come off as one once the fillets above them are gone.
        val back = over.groupBy { it.chain + it.face }.values
        // A chain crossing the removed fillet gives the rounds ending on it their stops.
        val (crossing, ends) = together(sharp, back.toList(), tolerance).partition { chain ->
            chain.any { round ->
                RoundWork.restoredSides++
                round.sides.first.any(under::contains) || round.sides.second.any(under::contains)
            }
        }
        return RoundPutting.rounded(sharp, body, underFirst(crossing + ends), null, tolerance, meetingOnly = true)
    }

    private fun endingOn(body: Body, index: RoundIndex, under: List<Round>): List<Round> {
        val held = index.membersOf(under)
        val heldSides = under.flatMapTo(LinkedHashSet()) { it.sides.first + it.sides.second }
        val candidates = endingCandidates(body, index, held, heldSides)
        if (candidates.isEmpty()) return emptyList()
        // What a fillet's chain is found to end on is the chain's: found once for every fillet listed as of it.
        val ends = LinkedHashMap<Set<FaceName>, Boolean>()
        val results = LinkedHashMap<Int, Round>()
        var lastKey: Set<FaceName>? = null
        var lastMatch = false
        index.roundsOfMembers(candidates).forEach { (idx, round) ->
            val key = if (round.face in round.chain) round.chain else round.chain + round.face
            val matches = if (key === lastKey) {
                lastMatch
            } else {
                ends.getOrPut(key) { chainEndsOn(body, index, index.chainOf(round), held, heldSides) }.also {
                    lastKey = key
                    lastMatch = it
                }
            }
            if (matches) results[idx] = round
        }
        return results.entries.sortedBy { it.key }.map { it.value }
    }

    private fun chainEndsOn(body: Body, index: RoundIndex, chain: List<Round>, held: Set<FaceName>, heldSides: Set<FaceName>): Boolean {
        RoundWork.endingChains++
        val names = index.membersOf(chain)
        if (names.any { it in held || it in heldSides }) return false
        val rails = chain.flatMapTo(LinkedHashSet()) { it.rails }
        val across = body.facesCalledAny(names).flatMap { piece -> piece.edges.filter { it !in rails } }
            .flatMap(body::facesOn)
        return across.any { it.name in held } ||
            endPieces(body, chain, index.chains).any { end ->
                end.edges.any { edge -> body.facesOn(edge).any { it.name in held } }
            }
    }

    private fun endingCandidates(body: Body, index: RoundIndex, held: Set<FaceName>, heldSides: Set<FaceName>): Set<FaceName> {
        val hop1 = neighborsOf(body, held)
        val skip = held + heldSides
        val candidates = LinkedHashSet<FaceName>()
        hop1.forEach { face ->
            when {
                face.name !in index.chains -> addTwoHopCandidates(body, index, face, skip, candidates)
                face.name !in heldSides -> candidates += face.name
            }
        }
        return candidates
    }

    private fun neighborsOf(body: Body, held: Set<FaceName>): Set<Face> {
        val out = LinkedHashSet<Face>()
        for (face in body.facesCalledAny(held)) {
            for (edge in face.edges) for (other in body.facesOn(edge)) if (other.name !in held) out += other
        }
        return out
    }

    private fun addTwoHopCandidates(body: Body, index: RoundIndex, end: Face, skip: Set<FaceName>, out: MutableSet<FaceName>) {
        end.edges.forEach { edge ->
            body.facesOn(edge).forEach { other ->
                val candidate = other !== end && other.name in index.chains
                if (candidate && other.name !in skip && !index.isRailOrSide(other.name, edge, end.name)) {
                    out += other.name
                }
            }
        }
    }

    private fun endPieces(body: Body, chain: List<Round>, chains: Map<FaceName, Set<FaceName>>): List<Face> {
        val names = chain.flatMapTo(LinkedHashSet()) { it.chain + it.face }
        val sides = chain.flatMapTo(LinkedHashSet()) { it.sides.first + it.sides.second }
        val rails = chain.flatMapTo(LinkedHashSet()) { it.rails }
        val neighbours = { face: Face -> face.edges.flatMap(body::facesOn).filter { it !== face } }
        return body.facesCalledAny(names).flatMap { piece -> piece.edges.filter { it !in rails } }
            .flatMap(body::facesOn).distinct()
            .filter { end ->
                if (end.name in chains || end.name in sides) return@filter false
                val beside = neighbours(end)
                beside.all { it.name in names || it.name in sides || it.name in chains } &&
                    beside.mapNotNull { chains[it.name] }.distinct().size > 1 &&
                    !supportsRounds(body, end, names, chains)
            }
    }

    // A flat carrying a surviving round and cut by another is a wall, even if a third round cuts its end. One that every
    // surviving round runs smoothly into is what their corner left between them, and closes with the chain.
    private fun supportsRounds(body: Body, end: Face, removed: Set<FaceName>, chains: Map<FaceName, Set<FaceName>>): Boolean {
        if (end.surface !is Plane) return false
        val beside = end.edges.mapNotNull { edge ->
            RoundWork.supportEdges++
            val other = body.facesOn(edge).singleOrNull { it !== end } ?: return@mapNotNull null
            val chain = chains[other.name]?.takeUnless { other.name in removed } ?: return@mapNotNull null
            chain to RoundReading.smooth(end, other, edge)
        }
        val held = beside.firstOrNull { it.second }?.first ?: return false
        return beside.any { it.first != held && !it.second }
    }

    private fun earlyRemoval(
        body: Body,
        rounds: List<Round>,
        target: Pair<Set<FaceName>, Set<Edge>>,
        tolerance: Tolerance,
        mode: Mode,
    ): Body? {
        val (closing, rails) = target
        // A run of the chain a later face cut along its side comes off first, the face it rounds carried on flat.
        CutRuns.of(body, rounds, closing, tolerance)?.let { cut -> outcomeOf { closedAfter(cut, tolerance) }.orNull()?.let { return it } }
        val opened = hasOpenedLoop(body, closing, rails, mode.topological)
        // A full round leaves a flat end at its far point, never its walls run on to wherever they would meet: where its
        // wedge cannot be filled, that is what is said.
        if (Wedges.anyFull(body, rounds)) {
            return flatEndAcrossRim(body, rounds, tolerance) ?: Wedges.removedRemembered(body, rounds, tolerance)
        }
        return if (opened) outcomeOf { Wedges.removedRemembered(body, rounds, tolerance) }.orNull() else null
    }

    private fun fallbackRemoval(body: Body, rounds: List<Round>, tolerance: Tolerance, mode: Mode, all: List<Round>): Body? {
        val closing = rounds.flatMap { it.chain }.toSet()
        // A ball a file wrote as a patch, where fillets that come off meet one that stays, is no fillet's to take: a
        // wedge filled beside it would leave it standing, and is not cut to find that out.
        val wedged = { if (endsOnBall(body, closing)) null else outcomeOf { Wedges.removedRemembered(body, rounds, tolerance) }.orNull() }
        val roundKeys = rounds.map(Round::key)
        val fallbackKey = { kind: RoundTries.FallbackKind ->
            RoundTries.FallbackKey(kind, body, roundKeys, closing, emptySet(), tolerance)
        }
        return rememberedFallback(fallbackKey(RoundTries.FallbackKind.RING)) {
            RingRounds.removed(body, closing, rounds, tolerance)
        }
            ?: wedged()
            ?: Junctions(all, tolerance).laidBack(body, rounds, closing, mode.nested) { taking, back ->
                val sharp = removed(body, taking, tolerance, Mode.NESTED_NO_CURVED_WEDGE)
                RoundPutting.rounded(sharp, body, underFirst(together(sharp, back, tolerance)), null, tolerance, meetingOnly = true)
            }
            ?: (
                if (mode.topological) {
                    rememberedFallback(fallbackKey(RoundTries.FallbackKind.TOPOLOGICAL_WEDGE)) {
                        CurvedRoundWedge.unroundTopological(body, closing, rounds, tolerance)
                    }
                } else {
                    null
                }
                )
            ?: (
                if (mode.curvedWedge) {
                    rememberedFallback(fallbackKey(RoundTries.FallbackKind.CURVED_WEDGE)) {
                        CurvedRoundWedge.removed(body, rounds, tolerance)
                    }
                } else {
                    null
                }
                )
    }

    private fun closedAfter(cut: CutRuns.Cut, tolerance: Tolerance): Body {
        if (cut.closing.isEmpty()) return cut.body
        val rails = Rounds.withSwept(cut.body, tolerance).filter { it.face in cut.closing }.flatMapTo(LinkedHashSet()) { it.rails }
        val unround = { outcomeOf { Resurfacing(cut.body, Unrounding(cut.closing, rails), tolerance).result() } }
        val key = RoundTries.UnroundingKey(cut.body, cut.closing, rails, emptyMap(), tolerance.over(cut.body))
        return (ambientRoundTries()?.body(key, unround) ?: unround()).orFail()
    }

    private fun widenedBeside(
        body: Body,
        rounds: List<Round>,
        closing: Set<FaceName>,
        rolledOver: Map<Face, BSplineSurface> = emptyMap(),
    ): Map<Face, BSplineSurface> {
        val users = facesOfEdges(body)
        val wider = LinkedHashMap(rolledOver)
        rounds.forEach { round ->
            round.rails.forEach { rail ->
                val beside = users[rail].orEmpty().firstOrNull { it.name !in closing } ?: return@forEach
                val swept = Swept.of(beside) ?: return@forEach
                val (surface, border) = railBorder(wider[beside] ?: beside.surface, rail, beside) ?: return@forEach
                val side = (if (swept.convex) -1.0 else 1.0) * (if (beside.forward) 1.0 else -1.0)
                surface.widened(border, swept.radius, side, round.radius * WIDER)?.let { wider[beside] = it }
            }
        }
        return wider
    }

    /** How many of its radii past a rail a fillet that comes off has the fillet beside it widened. */
    private const val WIDER = 3.0
}

/**
 * The corners of [was] gone from [made] with the fillets that ran on into them, that are no fillets themselves: a file
 * may close the corner between fillets with a face of its own shape.
 */
private class LostCorners(private val made: Body, private val was: Body) {
    /** The corners two or more of [chain]'s fillets ran on into smoothly. */
    fun between(chain: List<Round>): List<Face> {
        val own = chain.flatMapTo(LinkedHashSet()) { it.chain + it.face }
        return gone(own).filter { corner -> chain.count { meets(corner, listOf(it)) } > 1 }
    }

    /**
     * The fillets that ran on through a corner now gone, its edge left [sharp], into one of [faces], at its size: one ball
     * rolled both and the corner.
     */
    fun ranOnFrom(faces: Set<FaceName>): List<FaceName> = faces.mapNotNull { Rounds.roundOf(was, it) }.flatMap { round ->
        gone(setOf(round.face)).filter { meets(it, listOf(round)) }.flatMap { corner ->
            val beside = was.facesBeside(corner).map { it.name }
            val alike = beside.mapNotNull { Rounds.roundOf(was, it) }
                .filter { abs(it.radius - round.radius) <= Rounds.RADII * round.radius && meets(corner, listOf(it)) }.map { it.face }
            if (sharp(beside)) alike - faces else emptyList()
        }
    }.distinct()

    /** Whether two of the faces [beside] a corner, which kept them apart, meet in a sharp edge now. */
    private fun sharp(beside: List<FaceName>): Boolean = beside.indices.any { i ->
        beside.drop(i + 1).filter { Blends.edgesBetween(was, beside[i], it).isEmpty() }.any { other ->
            Blends.edgesBetween(made, beside[i], other).any { edge ->
                val (one, across) = made.facesOn(edge)
                !RoundReading.smooth(one, across, edge)
            }
        }
    }

    /** The faces of their own shape beside [own] that are gone. */
    private fun gone(own: Set<FaceName>): List<Face> = was.facesCalledAny(own).flatMap(was::facesBeside).distinct().filter {
        it.name !in own && it.surface.splineBase != null && made.facesAnswering(it.name).isEmpty()
    }

    /** Whether one of [chain]'s fillets runs on into [corner] smoothly. */
    fun meets(corner: Face, chain: List<Round>): Boolean = was.facesCalledAny(chain.mapTo(LinkedHashSet()) { it.face }).any { round ->
        round.edges.any { edge -> edge in corner.edges && RoundReading.smooth(round, corner, edge) }
    }
}

/** Putting fillets back onto a body under their prior names. */
private object RoundPutting {
    /** The most edges a parted corner leaves between two fillets that ran on into each other ([partedBy]). */
    private const val PARTED_EDGES = 3

    /** What separates the faces a blend's own name says it lies between. */
    private const val SEPARATOR = '|'

    /** How many more brackets are open after a character of a blend's name. */
    private val OPENS = mapOf('[' to 1, ']' to -1)

    /**
     * [body] with each of [chains] put back on the edges between the faces its fillets round, at [radius] or its own,
     * each face under the name it had in [was]: a fillet's by the faces it rounds, a ball's by those its fillets round.
     */
    fun rounded(
        body: Body,
        was: Body,
        chains: List<List<Round>>,
        radius: Double?,
        tolerance: Tolerance,
        meetingOnly: Boolean = false,
        edgesGone: Boolean = false,
        sized: Map<FaceName, Double> = emptyMap(),
        about: Set<FaceName> = emptySet(),
    ): Body {
        val tries = ambientRoundTries()
        val key = tries?.let {
            val options = RoundTries.PutOptions(meetingOnly, edgesGone, sized, about)
            RoundTries.PutKey(body, was, chains.map { it.map(Round::key) }, radius, tolerance, options)
        }
        val run = {
            outcomeOf {
                val size = { chain: List<Round> -> Sizes.of(chain, radius, sized).radius }
                val together = acrossCorners(merged(chains, radius), LostCorners(body, was), size)
                val groups = onTighter(together.let { if (edgesGone) crowded(it, body) else it }, body, tolerance)
                if (radius != null && !meetingOnly && !edgesGone) {
                    tryBatchedRound(body, was, groups, radius, tolerance)?.let { return@outcomeOf it }
                }
                val laying = LayingBack(body, was, radius, tolerance, meetingOnly, edgesGone, sized, about)
                groups.fold(body, laying::onto)
            }
        }
        return withRestoredBalls { (if (key != null) tries.body(key, run) else run()).orFail() }
    }

    /** Fillets of [was] put back one group at a time, at [radius] or their own. */
    private class LayingBack(
        private val start: Body,
        private val was: Body,
        private val radius: Double?,
        tolerance: Tolerance,
        private val meetingOnly: Boolean = false,
        private val edgesGone: Boolean = false,
        private val sized: Map<FaceName, Double> = emptyMap(),
        private val about: Set<FaceName> = emptySet(),
    ) {
        // A body read from a file is made as closely as the file says, and what is put back on it is held to no more.
        private val worked = tolerance.over(was)
        private val rounds by lazy { Rounds.of(was, worked) }
        private val fillets by lazy { rounds.flatMap { it.chain }.toSet() }

        private fun kin(chain: List<Round>): Set<FaceName> {
            val own = chain.mapTo(LinkedHashSet()) { it.face }
            val names = chain.flatMapTo(LinkedHashSet()) { it.chain } - own
            return rounds.filter { it.face in names }.flatMapTo(LinkedHashSet()) { it.sides.first + it.sides.second }
        }

        fun onto(laid: Body, all: List<Round>): Body {
            val meeting = { round: Round -> round.pairs().any { (a, b) -> Blends.edgesBetween(laid, a, b).isNotEmpty() } }
            // Only a wide round leaves a flat end when the walls have no shared edge.
            if (edgesGone && all.none(meeting)) return WideRounds.restore(laid, was, all, radius, worked)
            val chain = if (meetingOnly) all.filter(meeting) else all
            if (chain.isEmpty()) return laid
            val asItWas = sized.isEmpty() && (radius == null || radius == chain.first().radius)
            return (if (asItWas) laid.restoreFittedRounds(was, chain, worked) else null) ?: blendedOnto(laid, chain, all)
        }

        private fun blendedOnto(laid: Body, chain: List<Round>, all: List<Round>): Body {
            val sizes = Sizes.of(chain, radius, sized)
            val size = sizes.radius
            // An edge parted where nothing else meets it, as by a blend laid back before this one, is whole under it.
            // So is one the chain rounds parted by an edge no longer than the body is made to, as a cut that ran out to
            // nothing leaves: the blend runs on through. Elsewhere such an edge stays, its ends where they are.
            val sides = chain.flatMapTo(LinkedHashSet()) { it.sides.first + it.sides.second }
            val onChain = rounding(laid, chain)
            val chainEdges = laid.facesCalledAny(sides).flatMap { it.edges }.distinct()
            val clean = laid.withoutPointEdges(maxOf(worked.linear, was.fit), chainEdges) { !onChain(it) }
            val made = clean.withSplitEdgesJoined(worked, start, clean.facesAnsweringAny(sides))
            // A rail joined on across the chain after it was made stays whole: the chain is cut back round it, not blended.
            // A face another fillet of the chain rounds, as one a row resized alone ([Rounds.resize]) has and laid back before
            // the rest, crosses none of them either.
            if (Wedges.joinedOver(was, chain) { fillets + kin(chain) }) return Wedges.roundedRemembered(made, was, chain, size, worked)
            val cutAgain = { laidBody: Body -> Wedges.cutAgain(laidBody, made, was, chain, worked) }
            val blended = outcomeOf { cutAgain(blended(made, was, chain, sizes, worked, all, about, cutAgain)) }
            val wedged = if (blended is Outcome.Done || blended.ballDoesNotFit()) {
                null
            } else {
                outcomeOf { Wedges.roundedRemembered(made, was, chain, size, worked) }.orNull()
            }
            return blended.orNull() ?: wedged
                ?: chain.takeIf {
                    meetingOnly && radius == null && it.size == all.size
                }?.let { ReturnedRound(made, was, worked).restore(it) }
                ?: blended.orFail()
        }
    }

    /** Whether [round] of [was] ends in [made] on a flat face of its own cut, which stopped there short of what lay past it. */
    fun endsFlat(made: Body, was: Body, round: Round): Boolean {
        val stops = { body: Body ->
            body.facesCalled(round.face).flatMap(body::facesBeside).distinct()
                .count { it.surface is Plane && it.name.value.startsWith("${round.face.value}#") }
        }
        return stops(made) > stops(was)
    }

    fun stopped(round: Round): Nothing =
        fail(FailureKind.UNSUPPORTED_GEOMETRY, NOT_REACHING, faces = listOf(round.face) + round.sides.first + round.sides.second)

    fun noEdge(round: Round): Nothing {
        val beside = (round.sides.first + round.sides.second).toList()
        fail(
            FailureKind.UNSUPPORTED_GEOMETRY,
            "the faces ${beside.joinToString { it.value }} no longer meet, so ${round.face.value} has no edge to round",
            faces = listOf(round.face) + beside,
        )
    }

    /** The names a blend's name says it lies between, from [after] its opening bracket: parted where no other is open, a side being a blend too. */
    fun sidesNamed(after: String): Set<String> {
        val depths = after.runningFold(1) { depth, c -> depth + (OPENS[c] ?: 0) }.drop(1)
        val between = after.take(depths.indexOf(0).takeIf { it >= 0 } ?: after.length)
        val parts = between.indices.filter { between[it] == SEPARATOR && depths[it] == 1 }
        return (listOf(-1) + parts).zip(parts + between.length).map { (from, to) -> between.substring(from + 1, to) }.toSet()
    }

    /** What the flat face the fillets [a] and [b] both round is called: the side both their names say they lie on. */
    fun landName(a: Face, b: Face): FaceName {
        val sides = listOf(a, b).map { sidesNamed(it.name.value.substringAfter('[', "")) }
        return FaceName(sides[0].firstOrNull { it.isNotEmpty() && it in sides[1] } ?: "${a.name.value}.land")
    }

    private fun tryBatchedRound(body: Body, was: Body, groups: List<List<Round>>, radius: Double, tolerance: Tolerance): Body? {
        if (groups.size <= 1) return null
        body.turnedRim(was, groups, radius, tolerance)?.let { return it }
        val allRounds = groups.flatten()
        if (!CurvedRoundWedge.hasHardStraight(body, was, allRounds)) return null
        val worked = tolerance.over(was)
        val sides = allRounds.flatMapTo(LinkedHashSet()) { it.sides.first + it.sides.second }
        val onAll = rounding(body, allRounds)
        val chainEdges = body.facesCalledAny(sides).flatMap { it.edges }.distinct()
        val clean = body.withoutPointEdges(maxOf(worked.linear, was.fit), chainEdges) { !onAll(it) }
        val cleanBare = clean.withSplitEdgesJoined(worked, body, clean.facesAnsweringAny(sides))
        val spec = BatchedRoundSpec(cleanBare, was, allRounds, radius, worked)
        return CurvedRoundWedge.roundedBatched(spec) { made, easy -> blended(made, was, easy, radius, worked, allRounds) }
    }

    private fun madeAs(round: Round): String? {
        val name = round.face.value
        if (!name.endsWith("]")) return null
        var depth = 0
        val open = (name.length - 1 downTo 0).firstOrNull { index ->
            when (name[index]) {
                ']' -> depth++
                '[' -> depth--
            }
            depth == 0
        } ?: return null
        val inner = name.substring(open + 1, name.length - 1)
        val rounded = round.pairs().any { (a, b) -> inner == listOf(a.value, b.value).sorted().joinToString("|") }
        return name.substring(0, open).takeIf { rounded && it.isNotEmpty() }
    }

    private fun merged(chains: List<List<Round>>, radius: Double?): List<List<Round>> = chains.fold(emptyList()) { groups, chain ->
        val pairs = chain.flatMap { it.pairs() }.toSet()
        // At one requested radius both orders of the same walls round the same set of edges.
        val shared = if (radius == null) pairs else pairs + pairs.map { (a, b) -> b to a }
        val (same, others) = groups.partition { group -> group.any { round -> round.pairs().any { it in shared } } }
        others + listOf(same.flatten() + chain)
    }

    /** [groups] with those of one [size] that ran on into one corner now gone joined: it goes back between their fillets, in one build. */
    private fun acrossCorners(groups: List<List<Round>>, corners: LostCorners, size: (List<Round>) -> Double): List<List<Round>> =
        groups.fold(emptyList()) { made, chain ->
            val meets = { group: List<Round> -> corners.between(group + chain).any { corner -> corners.meets(corner, chain) } }
            val (same, others) = made.partition { size(it) == size(chain) && meets(it) }
            others + listOf(same.flatten() + chain)
        }

    private fun crowded(groups: List<List<Round>>, body: Body): List<List<Round>> {
        val edges = groups.map { group -> group.flatMap { it.pairs() }.flatMap { (a, b) -> Blends.edgesBetween(body, a, b) }.distinct() }
        // Each edge's ends and middle, against the nearest point of every edge of the other group: either way round.
        val points = edges.map { group -> group.flatMap { listOf(it.startVertex.position, it.midpoint, it.endVertex.position) } }
        val apart = { i: Int, j: Int -> points[i].minOf { p -> edges[j].minOf { it.distanceTo(p) } } }
        val near = { i: Int, j: Int ->
            val reach = 2.0 * groups[i].first().radius
            groups[i].first().radius == groups[j].first().radius && edges[i].isNotEmpty() && edges[j].isNotEmpty() &&
                edges[i].any { one -> edges[j].any { other -> one.bounds.overlaps(other.bounds, reach) } } &&
                minOf(apart(i, j), apart(j, i)) < reach
        }
        val joined = groups.indices.fold(emptyList<List<Int>>()) { made, i ->
            val (with, others) = made.partition { group -> group.any { near(it, i) } }
            others + listOf(with.flatten() + i)
        }
        return joined.map { group -> group.flatMap { groups[it] } }
    }

    /** The radius a chain goes back at, and those of its fillets that go back at another: [own], by their faces. */
    private class Sizes(val radius: Double, val own: Map<FaceName, Double> = emptyMap()) {
        fun of(round: Round): Double = own[round.face] ?: if (own.isEmpty()) radius else round.radius

        companion object {
            /** [chain]'s sizes: [radius] where one is asked, else its first fillet's among [own] or as it was. */
            fun of(chain: List<Round>, radius: Double?, own: Map<FaceName, Double>): Sizes =
                Sizes(radius ?: chain.first().let { own[it.face] ?: it.radius }, own)
        }
    }

    private fun blended(made: Body, was: Body, chain: List<Round>, radius: Double, tolerance: Tolerance, whole: List<Round> = chain): Body =
        blended(made, was, chain, Sizes(radius), tolerance, whole)

    private fun blended(
        made: Body,
        was: Body,
        chain: List<Round>,
        sizes: Sizes,
        tolerance: Tolerance,
        whole: List<Round> = chain,
        about: Set<FaceName> = emptySet(),
        cutAgain: ((Body) -> Body)? = null,
    ): Body {
        val radius = sizes.radius
        val joined = joinedInto(made, was, chain, tolerance)
        val into = { name: FaceName -> joined[name] ?: name }
        val worked = tolerance.over(was)
        val onSurface = { name: FaceName -> piecesOf(made, was, name, worked) + into(name) }
        // A side a fillet laid back before parted, as a bend a hole now crosses, goes on in its pieces.
        val parted = { name: FaceName -> (listOf(name) + made.facesAnswering(name).map { it.name }).distinct() }
        val meeting = chain.associateWith { round ->
            round.pairs().flatMap { (a, b) ->
                val along = Blends.edgesBetween(made, into(a), into(b)) + Blends.edgesBetween(made, a, b)
                val pieces = parted(a).flatMap { one -> parted(b).flatMap { other -> Blends.edgesBetween(made, one, other) } }
                (along + pieces).distinct()
            }.let { edges -> edges.filterNot { stoodSharp(it, was, worked) }.ifEmpty { edges } }
        }
        val left = meeting.values.any { it.isNotEmpty() }
        val picked = meeting.mapValues { (round, edges) ->
            edges.ifEmpty {
                if (chain.size > 1 && (left || round.pairs().any { (a, b) -> acrossFaces(made, into(a), into(b)) })) {
                    return@mapValues emptyList()
                }
                noEdge(round)
            }
        }
        val own = (picked.values.flatten() + partedBy(made, was, chain, into, picked)).distinct()
        val missed = whole.filterNot(picked::containsKey)
        val tail = if (missed.isEmpty()) emptyList() else FilletTail(was, made, tolerance).continued(own, missed)
        val edges = (own + tail + edgesAbout(made, about, own, tolerance)).distinct()
        val name = madeAs(chain.first()) ?: chain.first().face.value
        val radii = picked.entries.flatMap { (round, own) -> own.map { it to sizes.of(round) } }.toMap()
        val each = edges.associateWith { radii[it] ?: radius }
        // Laid back larger or smaller it can end where nothing it was cut for ends it, as a fillet just made can.
        val filleted = roundedForPutBack(made, edges, each, name, tolerance, cutAgain)
        val names = PutBackNames(was, whole, into, { onSurface(it).distinct() }, { made.faceCalled(it) != null || it in joined }) {
            Rounds.withSwept(was, tolerance).associate { it.face to (it.sides.first + it.sides.second) }
        }
        return renamedFilleted(filleted, made, joined, name, names)
    }

    private fun acrossFaces(made: Body, a: FaceName, b: FaceName): Boolean {
        val corners = { name: FaceName ->
            made.faceCalled(name)?.edges?.flatMapTo(LinkedHashSet()) { listOf(it.startVertex, it.endVertex) }.orEmpty()
        }
        val (from, to) = corners(a) to corners(b)
        return from.any { v ->
            made.edgesAround(v).any { (it.startVertex === v && it.endVertex in to) || (it.endVertex === v && it.startVertex in to) }
        }
    }

    private fun renamedFilleted(filleted: Body, made: Body, joined: Map<FaceName, FaceName>, name: String, names: PutBackNames): Body {
        val pieces = joined.entries.groupBy({ it.value }, { it.key }).mapValues { (kept, others) -> listOf(kept) + others }
        val candidates = (filleted.facesSince(made) + filleted.facesCalledAny(pieces.keys)).distinct()
        val renamed = candidates.mapNotNull { face ->
            val named = when {
                face.name in pieces -> names.nearest(pieces[face.name], face)
                made.faceCalled(face.name) != null -> null
                else -> names.of(face, sidesNamed(face.name.value.removePrefix("$name[")))
            }
            val part = names.partOf(named)
            if ((named != null && named != face.name) || part != null) face to listOf(face.namedSo(named, part)) else null
        }
        return if (renamed.isEmpty()) filleted else filleted.withFaces(renamed.toMap())
    }

    private fun roundedForPutBack(
        made: Body,
        edges: List<Edge>,
        each: Map<Edge, Double>,
        name: String,
        tolerance: Tolerance,
        cutAgain: ((Body) -> Body)? = null,
    ): Body {
        val direct = if (cutAgain == null) {
            Blends.filletEach(made, each, name, tolerance)
        } else {
            val raw = Blends.filletEach(made, each, name, tolerance, checkFolds = false).orFail()
            val checked = outcomeOf { raw.withoutCutterFolds(made, name) }
            if (checked is Outcome.Done || !cutAgain(raw).foldsCutter(made, name)) return raw
            checked
        }
        if (direct is Outcome.Failed && direct.failure.message == CUTTER_FOLD_MESSAGE) {
            each.values.distinct().singleOrNull()
                ?.let { Blends.filletMade(made, edges, it, name, tolerance, resized = true).orNull() }
                ?.let { return it }
        }
        return direct.orFail()
    }

    /**
     * Whether [edge] already stood in [was], sharp beside the fillets taken off it: two faces that meet along several
     * edges, as a shaft and the flat across it, had a fillet on those only that did not.
     */
    private fun stoodSharp(edge: Edge, was: Body, tolerance: Tolerance): Boolean =
        was.edgesMeeting(Aabb(edge.midpoint, edge.midpoint), tolerance.linear).any { it.distanceTo(edge.midpoint) <= tolerance.linear }

    /** The sharp edges of the fillets [about] that run from one of [edges] to another: a fillet round those rolls on along them. */
    private fun edgesAbout(made: Body, about: Set<FaceName>, edges: List<Edge>, tolerance: Tolerance): List<Edge> {
        val ends = edges.flatMapTo(LinkedHashSet()) { listOf(it.startVertex, it.endVertex) }
        val between = made.facesCalledAny(about).flatMap { it.edges }.distinct().filter { it.startVertex in ends && it.endVertex in ends }
        return Blends.sharp(made, between, tolerance)
    }

    private fun piecesOf(made: Body, was: Body, name: FaceName, worked: Tolerance): List<FaceName> {
        val piece = was.faceCalled(name)
        val byOrigin = made.facesAnswering(name).filter { name in it.origins }
        val bySurface = if (piece == null) {
            emptyList()
        } else {
            val at = piece.edges.first().midpoint
            made.facesMeeting(piece.bounds, worked.linear).filter { face ->
                face.forward == piece.forward && piece.surface.coincidesWith(face.surface, worked, at)
            }
        }
        return (byOrigin + bySurface).distinct().map { it.name }
    }

    /** This face under [named], known by the fillet it is a [part] of too. */
    private fun Face.namedSo(named: FaceName?, part: FaceName?): Face =
        Face(surface, forward, loops, named ?: name, (if (named == null || named == name) origins else setOf(named)) + setOfNotNull(part))

    /** The names of [rounded] the faces either side of an edge of [made] are known by: a side in pieces, in each of them. */
    private fun sidesOf(made: Body, rounded: Set<FaceName>): (Edge) -> List<FaceName> {
        val sideOf = { face: Face -> face.name.takeIf { it in rounded } ?: face.origins.firstOrNull { it in rounded } }
        return { edge -> made.facesOn(edge).mapNotNull(sideOf) }
    }

    private fun partedBy(
        made: Body,
        was: Body,
        chain: List<Round>,
        into: (FaceName) -> FaceName,
        picked: Map<Round, List<Edge>>,
    ): List<Edge> {
        val all = picked.values.flatten().toSet()
        val open = all.flatMap { listOf(it.startVertex, it.endVertex) }.groupingBy { it }.eachCount().filterValues { it == 1 }.keys
        if (open.size < 2) return emptyList()
        val sides = chain.associateWith { round -> (round.sides.first + round.sides.second).mapTo(LinkedHashSet(), into) }
        val corners = LostCorners(made, was).between(chain)
        val besideCorners = corners.flatMap(was::facesBeside).map { it.name } - chain.mapTo(LinkedHashSet()) { it.face }
        val names = sidesOf(made, sides.values.flatten().toSet() + besideCorners)
        val endsAt = chain.flatMap { round ->
            picked.getValue(round).flatMap { listOf(it.startVertex, it.endVertex) }.filter { it in open }.map { it to round }
        }.groupBy({ it.first }, { it.second })
        // Rounds with no edge left between two of the faces they rounded: a run may pass where they went, whatever else they keep.
        val lost = { round: Round -> round.pairs().any { (a, b) -> Blends.edgesBetween(made, into(a), into(b)).isEmpty() } }
        val linked = ranOnThrough(was, chain, { picked.getValue(it).isEmpty() }, corners)
        val through = ranOnThrough(was, chain, lost, corners, smoothly = false)
        val fresh = { run: List<Edge> -> run.all { edge -> names(edge).let { (a, b) -> Blends.edgesBetween(was, a, b).isEmpty() } } }
        val between = { edge: Edge -> edge !in all && names(edge).size == 2 }
        val walks = EdgeWalks(made, between)
        val anew = EdgeWalks(made) { edge -> between(edge) && fresh(listOf(edge)) }
        val joins = { run: List<Edge>, one: Round, other: Round ->
            one !== other && (linked(one, other) || (fresh(run) && through(one, other))) &&
                names(run.first()).any { it in sides.getValue(one) } &&
                names(run.last()).any { it in sides.getValue(other) }
        }
        return open.flatMap { from ->
            (walks.runs(from, open, PARTED_EDGES) + listOfNotNull(anew.only(from, open))).filter { run ->
                val to = walks.end(from, run)
                (run.size == 1 || !walks.joined(from, to)) &&
                    endsAt[from].orEmpty().any { one -> endsAt[to].orEmpty().any { other -> joins(run, one, other) } }
            }
        }.flatten().distinct()
    }

    private fun ranOnThrough(
        was: Body,
        chain: List<Round>,
        gone: (Round) -> Boolean,
        corners: List<Face>,
        smoothly: Boolean = true,
    ): (Round, Round) -> Boolean {
        val ranOn = { one: FaceName, other: FaceName ->
            val (a, b) = was.faceCalled(one) to was.faceCalled(other)
            a != null && b != null && a.edges.any { edge -> edge in b.edges && (!smoothly || RoundReading.smooth(a, b, edge)) }
        }
        val held = chain.filterNot(gone).mapTo(LinkedHashSet()) { it.face }
        val empty = (chain.flatMap { it.chain + it.face } + corners.map { it.name }).distinct().filter { it !in held }
        return { one, other ->
            val reached = generateSequence(setOf(one.face)) { seen ->
                (seen + empty.filter { mid -> mid !in seen && seen.any { ranOn(it, mid) } }).takeIf { it.size > seen.size }
            }.last()
            (if (smoothly) reached else reached - one.face).any { ranOn(it, other.face) }
        }
    }

    private fun joinedInto(made: Body, was: Body, chain: List<Round>, tolerance: Tolerance): Map<FaceName, FaceName> {
        val worked = tolerance.over(was)
        return chain.flatMap { it.sides.first + it.sides.second }.distinct().filter { made.faceCalled(it) == null }.mapNotNull { gone ->
            val piece = was.facesCalled(gone).single()
            val at = piece.edges.first().midpoint
            made.facesMeeting(piece.bounds, worked.linear).firstOrNull {
                it.forward == piece.forward &&
                    piece.surface.coincidesWith(it.surface, worked, at)
            }?.let { gone to it.name }
        }.toMap()
    }
}

/**
 * A face rolled along a curved edge, as a file holds a fillet there: no cylinder or torus, each of its [ends] an arc of
 * the ball's [radius] square to it, turning through [sweep] radians, round an outside edge where [convex].
 */
internal class Swept(
    val radius: Double,
    val ends: Set<Edge>,
    val sweep: Double,
    val convex: Boolean,
    /** Whether a round read by how it rolls between its faces ([Rounds]) rolls at a radius as nearly as the file laid it: null for one read by its arcs. */
    val rolls: ((Double) -> Boolean)? = null,
) {
    companion object {
        /**
         * [face] as one: a single loop on a surface of no closed form, its arcs all of one radius, each a section of the
         * ball rolled, the face's normal along it pointing to or from its centre; or a pipe of one radius, as our own
         * fillets make along a curved edge, whose ball is its own, though it end in mitres with no arc. Null for any other
         * face. A pipe with no arc has no [sweep] of its own here: it is read from its rails ([NO_SWEEP]). A spline edge is
         * read as an arc as nearly as [within] says the file laid it.
         */
        fun of(face: Face, within: (Edge) -> Double = { 0.0 }): Swept? {
            val pipe = (face.surface as? Pipe)?.takeUnless { it.varies }
            val loop = face.loops.singleOrNull()?.takeIf { face.surface.splineBase != null || pipe != null }
                ?: return pipe?.takeIf { face.edges.isNotEmpty() }?.let { piped(face, it, face.edges.first().midpoint) }
            val arcs = loop.coedges.map { it.edge }.mapNotNull { edge ->
                // A section joins the two rails. A closed rail can also be normal to the surface all the way round.
                if (edge.isClosed) return@mapNotNull null
                val circle = arcOf(edge, within(edge)) ?: return@mapNotNull null
                val out = (edge.midpoint - circle.frame.origin).normalized()
                (edge to circle).takeIf { (face.normalAtMiddleOf(edge) cross out).length <= SQUARE }
            }
            // A circle's own radius is the one the file meant; a spline's is as near it as the file wrote its points.
            val (first, circle) = arcs.sortedBy { it.first.curve !is Circle }.firstOrNull()
                ?: return pipe?.let { piped(face, it, loop.coedges.first().edge.midpoint) }
            val convex = ((first.midpoint - circle.frame.origin) dot face.normalAtMiddleOf(first)) > 0.0
            return Swept(circle.radius, arcs.map { it.first }.toSet(), sweepOf(first, circle), convex)
                .takeIf { arcs.all { (edge, arc) -> ofRadius(edge, arc, circle.radius, within(edge)) } }
        }

        /**
         * Whether [edge], lying on [arc], is an arc of [radius]: its own radius that one, or, for a spline a file laid
         * no nearer than [within], its points within that of the circle of [radius] through its ends in its plane.
         */
        fun ofRadius(edge: Edge, arc: Circle, radius: Double, within: Double): Boolean {
            if (abs(arc.radius - radius) <= RADII * radius) return true
            if (edge.curve is Circle || within <= 0.0) return false
            val points = pointsOf(edge)
            val (from, to) = points.first() to points.last()
            val middle = (from + to) / 2.0
            val half = from.distanceTo(to) / 2.0
            if (half >= radius) return false
            // The centre stands off the chord's middle, in the arc's plane, on the side away from the arc's own middle.
            val across = (arc.frame.z cross (to - from)).normalized()
            val side = if (((points[ARC_SAMPLES / 2] - middle) dot across) > 0.0) -1.0 else 1.0
            val centre = middle + across * (side * sqrt(radius * radius - half * half))
            return points.all { abs(it.distanceTo(centre) - radius) <= within }
        }

        /** The points a spline [edge] is looked at in. */
        private fun pointsOf(edge: Edge): List<Vec3> =
            (0..ARC_SAMPLES).map { edge.curve.point(edge.start + (edge.end - edge.start) * it / ARC_SAMPLES) }

        /**
         * [edge]'s circle: its own, or the one a file's spline lies on, as nearly as the file wrote the circle's points;
         * null where it lies on none.
         */
        fun arcOf(edge: Edge, within: Double = 0.0): Circle? =
            edge.curve as? Circle ?: edge.takeIf { it.curve is BSplineCurve }?.let { splineArc(it, within) }

        /**
         * The circle the spline [edge] lies on, as nearly as a file writes one, or within [within] where it laid the
         * spline no nearer; null where it lies on none, as a straight one.
         */
        private fun splineArc(edge: Edge, within: Double): Circle? {
            val points = pointsOf(edge)
            val (a, b, c) = Triple(points.first(), points[ARC_SAMPLES / 2], points.last())
            if (((b - a) cross (c - a)).length <= ON_ARC * a.distanceTo(c) * a.distanceTo(c)) return null
            val circle = circleThrough(a, b, c)
            val off = maxOf(ON_ARC * circle.radius, within)
            return circle.takeIf { points.all { abs(it.distanceTo(circle.frame.origin) - circle.radius) <= off } }
        }

        /** The angle [edge], an arc of [circle], turns through. */
        private fun sweepOf(edge: Edge, circle: Circle): Double = if (edge.curve is Circle) {
            abs(edge.end - edge.start)
        } else {
            val (from, to) = (edge.startVertex.position - circle.frame.origin) to (edge.endVertex.position - circle.frame.origin)
            acos(((from dot to) / (from.length * to.length)).coerceIn(-1.0, 1.0))
        }

        /** [face], on [pipe] and with no arc, as one: its ball the pipe's, outside where the face faces away from the spine at [at]. */
        private fun piped(face: Face, pipe: Pipe, at: Vec3): Swept {
            val out = at - pipe.spine.point(pipe.spine.parameter(at))
            return Swept(pipe.radius, emptySet(), NO_SWEEP, (out dot face.normalAt(at)) > 0.0)
        }

        /** How many pieces a spline is looked at in, to tell whether it lies on a circle. */
        private const val ARC_SAMPLES = 8

        /** How far off its circle, as a share of the radius, a spline's point may lie for it to be the circle's arc. */
        private const val ON_ARC = 1e-6

        /** The sweep of a pipe with no arc to read it from. */
        const val NO_SWEEP = Double.NaN

        /** How far from the line to its arc's centre, as a sine, a file's fitted face's normal may point along an end. */
        private const val SQUARE = 1e-2

        /** How far apart two radii may be, as a share of either, for their arcs to be sections of one ball: as nearly as a file writes an arc as a spline. */
        private const val RADII = 1e-5
    }
}

/**
 * The fillets [faces] closed up along their [rails], every face keeping its surface: the faces each rounded meet again
 * where it was. A corner of three faces named in [tips] is where it says.
 */
internal class Unrounding(
    private val faces: Set<FaceName>,
    private val rails: Set<Edge>,
    private val tips: Map<Set<FaceName>, Vec3> = emptyMap(),
) : SurfaceMove {
    override val railOf: (Face, Edge) -> Boolean get() = { _, edge -> edge in rails }

    /**
     * A cone that ends at its widest on a fillet that comes off, along one of the fillet's rails, is a face the fillet
     * rounds, as a drafted bore under its rim's round or a bottle's shoulder cones either side of their round are: it
     * stays. Only a cone the fillet's end runs round, as a chamfer's turn about a rounded upright, closes with it.
     */
    override val keepsRounded: Boolean get() = true

    override fun surfaceOf(face: Face): Surface = face.surface

    override fun distanceOf(face: Face): Double = 0.0

    override fun closesUp(face: Face): Boolean = face.name in faces

    fun shutIn(whole: Body): Set<Face> = faces.flatMap(whole::facesCalled).sortedWith(whole.inBodyOrder).toSet()

    override fun cornerCarried(faces: List<Face>, p: Vec3): Vec3? = tips[faces.mapTo(LinkedHashSet()) { it.name }]

    override val closing: Boolean get() = true

    /** A smooth edge between faces that keep their surfaces keeps its curve. */
    override fun smooth(edge: Edge, a: Face, b: Face, start: Vec3, end: Vec3): Curve = edge.curve
}

/**
 * Whether an edge of [body] lies between two faces one of [chain]'s fillets rounds: one the chain will blend, so
 * that a point of an edge there is no corner of its own but where the blend runs on through.
 */
private fun rounding(body: Body, chain: List<Round>): (Edge) -> Boolean {
    val pairs = chain.flatMap { it.pairs() }.mapTo(LinkedHashSet()) { (a, b) -> setOf(a, b) }
    return { edge -> body.facesOn(edge).mapTo(LinkedHashSet()) { it.name } in pairs }
}

/** Whether a ball a file wrote as a patch stands where [closing] fillets meet one that stays. */
private fun endsOnBall(body: Body, closing: Set<FaceName>): Boolean =
    body.facesCalledAny(closing).flatMapTo(LinkedHashSet()) { it.edges }.let { edges ->
        edges.flatMap(body::facesOn).distinct()
            .any { it.name !in closing && it.surface.splineBase != null && BallAnew.sphereOf(it) != null }
    }

/**
 * [chains] with those of one radius whose edges meet at a corner of [body] taken as one, and put back in one go: they
 * meet there as one fillet does round its corner. Apart, the one put back later would be laid over the other.
 */
private fun together(body: Body, chains: List<List<Round>>, tolerance: Tolerance): List<List<Round>> {
    val corners = chains.map { chain ->
        chain.flatMap { round -> round.pairs().flatMap { (a, b) -> Blends.edgesBetween(body, a, b) } }
            .flatMap { listOf(it.startVertex.position, it.endVertex.position) }
    }
    val meet = { i: Int, j: Int ->
        abs(chains[i].first().radius - chains[j].first().radius) <= tolerance.linear &&
            corners[i].any { at -> corners[j].any { it.distanceTo(at) <= tolerance.linear } }
    }
    val groups = ArrayList<MutableList<Int>>()
    chains.indices.forEach { index ->
        val joined = groups.filter { group -> group.any { meet(it, index) } }
        groups.removeAll(joined)
        groups += (joined.flatten() + index).toMutableList()
    }
    return groups.map { group -> group.sorted().flatMap { chains[it] } }
}

/**
 * Those of [all] laid over one of [under]: a fillet rounds an edge of one made before it, and so has it for a
 * side, while the earlier one, made when that edge was not there, does not have the later one for a side of its own.
 */
private fun laterThan(all: List<Round>, under: List<Round>): List<Round> {
    val sidesOf = under.associate { it.face to it.sides.first + it.sides.second }
    return all.filter { round -> (round.sides.first + round.sides.second).any { side -> sidesOf[side]?.contains(round.face) == false } }
}

/** Those of [all] laid over one of [under], and those laid over them, and so on up. */
private fun laidOver(all: List<Round>, under: List<Round>): List<Round> = RoundOrder(all).laidOver(under)

/**
 * Direct-overlay dependency graph of [all], indexed once in O(|all|) so transitive overlays ([laidOver]) and mitre
 * siblings ([grownUnder]) traverse only reachable edges instead of re-scanning all rounds on every step.
 */
internal class RoundOrder(all: List<Round>) {
    private val index = LinkedHashMap<Round, Int>(all.size)
    private val over = LinkedHashMap<Round, MutableList<Round>>()
    private val under = LinkedHashMap<Round, MutableList<Round>>()

    init {
        val byFace = LinkedHashMap<FaceName, MutableList<Round>>()
        all.forEachIndexed { position, round ->
            index[round] = position
            byFace.getOrPut(round.face, ::ArrayList) += round
        }
        for (round in all) {
            recordSide(round, round.sides.first, byFace)
            recordSide(round, round.sides.second, byFace)
        }
    }

    private fun recordSide(round: Round, sides: Set<FaceName>, byFace: Map<FaceName, List<Round>>) {
        for (side in sides) {
            for (base in byFace[side].orEmpty()) {
                if (!base.hasSide(round.face)) {
                    over.getOrPut(base, ::ArrayList) += round
                    under.getOrPut(round, ::ArrayList) += base
                }
            }
        }
    }

    /** Direct dependents of [bases], deduplicated and ordered as in [all]. */
    fun directOver(bases: Collection<Round>): List<Round> {
        val seen = LinkedHashSet<Round>()
        for (base in bases) {
            for (above in over[base].orEmpty()) {
                RoundWork.orderSteps++
                seen += above
            }
        }
        return seen.sortedBy(index::getValue)
    }

    /** All transitive dependents of [bases], deduplicated and ordered as in [all]. */
    fun laidOver(bases: Collection<Round>): List<Round> = laidSet(bases).sortedBy(index::getValue)

    /** Expands [initial] with every round not in [excluded] sharing a transitive overlay with it. */
    fun grownUnder(initial: List<Round>, excluded: Set<FaceName>): List<Round> {
        val held = LinkedHashSet(initial)
        var frontier: Collection<Round> = initial
        while (frontier.isNotEmpty()) {
            frontier = collectUnder(laidSet(frontier), excluded, held)
        }
        return held.toList()
    }

    private fun collectUnder(laid: Set<Round>, excluded: Set<FaceName>, held: LinkedHashSet<Round>): List<Round> {
        val added = ArrayList<Round>()
        for (above in laid) {
            for (base in under[above].orEmpty()) {
                RoundWork.orderSteps++
                if (base.face !in excluded && held.add(base)) added += base
            }
        }
        return added
    }

    private fun laidSet(bases: Collection<Round>): LinkedHashSet<Round> {
        val seen = LinkedHashSet<Round>()
        val queue = ArrayDeque<Round>()
        for (base in bases) {
            for (above in over[base].orEmpty()) {
                RoundWork.orderSteps++
                if (seen.add(above)) queue += above
            }
        }
        while (queue.isNotEmpty()) {
            for (above in over[queue.removeFirst()].orEmpty()) {
                RoundWork.orderSteps++
                if (seen.add(above)) queue += above
            }
        }
        return seen
    }
}

private fun Round.hasSide(face: FaceName): Boolean = face in sides.first || face in sides.second

/** Whether any non-ball face of [closing] has a loop without any edge of [rails] (only inner loops when [topological]). */
private fun hasOpenedLoop(body: Body, closing: Set<FaceName>, rails: Set<Edge>, topological: Boolean): Boolean =
    body.facesCalledAny(closing).any { face ->
        val loops = if (topological && face.loops.size > 1) face.loops.drop(1) else face.loops
        BallAnew.sphereOf(face) == null && (!topological || face.loops.size > 1) &&
            loops.any { loop -> loop.coedges.none { it.edge in rails } }
    }

/**
 * [faces] resized where they lie ([ResizedInPlace]), its rounds sides of one another or crossed, where one of the two makes
 * a sound body; null elsewhere. With [runsOut], a round may cross a face it only ends on; with [refilling], the patches a
 * file closed their corners with are filled anew: each asked only where no way before it makes the resize.
 */
private fun soundInPlace(
    body: Body,
    faces: Set<FaceName>,
    radius: Double,
    tolerance: Tolerance,
    runsOut: Boolean = false,
    refilling: Boolean = false,
): Body? = listOf(false, true).firstNotNullOfOrNull { crossed ->
    val made = ResizedInPlace.of(body, faces, radius, tolerance, crossed, runsOut, refilling)
    made.orNull()?.takeIf { BodyCheck.newFindings(it, listOf(body), tolerance.over(body)).isEmpty() }
}

/** The fillet [face] made smaller as one cut ([NarrowedRound]), or with the rim round over it rolled on ([RimRolledOn]). */
private fun narrowed(body: Body, face: FaceName, radius: Double, tolerance: Tolerance): Body? =
    outcomeOf { NarrowedRound.of(body, face, radius, tolerance) }.orNull() ?: outcomeOf {
        body.faceCalled(face)?.let { fillet ->
            RimRolledOn(body, fillet, tolerance.over(body)).result(radius) { soundInPlace(it, setOf(face), radius, tolerance) }
        }
    }.orNull()

/**
 * [faces] with their whole chains resized where they lie ([ResizedInPlace]) when taking them off and laying them back
 * fails on a chain-wide resize, where that makes a sound body without breaking existing smooth edges. [runsOut] as in
 * [soundInPlace].
 */
private fun inPlaceChain(body: Body, faces: Set<FaceName>, radius: Double, tolerance: Tolerance, runsOut: Boolean = false): Body? {
    val chains = outcomeOf { chainsOf(Rounds.withSwept(body, tolerance), faces) }.orNull()?.takeIf { it.isNotEmpty() } ?: return null
    val chainFaces = chains.flatten().flatMapTo(LinkedHashSet()) { it.chain + it.face }
    val made = ResizedInPlace.of(body, chainFaces, radius, tolerance, runsOut = runsOut)
    return (made as? Outcome.Done)?.value?.takeIf { res ->
        if (!BodyCheck.wholeSince(res, listOf(body), tolerance.over(body))) return@takeIf false
        val changedNames = res.facesSince(body).mapTo(LinkedHashSet()) { it.name }
        val smoothPairs = body.facesCalledAny(changedNames).flatMap { f ->
            f.edges.mapNotNull { e ->
                val other = body.facesOn(e).singleOrNull { it !== f } ?: return@mapNotNull null
                if (RoundReading.smooth(f, other, e)) f.name to other.name else null
            }
        }.toSet()
        res.facesCalledAny(changedNames).all { f ->
            f.edges.all { e ->
                val other = res.facesOn(e).singleOrNull { it !== f } ?: return@all true
                (f.name to other.name) !in smoothPairs || RoundReading.smooth(f, other, e)
            }
        }
    }
}

/**
 * [chain] and every other chain of [body] that is a piece of the same fillet: one of its faces lies on the surface of
 * one of [chain]'s, between the same two surfaces, as either side of a slot cut through a fillet. They are one fillet
 * and are resized as one, whichever piece is asked for, but where only the fillets named are.
 */
private fun piecesOf(body: Body, chain: List<Round>, all: List<Round>, tolerance: Tolerance): List<List<Round>> {
    val worked = tolerance.over(body)
    val same = { a: Round, b: Round -> abs(a.radius - b.radius) <= worked.linear }
    val others = all.filter { it.face !in chain.first().chain }
    val faceOf = { name: FaceName -> body.facesCalled(name).last() }
    val pieces = others.filter { other ->
        chain.any { round -> same(round, other) && coincident(faceOf(round.face), faceOf(other.face), worked) }
    }.map { it.chain }.distinct().map { names -> others.filter { it.face in names } }
    return listOf(chain) + pieces
}

/**
 * [body] with its fillets [faces] at [radius], those of their chain left where they lie: each taken off and put back
 * as one of no chain, so none it runs on into has to come
 * off for it. Null where one of [faces] is no fillet of two sides, as a corner's ball is, or that makes no sound body.
 */
internal fun Rounds.resizedApart(body: Body, faces: Set<FaceName>, radius: Double, tolerance: Tolerance): Body? = withRoundTries {
    outcomeOf {
        val (own, bare) = takenApart(body, faces, tolerance) ?: return@outcomeOf null
        val single = outcomeOf { RoundPutting.rounded(bare, body, own, radius, tolerance) }
        // Fillets that run on into each other can end in the air one by one, and go back as the one run they are.
        single.orNull() ?: if (own.size > 1) {
            RoundPutting.rounded(bare, body, listOf(asOneChain(own.flatten())), radius, tolerance)
        } else {
            single.orFail()
        }
    }.orNull()?.takeIf { BodyCheck.soundSince(it, listOf(body), tolerance.meeting(body)) }
}

/**
 * [body] with its fillets [faces] made larger, to [radius], and the smaller ones of their chains rolled on about them; null
 * where [made], the same resize, has them cross in no crease, or where that makes no sound body without one.
 */
private fun rolledAbout(made: Body, body: Body, faces: Set<FaceName>, radius: Double, tolerance: Tolerance): Body? {
    val crossed = creasedAlong(made, faces)
    val chain = if (crossed.isEmpty()) null else outcomeOf { chainsOf(Rounds.withSwept(body, tolerance), faces).flatten() }.orNull()
    if (chain == null) return null
    val (asked, kept) = chain.partition { it.face in faces }
    val names = chain.flatMapTo(LinkedHashSet()) { it.chain }
    if (asked.isEmpty() || kept.any { it.radius >= radius - tolerance.linear } || crossed.none(names::contains)) return null
    val worked = tolerance.over(body)
    val walls = asked.map { it.sides.first + it.sides.second }.reduce(Set<FaceName>::intersect).mapNotNull(body::faceCalled)
    return walls.filter { it.surface is Plane }.firstNotNullOfOrNull { flat ->
        val rolled = outcomeOf {
            slabBehind(body, flat, names, made.facesCalledAny(faces), tolerance)?.let { rolledIn(it, faces, radius, tolerance, worked) }
        }
        rolled.orNull()?.takeIf { creasedAlong(it, faces).none(names::contains) && BodyCheck.soundSince(it, listOf(body), worked) }
    }
}

/** The curved faces of [body] the fillets [faces] meet in a crease, not among them. */
private fun creasedAlong(body: Body, faces: Set<FaceName>): Set<FaceName> = body.facesCalledAny(faces).flatMapTo(LinkedHashSet()) { face ->
    face.edges.flatMap { edge -> body.facesOn(edge).filterNot { it.surface is Plane || RoundReading.smooth(face, it, edge) } }
        .map { it.name }
} - faces

/** The slab a body is cut into behind a flat face, the [others] it is cut from, and the faces the [cut] goes through. */
private class Slab(val body: Body, val others: List<Body>, val cut: List<Face>)

/**
 * The slab of [body] behind its face [flat], cut half way between the deepest corner of [reaching], the resized fillets,
 * and the next one of a wall beside those of their chain, [names], that run along [flat]; null where there is none.
 */
private fun slabBehind(body: Body, flat: Face, names: Set<FaceName>, reaching: List<Face>, tolerance: Tolerance): Slab? {
    val on = flat.edges.first().startVertex.position
    val inward = -flat.normalAt(on)
    val depths = { face: Face -> face.edges.flatMap { listOf(it.startVertex, it.endVertex) }.map { (it.position - on) dot inward } }
    val reached = reaching.flatMap(depths).max()
    val walls = body.facesBeside(flat).filter { it.name in names }.flatMap(body::facesBeside).distinct()
    val next = walls.flatMap(depths).filter { it > reached + tolerance.over(body).linear }.minOrNull() ?: return null
    val name = "${flat.name.value}.slab"
    val split = Splits.byPlane(body, on + inward * ((reached + next) / 2.0), -inward, name, tolerance).orFail()
    val (behind, others) = split.front.partition { it.faceCalled(flat.name) != null }
    return behind.singleOrNull()?.let { slab ->
        Slab(slab, others + split.rear, slab.facesCalled(FaceName("$name.cut")).flatMap(slab::facesBeside).distinct())
    }
}

/**
 * The body [slab] is cut from with [faces] put back in it first, at [radius], and the smaller fillets of their chains after
 * them; refused where a face cut through does not close up again.
 */
private fun rolledIn(slab: Slab, faces: Set<FaceName>, radius: Double, tolerance: Tolerance, worked: Tolerance): Body {
    val chains = chainsOf(Rounds.withSwept(slab.body, tolerance), faces)
    val bare = RoundRemoval.removed(slab.body, chains.flatten(), tolerance, RoundRemoval.Mode.NO_CURVED_WEDGE)
        .withSplitEdgesJoined(worked)
    val (larger, smaller) = chains.map { chain -> chain.partition { it.face in faces } }.unzip()
    val laid = RoundPutting.rounded(bare, slab.body, larger, radius, tolerance)
    val rolled = RoundPutting.rounded(laid, slab.body, smaller.filter { it.isNotEmpty() }, null, tolerance, about = faces)
    val whole = slab.others.fold(rolled) { joined, part -> Booleans.union(joined, part, tolerance).orFail() }
        .let { it.withHalvesJoined(it.facesCalledAny(slab.cut.map(Face::name)), worked) }.withSplitEdgesJoined(worked)
    val apart = slab.cut.filter { face -> whole.facesCalled(face.name).size > 1 }.map { it.name }
    if (apart.isNotEmpty()) fail(FailureKind.UNSUPPORTED_GEOMETRY, "a face cut through does not close up again", faces = apart)
    return whole
}

/** [rounds] as the fillets of one chain, theirs alone. */
private fun asOneChain(rounds: List<Round>): List<Round> {
    val names = rounds.mapTo(LinkedHashSet()) { it.face }
    return rounds.distinctBy { it.face }.map { Round(it.face, it.sides, it.arc, it.rails, names) }
}

/**
 * The fillets [faces] of [body], each as one of no chain, and
 * [body] with those off; null where one of [faces] is no fillet of two sides, as a corner's ball is.
 */
private fun takenApart(body: Body, faces: Set<FaceName>, tolerance: Tolerance): Pair<List<List<Round>>, Body>? {
    val lone = Rounds.withSwept(body, tolerance).map { Round(it.face, it.sides, it.arc, it.rails, setOf(it.face)) }
    val asked = lone.filter { it.face in faces }.takeIf { it.size == faces.size } ?: return null
    val own = asked.map { listOf(it) }
    val bare = RoundRemoval.removed(body, own.flatten(), tolerance, RoundRemoval.Mode.NO_CURVED_WEDGE, lone)
    return own to bare.withSplitEdgesJoined(tolerance.over(body))
}

/**
 * The pieces of one fillet that [face] is among, end to end: the fillets of its chain rolled at its radius that it
 * meets at an end of both, smoothly or in a mitre, [face] among them. Balls and fillets that cross it are no part of
 * it, nor are B-splines fitted between fillets but where [fitted] pieces count too: then whatever it runs on into
 * smoothly does, a fitted piece's radius read a little off its neighbour's. Empty where [face] is no fillet.
 */
fun Rounds.endToEndRun(body: Body, face: FaceName, tolerance: Tolerance = Tolerance.DEFAULT, fitted: Boolean = false): Set<FaceName> =
    RoundReading.endToEndRun(body, face, tolerance, fitted)

/**
 * [body] with the fillets [faces] alone taken off, sharp where they were, those of their chain left as they lie
 * ([resizedApart]). Refused where one of [faces] is no fillet, or with [remove]'s reason where no sound body comes of it.
 */
fun Rounds.removeAlone(body: Body, faces: Set<FaceName>, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<Body> = withRoundTries {
    offAlone(body, faces, tolerance)?.let { Outcome.Done(it) } ?: remove(body, faces, tolerance)
}

/**
 * [body] with the fillets [faces] alone taken off where that leaves a whole solid, or null: with the balls at their
 * ends, as a corner's ball goes with one of its three fillets ([RoundPieces.off]), or else each as a chain of its own,
 * what stands at their ends left to be cut back by the faces they rounded ([takenApart]), or one of them with each end
 * closed on the face it runs into ([LoneFillet]).
 */
internal fun Rounds.offAlone(body: Body, faces: Set<FaceName>, tolerance: Tolerance): Body? {
    val sound = { made: Body -> BodyCheck.soundSince(made, listOf(body), tolerance.meeting(body)) }
    return RoundPieces.off(body, faces, tolerance).orNull()?.takeIf(sound)
        ?: outcomeOf { takenApart(body, faces, tolerance)?.second }.orNull()?.takeIf(sound)
        ?: faces.singleOrNull()?.let { outcomeOf { loneOff(body, it, tolerance) }.orNull() }?.takeIf(sound)
}

private fun loneOff(body: Body, face: FaceName, tolerance: Tolerance): Body? {
    val rounds = Rounds.withSwept(body, tolerance.over(body)).associateBy { it.face }
    return body.faceCalled(face)?.let { LoneFillet(body, rounds, tolerance).removed(it) }
}

/**
 * [body] without [face], a cylinder that fills the corner between two faces as a fillet does though it is not read as
 * one, each end closed on the faces it runs into ([LoneFillet]), a side a file wrote as a B-spline carried on first
 * ([SideCarriedOn]); null where that leaves no whole solid.
 */
internal fun Rounds.cornerOpened(body: Body, face: FaceName, tolerance: Tolerance): Body? {
    val sound = { made: Body -> BodyCheck.soundSince(made, listOf(body), tolerance.meeting(body)) }
    val fillet = body.faceCalled(face) ?: return null
    val beside = fillet.edges.mapNotNull { edge -> body.facesOn(edge).singleOrNull { it !== fillet } }
    val carried = beside.asSequence().filter { it.surface is BSplineSurface }.flatMap { side ->
        beside.asSequence().filter { it !== side }.mapNotNull { other ->
            outcomeOf { SideCarriedOn(body, tolerance).towards(fillet, side, other) }.orNull()
        }
    }
    return (sequenceOf(body) + carried).firstNotNullOfOrNull { from ->
        val lone = LoneFillet(from, emptyMap(), tolerance, runsOver = true)
        outcomeOf { from.faceCalled(face)?.let(lone::removed) }.orNull()?.takeIf(sound)
    }
}

/** [body] without the fillets [taken] alone, the rest of their chains left where they lie: [lone] are the body's fillets, each its own chain. */
internal fun Rounds.takenOffAlone(body: Body, taken: List<Round>, lone: List<Round>, tolerance: Tolerance): Body =
    RoundRemoval.removed(body, taken, tolerance, RoundRemoval.Mode.NO_CURVED_WEDGE, lone)

private const val BALL_DOES_NOT_FIT_TEXT = "a blend's ball does not fit inside a curved face it rolls on"

private fun Outcome<Body>.ballDoesNotFit(): Boolean =
    this is Outcome.Failed && failure.kind == FailureKind.INVALID_INPUT && failure.message == BALL_DOES_NOT_FIT_TEXT

/** Rejects a resize before chain removal where a fixed curved support face already collapses under [radius]. */
private class BallFitCheck(private val body: Body, all: List<Round>, private val worked: Tolerance) {
    private val byFace = all.associateBy { it.face }

    fun requireFits(asked: List<Round>, radius: Double, excluded: Set<FaceName>) {
        asked.forEach { round ->
            if (radius <= round.radius) return@forEach
            val (first, second) = round.sides
            if (first.any { it in excluded } || second.any { it in excluded }) return@forEach
            checkSide(round, first, second, radius)
            checkSide(round, second, first, radius)
        }
    }

    private fun checkSide(round: Round, side: Set<FaceName>, other: Set<FaceName>, radius: Double) {
        val face = side.singleOrNull()?.takeUnless { name ->
            byFace[name]?.arc?.convex == false || other.any { it in byFace }
        }?.let(body::faceCalled) ?: return
        val offset = radius * (if (round.arc.convex) -1.0 else 1.0) * (if (face.forward) 1.0 else -1.0)
        val left = offsetClearance(face.surface, offset) ?: return
        if (left <= 0.0 && !coaxialCylinder(face.surface, other)) failShort(BALL_DOES_NOT_FIT_TEXT, -left)
    }

    private fun coaxialCylinder(surface: Surface, other: Set<FaceName>): Boolean {
        val cyl = surface as? Cylinder ?: return false
        return other.mapNotNull(body::faceCalled).any {
            BallPastAxis.turnedAbout(it.surface, cyl.frame.origin, cyl.frame.z, worked)
        }
    }

    private fun offsetClearance(surface: Surface, offset: Double): Double? = when (surface) {
        is Cylinder -> surface.radius + offset
        is Sphere -> surface.radius + offset
        is Torus -> surface.minor + offset
        is Pipe -> listOfNotNull(
            surface.radius + offset,
            surface.law?.from?.plus(offset),
            surface.law?.to?.plus(offset),
        ).min()
        else -> null
    }
}
