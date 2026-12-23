package dittocad.kernel.construct

import dittocad.kernel.boolean.coincident
import dittocad.kernel.boolean.runOnReach
import dittocad.kernel.boolean.withWallsRunOnBeside
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.Failure
import dittocad.kernel.diagnostics.FailureException
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.diagnostics.refusingFaults
import dittocad.kernel.diagnostics.whileWanted
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.facesCalledAny
import dittocad.kernel.topology.over
import dittocad.kernel.topology.reachable
import dittocad.numbers.Message
import kotlin.math.abs

/** One face of a body moved along its outward normal ([Shells.moveFace]): how it is moved, and what a search for how far it goes asks. */
internal object FaceMoves {
    /**
     * [body] with [face] moved [distance], dropped where [going] says it is wanted no more. A fault of the kernel's own
     * on the way, as a far trial move may drive its geometry into, is a move refused and said as that: whoever asks how
     * far a face goes is told it does not go there, and is not stopped.
     */
    fun moved(body: Body, face: FaceName, distance: Double, tolerance: Tolerance, ready: Ready = Ready(), going: () -> Boolean): Body {
        val made = unchamfered(body, face, distance, tolerance, ready, going)
        // The chamfers round the face's rim ride along at their width, as a fillet does (owner, 2026-12-03): taken off, the
        // face moved on the sharp body, and cut again. Tried once the face is known to move at all, so that a move refused
        // costs no second try, and only where the move without them leaves them chamfers still.
        val ridden = ChamferedSlabs.laidBack(body, face, tolerance, kept = made) { sharp ->
            outcomeOf { unchamfered(sharp, face, distance, tolerance) { going() } }.orNull()
        }
        return ridden ?: made
    }

    private fun unchamfered(
        body: Body,
        face: FaceName,
        distance: Double,
        tolerance: Tolerance,
        ready: Ready = Ready(),
        going: () -> Boolean,
    ): Body = try {
        refusingFaults(face) {
            movedLand(body, face, distance, tolerance)?.let { return@refusingFaults it }
            val reach = body.runOnReach(distance)
            val laid = ready.laid(body, reach) { body.withWallsRunOnBeside(face, tolerance, reach) }
            // A round that fills the whole way between two walls moves with them ([slotRound]).
            if (slotRound(laid, face, tolerance.over(laid))) {
                movedSlot(Move(laid, face, distance, tolerance, going), ready)
            } else {
                movedSo(Move(laid, face, distance, tolerance, going), ready)
            }
        }
    } catch (refused: FailureException) {
        recoverMove(Move(body, face, distance, tolerance, going), refused, ready)
    }

    private fun recoverMove(move: Move, refused: FailureException, ready: Ready): Body = with(move) {
        val unsupported = refused.failure.kind == FailureKind.UNSUPPORTED_GEOMETRY && refused.failure.trace == null
        preBoundaryMove(move, refused, unsupported)?.let { return it }
        knifeEdgeAtBoundary(move, refused)?.let { throw FailureException(it) }
        val outline = atBoundary(refused, ready) ?: if (ready.originalOutline) curvedSlab(refused) else null
        (outline ?: body.closedGroove(face, distance, tolerance, unsupported, going))?.let { return it }
        // A face of a loop where the surface crosses itself, or one meeting another in a knife edge, is refused as
        // that, whatever gave way first but a fault of the kernel's own, kept with where it was (decisions 12 and 21).
        val cause = refused.failure.takeIf { it.kind != FailureKind.INVALID_INPUT && it.trace == null }
            ?.let { body.crossingRefusal(face, tolerance) ?: body.knifeEdgeRefusal(face) }
        throw cause?.let(::FailureException) ?: refused
    }

    private fun knifeEdgeAtBoundary(move: Move, refused: FailureException) =
        if (move.distance > 0.0 && refused.failure.kind != FailureKind.INVALID_INPUT && refused.failure.trace == null) {
            move.body.knifeEdgeRefusal(move.face)
        } else {
            null
        }

    private fun preBoundaryMove(move: Move, refused: FailureException, unsupported: Boolean): Body? = with(move) {
        steppedPlane(unsupported)
            ?: arranged(move, refused)
            ?: steppedRound(unsupported)
            ?: sector(refused)
    }

    // Removing rounds or filling holes changes the outline a step would sweep.
    private fun Move.atBoundary(refused: FailureException, ready: Ready): Body? =
        closedBall(refused) ?: if (ready.originalOutline) carried(refused) else null

    private fun Move.carried(refused: FailureException): Body? {
        if (refused.failure.trace != null || refused.failure.kind == FailureKind.INVALID_INPUT) return null
        val picked = body.faceCalled(face) ?: return null
        whileWanted(going)
        return outcomeOf {
            when (picked.surface) {
                is Cylinder -> RadialStep(body, picked, tolerance).carried(distance)
                    ?: ProjectedBands(body, picked, tolerance).moved(distance)
                is Plane -> SteppedPlane(body, picked, tolerance).carried(picked.normalAt(picked.edges.first().midpoint) * distance)
                else -> null
            }
        }.orNull()
    }

    private fun Move.closedBall(refused: FailureException): Body? {
        if (refused.failure.trace != null) return null
        val picked = body.faceCalled(face)?.takeIf { it.surface is Sphere } ?: return null
        return outcomeOf { RoundCorner(body, tolerance).joined(picked, distance) }.orNull()
    }

    private fun Move.curvedSlab(refused: FailureException): Body? {
        val picked = body.faceCalled(face) ?: return null
        if (!allowsCurvedSlab(picked, refused)) return null
        whileWanted(going)
        return CurvedOffsetSlab.moved(body, face, distance, tolerance)
    }

