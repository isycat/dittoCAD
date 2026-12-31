package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.boolean.withHalvesJoined
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.check.area
import dittocad.kernel.check.closedUp
import dittocad.kernel.diagnostics.DroppedException
import dittocad.kernel.diagnostics.Failure
import dittocad.kernel.diagnostics.FailureException
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.KERNEL_STOPPED
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.diagnostics.refusingFaults
import dittocad.kernel.diagnostics.unlessDropped
import dittocad.kernel.diagnostics.wanting
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.foldsOffset
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.anyFaceWhere
import dittocad.kernel.topology.editedOn
import dittocad.kernel.topology.facesCalledAll
import dittocad.kernel.topology.facesCalledAny
import dittocad.kernel.topology.facesSince
import dittocad.kernel.topology.interiorPoints
import dittocad.kernel.topology.over
import dittocad.kernel.topology.withFaces
import kotlin.math.PI
import kotlin.math.abs

/** Bodies made from others by moving their faces: offsets, shells and drafts. */
object Shells {
    /** How far a shell moves the face [name]: not at all where it [stays], out through an [opening], in elsewhere. */
    private fun moved(name: FaceName, stays: Set<FaceName>, opening: Set<FaceName>, thickness: Double): Double = when (name) {
        in stays -> 0.0
        in opening -> thickness
        else -> -thickness
    }