    private fun Move.allowsCurvedSlab(picked: Face, refused: FailureException): Boolean {
        val failure = refused.failure
        val emptyInterior = failure.isEmptyInteriorFault()
        val blockedMessage = failure.message.startsWith(FACE_CLOSES) || "opens a hole through the solid" in failure.message
        val blockedFault = failure.trace != null && !emptyInterior
        if (blockedFault || picked.ofNoArea() || blockedMessage) return false
        if (failure.kind == FailureKind.INVALID_INPUT && (picked.surface is Plane || AROUND in failure.message)) return false
        val round = Rounds.roundOf(body, face, tolerance.over(body))?.takeUnless { it.arc.sweep.isNaN() }
        val allowedRoundFailure = failure.kind == FailureKind.UNSUPPORTED_GEOMETRY ||
            failure.kind == FailureKind.UNCLASSIFIABLE_REGION ||
            emptyInterior
        return round == null || allowedRoundFailure
    }

    private fun Failure.isEmptyInteriorFault(): Boolean = trace != null &&
        "NoSuchElementException, List is empty" in message &&
        "notPassedThrough" in trace

    private fun Move.steppedPlane(unsupported: Boolean): Body? {
        if (!unsupported || body.faceCalled(face)?.surface !is Plane) return null
        whileWanted(going)
        return stepped(body, face, distance, tolerance) ?: ClosingPlanes(body, tolerance).moved(face, distance)
    }

    private fun movedLand(body: Body, face: FaceName, distance: Double, tolerance: Tolerance): Body? {
        val picked = body.faceCalled(face) ?: return null
        if (picked.loops.isEmpty()) return ClosedSurface(body, tolerance).moved(picked, distance)
        fun meridian() = outcomeOf { MeridianSteps(body, tolerance).moved(face, distance) }.orNull()
        fun projected() = outcomeOf { ProjectedBands(body, picked, tolerance).moved(distance) }.orNull()
        return when (picked.surface) {
            is BSplineSurface -> outcomeOf { ExtrudedSteps(body, picked, tolerance).supported(distance) }.orNull()
            is Plane -> CrossedTeeth(body, tolerance).moved(picked, distance)
                ?: outcomeOf { CrossingStrips(body, picked, tolerance).moved(distance) }.orNull()
                ?: outcomeOf { TrimmedBevels(body, picked, tolerance).moved(distance) }.orNull()
            is Cylinder -> outcomeOf { CylindricalMarks(body, picked, tolerance).moved(distance) }.orNull()
                ?: meridian() ?: cylindricalLand(body, picked, distance, tolerance)
            is Cone -> outcomeOf { ChamferSector(body, tolerance).closed(picked, distance) }.orNull()
                ?: outcomeOf { ConeCorner(body, tolerance).moved(picked, distance) }.orNull() ?: meridian() ?: projected()
            is Torus -> projected()
            else -> null
        }
    }

    private fun cylindricalLand(body: Body, picked: Face, distance: Double, tolerance: Tolerance): Body? {
        val face = picked.name
        val direct = turnedEnd(body, picked, distance, tolerance)
            ?: CrestLand(body, tolerance).moved(picked, distance)
            ?: SlotEnd(body, tolerance).moved(picked, distance)
            ?: LoweredTip(body, tolerance).moved(picked, distance)
            ?: CrossedRidges(body, tolerance).moved(face, distance)
        if (direct != null) return direct
        if (distance <= tolerance.linear) return null
        return SplineFlanks(body, tolerance).raised(face, distance) ?: TangentLand(body, tolerance).raised(face, distance)
            ?: openMitre(body, face, distance, tolerance)
    }

    private fun turnedEnd(body: Body, picked: Face, distance: Double, tolerance: Tolerance): Body? {
        if (distance >= 0.0 || picked.loops.size != 2) return null
        return outcomeOf {
            val fit = tolerance.over(body)
            if (picked.forward) TurnedEnds(body, picked, fit).moved(distance) else CrossBore(body, picked, fit).widened(distance)
        }.orNull()
    }

    private fun Move.sector(refused: FailureException): Body? {
        if (refused.failure.kind != FailureKind.INVALID_INPUT || refused.failure.trace != null) return null
        whileWanted(going)
        return body.raisedSector(face, distance, tolerance)
    }

    private fun Move.steppedRound(unsupported: Boolean): Body? {
        if (!unsupported) return null
        whileWanted(going)
        val picked = body.faceCalled(face) ?: return null
        val direct = when {
            picked.surface is BSplineSurface -> outcomeOf { ExtrudedSteps(body, picked, tolerance).moved(distance) }.orNull()
            picked.surface is Cone -> outcomeOf { SlidCorners(body, picked, tolerance).moved(distance) }.orNull()
            plainCylinder(body, face, tolerance) -> outcomeOf { RadialStep(body, picked, tolerance).moved(distance) }.orNull()
            picked.surface is Cylinder -> outcomeOf { RadialStep(body, picked, tolerance).pastGrooves(distance) }.orNull()
            else -> null
        }
        return direct ?: outcomeOf { NormalSteps(body, picked, tolerance).moved(distance) }.orNull()
            ?: outcomeOf { RimSections(body, picked, tolerance).moved(distance) }.orNull()
    }

    fun stepped(body: Body, name: FaceName, distance: Double, tolerance: Tolerance): Body? {
        val face = body.faceCalled(name) ?: return null
        val edge = face.edges.firstOrNull() ?: return null
        return when (face.surface) {
            is Cylinder -> RadialStep(body, face, tolerance).moved(distance) ?: RimSections(body, face, tolerance).moved(distance)
            is Plane -> SteppedPlane(body, face, tolerance).moved(face.normalAt(edge.midpoint) * distance)
            else -> null
        }
    }

    /**
     * What a move of one face of one body makes ready whatever its distance, kept from one trial move to the next: the
     * body with the fillets beside the face off, and with the holes beside it filled, each with what its own moves keep.
     */
    class Ready(val originalOutline: Boolean = true) {
        private var bare: Lazy<Outcome<Rounds.Sharp>>? = null
        private var plugged: Lazy<Bores.Filled?>? = null
        private var rounds: Lazy<Boolean>? = null
        private var cutAcross: Lazy<Pair<Body, Body>?>? = null
        private var runFrom: Body? = null
        private val run = LinkedHashMap<Double, Body>()

        // Each way of preparing the body keeps its own moves.
        val under: Ready by lazy { Ready(false) }
        val ridden: Ready by lazy { Ready(false) }
        val within: Ready by lazy { Ready(false) }
        val pinned: Ready by lazy { Ready(false) }

        fun sharp(make: () -> Outcome<Rounds.Sharp>): Outcome<Rounds.Sharp> = (bare ?: lazyOf(make()).also { bare = it }).value

        fun filled(make: () -> Bores.Filled?): Bores.Filled? = (plugged ?: lazyOf(make()).also { plugged = it }).value

        fun beside(make: () -> Boolean): Boolean = (rounds ?: lazyOf(make()).also { rounds = it }).value

        /** The body cut across a pin the face is the wall of: what stays, and the pin's end ([Pins]). */
        fun pinCut(make: () -> Pair<Body, Body>?): Pair<Body, Body>? = (cutAcross ?: lazyOf(make()).also { cutAcross = it }).value

        /**
         * [body] with the walls beside the face run on [reach], made once for every trial move that runs them on so far:
         * made anew, each wall would be a new surface whose bends and searches were worked out again at every move.
         */
        fun laid(body: Body, reach: Double, make: () -> Body): Body {
            if (runFrom !== body) run.clear().also { runFrom = body }
            return run.getOrPut(reach, make)
        }
    }

    /** What [work] gives, a fault of the kernel's own in it said as a move of [face] refused. */
    inline fun <T> refusingFaults(face: FaceName, work: () -> T): T = refusingFaults(listOf(face), FAULT, work)

    /**
     * [body] with [round] moved to where it closes or past, as far as its middle lies from the sharp edge it rounds or
     * further: it has no radius left, and the faces it rounded meet in that edge as they did before it was made. Moved
     * past, they carry on meeting so; nothing of the fillet is left to move on (KB-30).
     */
    private fun closed(body: Body, round: Round, tolerance: Tolerance): Body =
        Rounds.remove(body, round.chain + round.face, tolerance).orFail()

    /**
     * [resized], [round] of [body] made [radius] for a move, where it is a whole solid with no more ways through it than
     * [body] had. A round on a shallow corner grows by many times as much as it is moved, and its chain with it, so a
     * small move can take it through a wall: whether that opens a hole through the solid or leaves the round passing
     * through the wall's other side, the move is refused, saying the radius it took the fillets to. A move adds and cuts
     * no face, and a wall holed is no move (decisions.md 20).
     */
    private fun grown(move: Move, round: Round, radius: Double, resized: Outcome<Body>): Body {
        val body = move.body
        val failure = when (resized) {
            is Outcome.Failed -> resized.failure
            is Outcome.Done -> round.lostSupport {
                resized.value.faceCalled(it) != null || resized.value.faceNamed(it) != null
            }?.takeUnless {
                JoinedRims(body, resized.value, move.tolerance.over(body)).follows(round, move.distance)
            }
        }
        val why = when {
            failure == null -> resized.orFail().takeIf {
                throughs(it) > throughs(body)
            }?.let { Message.of("it opens a hole through the solid") }
                ?: return resized.orFail()
            failure.kind == FailureKind.INVALID_RESULT -> failure.said
            else -> throw FailureException(failure)
        }
        fail(
            failure?.kind ?: FailureKind.INVALID_INPUT,
            Message.say(
                "moved so, the fillet and the fillets it runs on into go from {} to {}, too large for the solid there: ",
                Message.Size.Length(round.radius),
                Message.Size.Length(radius),
            ) + why,
            failure?.at.orEmpty(),
            (listOf(round.face) + failure?.faces.orEmpty()).distinct(),
            Message.of("move it less"),
        )
    }

    private fun movedSo(move: Move, ready: Ready): Body = with(move) {
        movable(body, face)
        if (body.faceCalled(face)?.surface is Cylinder) RoundLand(body, tolerance).moved(face, distance)?.let { return it }
        ClosingBores(body, tolerance).moved(face, distance) ?: outcomeOf { movedOpen(move, ready) }.let { made ->
            made.orNull() ?: vanished(move) ?: WidenedBoss.moved(move.body, move.face, move.distance, move.tolerance)
                ?: BoreTeeth(move.body, move.tolerance).moved(move.face, move.distance)
                ?: DeepenedGrooves.moved(move.body, move.face, move.distance, move.tolerance) ?: made.orFail()
        }
    }

    /**
     * [move]'s face pulled out past where the faces round it meet, by any way that could not make it: gone. Not a
     * fillet's or chamfer's own face, which moved is that blend made another size.
     */
    private fun vanished(move: Move): Body? = with(move) {
        FaceVanishing.moved(body, face, distance, tolerance) { picked ->
            Rounds.roundOf(body, picked.name, tolerance.over(body)) == null && ChamferMoves.chamferOf(body, picked.name, tolerance) == null
        }
    }

    private fun movedOpen(move: Move, ready: Ready): Body = with(move) {
        // A fillet moved is the fillet whose middle lies where the move takes its middle.
        // A pipe read with no arc has no sweep to say how far its middle lies from its edges: it is moved as a face.
        Rounds.roundOf(body, face, tolerance.over(body))?.takeUnless { it.arc.sweep.isNaN() }?.let { round ->
            val radius = round.radiusMovedBy(distance)
            if (radius <= tolerance.linear) {
                return steppedSmoothRound(move, round) ?: closed(body, round, tolerance)
            }
            joinedGroove(move, round, radius)?.let { return it }
            BoreRow(body, radius, tolerance.over(body)).grown(round)?.let { return grown(move, round, radius, Outcome.Done(it)) }
            val resized = Rounds.resize(body, setOf(face), radius, tolerance)
            val chosen = if (resized is Outcome.Done || round.chain.none { it != round.face }) {
                resized
            } else {
                Rounds.resize(body, setOf(face), radius, tolerance, alone = true).takeIf { it is Outcome.Done } ?: resized
            }
            return grown(move, round, radius, chosen)
        }
        ClosingRings(body, tolerance).moved(face, distance) ?: alongWalls(move, ready)
    }