    /**
     * [body] with every face moved [distance] along its outward normal, out for a positive distance and in for a
     * negative one, its faces keeping their names. A curved face whose radius the distance takes to nothing closes up:
     * a fillet into the sharp edge it rounded, a hole filled, a pin gone. An offset that would close a flat face up or
     * turn the body inside out is not built yet.
     */
    fun offset(body: Body, distance: Double, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<Body> =
        outcomeOf {
            if (!distance.isFinite()) fail(FailureKind.INVALID_INPUT, "an offset needs a finite distance")
            if (distance == 0.0) body else Resurfacing(body, OffsetMove({ distance }, tolerance, closing = true), tolerance).result()
        }

    /**
     * [body] with its faces named [faces] drafted by [angle] radians for pulling from a mould along [neutral]'s normal:
     * each turned about where it crosses the neutral plane, [neutral]'s xy plane, so the body narrows along the pull, a
     * hole widening. Flat faces and cylinders about the pull draft; the faces round them meet them anew. A round about
     * the pull that every face it runs smoothly into along its straight edges is drafted, as a rounded upright between
     * two drafted sides, is carried with them, drafted alike, so it meets them smoothly still ([roundsCarried]). An angle
     * of 0 leaves the body as it is. A fillet's own face a draft does not take is refused as that ([sayingFillets]), and a
     * draft that comes out a wrong shape is refused ([DraftShapes]). A round wall a file writes in halves is drafted whole.
     */
    fun draft(body: Body, faces: Set<FaceName>, angle: Double, neutral: Frame, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<Body> {
        val whole = if (angle == 0.0) body else body.withHalvesJoined(body.facesCalledAll(faces), tolerance)
        // A half that is now part of a whole wall goes by the wall's name.
        val names = faces.flatMapTo(LinkedHashSet()) { name ->
            if (whole.facesCalled(name).isEmpty()) whole.facesAnswering(name).map(Face::name).ifEmpty { listOf(name) } else listOf(name)
        }
        val retry = { failure: Failure -> failure.canRefitDraft(whole, neutral, tolerance) }
        return whole.editedOn(whole.facesCalledAll(names), tolerance, retry) {
            drafted(it.body, names, angle, neutral, it.tolerance).closedUp(it.body)
        }
    }

    private fun drafted(body: Body, faces: Set<FaceName>, angle: Double, neutral: Frame, tolerance: Tolerance): Outcome<Body> = outcomeOf {
        checkDraftInputs(body, faces, angle)
        if (angle == 0.0) return@outcomeOf body
        val shapes = DraftShapes(body, faces, angle, neutral, tolerance)
        fastSingleFaceDraft(body, faces, angle, neutral, tolerance)?.let { return@outcomeOf shapes.checked(it) }
        val made = sayingFillets(body, faces, tolerance) { resurfaceOrFallbackDraft(body, faces, angle, neutral, tolerance, shapes) }
        shapes.checkedOr(made) { faces.singleOrNull()?.let { DraftBoolean.carriedThrough(body, it, angle, neutral, tolerance) } }
    }

    private fun checkDraftInputs(body: Body, faces: Set<FaceName>, angle: Double) {
        if (!angle.isFinite() || angle < 0.0 || angle >= PI / 2) {
            fail(FailureKind.INVALID_INPUT, "a draft's angle lies between nothing and a right angle", remedy = "give it a few degrees")
        }
        val missing = faces.filter { body.facesCalled(it).isEmpty() }
        if (missing.isNotEmpty()) {
            fail(FailureKind.INVALID_INPUT, "the faces ${missing.joinToString()} to draft are not faces of the body")
        }
    }

    private fun fastSingleFaceDraft(body: Body, faces: Set<FaceName>, angle: Double, neutral: Frame, tolerance: Tolerance): Body? {
        val selected = faces.singleOrNull()?.let { body.facesCalled(it).singleOrNull() } ?: return null
        return DraftOutlet(body, tolerance).drafted(selected, angle, neutral)
            ?: DraftValley(body, tolerance).drafted(selected, angle, neutral)
            ?: DraftCrest(body, tolerance).drafted(selected, angle, neutral)
            ?: DraftSector(body, tolerance).drafted(selected, angle, neutral)
            ?: body.draftedBetweenDiscs(selected, angle, neutral, tolerance)
    }

    private fun resurfaceOrFallbackDraft(
        body: Body,
        faces: Set<FaceName>,
        angle: Double,
        neutral: Frame,
        tolerance: Tolerance,
        shapes: DraftShapes? = null,
    ): Body {
        val drafted = faces + body.roundsCarried(faces, neutral.z, tolerance)
        val direct = stretchedDraft(body, faces, drafted, DraftMove(drafted, angle, neutral, tolerance), tolerance)
        direct.getOrNull()?.let { stretched ->
            val fit = tolerance.over(body)
            val made = faces.singleOrNull()?.let { DraftBoolean.ranOn(body, it, stretched, DraftMove(setOf(it), angle, neutral, fit), fit) }
                ?: stretched
            val steps = DraftSteps(body, tolerance)
            val alone = faces.singleOrNull()
                ?.takeIf { drafted.size == 1 && steps.wanted(it) && !steps.stands(made, it) }
                ?: return made
            return steps.followed(made) { withFilletsLaidBack(body, faces, angle, neutral, tolerance) }
                ?: steps.instead(made, alone, angle, neutral)
                ?: made
        }
        val error = checkNotNull(direct.exceptionOrNull())
        rethrowUnliftableDraft(error)
        return withFilletsLaidBack(body, faces, angle, neutral, tolerance)
            ?: faces.singleOrNull()?.let { fallbackSingleDraft(body, it, angle, neutral, tolerance, shapes) }
            ?: throw error
    }

    private fun fallbackSingleDraft(
        body: Body,
        face: FaceName,
        angle: Double,
        neutral: Frame,
        tolerance: Tolerance,
        shapes: DraftShapes? = null,
    ): Body? = withRoundsBeside(body, face, angle, neutral, tolerance)
        ?: DraftBoolean.draftedOrNull(body, face, angle, neutral, tolerance, shapes = shapes)
        ?: DraftBoolean.hollow(body, face, angle, neutral, tolerance)
        ?: if (shapes?.wallRejected == true) {
            DraftBoolean.carriedThrough(body, face, angle, neutral, tolerance)?.let(shapes::checked) ?: shapes.refuseWall()
        } else {
            null
        }

    /**
     * [body] with its [face] drafted together with each round about the pull it runs smoothly into ([roundsBeside]), so the
     * step the draft leaves stands past the round, not between the two; null where there is no such round, or where one
     * cannot be drafted so without cutting the body apart.
     */
    private fun withRoundsBeside(body: Body, face: FaceName, angle: Double, neutral: Frame, tolerance: Tolerance): Body? {
        val rounds = body.roundsBeside(face, neutral.z, tolerance).ifEmpty { return null }
        val squared = DraftBoolean.draftedOrNull(body, face, angle, neutral, tolerance, rounds)
        return rounds.fold(squared) { left, round ->
            left?.let { DraftBoolean.draftedOrNull(it, round, angle, neutral, tolerance) }
                ?.takeIf { it.shelledHeld.value.count <= body.shelledHeld.value.count && it.meet(face, round) }
        }
    }

    private fun Body.meet(face: FaceName, round: FaceName): Boolean =
        facesAnswering(face).any { one -> one.edges.any { edge -> facesOn(edge).any { round in it.origins || it.name == round } } }

    /**
     * [body] with its faces moved as [plain] drafts [faces] and the rounds carried with them, [drafted] in all, each face
     * beside them stretched to meet them, or why not. Where that fails, a wall the file writes as a B-spline, beside a
     * drafted face, runs on as the wall it stands for ([WallsRunOn]), or else round from its own border; what is said of a draft neither makes is the first.
     */
    private fun stretchedDraft(
        body: Body,
        faces: Set<FaceName>,
        drafted: Set<FaceName>,
        plain: DraftMove,
        tolerance: Tolerance,
    ): Result<Body> {
        val stretched = { move: SurfaceMove ->
            runCatching {
                Resurfacing(body, move, tolerance).result().also { made ->
                    if (faces.any { made.bowsBack(body, it, tolerance) }) {
                        val said = "where two faces' offsets meet near an edge was not found"
                        fail(FailureKind.UNSUPPORTED_GEOMETRY, said, faces = faces.toList())
                    }
                }
            }.onFailure(::rethrowIfFatal)
        }
        val first = stretched(plain)
        if (first.isSuccess || (first.exceptionOrNull() as? FailureException)?.failure?.isMissingNeutralPivot() == true) return first
        return WallsRunOn.of(body, drafted, plain)?.let(stretched)?.takeIf { it.isSuccess }
            ?: WallsRunOn.round(body, drafted, plain, tolerance)?.let(stretched)?.takeIf { it.isSuccess }
            ?: first
    }

    /** The draft of [body] with the fillets beside [faces] taken off for it and laid back, following them; null where none is. */
    private fun withFilletsLaidBack(body: Body, faces: Set<FaceName>, angle: Double, neutral: Frame, tolerance: Tolerance): Body? =
        filletsLaidBack(body, faces, tolerance) { sharp ->
            val bare = faces + sharp.roundsCarried(faces, neutral.z, tolerance)
            val sharpRes = runCatching { Resurfacing(sharp, DraftMove(bare, angle, neutral, tolerance), tolerance).result() }
            val inner = sharpRes.exceptionOrNull() ?: return@filletsLaidBack sharpRes.getOrThrow()
            rethrowIfFatal(inner)
            faces.singleOrNull()?.let { DraftBoolean.draftedOrNull(sharp, it, angle, neutral, tolerance) } ?: throw inner
        }

    private fun rethrowUnliftableDraft(error: Throwable) {
        rethrowIfFatal(error)
        if (error is FailureException && error.failure.isMissingNeutralPivot()) throw error
    }

    private fun rethrowIfFatal(error: Throwable) {
        if (error is DroppedException || error !is RuntimeException) throw error
    }

    /**
     * [body] with its flat face [face] turned by [angle] radians, right-handed about [hinge], one of its straight edges
     * or any line not square to it. Its neighbours meet its new plane. A recessed floor turning through the
     * opposite wall opens that wall where the floor passes it.
     */
    fun turnFace(body: Body, face: FaceName, hinge: Line, angle: Double, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<Body> =
        body.editedOn(body.facesCalled(face), tolerance, { it.kind != FailureKind.INVALID_INPUT }) { near ->
            outcomeOf {
                if (body.facesCalled(face).isEmpty()) fail(FailureKind.INVALID_INPUT, "the face $face to turn is not a face of the body")
                if (angle == 0.0) return@outcomeOf near.body
                if (!angle.isFinite() || abs(angle) >= PI / 2) {
                    fail(FailureKind.INVALID_INPUT, "a face turns by less than a right angle", remedy = "turn it by fewer degrees")
                }
                val direct = outcomeOf { Resurfacing(near.body, TurnMove(face, hinge, angle, near.tolerance), near.tolerance).result() }
                direct.orNull() ?: near.body.facesCalled(face).singleOrNull()?.let { floor ->
                    outcomeOf { TurnedFloor(near.body, floor, near.tolerance).through(hinge, angle) }.orNull()
                } ?: direct.orFail()
            }.closedUp(near.body)
        }

    /**
     * [body] with its face [face] carried by [by], its surface moved whole and unturned, as a hole moved across a plate:
     * the faces round it stretch or shrink to meet it, no face is added and none is cut, and every face keeps its name.
     * The faces that run smoothly into it go with it, whole or made anew, as [moveFace] takes them ([carriedWith]).
     * A round hole sent where its faces would meet the body's differently, out of a side of it or into another hole,
     * is filled and bored again there ([Bores.shifted]): its faces keep their names, and those it comes to are cut.
     */
    fun shiftFace(body: Body, face: FaceName, by: Vec3, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<Body> =
        body.shiftedAmong.of(Triple(face, by, tolerance)) { checkNotNull(shiftFaceWhile(body, face, by, tolerance) { true }) }

    /**
     * [body] with its face [face] moved [distance] along its outward normal, out for a positive distance and in for a
     * negative one: the faces round it stretch or shrink to meet it where it now lies, no face is added and none is
     * cut, and every face keeps its name. A flat face takes with it the faces that run smoothly into it, as the rounds
     * of the holes in it, each as it is, and the faces those run into stretch ([carriedWith]). Where the move brings an
     * edge of a face round it to nothing, the faces round that edge meet as they then do ([EdgeFlips], [EdgeMerges]),
     * one such change after another ([FaceWalk]): the face goes on until it or a face round it closes up, or it runs
     * into another, as [moveRange] measures.
     */
    fun moveFace(body: Body, face: FaceName, distance: Double, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<Body> =
        body.editedOn(body.facesCalled(face), tolerance) { near ->
            outcomeOf { PastBore.extended(near.body, face, distance, near.tolerance) { true } }
        }

    /**
     * [moveFace] for as long as [going] says the body is still wanted, asked before each move begun and through each
     * search for where two faces meet: null where it was dropped, as a move of a face no longer picked.
     */
    fun moveFaceWhile(
        body: Body,
        face: FaceName,
        distance: Double,
        tolerance: Tolerance = Tolerance.DEFAULT,
        going: () -> Boolean,
    ): Outcome<Body>? = unlessDropped {
        wanting(going) {
            body.editedOn(body.facesCalled(face), tolerance) { near ->
                outcomeOf { PastBore.extended(near.body, face, distance, near.tolerance, going = going) }
            }
        }
    }

    /**
     * How far [face] of [body] moves along its outward normal, in and out, as [moveFace] moves it: the stretch round
     * nothing over which every move keeps its walls, a move counting only where the moved body passes its checks, which
     * [moveFace] already asks ([MoveRange]). A way the face goes without end has no end: the body's size is no limit
     * (report 311).
     */
    fun moveRange(body: Body, face: FaceName, tolerance: Tolerance = Tolerance.DEFAULT): ClosedFloatingPointRange<Double> =
        MoveRange(body, face, tolerance) { true }.found()

    /**
     * [moveRange] for as long as [going] says the range is still wanted, asked before each move begun and through each
     * search for where two faces meet: null where it was dropped, as the range of a face no longer picked.
     */
    fun moveRangeWhile(
        body: Body,
        face: FaceName,
        tolerance: Tolerance = Tolerance.DEFAULT,
        going: () -> Boolean,
    ): ClosedFloatingPointRange<Double>? = unlessDropped { wanting(going) { MoveRange(body, face, tolerance, going).found() } }

    /**
     * How far [face] of [body] goes each way before the faces round it can no longer be made to meet, found from
     * corners placed alone with no body checked: what a handle can show at once. [moveRange] ends no further unless a
     * fillet comes off for the move, and sooner where the face runs into its body first. Null where it was dropped.
     */
    fun moveHorizon(
        body: Body,
        face: FaceName,
        tolerance: Tolerance = Tolerance.DEFAULT,
        going: () -> Boolean = { true },
    ): ClosedFloatingPointRange<Double>? = unlessDropped { wanting(going) { MoveRange(body, face, tolerance, going).horizons() } }

    /** What the walls of a shell's opening through a flat face are named after, beside the face. */
    private const val OPENING = "opening"

    /** What the blocks that keep a wall under a leaning face are named after, beside that face. */
    private const val KEPT = "kept"

    private fun checkOpening(body: Body, thickness: Double, open: Set<FaceName>, tolerance: Tolerance) {
        if (!thickness.isFinite() || thickness <= tolerance.linear) {
            fail(FailureKind.INVALID_INPUT, "a shell's walls need a thickness", remedy = "give the walls a thickness")
        }
        val missing = open.filter { body.faceCalled(it) == null }
        if (missing.isNotEmpty()) {
            fail(FailureKind.INVALID_INPUT, "the faces ${missing.joinToString()} to open are not faces of the body")
        }
    }

    private fun hollowSection(body: Body, open: Set<FaceName>, thickness: Double, name: String, tolerance: Tolerance): Body? {
        val face = open.singleOrNull() ?: return null
        val turned = TurnedOpening(body, thickness, tolerance).opened(face, name) {
            usualShell(body, thickness, emptySet(), name, tolerance).orNull()
        }
        return turned ?: DrilledPlate(body, thickness, tolerance).hollow(open, name)
            ?: DrillWalls(body, thickness, tolerance).hollow(open, name)
            ?: GrooveRing(body, thickness, tolerance).hollow(open, name)
            ?: FluteWalls(body, tolerance).hollow(face, thickness, name)
            ?: hollowUnderTeeth(body, face, thickness, name, tolerance)
            ?: hollowUnderRidges(body, face, thickness, name, tolerance)
            ?: hollowUnderGrooves(body, face, thickness, name, tolerance)
            ?: hollowUnderFlange(body, face, thickness, name, tolerance)
            ?: ToothRooms(body, thickness, name, tolerance).opened(face) { usualShell(it, thickness, open, name, tolerance).orNull() }
    }

    private fun <T> made(outcome: Outcome<T>): T = when (outcome) {
        is Outcome.Done -> outcome.value
        is Outcome.Failed -> throw FailureException(outcome.failure)
    }

    /**
     * [body] hollowed to walls [thickness] thick: what lies within [thickness] of its outside kept, the rest cut away,
     * and the faces named [open] taken off so the hollow opens there. The hollow's faces are named after [name] and the
     * faces they lie behind. A fillet no larger than the walls are thick closes up in the hollow, whose faces meet
     * there in a sharp edge. Walls that fill the whole body leave no room for a hollow, and the body as it is
     * ([FaceSlabs.fill]). Walls grown outward round the body are [OutwardShells]'.
     */
    fun shell(body: Body, thickness: Double, open: Set<FaceName>, name: String, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<Body> {
        val valid = outcomeOf { checkOpening(body, thickness, open, tolerance) }
        if (valid is Outcome.Failed) return valid
        val freed = StudOpening(body, thickness, tolerance).opened(open, name)
        return checkedShell(body, freed?.let { Outcome.Done(it) } ?: shellResult(body, thickness, open, name, tolerance))
    }

    private fun shellResult(body: Body, thickness: Double, open: Set<FaceName>, name: String, tolerance: Tolerance): Outcome<Body> {
        val picked = open.singleOrNull()?.let { body.facesCalled(it).singleOrNull() }
        val covered = picked?.takeIf { CoveredRound(thickness, tolerance, body::facesOn).covers(it) }
        return covered?.let { coveredShell(body, thickness, it, name, tolerance) } ?: walledShell(body, thickness, open, name, tolerance)
    }

    // Walls that fill the whole body leave it as it is, whether proved before the cuts or after they fail.
    private fun walledShell(body: Body, thickness: Double, open: Set<FaceName>, name: String, tolerance: Tolerance): Outcome<Body> {
        val picked = open.singleOrNull()?.let { body.facesCalled(it).singleOrNull() }
        val filled by lazy(LazyThreadSafetyMode.NONE) { filledByWalls(body, thickness, open, tolerance) }
        if (picked != null && checkCoverFirst(body, picked, thickness) && filled) return Outcome.Done(body)
        val tryDeMorganFirst = shouldTryDeMorganFirst(body, thickness)
        val fast = if (tryDeMorganFirst) fastDeMorganShell(body, thickness, open, name, tolerance) else null
        val made = fast?.let { Outcome.Done(it) } ?: standardShell(body, thickness, open, name, tolerance, !tryDeMorganFirst)
        return if (made is Outcome.Failed && filled) Outcome.Done(body) else made
    }

    // On a spline the cover proof needs no slab cuts, even where it cannot decide.
    private fun checkCoverFirst(body: Body, picked: Face, thickness: Double): Boolean =
        picked.surface is BSplineSurface && picked.extent.size.length <= thickness && body.shelledHeld.value.count > 1

    private fun coveredShell(body: Body, thickness: Double, picked: Face, name: String, tolerance: Tolerance): Outcome<Body> = outcomeOf {
        val closed by lazy(LazyThreadSafetyMode.NONE) { shell(body, thickness, emptySet(), name, tolerance) }
        val sector = CoveredSector(body, tolerance).cut(picked, thickness, name)
        val bore = BoreRecess(thickness, tolerance.over(body), body::facesOn)
        sector ?: bore.cut(picked, name) { closed.orNull() }
            ?: made(closed).takeIf {
                if (it === body) {
                    filledByWalls(body, thickness, setOf(picked.name), tolerance)
                } else {
                    it.faces.size > body.faces.size && it.faceCalled(picked.name) != null
                }
            }
            ?: fail(
                FailureKind.INVALID_INPUT,
                "the walls on both sides of ${picked.name} cover the opening",
                faces = listOf(picked.name),
                remedy = "use thinner walls or open an adjoining face",
            )
    }

    private fun filledByWalls(body: Body, thickness: Double, open: Set<FaceName>, tolerance: Tolerance): Boolean = outcomeOf {
        refusingFaults(emptyList(), KERNEL_STOPPED) { FaceSlabs(thickness, tolerance.over(body)).fill(body, open) }
    }.orNull() == true

    private fun fastDeMorganShell(body: Body, thickness: Double, open: Set<FaceName>, name: String, tolerance: Tolerance): Body? =
        outcomeOf { hollowSection(body, open, thickness, name, tolerance) }.orNull()
            ?: outcomeOf { RoundOpening(body, thickness, tolerance).opened(open, name) }.orNull()
            ?: DeMorganShell.collapsedRoundHollow(body, thickness, open, name, tolerance)
            ?: DeMorganShell.hollow(body, thickness, open, name, tolerance)

    private fun standardShell(
        body: Body,
        thickness: Double,
        open: Set<FaceName>,
        name: String,
        tolerance: Tolerance,
        allowDeMorgan: Boolean = true,
    ): Outcome<Body> {
        val tried = usualShell(body, thickness, open, name, tolerance)
        if (tried !is Outcome.Failed) return tried
        val kind = tried.failure.kind
        val recovered = if (kind == FailureKind.UNSUPPORTED_GEOMETRY) {
            recoverUnsupportedShell(body, thickness, open, name, tolerance)
        } else {
            null
        }
        val multiOpenBlocked = kind == FailureKind.INVALID_INPUT &&
            open.size > 1 &&
            tried.failure.message.startsWith("walls this thick leave nothing behind")
        val socket = recovered ?: SocketWalls(body, thickness, tolerance).hollow(open, name)
        val fallback = socket ?: if (kind != FailureKind.INVALID_INPUT || multiOpenBlocked) {
            fallbackShell(body, thickness, open, name, tolerance, allowDeMorgan)
        } else {
            null
        }
        return fallback?.let { Outcome.Done(it) } ?: tried
    }

    private fun recoverUnsupportedShell(body: Body, thickness: Double, open: Set<FaceName>, name: String, tolerance: Tolerance): Body? =
        RoundOpening(body, thickness, tolerance).opened(open, name)
            ?: DeMorganShell.collapsedRoundHollow(body, thickness, open, name, tolerance)
            ?: DeMorganShell.closedCoreOpening(body, thickness, open, name, tolerance)

    private fun fallbackShell(
        body: Body,
        thickness: Double,
        open: Set<FaceName>,
        name: String,
        tolerance: Tolerance,
        allowDeMorgan: Boolean = true,
    ): Body? {
        if (!allowDeMorgan) return faceSlabsOrNull(body, thickness, open, tolerance)
        val preferDeMorgan = body.faces.any { it.surface is BSplineSurface || it.loops.size > 2 } || body.fit > LOOSEST_FIT
        return if (preferDeMorgan) {
            DeMorganShell.hollow(body, thickness, open, name, tolerance)
                ?: faceSlabsOrNull(body, thickness, open, tolerance)
        } else {
            faceSlabsOrNull(body, thickness, open, tolerance)
                ?: DeMorganShell.hollow(body, thickness, open, name, tolerance)
        }
    }

    private fun shouldTryDeMorganFirst(body: Body, thickness: Double): Boolean {
        if (body.fit <= LOOSEST_FIT) return false
        val microFactor = 4.0
        return body.faces.any { face ->
            val bsp = face.surface as? BSplineSurface ?: return@any false
            bsp.foldsOffset(if (face.forward) -thickness else thickness) ||
                face.edges.any { e -> e.startVertex.position.distanceTo(e.endVertex.position) <= body.fit * microFactor }
        }
    }

    private fun faceSlabsOrNull(body: Body, thickness: Double, open: Set<FaceName>, tolerance: Tolerance): Body? {
        val fit = tolerance.over(body)
        val minVol = fit.linear * fit.linear * fit.linear
        return outcomeOf { FaceSlabs(thickness, fit).hollow(body, open) }.orNull()?.takeIf { made ->
            !made.isEmpty &&
                made.facesSince(body).any { body.faceCalled(FaceName(it.name.value.substringBefore('~'))) == null } &&
                MassProperties.taken(body, made, body.bounds) > minVol
        }
    }

    private class Passages(
        private val body: Body,
        private val thickness: Double,
        private val open: Set<FaceName>,
        private val behind: (FaceName) -> FaceName,
        private val tolerance: Tolerance,
        val flat: List<Face> = body.facesCalledAny(open).filter { it.surface is Plane },
        private val strip: StripOpening? = flat.singleOrNull()?.takeIf { open.size == 1 }?.let {
            StripOpening.between(it, thickness, tolerance, body::facesOn)
        },
    ) {
        private val walls = LeaningWalls(body, thickness, tolerance)
        val straight = flat.filter(walls::smooth).associateWith { face ->
            if (strip == null) walls.beside(face, { "${behind(it).value}.$KEPT" }, behind) else emptyList()
        }
        val kept = strip?.names(name(flat.single()), behind)
            ?: straight.values.flatten().associate { it.inner to behind(it.face.name) }

        private fun name(face: Face) = "${behind(face.name).value}.$OPENING"

        fun fitted(hollow: Body): Passages {
            if (strip == null || hollow.faceNamed(behind(flat.single().name))?.let(strip::meets) == true) return this
            return Passages(body, thickness, open, behind, tolerance, flat, null)
        }

        fun through(face: Face, floor: Face): Body {
            if (strip != null) return strip.passage(name(face))
            val straightOut = made(Prisms.of(floor, thickness, name(face), tolerance))
            return straight.getValue(face).fold(straightOut) { way, wall ->
                made(if (wall.bounds) Booleans.intersect(way, wall.block, tolerance) else Booleans.subtract(way, wall.block, tolerance))
            }
        }
    }

    private fun usualShell(body: Body, thickness: Double, open: Set<FaceName>, name: String, tolerance: Tolerance): Outcome<Body> =
        outcomeOf {
            checkOpening(body, thickness, open, tolerance)
            hollowSection(body, open, thickness, name, tolerance)?.let { return@outcomeOf it }
            // A flat face to open stays where it is as the rest move in: the hollow ends on it, between the walls
            // beside it, each as thick there as everywhere whichever way it leans, and nothing is cut beyond it where
            // the body goes on past it. Where a face runs smoothly into it, as a fillet round it does, that face moved
            // in turns away from where it was and never meets it: such a flat face moves in with the rest, and the
            // hollow is carried up to it by its own outline, straight. A curved face to open moves out as the rest
            // move in, so the hollow reaches through it.
            val behind = { face: FaceName -> FaceName("$name.${face.value}") }
            val planned = Passages(body, thickness, open, behind, tolerance)
            val flat = planned.flat
            val carried = planned.straight.keys.map { it.name }.toSet()
            val stays = flat.map { it.name }.toSet() - carried
            val opening = open - carried
            val rim = rimOffsets(body, flat.filter { it.name in stays }, thickness, tolerance)
            val move = OffsetMove({ moved(it.name, stays, opening, thickness) }, tolerance, true, rim = rim)
            val tried = outcomeOf {
                VanishingFaces(thickness, tolerance).hollow(body, open) { from ->
                    val staying = flat.filter { it.name in stays }.mapNotNull { from.faceNamed(it.name) }
                    ShellChecks(thickness, tolerance).withCollars(from, staying, move, name, thickness, tolerance)
                }
            }
            // Walls that leave no solid behind are no corner to build: that refusal stands.
            if (tried is Outcome.Failed && tried.failure.kind != FailureKind.INVALID_INPUT) {
                val special = ConeMouth(body, thickness, tolerance).opened(open, name)
                    ?: RecessWalls(body, thickness, tolerance).opened(open, stays, tried.failure, name)
                return@outcomeOf special ?: throw FailureException(tried.failure)
            }
            val movedIn = tried.orFail()
            val passages = planned.fitted(movedIn)
            val straight = passages.straight
            // Where the leaning face's offset is still a face of the hollow, the hollow lies within it already.
            val hollow = straight.values.flatten().fold(movedIn) { cut, wall ->
                val within = wall.bounds || cut.faceNamed(behind(wall.face.name)) != null
                if (within) cut else made(Booleans.subtract(cut, wall.block, tolerance))
            }
            val opened = straight.keys.fold(made(Booleans.subtract(body, hollow, tolerance))) { cut, face ->
                val floor = hollow.faceNamed(behind(face.name)) ?: fail(
                    FailureKind.INVALID_INPUT,
                    "walls this thick leave nothing behind ${face.name} to open it into",
                    faces = listOf(face.name),
                    remedy = "use thinner walls",
                )
                made(Booleans.subtract(cut, passages.through(face, floor), tolerance))
            }
            val assembled = renameOpeningWalls(opened, hollow, passages.kept)
            cleanOpeningAlternative(assembled to body, straight.isNotEmpty() to thickness, open, name, tolerance)
        }

    // An opening's wall that goes on from one of the hollow's is that wall, under its name.
    // The face a kept wall is left with is the leaning face's own, moved in.
    private fun renameOpeningWalls(opened: Body, hollow: Body, kept: Map<FaceName, FaceName>): Body {
        val inside = hollow.faces.mapTo(LinkedHashSet()) { it.name } - kept.keys
        val candidates = LinkedHashSet<Face>()
        kept.keys.forEach { candidates += opened.facesCalled(it) }
        inside.forEach { candidates += opened.facesAnswering(it) }
        val renamed = LinkedHashMap<Face, List<Face>>()
        candidates.forEach { face ->
            val wall = kept[face.name] ?: face.origins.filter { it in inside }.minOrNull()
            if (face.name !in inside && wall != null) {
                renamed[face] = listOf(Face(face.surface, face.forward, face.loops, wall, face.origins))
            }
        }
        return opened.withFaces(renamed)
    }

    private fun cleanOpeningAlternative(
        bodies: Pair<Body, Body>,
        straightAndThick: Pair<Boolean, Double>,
        open: Set<FaceName>,
        name: String,
        tolerance: Tolerance,
    ): Body {
        val (assembled, before) = bodies
        val (hasStraight, thickness) = straightAndThick
        val slot = open.singleOrNull()?.let { before.facesCalled(it).singleOrNull() }
        if (slot?.surface is Torus) {
            CoveOpening(thickness, tolerance, before::facesOn).opened(slot, assembled, name)?.let { return it }
        }
        if (!hasStraight || !hasNewCrease(assembled, before, openingOnly = true)) return assembled
        return DeMorganShell.hollow(before, thickness, open, name, tolerance)
            ?.takeIf { !hasNewCrease(it, before, openingOnly = false) }
            ?: assembled
    }

    private fun hasNewCrease(made: Body, before: Body, openingOnly: Boolean): Boolean = made.creasesSince(before) { faces ->
        !openingOnly || faces.any { ".$OPENING" in it.name.value && it.surface !is Plane }
    }.isNotEmpty()
}

fun Shells.stepFace(body: Body, face: FaceName, distance: Double, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<Body> = outcomeOf {
    FaceMoves.refusingFaults(face) {
        if (body.faceCalled(face) == null) fail(FailureKind.INVALID_INPUT, "the face $face to move is not a face of the body")
        if (abs(distance) <= tolerance.linear) return@refusingFaults body
        FaceMoves.stepped(body, face, distance, tolerance) ?: fail(
            FailureKind.UNSUPPORTED_GEOMETRY,
            "the walls of a step around face $face could not be joined to the body",
            faces = listOf(face),
        )
    }
}

fun Shells.stepFaceWhile(body: Body, face: FaceName, distance: Double, tolerance: Tolerance, going: () -> Boolean): Outcome<Body>? =
    unlessDropped { wanting(going) { stepFace(body, face, distance, tolerance) } }

/** [shiftFace] for as long as [going] says the body is still wanted: null where it was dropped. */
fun Shells.shiftFaceWhile(
    body: Body,
    face: FaceName,
    by: Vec3,
    tolerance: Tolerance = Tolerance.DEFAULT,
    going: () -> Boolean,
): Outcome<Body>? = unlessDropped {
    wanting(going) {
        body.editedOn(body.facesCalled(face), tolerance) { near ->
            outcomeOf {
                val shifted = near.body.faceCalled(face)
                    ?: fail(FailureKind.INVALID_INPUT, "the face $face to move is not a face of the body")
                if (by.length <= tolerance.linear) return@outcomeOf near.body
                wentItsWay(near.body, shifted, by, near.tolerance, shiftedAny(near.body, shifted, by, near.tolerance, going))
            }
        }
    }
}

private fun shiftedShoulder(body: Body, face: Face, by: Vec3, tolerance: Tolerance): Body? {
    val plane = face.surface as? Plane ?: return null
    if (face.loops.size != 1) return null
    val normal = face.normalAt(plane.frame.origin)
    if ((by cross normal).length > tolerance.linear) return null
    val distance = by dot normal
    return ClosedBevel(body, face, tolerance).pulled(distance)
        ?: CrossedTeeth(body, tolerance).moved(face, distance)
        ?: outcomeOf { CrossingStrips(body, face, tolerance).moved(distance) }.orNull()
        ?: outcomeOf { TrimmedBevels(body, face, tolerance).moved(distance) }.orNull()
        ?: TangentShoulder(body, tolerance).shifted(face, by)
        ?: NotchedRim(body, tolerance).moved(face.name, distance)
        ?: RefilledSlot.moved(body, face, by, tolerance)
}

/** [shifted] of [body] carried [by], by the first way that makes it. */
private fun shiftedAny(body: Body, shifted: Face, by: Vec3, tolerance: Tolerance, going: () -> Boolean): Body {
    val face = shifted.name
    val pocket = alongNormal(shifted, by, tolerance)?.let { SweptVolumes.acrossPocket(body, shifted, it, tolerance) }
    (pocket ?: shiftedShoulder(body, shifted, by, tolerance))?.let { return it }
    // A flat face with no blend beside it is stepped onto its walls first: the walls stay where they are.
    stepFirst(body, shifted, by, tolerance)?.let { return it }
    return try {
        FaceMoves.refusingFaults(face) { shiftedAlone(body, shifted, by, tolerance, going) }
    } catch (refused: FailureException) {
        // A round hole whose faces would meet the body's differently where it is sent is filled and bored again there.
        // Fillets beside it come off and go back round it where it went; and where the faces round it then meet
        // differently, they meet anew as they then do ([Reimprint]).
        Bores.shifted(body, shifted, by, tolerance) ?: unroundedShift(body, face, by, tolerance, going)
            ?: outcomeOf { reimprinted(body, shifted, by, tolerance) }.orNull() ?: slabShifted(body, shifted, by, tolerance)
            ?: flatShift(body, shifted, by, tolerance, going)
            ?: throw refused
    }
}

/** [face] of [body] carried [by] where it is flat: with its fillets by the volume they sweep, before it is parted from them by a step. */
private fun flatShift(body: Body, face: Face, by: Vec3, tolerance: Tolerance, going: () -> Boolean): Body? {
    if (face.surface !is Plane) return null
    return RiddenSweep(body, face, by, tolerance).moved()
        ?: alongNormal(face, by, tolerance)?.let { ArmRunAnew(body, face, tolerance).moved(it) }
        ?: SteppedPlane(body, face, tolerance).moved(by) ?: SlidingContacts(body, face, tolerance).moved(by, going)
        ?: arranged(body, face, by, tolerance)
        ?: outcomeOf { SteppedPlane(body, face, tolerance).carried(by) }.orNull()
        ?: normalSlabShift(body, face, by, tolerance)
}

private fun normalSlabShift(body: Body, face: Face, by: Vec3, tolerance: Tolerance): Body? {
    val plane = face.surface as? Plane ?: return null
    val normal = face.normalAt(plane.frame.origin)
    if ((by cross normal).length > tolerance.over(body).linear) return null
    return CurvedOffsetSlab.moved(body, face.name, by dot normal, tolerance)
}

/**
 * [made], [face] of [body] carried [by], where it went the way the face did: a face every point of which goes in
 * cannot leave the solid larger, nor one every point of which goes out leave it smaller: a narrow strip carried
 * in past its own width came back as though carried out, its corner made sharp.
 */
private fun wentItsWay(body: Body, face: Face, by: Vec3, tolerance: Tolerance, made: Body): Body {
    val worked = tolerance.over(body)
    val along = (face.edges.map { it.midpoint } + face.interiorPoints()).map { by dot face.normalAt(it) }
    val change = MassProperties.taken(made, body, face.bounds)
    val least = face.area() * worked.linear
    val inward = along.all { it < -worked.linear } && change > least
    val outward = along.all { it > worked.linear } && change < -least
    if (inward || outward) {
        fail(
            FailureKind.INVALID_RESULT,
            "the faces round it would meet so that the solid grows where the face goes in, or shrinks where it goes out",
            at = listOf(face.bounds.center),
            faces = listOf(face.name),
        )
    }
    return made.closedUp(body)
}

/**
 * [shiftFaceWhile] by the direct move alone, as a live drag makes each step: the face carried and the faces round it
 * meeting it anew, no other way tried where that is refused. What a sweep measures a new route against.
 */
fun Shells.shiftFaceAloneWhile(
    body: Body,
    face: FaceName,
    by: Vec3,
    tolerance: Tolerance = Tolerance.DEFAULT,
    going: () -> Boolean,
): Outcome<Body>? = unlessDropped {
    wanting(going) {
        outcomeOf {
            val shifted = body.faceCalled(face)
                ?: fail(FailureKind.INVALID_INPUT, "the face $face to move is not a face of the body")
            if (by.length <= tolerance.linear) body else shiftedAlone(body, shifted, by, tolerance, going)
        }
    }
}

/**
 * [shiftFaceWhile] by one route: the direct move, as a live drag makes each step, and where that is refused, a flat face
 * carried along its normal is moved by the volume it sweeps ([SweptVolumes]), the fillets beside it taken off for the
 * move and put back round it where it went. No other way is tried.
 */
fun Shells.shiftFaceSweptWhile(
    body: Body,
    face: FaceName,
    by: Vec3,
    tolerance: Tolerance = Tolerance.DEFAULT,
    going: () -> Boolean,
): Outcome<Body>? = unlessDropped {
    wanting(going) {
        outcomeOf {
            val shifted = body.faceCalled(face)
                ?: fail(FailureKind.INVALID_INPUT, "the face $face to move is not a face of the body")
            if (by.length <= tolerance.linear) return@outcomeOf body
            // A flat face with no blend beside it is stepped onto its walls first: the walls stay where they are.
            stepFirst(body, shifted, by, tolerance)?.let { return@outcomeOf it }
            try {
                shiftedAlone(body, shifted, by, tolerance, going)
            } catch (refused: FailureException) {
                val distance = alongNormal(shifted, by, tolerance) ?: throw refused
                if (!FaceMoves.besideRounds(body, face, tolerance)) {
                    SweptVolumes.moved(body, face, distance, tolerance)
                } else {
                    Rounds.around(body, setOf(face), tolerance, riding = true) { sharp ->
                        outcomeOf { SweptVolumes.moved(sharp, face, distance, tolerance) }
                    }.orFail()
                }
            }
        }
    }
}

/**
 * [edit] made on [body] with the fillets beside [faces] taken off and laid back on the faces as it leaves them, as a
 * fillet rides along with a face that moves; null where there are none, or one runs on a B-spline face, where laying
 * it back costs far more than the edit, or is a fitted face and no more, which holds no radius to lay back, or where
 * that is refused too.
 */
private fun filletsLaidBack(body: Body, faces: Set<FaceName>, tolerance: Tolerance, edit: (Body) -> Body): Body? {
    if (faces.none { FaceMoves.besideRounds(body, it, tolerance) }) return null
    val sharp = Rounds.sharpAround(body, faces, tolerance)
    val chains = sharp.orNull()?.chains.orEmpty()
    val fitted = { name: FaceName -> body.faceCalled(name)?.surface is BSplineSurface }
    if (chains.flatten().any { (it.sides.first + it.sides.second).any(fitted) }) return null
    if (chains.any { chain -> chain.all { fitted(it.face) } }) return null
    return Rounds.around(body, faces, tolerance, sharp) { outcomeOf { edit(it) } }.orNull()
}

/** How far [by] carries the flat [face] along its outward normal; null where it is not flat or goes another way. */
private fun alongNormal(face: Face, by: Vec3, tolerance: Tolerance): Double? {
    if (face.surface !is Plane) return null
    val normal = face.normalAt(face.edges.first().midpoint)
    val distance = by dot normal
    return distance.takeIf { (by - normal * distance).length <= tolerance.linear }
}

/**
 * [face] of [body], a flat face carried [by] along its own normal, moved by the volume it sweeps where its faces cannot
 * meet anew ([SweptVolumes]): added where it goes out, cut where it goes in. Null where it is not flat, goes another
 * way, or that volume is not made.
 */
private fun slabShifted(body: Body, face: Face, by: Vec3, tolerance: Tolerance): Body? =
    alongNormal(face, by, tolerance)?.let { SweptVolumes.movedOrNull(body, face.name, it, tolerance) }

/**
 * Whether the flat [face] of [body] carried [by] lies in the plane of another face that looks the same way, as a plate's
 * top level with a boss's: the two are one face there, which a move that only passes it on the way is not to make them.
 */
private fun landsOnAFace(body: Body, face: Face, by: Vec3, tolerance: Tolerance): Boolean {
    if (face.surface !is Plane) return false
    val at = face.edges.first().midpoint
    val normal = face.normalAt(at)
    val level = (at + by) dot normal
    return body.anyFaceWhere({ boxTouchesPlane(it, normal, level, tolerance.linear) }) { other ->
        other !== face && other.surface is Plane && other.edges.first().midpoint.let { on ->
            abs((on - at - by) dot normal) <= tolerance.linear && other.normalAt(on).distanceTo(normal) <= tolerance.angular
        }
    }
}

private fun boxTouchesPlane(box: Aabb, normal: Vec3, level: Double, margin: Double): Boolean {
    val low = (if (normal.x >= 0.0) box.minX else box.maxX) * normal.x +
        (if (normal.y >= 0.0) box.minY else box.maxY) * normal.y +
        (if (normal.z >= 0.0) box.minZ else box.maxZ) * normal.z
    val high = (if (normal.x >= 0.0) box.maxX else box.minX) * normal.x +
        (if (normal.y >= 0.0) box.maxY else box.minY) * normal.y +
        (if (normal.z >= 0.0) box.maxZ else box.minZ) * normal.z
    return high >= level - margin && low <= level + margin
}

/** [face], [shifted], of [body] carried [by], the faces that go with it carried too and the rest meeting it anew. */
private fun shiftedAlone(body: Body, shifted: Face, by: Vec3, tolerance: Tolerance, going: () -> Boolean): Body {
    val worked = tolerance.over(body)
    // In steps no longer than the face's own size, so each starts its corners' search near where they end.
    val size = shifted.bounds.let { (it.max - it.min).length } * SHIFT_STEP
    val steps = kotlin.math.ceil(by.length / size).toInt().coerceAtLeast(1)
    val stops = (1..steps).filter { it == steps || !landsOnAFace(body, shifted, by * (it / steps.toDouble()), worked) }
    return stops.zip(listOf(0) + stops).fold(body) { moved, (step, before) ->
        // What goes with the face is found on the body each step leaves: a round made anew lies between its faces there.
        val carried = carriedWith(moved, moved.facesCalled(shifted.name).first(), by, worked)
        val whole = carried.whole.map { it.name }.toSet()
        val reach = moved.bounds.size.length
        val shift = ShiftMove(whole, by * ((step - before) / steps.toDouble()), worked, reach, step < steps, carried.anew)
        Resurfacing(moved, shift, tolerance, going = going).result()
    }
}

/**
 * [face] of [body] carried [by] with the fillets beside it taken off, it carried sharp, and they put back round it
 * where it went ([Rounds.around]), as a move of the face along its normal does ([FaceMoves]); null where no fillet lies
 * beside it, or it is refused so too.
 */
private fun unroundedShift(body: Body, face: FaceName, by: Vec3, tolerance: Tolerance, going: () -> Boolean): Body? {
    val normal = body.faceCalled(face)?.let { alongNormal(it, by, tolerance) }
    if (normal != null) RoundSupport(body, tolerance).moved(face, normal)?.let { return it }
    if (!FaceMoves.besideRounds(body, face, tolerance)) return null
    return Rounds.around(body, setOf(face), tolerance, riding = true) { sharp ->
        outcomeOf {
            val shifted = sharp.faceCalled(face) ?: fail(FailureKind.INVALID_INPUT, "the face $face is not there with its fillets off")
            try {
                shiftedAlone(sharp, shifted, by, tolerance, going)
            } catch (refused: FailureException) {
                // Carried sharp, the faces round it meet anew as they then do ([Reimprint]).
                // Or stepped onto its walls, or its walls arranged afresh where it lands ([SteppedPlane], [Arranged]).
                reimprinted(sharp, shifted, by, tolerance)
                    ?: shifted.takeIf { it.surface is Plane }?.let {
                        SteppedPlane(sharp, it, tolerance).moved(by)
                            ?: arranged(sharp, it, by, tolerance)
                    }
                    ?: throw refused
            }
        }
    }.orNull() ?: unroundedSlab(body, face, by, tolerance)
}

/**
 * [face] of [body], flat, carried [by] along its normal with the fillets beside it taken off, it moved sharp by the slab
 * it sweeps ([slabShifted]), and they put back round it, held to what the move can make ([heldToBody]). Null where
 * that is not made, or where the face still runs on smoothly into one beside it with those fillets off, as a chamfer does
 * into its next stretch: a wall would stand there while the fillets went along, so the face goes by itself, walls all round it.
 */
private fun unroundedSlab(body: Body, face: FaceName, by: Vec3, tolerance: Tolerance): Body? {
    if (body.faceCalled(face)?.surface !is Plane) return null
    val made = Rounds.around(body, setOf(face), tolerance, riding = true) { sharp ->
        outcomeOf {
            val shifted = sharp.faceCalled(face) ?: fail(FailureKind.INVALID_INPUT, "the face $face is not there with its fillets off")
            if (runsOnSmoothly(sharp, shifted, tolerance)) {
                fail(FailureKind.UNSUPPORTED_GEOMETRY, "the slab would part the face $face from one it runs on into smoothly")
            }
            slabShifted(sharp, shifted, by, tolerance) ?: fail(FailureKind.UNSUPPORTED_GEOMETRY, "the face $face is not moved by its slab")
        }
    }.orNull() ?: return null
    return heldToBody(made, body, face, by, tolerance)?.takeIf { BodyCheck.soundSince(it, listOf(body), tolerance) }
}

/** Whether [face] of [body] runs on smoothly into a face beside it. */
private fun runsOnSmoothly(body: Body, face: Face, tolerance: Tolerance): Boolean = face.edges.any { edge ->
    body.facesOn(edge).any { it !== face && smoothAlong(edge, face, it, tolerance) }
}

// A face carried across its body goes a tenth of its own size at a time.
private const val SHIFT_STEP = 0.1

/**
 * [face] of [body], flat with no fillet or chamfer beside it, moved [by] as a step laid on its walls ([SteppedPlane]); null
 * where a blend goes with the face, which keeps its size and is moved with it, or where the step is not made.
 */
private fun stepFirst(body: Body, face: Face, by: Vec3, tolerance: Tolerance): Body? {
    if (face.surface !is Plane) return null
    val name = face.name
    val chamfered = body.facesBeside(face).any { beside ->
        ChamferMoves.isolatedOf(body, beside.name, tolerance)?.let { name in it.first || name in it.second } == true
    }
    val rounded = body.facesCalled(name).flatMap(body::facesBeside).distinct().any { beside ->
        Rounds.roundOf(body, beside.name, tolerance)?.let { name in it.sides.first || name in it.sides.second } == true
    }
    if (chamfered || rounded) return null
    return SteppedPlane(body, face, tolerance).moved(by)
}

/** [face] of [body], flat and carried [by] along its own normal, moved by its neighbours arranged afresh ([Arranged]); null where not made so. */
private fun arranged(body: Body, face: Face, by: Vec3, tolerance: Tolerance): Body? =
    alongNormal(face, by, tolerance)?.let { distance -> outcomeOf { Arranged.movedOrNull(body, face.name, distance, tolerance) }.orNull() }