    /**
     * [move] made by stepping [round] radially where closing the round would tear smooth end transitions into faces
     * outside the round's chain and sides, and the cylinder's moved radius stays positive.
     */
    private fun steppedSmoothRound(move: Move, round: Round): Body? = with(move) {
        val fit = tolerance.over(body)
        val picked = body.faceCalled(face) ?: return null
        val surface = picked.surface as? Cylinder ?: return null
        val movedRadius = surface.radius + if (picked.forward) distance else -distance
        if (movedRadius <= fit.linear) return null
        val outside = round.chain + round.sides.first + round.sides.second
        val smoothEnd = picked.edges.any { edge ->
            body.facesOn(edge).any { other -> other !== picked && other.name !in outside && smoothAlong(edge, picked, other, fit) }
        }
        return if (smoothEnd) outcomeOf { RadialStep(body, picked, tolerance).moved(distance) }.orNull() else null
    }

    private fun joinedGroove(move: Move, round: Round, radius: Double): Body? = with(move) {
        if (radius <= round.radius || round.chain.any { it != round.face }) return null
        val picked = body.faceCalled(face) ?: return null
        outcomeOf {
            val fit = tolerance.over(body)
            when (picked.surface) {
                is Torus -> WiderRing(body, picked, fit).grown(radius)
                is Cylinder -> PairedGroove(body, fit).moved(picked, distance)
                else -> null
            }
        }.orNull()
    }

    private fun alongWalls(move: Move, ready: Ready): Body = ChamferMoves.chamferOf(move.body, move.face, move.tolerance).let { chamfer ->
        alongWalls(move.upTo(chamfer?.closesAt), ready, chamfer)
    }

    private fun alongWalls(move: Move, ready: Ready, chamfer: Chamfer?): Body = with(move) {
        // A chamfer moved is the chamfer cut again that much smaller or larger, through whatever crosses it
        // ([ChamferMoves]). Where it has left nothing of a side, it goes no further by any way.
        val recut = chamfer?.let {
            whileWanted(going)
            ChamferMoves.moved(body, it, distance, tolerance)
        }
        val ended = recut is Outcome.Done || (chamfer != null && ChamferMoves.endsBefore(chamfer, distance, tolerance.over(body)))
        (recut?.takeIf { ended } ?: remade(body, face, distance, tolerance, chamfer == null))?.let { return it.orFail() }
        val made = movedWithSupport(move)
        // Where the fillets beside the face keep it from moving with them, they come off and go back round it moved.
        val around = if (made is Outcome.Done) null else unrounded(move, ready)
        // What cutting a chamfer again could not carry on, the face moved alone may still reach; where neither goes,
        // the chamfer's refusal names what stood in its way.
        // A round that tapers to nothing between two flat faces, where it cannot be offset, slides along the line they
        // meet on ([TaperedRounds]).
        made.orNull() ?: around?.orNull() ?: (if (ready.originalOutline) withSmoothPlanes(move, made) else null) ?: betweenPlanes(move)
            ?: otherwise(move, ready, withBoth(recut ?: made, around))
    }

    private fun movedWithSupport(move: Move): Outcome<Body> = with(move) {
        val made = outcomeOf { refusingFaults(face) { movedAlone(body, face, distance, tolerance, going) } }
        if (made is Outcome.Failed && made.failure.kind == FailureKind.UNSUPPORTED_GEOMETRY) {
            RoundSupport(body, tolerance).moved(face, distance)?.let { return Outcome.Done(it) }
        }
        made
    }

    /**
     * [move] made by carrying flat faces that meet a cone or cylinder smoothly along a straight ruling by the same
     * distance: the shared normal is constant along a ruling, so moving both keeps their tangency exact.
     */
    private fun withSmoothPlanes(move: Move, made: Outcome<Body>): Body? = with(move) {
        val failure = (made as? Outcome.Failed)?.failure ?: return null
        if (failure.kind != FailureKind.UNSUPPORTED_GEOMETRY || OffsetMove.SMOOTH_DIFFERENT !in failure.message) return null
        val fit = tolerance.over(body)
        val picked = body.faceCalled(face) ?: return null
        if (picked.surface !is Cone && picked.surface !is Cylinder) return null
        val pieces = piecesOf(body, picked, fit)
        val smoothNeighbors = body.facesCalledAny(pieces).flatMap { piece ->
            piece.edges.flatMap { edge ->
                body.facesOn(edge).filter { other -> other.name !in pieces && smoothAlong(edge, piece, other, fit) }.map { edge to it }
            }
        }
        val onlyRulingPlanes = smoothNeighbors.isNotEmpty() &&
            smoothNeighbors.all { (edge, other) -> edge.curve is Line && other.surface is Plane }
        if (!onlyRulingPlanes) return null
        val carried = pieces + smoothNeighbors.mapTo(LinkedHashSet()) { it.second.name }
        val offset = OffsetMove({ if (it.name in carried) distance else 0.0 }, tolerance, flips = true, merges = true)
        val mover = SmoothNeighbours.around(body, offset, offset, emptySet(), fit)
        whileWanted(going)
        return outcomeOf { Resurfacing(body, mover, tolerance, going = going).result() }.orNull()
            ?.takeIf { BodyCheck.findingsSince(it, listOf(body), fit).isEmpty() }
    }

    private fun betweenPlanes(move: Move): Body? = with(move) {
        TaperedRounds.moved(body, face, distance, tolerance) ?: ClosingStrip(body, tolerance).moved(face, distance)
    }

    /** [move] made where its face is flat and the faces round it meet anew as they then do ([Reimprint]); null otherwise. */
    private fun reimprintedOffset(move: Move): Body? = with(move) {
        // Carried along its normal, only a flat face lies where its offset does.
        val moving = body.faceCalled(face)?.takeIf { it.surface is Plane } ?: return null
        val outward = moving.normalAt(moving.edges.first().midpoint)
        reimprinted(body, moving, outward * distance, tolerance)
    }

    /**
     * [move] made with the fillets beside its face off and put back round it moved, taken off once for every distance,
     * held to what the move can make ([heldToBody]); null where none lie beside it, or it is not held so.
     */
    private fun unrounded(move: Move, ready: Ready): Outcome<Body>? = with(move) {
        if (!ready.beside { besideRounds(body, face, tolerance) }) return null
        val bare = ready.sharp { Rounds.sharpAround(body, setOf(face), tolerance) }
        var bareMoves = false
        val made = Rounds.around(body, setOf(face), tolerance, bare, riding = true) { sharp ->
            val kept = if (sharp === bare.orNull()?.body) ready.under else ready.ridden
            outcomeOf { moved(sharp, sharp.faceNamed(face)?.name ?: face, distance, tolerance, kept, going) }
                .also { bareMoves = bareMoves || it is Outcome.Done }
        }.let { if (bareMoves && body.faceCalled(face)?.surface is Plane) it.asNotBuilt() else it }
        val moving = body.faceCalled(face) ?: return made
        val by = moving.normalAt(moving.edges.first().midpoint) * distance
        return Outcome.Done(heldToBody(made.orNull() ?: return made, body, face, by, tolerance) ?: return null)
    }

    /** [face] moved by arranging its walls afresh ([Arranged]) after the usual move was [refused] other than for what was asked; null where not made so. */
    private fun arranged(move: Move, refused: FailureException): Body? = with(move) {
        if (refused.failure.kind == FailureKind.INVALID_INPUT) return null
        if (body.faceCalled(face)?.surface.let { it !is Plane && it !is Cylinder }) return null
        whileWanted(going)
        return outcomeOf { Arranged.movedOrNull(body, face, distance, tolerance) }.orNull()
    }

    /**
     * [face] made anew where it is the ball where fillets meet ([Rounds.moveBall]) or, being no chamfer [alone], a
     * stretch of a chamfer that turns round corners, the whole chamfer cut again ([ChamferChains]); null where neither.
     */
    private fun remade(body: Body, face: FaceName, distance: Double, tolerance: Tolerance, alone: Boolean): Outcome<Body>? =
        Rounds.moveBall(body, face, distance, tolerance) ?: ChamferChains.takeIf { alone }?.moved(body, face, distance, tolerance)

    /**
     * [face] cut again by itself where it is a stretch of a chamfer whose other stretches cannot go with it
     * ([ChamferMoves.movedAlone]), or moved by the volume it sweeps, its sides laid on the walls beside it ([SweptVolumes]), or past the holes it
     * cuts into, filled for the move and bored again ([Bores]), or where it is a pin's wall pulled out past the edge of
     * what the pin stands on ([Pins]);
     * else what was [refused].
     */
    private fun otherwise(move: Move, ready: Ready, refused: Outcome<Body>): Body = with(move) {
        ChamferMoves.movedAlone(body, face, distance, tolerance)
            ?: SweptVolumes.movedOrNull(body, face, distance, tolerance)
            ?: SweptSlabs.moved(body, face, tolerance) { passingThrough(move) }
            ?: pinMoved(move, ready)
            ?: Bores.moved(body, ready.filled { Bores.filled(body, face, tolerance) }, tolerance) { filled ->
                outcomeOf { moved(filled, face, distance, tolerance, ready.within, going) }.orNull()
            }
            ?: reimprintedOffset(move)
            ?: refused.orFail()
    }

    /** [move] made where its face is a pin's wall pulled out past the edge of what it stands on ([Pins]); null going in. */
    private fun pinMoved(move: Move, ready: Ready): Body? = with(move) {
        if (distance <= 0.0) return null
        val alone = { end: Body -> outcomeOf { moved(end, face, distance, tolerance, ready.pinned, going) }.orNull() }
        Pins.moved(body, face, distance, tolerance, Pins.Ways(moverOf(body, face, 1.0, tolerance)(distance), ready::pinCut, alone))
    }

    /**
     * [move] made alone with its walls let run through what they meet, as a step on the way of a move made in steps:
     * what [SweptSlabs] lays its slab against. Null where it is not built.
     */
    private fun passingThrough(move: Move): Body? = with(move) {
        val sign = if (distance < 0.0) -1.0 else 1.0
        val passing = Passing(moverOf(body, face, sign, tolerance)(abs(distance)))
        outcomeOf { Resurfacing(body, passing, tolerance, going = going).result() }.orNull()
    }

    /** [inner] as a step on the way of a move: edges may pass through each other, which its last step may not. */
    private class Passing(inner: SurfaceMove) : SurfaceMove by inner {
        override val onItsWay: Boolean get() = true
    }

    /** A move asked for: [face] of [body] by [distance]. */
    private class Move(val body: Body, val face: FaceName, val distance: Double, val tolerance: Tolerance, val going: () -> Boolean) {
        /** This move, going no further than where the chamfer it pulls [closes]: past that its edge stays sharp (KB-30). */
        fun upTo(closes: Double?) = if (closes == null || distance <= closes) this else Move(body, face, closes, tolerance, going)
    }

    /**
     * [refused], and what stood in the way with the fillets beside the face off too, where that route was [around] and
     * said something else: either may be what keeps the face from going. Where one says the move asked for cannot be
     * and the other only that a way of making it is not built, the first alone is the reason.
     */
    private fun withBoth(refused: Outcome<Body>, around: Outcome<Body>?): Outcome<Body> {
        val first = (refused as? Outcome.Failed)?.failure
        val second = (around as? Outcome.Failed)?.failure?.takeIf { it.said != first?.said }
        // What the face asked for cannot be, as walls closing over it, is the reason, beside a way of moving it not built.
        val given = { failure: Failure? -> failure?.kind == FailureKind.INVALID_INPUT }
        return if (first == null || second == null) {
            refused
        } else if (given(second) && !given(first)) {
            Outcome.Failed(second)
        } else if (given(first) && !given(second)) {
            refused
        } else {
            Outcome.Failed(
                first.copy(
                    said = first.said + AROUND + second.said,
                    at = first.at + second.at,
                    faces = (first.faces + second.faces).distinct(),
                    trace = first.trace ?: second.trace,
                ),
            )
        }
    }

    /** What joins a move's refusal to the refusal of the same move made with the fillets beside the face taken off. */
    const val AROUND = "; and with the fillets beside it taken off first, "

    /** How a move the kernel could not work out for a fault of its own is refused. */
    const val FAULT = "the move could not be worked out, the kernel having stopped on a fault of its own"

    /** Whether a fillet of [body] lies beside [face], to come off for a move of it and go back. */
    fun besideRounds(body: Body, face: FaceName, tolerance: Tolerance): Boolean =
        Rounds.withSwept(body, tolerance.over(body)).any { face in it.sides.first || face in it.sides.second }

    private fun movedSlot(move: Move, ready: Ready): Body = with(move) {
        val sign = if (distance < 0.0) -1.0 else 1.0
        when (val direct = tryDirect(move, chain = true)) {
            is Outcome.Done -> direct.value
            is Outcome.Failed -> unrounded(move, ready)?.orNull()
                ?: if (ready.beside { besideRounds(body, face, tolerance) }) {
                    throw FailureException(direct.failure)
                } else {
                    walked(FaceWalk(body, face, sign, tolerance, going, chain = true), distance, direct.failure)
                }
        }
    }

    /**
     * [body] with [face] moved [distance] as its faces lie, fillets and all: in one move, or where that is refused,
     * through each change in how its faces meet in turn ([FaceWalk]).
     */
    private fun movedAlone(
        body: Body,
        face: FaceName,
        distance: Double,
        tolerance: Tolerance,
        going: () -> Boolean,
        chain: Boolean = false,
    ): Body = when (val direct = tryDirect(Move(body, face, distance, tolerance, going), chain)) {
        is Outcome.Done -> direct.value
        is Outcome.Failed -> walked(
            FaceWalk(body, face, if (distance < 0.0) -1.0 else 1.0, tolerance, going, chain),
            distance,
            direct.failure,
        )
    }

    private fun tryDirect(move: Move, chain: Boolean): Outcome<Body> = with(move) {
        whileWanted(going)
        val sign = if (distance < 0.0) -1.0 else 1.0
        val span = abs(distance)
        val surfaceMove = moverOf(body, face, sign, tolerance, chain)(span)
        val kept = body.walkAmong.of(FaceWalk.Walked(face, sign, tolerance, chain)) { FaceWalk.Kept() }
        when (val opened = outcomeOf { Resurfacing(body, surfaceMove, tolerance, going = going) }) {
            is Outcome.Failed -> {
                kept.asked(span to FaceWalk.Ask.SETTLES) { false }
                val foldedSpline = opened.failure.message == OffsetMove.FOLDS &&
                    body.faceCalled(face)?.surface.let { it is BSplineSurface || it is OffsetSurface }
                if (foldedSpline) throw FailureException(opened.failure)
                Outcome.Failed(opened.failure)
            }
            is Outcome.Done -> finishDirect(opened.value, kept, span, distance)
        }
    }

    private fun finishDirect(resurfacing: Resurfacing, kept: FaceWalk.Kept, span: Double, distance: Double): Outcome<Body> =
        when (val built = outcomeOf { resurfacing.result() }) {
            is Outcome.Done -> built
            is Outcome.Failed -> {
                val settles = outcomeOf { resurfacing.settles() }.orNull() ?: false
                kept.asked(span to FaceWalk.Ask.SETTLES) { settles }
                if (settles) {
                    if (built.failure.message == FACE_CLOSES) closes(built.failure, span, distance)
                    throw FailureException(built.failure)
                }
                built
            }
        }

    /**
     * How a move of [face] of [body] along its outward normal, out for a [sign] of 1 and in for -1, gives each face its
     * surface, for each distance: the faces it carries are found once, at the first move asked for.
     */
    fun moverOf(body: Body, face: FaceName, sign: Double, tolerance: Tolerance, chain: Boolean = false): (Double) -> SurfaceMove {
        val moved = body.faceCalled(face)
            ?: fail(FailureKind.INVALID_INPUT, "the face $face to move is not a face of the body")
        val way = (moved.surface as? Plane)?.let { moved.normalAt(moved.edges.first().midpoint) * sign }
        val carried by lazy { way?.let { carriedWith(body, moved, it, tolerance.over(body)) } }
        val whole by lazy { carried?.whole?.map(Face::name)?.toSet().orEmpty() }
        val anew by lazy { carried?.anew.orEmpty() }
        val pieces by lazy {
            when {
                way != null -> setOf(face)
                chain -> slotOf(body, moved, tolerance.over(body))
                else -> piecesOf(body, moved, tolerance.over(body))
            }
        }
        val rolled by lazy { if (way == null) roundsBeside(body, pieces, tolerance.over(body)) else emptyList() }
        val foldCache = OffsetMove.FoldCache()
        return { by ->
            if (way != null && by != 0.0 && whole.size + anew.size > 1) {
                ShiftMove(whole, way * by, tolerance.over(body), body.bounds.size.length, anew = anew)
            } else {
                val offset = OffsetMove(
                    { if (it.name in pieces) sign * by else 0.0 },
                    tolerance,
                    flips = true,
                    merges = true,
                    foldCache = foldCache,
                )
                val inner = if (by != 0.0 && rolled.isNotEmpty()) OffsetAnew(offset, rolled, tolerance.over(body)) else offset
                // The faces that run smoothly into the pieces are carried along with them where they meet.
                if (by == 0.0) inner else SmoothNeighbours.around(body, inner, offset, rolled.map { it.face }.toSet(), tolerance.over(body))
            }
        }
    }

    /**
     * The fillets of [body] that run from [pieces] of a curved face into faces that stay, each to be rolled again at its
     * radius between the two once the pieces are offset: a boss's foot ring, not a fillet between two of the pieces.
     * None where one of them runs smoothly on into a face that stays besides those two, as a drafted corner's rim
     * fillet into the rim's along the sides: rolled again, it would part from it.
     */
    private fun roundsBeside(body: Body, pieces: Set<FaceName>, tolerance: Tolerance): List<RoundAnew> {
        val named = body.faces.associateBy { it.name }
        val rounds = Rounds.of(body, tolerance).filter { round ->
            round.face !in pieces && listOf(round.sides.first, round.sides.second).count { side -> side.any { it in pieces } } == 1
        }
        val rolled = rounds.map { it.face }.toSet()
        val facesOf = facesOfEdges(body)
        val parts = rounds.any { round ->
            val face = named.getValue(round.face)
            face.edges.any { edge ->
                facesOf.getValue(edge).any { other ->
                    other !== face && other.name !in rolled && other.name !in pieces && other.name !in round.sides.first &&
                        other.name !in round.sides.second && smoothAlong(edge, face, other, tolerance)
                }
            }
        }
        if (parts) return emptyList()
        return rounds.map { round ->
            val sides = round.sides.first.map(named::getValue) to round.sides.second.map(named::getValue)
            RoundAnew.of(named.getValue(round.face), sides, tolerance)
        }
    }

    /**
     * Curved [face] and every face of [body] that is a piece of it: on its surface, facing its way, and reached from it
     * across the edges such pieces share. A file writes a hole's wall or a shaft's side as two halves that meet along
     * two straight seams; moved alone, one half would stand apart from the other where they ran on as one, so they
     * move as the one face they are. A tube's straights and bends are pieces of it too, met across its sections ([tube]).
     * Pieces that meet only at a corner are one face as well, as a nut's chamfer where its circle touches each flat:
     * moved alone, one would lie parallel to the next and meet it nowhere.
     */
    fun piecesOf(body: Body, face: Face, tolerance: Tolerance, atCorner: Map<Vertex, List<Face>> = body.facesAt): Set<FaceName> {
        val facesOf = facesOfEdges(body)
        val cornersOf = { of: Face -> of.edges.flatMap { listOf(it.startVertex, it.endVertex) }.distinct() }
        val joined = { piece: Face ->
            val across = piece.edges.flatMap { edge ->
                facesOf.getValue(edge).filter { other ->
                    other !== piece && (coincident(piece, other, tolerance) || tube(edge, piece, other, tolerance)) &&
                        (piece.normalAtMiddleOf(edge) dot other.normalAtMiddleOf(edge)) > 0.0
                }
            }
            across + cornersOf(piece).flatMap { corner ->
                atCorner.getValue(corner).filter { other ->
                    other !== piece && coincident(piece, other, tolerance) &&
                        (piece.normalAt(corner.position) dot other.normalAt(corner.position)) > 0.0
                }
            }
        }
        return reachable(face, joined).mapTo(LinkedHashSet()) { it.name }
    }

    /**
     * Whether [face] of [body] is the round bottom of a slot ([slotWalls]). Moved alone it no longer touches its walls,
     * and the corners round it meet nowhere; made another size as a fillet it cannot be, filling the whole way between
     * them (a NIST part's slot, report 405). It moves with them, the slot wider or narrower all round ([slotOf]).
     */
    fun slotRound(body: Body, face: FaceName, tolerance: Tolerance): Boolean =
        body.faceCalled(face)?.let { slotWalls(it, facesOfEdges(body), tolerance) } != null

    /**
     * The two flat walls of [round], where it is the round bottom or end of a slot, or a full round over a rib: a
     * cylinder or a cone whose faces beside it along its length are two flat walls that it runs into smoothly, facing
     * each other across its axis. A straight slot's walls are parallel; a drafted slot's lean apart as its round end,
     * half a cone, widens; a rib's drafted sides under a cylinder lean in, as a full round's ([Wedges.fullBetween]).
     * Null where [round] is no such face.
     */
    private fun slotWalls(round: Face, facesOf: Map<Edge, List<Face>>, tolerance: Tolerance): List<Face>? {
        val axis = when (val surface = round.surface) {
            is Cylinder -> surface.frame.z
            is Cone -> surface.frame.z
            else -> return null
        }
        val walls = round.edges.flatMap { edge ->
            facesOf.getValue(edge).filter { it !== round && it.surface is Plane && smoothAlong(edge, round, it, tolerance) }
        }.distinct()
        // Each wall's outward normal square to the axis, where it touches the round: the way across the axis it lies.
        val across = walls.map { wall ->
            val at = round.edges.first { it in wall.edges }.midpoint
            wall.normalAt(at).let { it - axis * (it dot axis) }.normalized()
        }
        // Parallel, or leaning in as a drafted rib's sides do under a round end that is a cylinder: a full round still.
        return walls.takeIf {
            across.size == 2 &&
                across.let { (a, b) -> (a cross b).length <= tolerance.angular || (round.surface is Cylinder && Wedges.fullBetween(a, b)) }
        }
    }

    /**
     * The slot whose round bottom or end [face] is: its walls, the pieces of each and of the round, and on along the
     * walls each other round of the slot between them, as a slot's two round ends. The fillets round the slot's rim
     * and along its floor are no part of it: they run on into faces that stay, and are rolled again ([roundsBeside]).
     */
    private fun slotOf(body: Body, face: Face, tolerance: Tolerance): Set<FaceName> {
        val facesOf = facesOfEdges(body)
        val joined = { piece: Face ->
            val walls = slotWalls(piece, facesOf, tolerance)
            walls ?: piece.edges.flatMap { edge ->
                facesOf.getValue(edge).filter { other ->
                    other !== piece && smoothAlong(edge, piece, other, tolerance) &&
                        (coincident(piece, other, tolerance) || slotWalls(other, facesOf, tolerance)?.contains(piece) == true)
                }
            }
        }
        val slot = generateSequence(setOf(face) to setOf(face)) { (known, fresh) ->
            (fresh.flatMap(joined).toSet() - known).takeIf { it.isNotEmpty() }?.let { (known + it) to it }
        }.last().first
        return slot.mapTo(LinkedHashSet()) { it.name } + piecesOf(body, face, tolerance)
    }

    /**
     * Whether [a] and [b] are pieces of one tube that run on into each other across [edge], one of its sections: a
     * circle of the tube's radius round where a straight's axis or a bend's middle circle passes, square to it. A wire
     * bent to shape is a tube of straights and bends, cylinders and tori; made thicker or thinner, it is so all along.
     */
    fun tube(edge: Edge, a: Face, b: Face, tolerance: Tolerance): Boolean {
        val section = edge.curve as? Circle ?: return false
        return sectionOf(a.surface, section, tolerance) && sectionOf(b.surface, section, tolerance) && smoothAlong(edge, a, b, tolerance)
    }

    /** Whether [circle] is a section of [surface], a cylinder or a torus: its radius, its centre on the tube's middle, square to it. */
    private fun sectionOf(surface: Surface, circle: Circle, tolerance: Tolerance): Boolean = when (surface) {
        is Cylinder -> {
            val out = (circle.frame.origin - surface.frame.origin).let { it - surface.frame.z * (it dot surface.frame.z) }
            abs(circle.radius - surface.radius) <= tolerance.linear && out.length <= tolerance.linear &&
                (circle.frame.z cross surface.frame.z).length <= tolerance.angular
        }
        is Torus -> {
            val from = circle.frame.origin - surface.frame.origin
            val along = from dot surface.frame.z
            val out = from - surface.frame.z * along
            // A circle about the torus's own axis, as a hole's rim the torus rounds, is no section of it.
            abs(circle.radius - surface.minor) <= tolerance.linear && abs(along) <= tolerance.linear &&
                abs(out.length - surface.major) <= tolerance.linear && out.length > tolerance.linear &&
                (circle.frame.z cross (surface.frame.z cross out).normalized()).length <= tolerance.angular
        }
        else -> false
    }

    /**
     * The body [walk] makes of its face moved [distance] where one move cannot make every change in how the faces meet
     * on the way, or what stopped it: what stopped the walk, or else what refused the [direct] move, where no part of
     * the way is gone so (the changes can all be made in one move, the face does not go the least way, or the first
     * change and the next lie together). A face that closes up on the way goes no further than where it closes.
     */
    private fun walked(walk: FaceWalk, distance: Double, direct: Failure): Body {
        val stand = walk.towards(abs(distance))
        if (stand.stopped == null && stand.arrives && stand.done > 0.0) return walk.moved(stand)
        val stopped = stand.stopped ?: direct
        if (stopped.message == FACE_CLOSES) closes(stopped, stand.done + stand.onward, distance)
        throw FailureException(stopped)
    }

    /** A face moved [distance] past where it closes up between the faces beside it refused: how far it goes, [reach]. */
    private fun closes(stopped: Failure, reach: Double, distance: Double): Nothing {
        val way = if (distance > 0.0) "pulled out" else "pushed in"
        fail(
            FailureKind.INVALID_INPUT,
            Message.say("$FACE_CLOSES once $way {}, and goes no further", Message.Size.Length(reach)),
            stopped.at,
            stopped.faces,
            fix = Message.say("move it {} at most", Message.Size.Length(reach)),
        )
    }

    /**
     * How far [face] moves along its outward normal to pass through each point its [body] turns at: its vertices and,
     * for a flat face, where its edges turn back along the normal, as a hole's rim does where the face comes to touch it.
     */
    fun passingsOf(body: Body, face: Face): List<Double> {
        val turns = (face.surface as? Plane)?.frame?.z?.let { normal ->
            body.edges.flatMap { edge -> edge.extremes(normal).map(edge.curve::point) }
        }.orEmpty()
        val sense = if (face.forward) 1.0 else -1.0
        return (body.vertices.map { it.position } + turns).map { sense * face.surface.signedDistance(it) }
    }
}

internal fun Round.lostSupport(present: (FaceName) -> Boolean): Failure? {
    val (first, second) = sides
    if (first.any(present) && second.any(present)) return null
    return Failure(
        FailureKind.INVALID_RESULT,
        "the fillet's ball does not fit between ${first.first()} and ${second.first()} all along the edge",
        faces = (first + second).toList(),
    )
}

/** A move asks for no radius, so a fillet that does not go back at its own radius is no fault of what was asked. */
private fun Outcome<Body>.asNotBuilt(): Outcome<Body> = if (this is Outcome.Failed && failure.kind == FailureKind.INVALID_INPUT) {
    Outcome.Failed(failure.copy(kind = FailureKind.UNSUPPORTED_GEOMETRY))
} else {
    this
}

/**
 * How many ways through [body] there are, as through a ring or a cup holed: its shells less half the Euler count
 * of its vertices, edges and faces, each face counted once for itself and less once for each loop past its first.
 */
private fun throughs(body: Body): Int {
    val euler = body.vertices.size - body.edges.size + body.faces.sumOf { 2 - it.loops.size }
    return body.shells.size - euler / 2
}

private fun plainCylinder(body: Body, name: FaceName, tolerance: Tolerance): Boolean {
    val face = body.faceCalled(name) ?: return false
    val axis = (face.surface as? Cylinder)?.frame ?: return false
    val put = face.edges.all { edge ->
        body.facesOn(edge).all { wall ->
            val plane = wall.surface as? Plane
            val across = plane != null && (plane.frame.z cross axis.z).length <= tolerance.angular
            val through = plane != null && abs(plane.frame.z dot axis.z) <= tolerance.angular &&
                abs(plane.signedDistance(axis.origin)) <= tolerance.linear
            wall === face || across || through || smoothAlong(edge, face, wall, tolerance)
        }
    }
    return put && Rounds.roundOf(body, name, tolerance) == null
}
