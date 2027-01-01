package dittocad.kernel.blend

import dittocad.kernel.boolean.disambiguated
import dittocad.kernel.boolean.subtractMeeting
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.Finding
import dittocad.kernel.check.RemadeLoops
import dittocad.kernel.check.closedUp
import dittocad.kernel.construct.FullRounds
import dittocad.kernel.construct.Heals
import dittocad.kernel.construct.NotchedRim
import dittocad.kernel.construct.Round
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.ambientRoundTries
import dittocad.kernel.construct.chainedLoops
import dittocad.kernel.construct.pairs
import dittocad.kernel.construct.resizedApart
import dittocad.kernel.construct.smoothAlong
import dittocad.kernel.construct.withRoundTries
import dittocad.kernel.diagnostics.Failure
import dittocad.kernel.diagnostics.FailureException
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.diagnostics.stillWanted
import dittocad.kernel.diagnostics.tried
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.asSpline
import dittocad.kernel.geometry.runBack
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.BesideWatch
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.NearEdit
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.ambientBesideWatch
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.editedOn
import dittocad.kernel.topology.facesAnsweringAny
import dittocad.kernel.topology.facesCalledAny
import dittocad.kernel.topology.facesOnAll
import dittocad.kernel.topology.facesSince
import dittocad.kernel.topology.heldOn
import dittocad.kernel.topology.meeting
import dittocad.kernel.topology.over
import dittocad.numbers.Message
import dittocad.numbers.Rational
import dittocad.numbers.Real
import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlin.math.round

/** How a chamfer or fillet continues round a rounded upright. */
enum class BlendCorner {
    /** Each section is the offset of the upright at that height. The arc ends where its radius reaches zero. */
    TOOL_ACCURATE,

    /** The arc keeps its radius along the seam between the two sides. */
    EVEN,
}

/**
 * Chamfers and fillets on any straight edges between planar faces, swept along the edges as they are now, built from exact
 * pieces. With `chain`, a chamfer or fillet of an edge takes with it every edge the edge runs on into smoothly
 * ([tangentChains]), as picking each of them would. A chamfer or fillet of size 0, or of edges with no corner to blend
 * alone, is the body as it is; one with a corner to blend is made or refused, never handed back unchanged.
 */
object Blends {
    fun chamfer(
        body: Body,
        edges: List<Edge>,
        distance: Double,
        name: String,
        tolerance: Tolerance = Tolerance.DEFAULT,
        chain: Boolean = false,
        second: Double = distance,
        along: Set<FaceName> = emptySet(),
        corner: BlendCorner = BlendCorner.TOOL_ACCURATE,
    ): Outcome<Body> = body.editedOn(body.facesOnAll(edges), tolerance, Failure::isOfLooseEdges) { near ->
        val picked = edges.map(near::edge)
        near.orWithSidesJoined(picked) { chamfered(it, picked, Section.Flat(distance, second, along, corner), name, chain) }
    }

    private fun chamfered(on: NearEdit, edges: List<Edge>, asked: Section.Flat, name: String, chain: Boolean): Outcome<Body> = outcomeOf {
        val (body, tolerance) = on.body to on.tolerance
        requireDistances(asked)
        val distance = asked.distance
        if (distance == 0.0 || asked.second == 0.0) return@outcomeOf body
        val section = if (abs(asked.second - distance) <= tolerance.linear) asked.copy(second = distance) else asked
        val second = section.second
        val within = { smoothWithin(minOf(distance, second), tolerance.over(body)) }
        val chained = if (chain) tangentChains(body, edges, { true }, within()) else edges
        val picked = sharp(body, chained, tolerance)
        if (picked.isEmpty() && chained.isNotEmpty()) return@outcomeOf body
        val splitUnpicked = goesOnUnpicked(body, picked, maxOf(distance, second), tolerance)
        val outright = overUprights(body, picked, section, name, tolerance)
            ?: wholeChamfer(body, picked, section, name, tolerance, splitUnpicked)
        outright?.let { return@outcomeOf it }
        val past = pastFacesFailure(body, picked, section, tolerance)
        val built = past?.let { Outcome.Failed(it) } ?: outcomeOf { blended(body, picked, section, name, tolerance) }
        if (built is Outcome.Failed) {
            acrossLand(body, picked, section, name, tolerance)?.let { return@outcomeOf it }
        }
        val direct = if (past != null) built else directChamfer(body, picked to section, name, tolerance, built)
        finishChamfer(on, picked to section, name, direct, splitUnpicked)
    }.closedUp(on.body)

    private fun finishChamfer(
        on: NearEdit,
        ask: Pair<List<Edge>, Section.Flat>,
        name: String,
        direct: Outcome<Body>,
        splitUnpicked: Boolean,
    ): Body {
        val (body, tolerance) = on.body to on.tolerance
        val (picked, section) = ask
        val made = direct.orNull()
        if (made?.showsCutter(body, name) == false) return made
        return carriedChamfer(
            body,
            picked,
            section,
            name,
            tolerance,
            flatly = made == null,
            stopping = made == null,
            openTried = splitUnpicked && made == null,
        )?.takeIf { made == null || it.faces.size < made.faces.size }
            ?: direct.orHollowBevelled(body, picked, section, name, tolerance).orFail()
    }

    private fun requireDistances(section: Section.Flat) {
        fun valid(distance: Double) = distance.isFinite() && distance >= 0.0
        if (!valid(section.distance) || !valid(section.second)) {
            fail(FailureKind.INVALID_INPUT, ZERO_CHAMFER, remedy = "use a positive distance")
        }
    }

    /** [chamfer] of every one of [edges], for a construction that needs them all: one with no corner to cut is refused. */
    internal fun chamferAll(
        body: Body,
        edges: List<Edge>,
        distance: Double,
        name: String,
        tolerance: Tolerance,
        second: Double = distance,
        along: Set<FaceName> = emptySet(),
    ): Outcome<Body> = outcomeOf {
        smoothOf(body, edges, tolerance).firstOrNull()?.let { (edge, faces) -> smoothRefused(edge, faces, "chamfer") }
        chamfer(body, edges, distance, name, tolerance, second = second, along = along).orFail()
    }

    private fun directChamfer(
        body: Body,
        ask: Pair<List<Edge>, Section.Flat>,
        name: String,
        tolerance: Tolerance,
        built: Outcome<Body>,
    ): Outcome<Body> = outcomeOf {
        val (picked, section) = ask
        val retry = if (built is Outcome.Done || !section.even) null else picked.singleOrNull()
        inside(body, picked, section, tolerance) {
            if (retry == null) return@inside built.orFail()
            NotchedRim(body, tolerance).chamfer(retry, section.distance, name)
                ?: outcomeOf { ChamferTrim(body, retry, section.distance, tolerance).made(name) }.orNull()
                ?: WiderEnds(body, tolerance).made(retry, section.distance) { wider -> blended(wider, picked, section, name, tolerance) }
                ?: built.orFail()
        }
    }

    /** [outrightChamfer] where it leaves none of [picked] sharp. */
    private fun wholeChamfer(
        body: Body,
        picked: List<Edge>,
        section: Section.Flat,
        name: String,
        tolerance: Tolerance,
        splitUnpicked: Boolean = false,
    ): Body? = outrightChamfer(body, picked, section, name, tolerance, splitUnpicked)
        ?.takeUnless { leftSharp(body, picked, it, tolerance).isNotEmpty() }

    /** The chamfer of [picked] where it reaches across rounded uprights ([UprightsUnder]). */
    private fun overUprights(body: Body, picked: List<Edge>, section: Section.Flat, name: String, tolerance: Tolerance): Body? =
        UprightsUnder(body, picked, section.size, name, tolerance, endsOnArc = true).chamfer(section) { on, edges ->
            chamfer(on, edges, section.distance, name, tolerance, second = section.second, along = section.along, corner = section.corner)
        }

    /**
     * The chamfer cut away as the wedge between its faces' surfaces, carried past its free ends ([CarriedChamfer]). Its
     * edge on a face narrower than its distance runs on across the faces beyond, however narrow, as the plane of a
     * chamfer cuts through them, so long as the cut meets only faces about the two beside its edge ([staysBy]). Where none
     * comes of it one [stopping] flat at its ends may.
     */
    private fun carriedChamfer(
        body: Body,
        picked: List<Edge>,
        section: Section.Flat,
        name: String,
        tolerance: Tolerance,
        flatly: Boolean = true,
        stopping: Boolean = false,
        openTried: Boolean = false,
    ): Body? {
        if (tightCorner(body, picked, section, tolerance) != null) return null
        val fit = tolerance.over(body)
        val walls = CarriedWalls(body, picked, maxOf(section.distance, section.second), fit)
        return listOfNotNull(false.takeUnless { openTried }, true.takeIf { stopping }).firstNotNullOfOrNull { stops ->
            CarriedChamfer.of(body, picked, section, name, fit, flatly, stops, walls)
                ?.takeIf { staysInside(body, it, fit) && pastItsFaces(body, picked, section, it, Beyond.ANY_FACE_STAYING) == null }
                ?.takeIf { leftSharp(body, picked, it, tolerance).isEmpty() }
        }
    }

    /** The chamfer of [picked] made in one step: of pieces of edges that go on unpicked, or of one edge; null elsewhere. */
    private fun outrightChamfer(
        body: Body,
        picked: List<Edge>,
        section: Section.Flat,
        name: String,
        tolerance: Tolerance,
        splitUnpicked: Boolean = false,
    ): Body? {
        if (splitUnpicked) {
            carriedChamfer(body, picked, section, name, tolerance)?.let { return it }
        }
        return if (section.even) evenChamfer(body, picked, section, name, tolerance) else null
    }

    private fun evenChamfer(body: Body, picked: List<Edge>, section: Section.Flat, name: String, tolerance: Tolerance): Body? {
        val edge = picked.singleOrNull() ?: return CarriedChamfer.flush(body, picked, section, name, tolerance)
        return RevolvedChamfer.of(body, edge, section.distance, name, tolerance)
            ?: WiderEnds(body, tolerance).valley(edge, section.distance) { wider ->
                BlendBuild(wider, picked, { section }, name, tolerance).result()
            }
            ?: ReachedFloor(body, tolerance).fill(edge, section.distance, name)
            ?: StepBevel(body, tolerance).made(edge, section.distance, name)
            ?: CarriedChamfer.aslantRim(body, edge, section, name, tolerance)
            ?: CarriedChamfer.pastKinks(body, edge, section, name, tolerance)
            ?: CarriedChamfer.narrowing(body, edge, section, name, tolerance)
            ?: CarriedChamfer.flush(body, picked, section, name, tolerance)
    }

    fun fillet(
        body: Body,
        edges: List<Edge>,
        radius: Double,
        name: String,
        tolerance: Tolerance = Tolerance.DEFAULT,
        chain: Boolean = false,
        corner: BlendCorner = BlendCorner.TOOL_ACCURATE,
    ): Outcome<Body> = body.editedOn(body.facesOnAll(edges), tolerance, Failure::isOfLooseEdges) { near ->
        filletOf(near, edges.map(near::edge), Section.Round(radius, radius, corner), name, chain)
    }

    private fun filletOf(on: NearEdit, edges: List<Edge>, section: Section.Round, name: String, chain: Boolean): Outcome<Body> = outcomeOf {
        val radius = section.radius
        val (body, tolerance) = on.body to on.tolerance
        val picked = filletEdges(body, edges, radius, chain, tolerance)
        roundedCorners(body, picked, section, name, tolerance)?.let { return@outcomeOf it }
        acrossSteps(body, picked.associateWith { radius }, name, tolerance)?.let { met ->
            return@outcomeOf onwards(met) { on, left -> filleted(on, left, radius, name, tolerance).orFail() }
        }
        val made = filleted(body, picked, radius, name, tolerance)
        if ((made as? Outcome.Failed)?.failure?.kind == FailureKind.INVALID_INPUT) {
            ThinRib(body, picked, radius, tolerance.over(body)).requireRoom()
        }
        made.orFail()
    }

    /**
     * The convex and the concave edge of each step of [body] where fillets of [radii] pass each other on the face between
     * them: made together they run into each other across it ([RoundsAcrossSteps]), where one made after the other would
     * roll onto it.
     */
    fun passingAcross(body: Body, radii: Map<Edge, Double>, tolerance: Tolerance = Tolerance.DEFAULT): List<Pair<Edge, Edge>> =
        if (radii.size > 1) RoundsAcrossSteps(body, tolerance).passing(radii) else emptyList()

    /** Where rounds of [radii] on a step's two edges pass each other on its face, the body and edges to fillet instead ([RoundsAcrossSteps]). */
    private fun acrossSteps(body: Body, radii: Map<Edge, Double>, name: String, tolerance: Tolerance): RoundsAcrossSteps.Tilted? =
        radii.takeIf { it.size > 1 }?.let { RoundsAcrossSteps(body, tolerance).tilted(it, name) }

    /** [met]'s body with the edges left to fillet rounded by [roll], none where its steps' rounds were made outright. */
    private inline fun onwards(met: RoundsAcrossSteps.Tilted, roll: (Body, List<Edge>) -> Body): Body =
        met.named(if (met.radii.isEmpty()) met.body else roll(met.body, met.radii.keys.toList()))

    /**
     * The fillet of [picked]: turned on a narrow face's far edge where a ball passes over one ([turned]), else [rolled];
     * refused so, rolled with the edges it ends on that are split a little further on in one piece ([withSidesJoined]).
     */
    private fun filleted(body: Body, picked: List<Edge>, radius: Double, name: String, tolerance: Tolerance): Outcome<Body> {
        val tries = ambientRoundTries() ?: return filletedOnce(body, picked, radius, name, tolerance)
        stillWanted()
        val key = FilletAttempt(body, picked, radius, name, tolerance, ambientBesideWatch())
        return tries.body(key) { filletedOnce(body, picked, radius, name, tolerance) }
    }

    private fun filletedOnce(body: Body, picked: List<Edge>, radius: Double, name: String, tolerance: Tolerance): Outcome<Body> {
        val made = outcomeOf { turned(body, picked, radius, name, tolerance) ?: rolled(body, picked, radius, name, tolerance).orFail() }
        if (made is Outcome.Done || (made is Outcome.Failed && !made.failure.isLiftableBySideJoin())) return made
        return body.withSidesJoined(picked, tolerance)?.let {
            BlendWork.sideJoinRetry()
            rolled(it, picked, radius, name, tolerance) as? Outcome.Done
        } ?: made
    }

    /** The round of [edge] picked alone, where it is one of those made outright; null elsewhere. */
    private fun alone(body: Body, edge: Edge, radius: Double, name: String, tolerance: Tolerance): Body? =
        ClosedRim(body, name, tolerance).made(edge, radius)
            ?: taperingFillet(body, edge, radius, name, tolerance)
            ?: sweptCorner(body, edge, radius, name, tolerance)

    private fun rolled(body: Body, picked: List<Edge>, radius: Double, name: String, tolerance: Tolerance): Outcome<Body> = outcomeOf {
        val apart = overNarrowFaces(body, picked, radius, name, tolerance)
            ?: UprightsUnder(body, picked, radius, name, tolerance).made { on, edges -> fillet(on, edges, radius, name, tolerance) }
            ?: overSmallerRounds(body, picked, radius, name, tolerance)
        apart?.let { return@outcomeOf it }
        picked.singleOrNull()?.let { alone(body, it, radius, name, tolerance) }?.let { return@outcomeOf it }
        val smooth = smoothOf(body, picked, tolerance)
        if (smooth.isEmpty()) return@outcomeOf rolledSharp(body, picked, radius, name, tolerance)
        val resized = rounder(body, smooth, radius, tolerance)
        val rest = (picked - smooth.mapTo(LinkedHashSet()) { it.first }).flatMap { edge ->
            body.facesOn(edge).map { it.name }.let { (a, b) -> edgesBetween(resized, a, b) }
        }.distinct()
        if (rest.isEmpty()) return@outcomeOf resized
        val section = Section.Round(radius)
        pastFacesFailure(resized, rest, section, tolerance)?.let { throw FailureException(it) }
        inside(resized, rest, section, tolerance) { blended(resized, rest, it, name, tolerance) }
    }

    private fun rolledSharp(body: Body, picked: List<Edge>, radius: Double, name: String, tolerance: Tolerance): Body {
        val section = Section.Round(radius)
        val roll = { on: Body -> inside(on, picked, section, tolerance) { blended(on, picked, it, name, tolerance) } }
        val past = pastFacesFailure(body, picked, section, tolerance)
        val made = past?.let { Outcome.Failed(it) } ?: outcomeOf { roll(body) }
        // Where the ball cannot rest inside an inside corner's tighter round it runs along, and the corner is not built
        // otherwise, the round is made again with it, the fillet easing into it.
        if (made is Outcome.Done) return made.value.smoothAtEnds(body, picked, radius, roll)
        val unsupported = (made as Outcome.Failed).failure.kind == FailureKind.UNSUPPORTED_GEOMETRY
        val fallback = acrossStrips(body, picked, radius, name, tolerance)
            ?: (if (unsupported) closedRing(body, picked, radius, name, tolerance) else null)
            ?: overTighterRounds(body, picked, radius, name, tolerance)
        return fallback ?: if (past != null) made.orFail() else made.retryAtEnds(body, picked, radius, roll)
    }

    /**
     * The [fillet] a user asks for. An edge with no corner that runs along no round leaves the body as it is, as does a
     * radius of 0; [fillet] itself refuses both, for a construction that needs the round it asks for. A created fillet can
     * run past a wall or an end: sizing a round during a move uses the local construction alone.
     * One [resized], a file's own made again at another size, is not held to the room a new pair has across a rib ([ThinRib]).
     */
    fun filletMade(
        body: Body,
        edges: List<Edge>,
        radius: Double,
        name: String,
        tolerance: Tolerance = Tolerance.DEFAULT,
        chain: Boolean = false,
        corner: BlendCorner = BlendCorner.TOOL_ACCURATE,
        resized: Boolean = false,
    ): Outcome<Body> = body.editedOn(body.facesOnAll(edges), tolerance, Failure::isOfLooseEdges) { near ->
        filletMadeOf(near, edges.map(near::edge), Section.Round(radius, radius, corner), name, chain, resized)
    }

    private fun filletMadeOf(
        on: NearEdit,
        edges: List<Edge>,
        section: Section.Round,
        name: String,
        chain: Boolean,
        resized: Boolean = false,
    ) = outcomeOf {
        val radius = section.radius
        val (body, tolerance) = on.body to on.tolerance
        if (radius == 0.0) return@outcomeOf body
        val run = filletEdges(body, edges, radius, chain, tolerance)
        val chained = filletedEdges(body, run, radius, tolerance).ifEmpty { return@outcomeOf body }
        if (!resized) ThinRib(body, chained, radius, tolerance.over(body)).requireRoom()
        roundedCorners(body, chained, section, name, tolerance)?.let { return@outcomeOf it }
        val ends = MadeUpEnds(body, chained, radius, name, tolerance)
        val joined = filletJoined(body, chained, radius, name, tolerance)
        if (joined is Outcome.Failed && joined.failure.isUnliftableByPieceSplit()) throw FailureException(joined.failure)
        joined?.orNull()?.let(ends::offOrGoneOn)
            ?.takeUnless(ends.checks::folded)?.let { return@outcomeOf it.closedUp(body) }
        val made = cutPicked(ends.checks, chained, radius, tolerance)
        ends.finished(made) { cutWhole(body, chained, radius, name, tolerance) }.closedUp(body)
    }

    /** This fillet with the pieces a file split an edge into joined ([withPiecesJoined]); null where there are none. */
    private fun filletJoined(body: Body, edges: List<Edge>, radius: Double, name: String, tolerance: Tolerance): Outcome<Body>? =
        body.withPiecesJoined(edges, tolerance)?.let { filletAsCut(CutterChecks(it.body, name), it.edges, radius, tolerance) }

    private fun filletAsCut(checks: CutterChecks, edges: List<Edge>, radius: Double, tolerance: Tolerance): Outcome<Body> = outcomeOf {
        val picked = filletedEdges(checks.body, edges, radius, tolerance).ifEmpty { return@outcomeOf checks.body }
        cutPicked(checks, picked, radius, tolerance).orFail()
    }

    private fun cutPicked(checks: CutterChecks, picked: List<Edge>, radius: Double, tolerance: Tolerance): Outcome<Body> = outcomeOf {
        val body = checks.body
        val name = checks.name
        val fit = tolerance.over(body)
        acrossSteps(body, picked.associateWith { radius }, name, tolerance)?.let { met ->
            return@outcomeOf onwards(met) { on, left -> filletMade(on, left, radius, name, tolerance).orFail() }
        }
        val edge = picked.singleOrNull()?.takeUnless { it.isClosed }
        edge?.let { FluteBevel(body, tolerance).cut(it, Section.Round(radius), name) }?.let { return@outcomeOf it }
        val spline = edge?.takeIf { it.curve is BSplineCurve }
        spline?.let { CurvedRoot(body, it, radius, tolerance).made(name) }?.let { return@outcomeOf it }
        // Over a wall shallower than the radius the ball rolls on the wall's foot, where a sweep would take the whole wall.
        curvedRim(body, picked, radius, name, tolerance)?.subtract(body, tolerance)?.let { return@outcomeOf it }
        val made = filleted(body, picked, radius, name, tolerance)
        if (made is Outcome.Done && !checks.shows(made.value)) {
            val over = checks.rolledOver(made.value, picked, radius, fit)
            return@outcomeOf over.takeIf { it === made.value || staysInside(body, it, fit) } ?: made.value
        }
        val section = Section.Round(radius)
        if (pastItsFaces(body, picked, section, beyond = Beyond.WIDE_FACE) != null) return@outcomeOf made.orFail()
        val cut = CutInstead(checks, picked, section, tolerance).of(made) ?: made.orFail()
        val alone = { on: Body, edge: Edge -> filletAsCut(CutterChecks(on, name), listOf(edge), radius, tolerance) }
        UnderSeams(body, picked, name, tolerance, { fillet(body, it, radius, name, tolerance) }, alone).insteadOf(cut)
    }

    /**
     * The fillet of [picked], convex edges, refused as too large for the faces it rests on, cut off in one piece where it
     * runs out past the far border of one ([BlendTool]). Null where that is no sound fillet of them.
     */
    private fun cutWhole(body: Body, picked: List<Edge>, radius: Double, name: String, tolerance: Tolerance): Body? {
        BlendWork.cutWholeTry()
        val section = Section.Round(radius)
        if (pastItsFaces(body, picked, section, beyond = Beyond.WIDE_FACE) != null) return null
        val within = tolerance.meeting(body)
        return outcomeOf { BlendBuild(body, picked, { section }, name, tolerance).cutAway() }.orNull()?.takeIf { cut ->
            staysInside(body, cut, tolerance.over(body)) && leftSharp(body, picked, cut, tolerance).isEmpty() &&
                pastItsFaces(body, picked, section, cut) == null &&
                cut.fit <= maxOf(body.fit, within.linear) && BodyCheck.wholeSince(cut, listOf(body), within) &&
                !CarriedCut.hasNewShallowAngle(body, cut)
        }
    }

    /**
     * The fillet of [picked] where a ball passes over a face narrower than the fillet is wide and turns on that face's
     * far edge, an inside corner ([OverValley]): cut away between what the ball does touch ([CarriedCut]). Null where no ball
     * does so, or the cut is not sound.
     */
    private fun turned(body: Body, picked: List<Edge>, radius: Double, name: String, tolerance: Tolerance): Body? {
        val fit = tolerance.over(body)
        val turns = body.valleysTurnedOn(picked, radius, name, fit).ifEmpty { return null }
        return outcomeOf { CarriedCut.of(body, picked, Section.Round(radius), name, fit, turns = turns) }.orNull()
            ?.takeIf { staysInside(body, it, fit) }
    }

    private fun closedRing(body: Body, picked: List<Edge>, radius: Double, name: String, tolerance: Tolerance): Body? {
        val edge = picked.singleOrNull()?.takeIf { it.isClosed && it.curve is Circle } ?: return null
        val uses = body.usesOf[edge].orEmpty().takeIf { it.size == 2 } ?: return null
        if (uses.any { (face, _) -> face.surface !is Plane && face.surface !is Cylinder && face.surface !is Cone }) return null
        val section = Section.Round(radius)
        if (pastItsFaces(body, picked, section, beyond = Beyond.WIDE_FACE) != null) return null
        val fit = tolerance.over(body)
        val ball = tried { RollingBall(edge, uses, section, name, fit) } ?: return null
        val blendName = FaceName(uses.map { it.first.name.value }.sorted().joinToString("|", "$name[", "]"))
        return CarriedRevolvedRing(ball, blendName, fit).build(body)?.takeIf {
            staysInside(body, it, fit) &&
                pastItsFaces(body, picked, section, it) == null &&
                !CarriedCut.hasNewShallowAngle(body, it)
        }
    }

    /**
     * Fillets of [picked] where they leave nothing of faces between them ([narrowFaces]): each ball rests on the faces
     * beyond both edges of such a face, so the face comes off, those two meet where it was, and their edge is filleted in
     * place of the two along it, with the rest of [picked]. Null where they leave something of every face.
     */
    private fun overNarrowFaces(body: Body, picked: List<Edge>, radius: Double, name: String, tolerance: Tolerance): Body? {
        val narrow = narrowFaces(body, picked, radius, tolerance).takeIf { it.isNotEmpty() } ?: return null
        val healed = Heals.deleteFaces(body, narrow.mapTo(LinkedHashSet()) { it.name }, tolerance).orFail()
        val met = narrow.flatMap { face -> beside(body, face, picked).let { (a, b) -> edgesBetween(healed, a.name, b.name) } }
        val rest = picked.filter { edge -> body.facesOn(edge).none { it in narrow } }.flatMap { edge ->
            body.facesOn(edge).map { it.name }.let { (a, b) -> edgesBetween(healed, a, b) }
        }
        return fillet(healed, (met + rest).distinct(), radius, name, tolerance).orFail()
    }

    /**
     * Fillets of [picked] where one passes over a strip onto a smaller round beyond it, which the ball cannot rest inside
     * ([Passed.smaller]), as across a gear's root to the smaller fillet of the flank across: those rounds come off, the
     * fillets are made, and the rounds go back after them at their own radii, each inside the fillet it meets, so both
     * keep their size whichever was made first. Null where none passes onto a smaller round.
     */
    private fun overSmallerRounds(body: Body, picked: List<Edge>, radius: Double, name: String, tolerance: Tolerance): Body? {
        val section = Section.Round(radius)
        // No ball rolls in the corner of an edge whose faces run smoothly into each other: its round is made anew instead.
        val smooth = smoothOf(body, picked, tolerance).mapTo(LinkedHashSet()) { it.first }
        val smaller = picked.filter { it !in smooth }.mapNotNull { edge ->
            val users = body.usesOf[edge].orEmpty().takeIf { it.size == 2 } ?: return@mapNotNull null
            val ball = lazy { tried { RollingBall(edge, users, section, name, tolerance) } }
            body.passedBySmaller(edge, radius, picked, tolerance) { strip ->
                edge.contactBeside(users, section, strip, tolerance) { ball.value }
            }
        }.ifEmpty { return null }
        val sides = picked.map { edge -> body.facesOn(edge).map(Face::name) }
        val strips = smaller.mapTo(LinkedHashSet()) { it.strip.name }
        val sharp = Rounds.sharpAround(body, strips, tolerance)
        // Where no round beside the strips comes off, the fillets made on what is left would come here again without end.
        if ((sharp as? Outcome.Done)?.value?.chains?.isEmpty() == true) return null
        // The fillets beside each strip come off, the smaller one among them, and go back once these are made.
        return Rounds.around(body, strips, tolerance, sharp) { bare ->
            fillet(bare, sides.flatMap { (a, b) -> edgesBetween(bare, a, b) }.distinct(), radius, name, tolerance)
        }.orFail()
    }

    /**
     * Fillets of [picked] where one runs along a fillet tighter than its ball, on the side the ball would roll in, as a
     * foot round run on round an inside corner's tighter upright round: no ball of the fillet rests inside that round.
     * Those rounds come off and are made again with the fillets, each at its own radius and under its own name, so a
     * fillet running on smoothly into one eases down to its size ([EasedRun]). Null where none runs along such a round.
     */
    private fun overTighterRounds(body: Body, picked: List<Edge>, radius: Double, name: String, tolerance: Tolerance): Body? {
        val tightByName = tighterRoundsOf(body, picked, radius, name, tolerance)
        val tight = tightByName.keys.ifEmpty { return null }
        val sides = picked.map { edge -> body.facesOn(edge).map(Face::name) }.filter { (a, b) -> a !in tight && b !in tight }
            // Every edge asked runs along a round that comes off: nothing would be left of them to fillet.
            .ifEmpty { return null }
        val rounds = tightByName.values.toList()
        return Rounds.around(body, tight, tolerance, Rounds.sharpAround(body, tight, tolerance, Rounds.Taken.THESE)) { bare ->
            outcomeOf {
                val own = sides.flatMap { (a, b) -> edgesBetween(bare, a, b) }.associateWith { radius }
                val under = rounds.flatMap { round ->
                    round.pairs().flatMap { (a, b) -> edgesBetween(bare, a, b).map { it to round } }
                }
                val made = filletEach(bare, own + under.associate { (edge, round) -> edge to round.radius }, name, tolerance).orFail()
                val renamed = under.associate { (edge, round) ->
                    bare.facesOn(edge).map { it.name.value }.sorted().joinToString("|", "$name[", "]") to round.face
                }
                renameMadeFaces(made, bare, renamed)
            }
        }.orFail()
    }

    private fun tighterRoundsOf(body: Body, picked: List<Edge>, radius: Double, name: String, tolerance: Tolerance): Map<FaceName, Round> {
        val section = Section.Round(radius)
        val tightByName = LinkedHashMap<FaceName, Round>()
        for (edge in picked) {
            val users = body.usesOf[edge].orEmpty().takeIf { it.size == 2 } ?: continue
            val rolls = users.none { (face, _) -> face.surface.let { it is Cylinder && it.radius < radius - tolerance.linear } } ||
                tried { RollingBall(edge, users, section, name, tolerance) } != null
            if (rolls) continue
            for ((face, _) in users) {
                if (face.name in tightByName) continue
                tightByName[face.name] = tighterRoundOn(body, face, radius, tolerance) ?: continue
            }
        }
        return tightByName
    }

    private fun tighterRoundOn(body: Body, face: Face, radius: Double, tolerance: Tolerance): Round? = face.takeIf { it.surface !is Plane }
        ?.let { Rounds.roundOf(body, it.name, tolerance) }
        ?.takeIf { !it.arc.convex && it.radius < radius }

    private fun renameMadeFaces(made: Body, bare: Body, renamed: Map<String, FaceName>): Body {
        val replaced = LinkedHashMap<Face, List<Face>>()
        for (face in made.facesSince(bare)) {
            val was = renamed[face.name.value.substringBefore('#')] ?: continue
            replaced[face] = listOf(Face(face.surface, face.forward, face.loops, was, face.origins))
        }
        if (replaced.isEmpty()) return made
        if (made.motion == null) return carriedBody(made, replaced, emptyList())
        return Body(made.faces.map { replaced[it]?.single() ?: it }, made.motion)
    }

    /**
     * Fillets of the edges [radii] names, each of its own radius, made together; where three of them meet at a corner and
     * their balls there differ, in turn, the largest first ([UnequalInTurn]). A step's [outsideFirst] edges hold the
     * round made by an earlier fillet where its inside round reaches it.
     */
    fun filletEach(
        body: Body,
        radii: Map<Edge, Double>,
        name: String,
        tolerance: Tolerance = Tolerance.DEFAULT,
        outsideFirst: Set<Edge> = emptySet(),
        checkFolds: Boolean = true,
    ): Outcome<Body> = body.editedOn(body.facesOnAll(radii.keys), tolerance, Failure::isOfLooseEdges) { near ->
        val local = radii.mapKeys { near.edge(it.key) }
        val made = filletEachOf(near.body, local, name, near.tolerance, outsideFirst.mapTo(LinkedHashSet(), near::edge))
        made.cleanedOf(near.body, local, name, near.tolerance, checkFolds).closedUp(near.body)
    }

    private fun filletEachOf(body: Body, radii: Map<Edge, Double>, name: String, tolerance: Tolerance, held: Set<Edge>): Outcome<Body> {
        val sizes = radii.values.distinct()
        val radius = sizes.singleOrNull()
        if (radius != null && held.isEmpty()) return fillet(body, radii.keys.toList(), radius, name, tolerance)
        return outcomeOf {
            if (sizes.any { it <= 0.0 }) {
                fail(FailureKind.INVALID_INPUT, ZERO_FILLET, remedy = "use positive radii")
            }
            RoundsAcrossSteps(body, tolerance, held).tilted(radii, name)?.let { met ->
                if (radius != null) return@outcomeOf onwards(met) { on, left -> filleted(on, left, radius, name, tolerance).orFail() }
                val sectionOf = { edge: Edge -> Section.Round(met.radii.getValue(edge)) }
                return@outcomeOf onwards(met) { on, left -> BlendBuild(on, left, sectionOf, name, tolerance).result() }
            }
            if (radius != null) return@outcomeOf fillet(body, radii.keys.toList(), radius, name, tolerance).orFail()
            UnequalInTurn(body, radii, tolerance) { on, edges, size -> fillet(on, edges, size, name, tolerance).orFail() }.result()
                ?: BlendBuild(body, radii.keys.toList(), { Section.Round(radii.getValue(it)) }, name, tolerance).result()
        }
    }

    /**
     * Those of [edges] of [body] with a corner to blend: all but those whose two faces run smoothly into each other, as
     * a blend of a whole body blends its sharp edges and leaves the lines where its rounds meet their sides.
     */
    fun sharp(body: Body, edges: List<Edge>, tolerance: Tolerance = Tolerance.DEFAULT): List<Edge> =
        smoothOf(body, edges, tolerance).map { it.first }.toSet().let { smooth -> edges.filter { it !in smooth } }

    /**
     * [body] with the round each of [smooth] runs along made anew at [radius], with the whole chain it runs on into
     * ([Rounds.resize]): a fillet picked on the line where an inside corner's round meets a wall rounds that corner by
     * [radius], alone where its chain cannot be. One that runs along no round has no corner to round, and is refused
     * saying so.
     */
    private fun rounder(body: Body, smooth: List<Pair<Edge, List<Face>>>, radius: Double, tolerance: Tolerance): Body {
        val along = smooth.map { (edge, faces) ->
            faces.firstNotNullOfOrNull { face ->
                face.takeIf { it.surface !is Plane }?.let { Rounds.roundOf(body, it.name, tolerance) }
                    ?.takeIf { edge in it.rails && !FullRounds.isFull(body, it.face, tolerance) }
            } ?: smoothRefused(edge, faces, "round")
        }
        return along.distinctBy { it.chain }.fold(body) { made, round ->
            withRoundTries {
                val whole = Rounds.resize(made, setOf(round.face), radius, tolerance)
                whole.orNull() ?: Rounds.resizedApart(made, setOf(round.face), radius, tolerance) ?: whole.orFail()
            }
        }
    }

    /**
     * Fillets whose radius runs linearly along each edge, from [from] at its start vertex to [to] at its end; on a
     * straight edge between planes the balls sweep a cone.
     */
    fun filletVarying(
        body: Body,
        edges: List<Edge>,
        from: Double,
        to: Double,
        name: String,
        tolerance: Tolerance = Tolerance.DEFAULT,
    ): Outcome<Body> = outcomeOf {
        if (from <= 0.0 || to <= 0.0) {
            fail(
                FailureKind.INVALID_INPUT,
                "a fillet of no radius at an end removes nothing there",
                remedy = "use positive radii",
            )
        }
        BlendBuild(body, edges, { Section.Round(from, to) }, name, tolerance).result()
    }.closedUp(body)

    /**
     * The blend swept along its edges, their ends moved to make room for it; where that cannot be made, as a blend that
     * takes the whole of an edge beside it, a fillet whose ball comes to a wall's rim swept rolling over the rim
     * ([OverRims]), one filling an inside corner stopped flat at its edge's ends ([stoppedFlat]), one whose ball passes
     * over a face whole cut away between the faces it touches ([rolledPast]), else
     * the blend cut away from the body, and where none can, blends of both kinds made in turn
     * ([InTurn]). Where a ball comes to a rim and nothing builds the blend, what stopped the roll over the rim is said.
     * Otherwise what the sweep said stands where
     * the cut does not apply either, unless an edge turns round a corner tighter than the blend: then that is why, and
     * it is said of that edge ([tightCorner]). So it does where the cut applies and cannot be made, unless the blend's
     * size is what was refused: the size the sweep fits is no limit of the cut's, which carries a blend past the edges
     * beside it and on to where it meets the next blend, so what the cut ran into is said then, and where. The size
     * the sweep fits is still what to use, where the cut names none. A cut that leaves nothing of the body is refused
     * as that.
     */
    private fun blended(body: Body, edges: List<Edge>, section: Section, name: String, tolerance: Tolerance): Body {
        if ((section as? Section.Flat)?.even == false) return unevenlyCut(body, edges, section, name, tolerance)
        val swept = outcomeOf { BlendBuild(body, edges, { section }, name, tolerance).result() }
        val built = when (swept) {
            is Outcome.Done -> swept.value
            is Outcome.Failed -> body.rolledOff(edges, section, swept.failure.at, name, tolerance)
        }
        val overRims = if (built == null) body.overRimmed(edges, section, name, tolerance) else null
        val reached = built ?: (overRims as? Outcome.Done)?.value ?: body.offItsRim(edges, section, swept, name, tolerance)
        (reached ?: acrossSpline(body, edges, section, name, tolerance))?.let { return it }
        val tight = tightCorner(body, edges, section, tolerance)
        val refused = tight ?: (swept as Outcome.Failed).failure
        val made = SectionCut.of(body, edges, section, name, tolerance)?.let { outcomeOf(it::result) }
        if (made is Outcome.Done) return remaining(made.value, section, edges)
        val again = { on: Body, chosen: List<Edge> -> blended(on, chosen, section, name, tolerance) }
        return InTurn(body, edges, tolerance, again).result()
            ?: throw FailureException(orPastItsFaces(body, edges, section, refusal(overRims, made, refused)))
    }

    /** Refusal when [section] exceeds a face of [picked] with no wide face beyond, keeping [tightCorner] precedence. */
    private fun pastFacesFailure(body: Body, picked: List<Edge>, section: Section, tolerance: Tolerance): Failure? =
        pastItsFaces(body, picked, section, beyond = Beyond.WIDE_FACE)?.let { past ->
            BlendWork.pastFacesSkip()
            tightCorner(body, picked, section, tolerance) ?: past
        }

    /** What is [said] of a blend, or, where that is not of its size, that it reaches past its faces if it does. */
    private fun orPastItsFaces(body: Body, edges: List<Edge>, section: Section, said: Failure): Failure =
        said.takeIf { it.kind == FailureKind.INVALID_INPUT } ?: pastItsFaces(body, edges, section) ?: said

    private fun remaining(body: Body, section: Section, edges: List<Edge>) = body.takeUnless { it.isEmpty } ?: fail(
        FailureKind.INVALID_INPUT,
        "the ${section.noun} leaves nothing of the volume",
        edges.take(1).map { it.midpoint },
        remedy = "use a smaller ${section.noun}",
    )

    private fun acrossSpline(body: Body, edges: List<Edge>, section: Section, name: String, tolerance: Tolerance): Body? {
        if (section !is Section.Flat) {
            return body.rolledPast(edges, section, name, tolerance) {
                staysInside(body, it, tolerance.over(body))
            }
        }
        val edge = edges.singleOrNull() ?: return null
        outcomeOf { NarrowCrest(body, edge, tolerance).made(section, name) }.orNull()?.let { return it }
        return outcomeOf {
            val stopped = SplineStop(body, edge, tolerance).cut(section.distance, name)
                ?: StepStop(body, edge, tolerance).cut(section.distance, name)
            stopped?.let { cut ->
                BlendBuild(body, edges, { section }, name, tolerance, continued = cut).result()
            }
        }.orNull()
    }

    /**
     * The blend [made] of [edges] on [body], refused where it was built from a ball too large for the faces it rests on:
     * where a convex edge's blend would leave its edge past the whole of a face ([pastItsFaces]; a step 3 high rounded at
     * 500 mm was once made by taking the whole step away), or where the blend reaches past the body's box. A blend takes
     * away from a convex edge and fills a concave one between its faces, so it never reaches past where the body did (a
     * fillet of 500 mm round a post 10 mm across was once made reaching 510 mm out from it).
     */
    private fun inside(body: Body, edges: List<Edge>, section: Section, tolerance: Tolerance, made: (Section) -> Body): Body {
        val result = made(section)
        leftSharp(body, edges, result, tolerance).takeIf { it.isNotEmpty() }?.let { left ->
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "the ${section.noun} does not fit along this edge: it would leave the edge as it is",
                left.map { it.midpoint },
                left.flatMap { body.facesOn(it) }.map { it.name }.distinct(),
                remedy = "use a smaller ${section.noun}, or pick the edges beside this one with it",
            )
        }
        pastItsFaces(body, edges, section, result)?.let { throw FailureException(it) }
        // A file's edges may stray from their faces, and the faces' box then holds those edges only as far as they stray.
        val was = body.extent
        val margin = tolerance.linear + body.strayMost
        // Of a body made by changing a few faces, the faces made alone can reach past: the rest were the body's own.
        val made = result.descent?.takeIf { it.from === body.answers }?.added
        val edgesAsked = made?.flatMap { it.edges }?.distinct() ?: result.edges
        val verticesAsked = made?.let { edgesAsked.flatMap { listOf(it.startVertex, it.endVertex) }.distinct() } ?: result.vertices
        val past = verticesAsked.map { it.position }.plus(edgesAsked.map { it.midpoint })
            .filter { !was.contains(it, margin) }
            .maxByOrNull { point -> was.center.distanceTo(point) }
            ?: return result
        fail(
            FailureKind.INVALID_INPUT,
            Message.say(
                "the ${section.noun} of {} is too large for these edges: the blend would reach {} outside the part",
                Message.Size.Length(section.size),
                Message.Size.Length(outside(was, past)),
            ),
            edges.map { it.midpoint },
            edges.flatMap { body.facesOn(it) }.map { it.name }.distinct(),
            fix = Message.of("use a smaller ${section.noun}"),
        )
    }

    /**
     * [edges] with every edge of [body] each runs on into smoothly, through corners where it carries on tangent, as a
     * click on one with "Select tangent edges" on picks them ([tangentChains]); none past an edge [joins] refuses.
     */
    fun tangentEdges(body: Body, edges: List<Edge>, joins: (Edge) -> Boolean = { true }): List<Edge> = looseChains(body, edges, joins)

    /** The edges between faces descended from [a] and from [b]: every piece of the edge the two faces had when named. */
    fun edgesBetween(body: Body, a: FaceName, b: FaceName): List<Edge> {
        // Only the faces of either name hold such an edge, in the order the body's edges come in.
        val users = body.facesOf
        val named = body.facesAnsweringAny(listOf(a, b))
        return named.flatMap(Face::edges).distinct().filter { edge ->
            val faces = users[edge].orEmpty()
            faces.size == 2 &&
                ((a in faces[0].origins && b in faces[1].origins) || (b in faces[0].origins && a in faces[1].origins))
        }
    }
}

/**
 * Why a blend of [edges] that could not be made is refused, where one of them turns round a corner tighter than the
 * blend is wide: an arc of a smaller radius than the blend's size that turns round the body, as a flat face's rim
 * round an upright edge rounded by less. No blend of that size runs round the arc: the blends either side of it ease
 * down to its radius as they come to it ([EasedCorner]), and where they cannot, as where the arc does not run on
 * smoothly into blended edges, or was chosen alone, the message names the tightest such edge and its radius, the
 * size to stay within. An arc the body turns round, as inside an elbow, is never too tight: the
 * blend's path there is wider than the arc. Null where no edge is so tight.
 */
private fun tightCorner(body: Body, edges: List<Edge>, section: Section, tolerance: Tolerance): Failure? {
    val tight = tightArcs(body, edges, section, tolerance).minByOrNull { radiusOf(it) ?: 0.0 } ?: return null
    val radius = checkNotNull(radiusOf(tight))
    val beside = body.facesOn(tight).map { it.name }
    return Failure(
        FailureKind.INVALID_INPUT,
        Message.say(
            "the ${section.noun} of {} is larger than the radius of {} that the edge between ${beside.joinToString(" and ")} " +
                "turns round, and the blend could not be carried past that corner",
            Message.Size.Length(section.size),
            Message.Size.Length(radius),
        ),
        listOf(tight.midpoint),
        beside,
        Message.say("use a ${section.noun} of {} or less, or round that corner by more first", Message.Size.Length(radius)),
    )
}

/**
 * Those of [edges] whose two faces run smoothly into each other along them, each with those faces: an edge a round
 * leaves where it meets the face it rounds into, drawn as a line though there is no corner there.
 */
private fun smoothOf(body: Body, edges: List<Edge>, tolerance: Tolerance): List<Pair<Edge, List<Face>>> =
    edges.distinct().mapNotNull { edge ->
        body.facesOn(edge).takeIf { it.size == 2 && smoothAlong(edge, it[0], it[1], tolerance) }?.let { edge to it }
    }

/** Edges that need a corner rounded or an existing round resized, before grouping corners. */
fun filletedEdges(body: Body, edges: List<Edge>, radius: Double, tolerance: Tolerance): List<Edge> =
    edges - smoothAlongNoRound(body, edges, radius, tolerance)

/**
 * Those of [edges] a fillet of [radius] leaves as they are: with no corner, and along no round it would size anew
 * ([Blends.rounder]). A full round has no radius apart from its walls ([FullRounds]), so none is sized through its edge.
 */
private fun smoothAlongNoRound(body: Body, edges: List<Edge>, radius: Double, tolerance: Tolerance): Set<Edge> {
    val smooth = smoothOf(body, edges, tolerance).ifEmpty { return emptySet() }
    return smooth.mapNotNullTo(LinkedHashSet()) { (edge, faces) ->
        val onSizedRound = faces.any { face ->
            face.surface !is Plane && Rounds.roundOf(body, face.name, tolerance)?.let {
                edge in it.rails && abs(it.radius - radius) > tolerance.linear && !FullRounds.isFull(body, it.face, tolerance)
            } == true
        }
        edge.takeUnless { onSizedRound }
    }
}

internal fun filletEdges(body: Body, edges: List<Edge>, radius: Double, chain: Boolean, tolerance: Tolerance): List<Edge> {
    if (!radius.isFinite() || radius <= 0.0) {
        fail(FailureKind.INVALID_INPUT, "a fillet of no radius removes nothing", remedy = "use a positive radius")
    }
    if (edges.isEmpty()) fail(FailureKind.INVALID_INPUT, "no edge to blend", remedy = "select at least one edge")
    edges.firstOrNull { body.facesOn(it).isEmpty() }?.let {
        fail(FailureKind.INVALID_INPUT, "an edge to blend is not an edge of the body", listOf(it.midpoint))
    }
    return if (chain) tangentChains(body, edges, { true }, smoothWithin(radius, tolerance.over(body))) else edges
}

/** How far [point] lies outside [box]. */
private fun outside(box: Aabb, point: Vec3): Double = Vec3(
    maxOf(box.minX - point.x, 0.0, point.x - box.maxX),
    maxOf(box.minY - point.y, 0.0, point.y - box.maxY),
    maxOf(box.minZ - point.z, 0.0, point.z - box.maxZ),
).length

/**
 * Why nothing built the blend: what stopped a ball rolling over a rim, else what the cut ran into where the sweep
 * refused the size, keeping the size the sweep fits where the cut names none, else what the sweep or the tight
 * corner said.
 */
private fun refusal(overRims: Outcome<Body>?, made: Outcome<Body>?, refused: Failure): Failure = when {
    overRims is Outcome.Failed -> overRims.failure
    made is Outcome.Failed && refused.kind == FailureKind.INVALID_INPUT -> made.failure.let { it.copy(fix = it.fix ?: refused.fix) }
    else -> refused
}

/**
 * A chamfer of two distances: cut where the cut applies to these edges, else swept, each face cut back by its own
 * distance and the corners met by the planes of the chamfers there, as a concave chamfer climbing a convex one does
 * ([chamferWrap]); refused, saying so, where neither builds it, unless the sweep says the distances are too large.
 */
private fun unevenlyCut(body: Body, edges: List<Edge>, section: Section.Flat, name: String, tolerance: Tolerance): Body {
    section.runningOut(body, edges, tolerance)?.let { along ->
        outcomeOf { BlendBuild(body, edges, { along }, name, tolerance).result() }.orNull()?.let { return it }
    }
    val made = SectionCut.of(body, edges, section, name, tolerance)?.let { outcomeOf(it::result) }
        ?: outcomeOf {
            if (!amongPlanes(body, edges)) {
                fail(FailureKind.UNSUPPORTED_GEOMETRY, "a chamfer of two distances is swept only among planes")
            }
            BlendBuild(body, edges, { section }, name, tolerance).result()
        }.let { swept ->
            if (swept is Outcome.Failed && swept.failure.kind != FailureKind.INVALID_INPUT) {
                fail(
                    FailureKind.UNSUPPORTED_GEOMETRY,
                    "a chamfer of two distances is not built yet on these edges",
                    edges.take(1).map { it.midpoint },
                    remedy = "use one distance, equal on both faces",
                )
            }
            swept
        }
    return when (made) {
        is Outcome.Done -> made.value.takeUnless { it.isEmpty } ?: fail(
            FailureKind.INVALID_INPUT,
            "the distances leave nothing of the volume",
            edges.take(1).map { it.midpoint },
            remedy = "use smaller distances",
        )
        is Outcome.Failed -> throw FailureException(made.failure)
    }
}

/**
 * The fillet of [edges] of this body where a ball rolls off a face onto the next across a smooth edge part-way along
 * its edge, one of those it was found to reach, by their middles [reached], or where it reached none, whichever it
 * crosses, made on the body with the strip it passes over carried under ([UnderHop]); null where no ball does so, or
 * the fillet cannot be made that way either.
 */
private fun Body.rolledOff(edges: List<Edge>, section: Section, reached: List<Vec3>, name: String, tolerance: Tolerance): Body? {
    val round = section as? Section.Round ?: return null
    thereAndBack(edges, round, name, tolerance)?.let { return it }
    val hops = hopsOf(edges, round.radius, reached, name, tolerance)
        .ifEmpty { crossingHopsOf(edges, round.radius, name, tolerance) }
        .ifEmpty { return null }
    val back = outcomeOf {
        underHopAndBack(this@rolledOff, hops, round.radius, tolerance)?.let { under ->
            BlendBuild(under.body, under.edgesFor(edges), { section }, name, tolerance, under.steps).result()
        }
    }.orNull()
    return back ?: outcomeOf {
        val under = underHop(this@rolledOff, edges, hops, round.radius, tolerance)
        BlendBuild(under.body, under.edges, { section }, name, tolerance, listOf(under.step)).result()
    }.orNull()
}

/** The fillet of [edges] where the ball of one rolls off a face and back onto it along that edge ([HopThereAndBack]); null where none does. */
private fun Body.thereAndBack(edges: List<Edge>, round: Section.Round, name: String, tolerance: Tolerance): Body? {
    val edge = edges.singleOrNull()?.takeUnless { round.varies } ?: return null
    return outcomeOf {
        hopThereAndBack(edge, round.radius, name, tolerance)?.let { hop ->
            underHopAndBack(hop.body, hop.hops, round.radius, tolerance)?.let { under ->
                BlendBuild(under.body, under.edgesFor(listOf(hop.edge)), { round }, name, tolerance, under.steps).result()
            }
        }
    }.orNull()
}

/**
 * A fillet of [edges] whose ball, rolled between an edge's faces, would touch one past its rim: the edges split where
 * the ball comes to the rim and swept, the ball rolling over the rim past there ([OverRims]); null where no ball
 * comes to a rim.
 */
private fun Body.overRimmed(edges: List<Edge>, section: Section, name: String, tolerance: Tolerance): Outcome<Body>? {
    val round = (section as? Section.Round)?.takeUnless { it.varies } ?: return null
    return when (val overs = outcomeOf { OverRims.of(this, edges, round.radius, name, tolerance) }) {
        is Outcome.Done -> overs.value?.let { sweptOver(it, section, name, tolerance) }
        is Outcome.Failed -> overs
    }
}

private fun radiusOf(edge: Edge): Double? = (edge.curve as? Circle)?.radius?.takeIf { !edge.isClosed }

/** Those of [edges] that are arcs tighter than [section] is wide, turning round the body ([tightCorner]). */
private fun tightArcs(body: Body, edges: List<Edge>, section: Section, tolerance: Tolerance): List<Edge> =
    edges.filter { edge -> radiusOf(edge)?.let { it < section.size - tolerance.linear } == true }
        .filter { edge -> body.facesOn(edge).let { it.size == 2 && SectionCut.turnsRoundBody(it[0], it[1]) } }

/** The blend swept over the rims of [over], refused as the rolls there say where it fails ([OverRims.refusedFor]). */
private fun sweptOver(over: OverRims, section: Section, name: String, tolerance: Tolerance): Outcome<Body> {
    val made = outcomeOf { BlendBuild(over.body, over.edges, { section }, name, tolerance, overs = over).result() }
    return if (made is Outcome.Failed) Outcome.Failed(over.refusedFor(made.failure)) else made
}

private fun roundedCorners(body: Body, picked: List<Edge>, section: Section.Round, name: String, tolerance: Tolerance): Body? {
    val even = section.corner == BlendCorner.EVEN
    val candidates = picked.filter { edge ->
        val circle = edge.curve as? Circle
        circle != null && !edge.isClosed && (even || circle.radius + tolerance.linear < section.radius)
    }
    if (candidates.isEmpty()) return null
    val ends = picked.flatMap { listOf(it.startVertex to it, it.endVertex to it) }.groupBy({ it.first }, { it.second })
    val onRim = candidates.any { edge ->
        val uses = body.usesOf[edge].orEmpty()
        Rim.fits(edge, uses, tolerance) && Rim(edge, uses, section, name, tolerance).outward < 0.0 &&
            listOf(edge.startVertex, edge.endVertex).all { vertex ->
                ends[vertex]?.singleOrNull { it !== edge }?.let { runOnAt(edge, it, vertex) } == true
            }
    }
    if (!onRim) return null
    val made = outcomeOf { BlendBuild(body, picked, { section }, name, tolerance).result() }
    // The arc carried on is what an even corner asks for; any other also rounds as the edges beside it let it, across a step too.
    return if (even) made.orFail() else made.orNull()
}

internal fun sweptChamfer(body: Body, picked: List<Edge>, section: Section.Flat, name: String, tolerance: Tolerance): Body =
    BlendBuild(body, picked, { section }, name, tolerance).result()

internal fun filletBand(body: Body, edge: Edge, radius: Double, name: String, tolerance: Tolerance): Face? {
    val section = Section.Round(radius, radius, BlendCorner.TOOL_ACCURATE)
    return BlendBuild(body, listOf(edge), { section }, name, tolerance).sweptFaces().singleOrNull()
}

/** One blend of [edges] on [body]. */
private class BlendBuild(
    private val body: Body,
    edges: List<Edge>,
    /** The section each edge is blended to: blends of different sizes meeting at a corner are made together. */
    sectionOf: (Edge) -> Section,
    private val name: String,
    private val tolerance: Tolerance,
    /** The steps the blend covers where its ball rolls off a face ([OverStep]). */
    private val steps: List<OverStep> = emptyList(),
    /** Where the ball rolls over a wall's rim, the wall under it gone ([OverRims]). */
    private val overs: OverRims? = null,
    continued: RuledStop.Cut? = null,
) {
    private val overRolls: Map<Edge, OverRoll> = overs?.rolls.orEmpty()
    private val uses = body.usesOf
    private val chosen = edges.distinct().ifEmpty {
        fail(FailureKind.INVALID_INPUT, "no edge to blend", remedy = "select at least one edge")
    }
    private val sections: Map<Edge, Section> = chosen.associateWith(sectionOf)

    /** The largest of the sections: what a message about the blend's size names. */
    private val section: Section = sections.values.maxBy { it.size }

    /** Whether every edge is blended to one section, so a size that fits can be named for all of them. */
    private val uniform = sections.values.distinct().size == 1

    /** Corners where the ball is held by two rounds of its own radius ([HeldCorner]): the edges it covers there sweep nothing. */
    private val held: List<HeldCorner> = HeldCorner.among(
        body,
        chosen,
        { edge -> (sections.getValue(edge) as? Section.Round)?.takeUnless { it.varies }?.radius },
        name,
        tolerance.over(body),
    )

    /** Runs where the ball passes between two smooth chains of faces over a short edge it never blends ([ChainPass]). */
    private val passes: List<ChainPass> = ChainPass.among(
        body,
        chosen,
        { edge -> (sections.getValue(edge) as? Section.Round)?.takeUnless { it.varies }?.radius },
        name,
        tolerance.over(body),
    )
    private val heldJoints: Map<Vertex, Joint> = (held.map { it.joints } + passes.map { it.joints }).fold(emptyMap()) { all, j -> all + j }

    /** The chosen edges a blend is swept along: all but those a held ball covers or a pass goes over. */
    private val built = (held.flatMap { it.held } + passes.mapNotNull { it.b }).toCollection(LinkedHashSet())
        .let { covered -> chosen.filter { it !in covered } }
    private val varyingRims: Map<Edge, VaryingRim> = built.filter {
        (sections.getValue(it) as? Section.Round)?.varies == true && it.curve is Circle && Rim.fits(it, usersOf(it), tolerance)
    }.associateWith(::varyingRim)
    private val varying: Map<Edge, VaryingSweep> = built.filter {
        (sections.getValue(it) as? Section.Round)?.varies == true && it !in varyingRims
    }.associateWith(::varyingSweep)
    private val pinned = built.filter {
        it !in varying && it !in overRolls && Pinned.of(it, usersOf(it), sections.getValue(it), tolerance) != null
    }.toSet()

    /** Balls rolled along edges between their own two faces, each rolled once however often it is asked for. */
    private val plainBalls = LinkedHashMap<Edge, RollingBall?>()

    private fun plainBall(edge: Edge): RollingBall? = plainBalls.getOrPut(edge) {
        val past = body.pastCorners(edge, tolerance, { usersOf(it).map { (face, _) -> face } }) { (sections[it] as? Section.Round)?.radius }
        outcomeOf { rollingBall(edge, usersOf(edge), sections.getValue(edge), name, tolerance, pastEnds = past) }.orNull()
    }

    /** Open edges whose ball passes over a strip beside them onto the face beyond it ([Passed]). */
    private val passedOver: Map<Edge, Passed> = built.filter { edge ->
        edge !in overRolls && (sections.getValue(edge) as? Section.Round)?.varies == false
    }.mapNotNull { edge ->
        body.passedBy(edge, sections.getValue(edge).size, chosen, tolerance) { strip ->
            edge.contactBeside(usersOf(edge), sections.getValue(edge), strip, tolerance) { plainBall(edge) }
        }?.let { edge to it }
    }.toMap().onEach { (edge, over) ->
        if (over.smaller) {
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "the fillet passes over ${over.strip.name} onto ${over.beyond.name}, a smaller round, which goes on after it",
                listOf(edge.midpoint),
                listOf(over.strip.name, over.beyond.name),
            )
        }
    }

    private val curved = built.filter {
        it !in varying && it !in pinned && it !in overRolls &&
            (it in passedOver || (!Rim.fits(it, usersOf(it), tolerance) && !straightBetweenPlanes(it)))
    }
    private val stop = continued ?: chosen.singleOrNull()?.takeIf {
        section is Section.Flat && section.even && it in curved && !it.isClosed && it.curve is Circle
    }?.let { edge ->
        val users = usersOf(edge)
        RuledStop(body, edge, tolerance).cut(users, section.size, name)
            ?: SplitEnds(body, edge, tolerance).cut(users, section.size, name)
    }
    private val bands: Map<Edge, ChamferBand> = curved.filter { sections.getValue(it) is Section.Flat }
        .associateWith { stop?.band ?: ChamferBand(it, usersOf(it), sections.getValue(it).size, name) }
    private val openBands = bands.filterKeys { !it.isClosed }

    /** Closed edges whose ball rolls over a ring narrower than it onto the face past the ring ([OverStrip]). */
    private val overStrips: Map<Edge, OverStrip> = curved.filter { it !in bands }.mapNotNull { edge ->
        val rolled = { moved: List<Pair<Face, Coedge>> ->
            outcomeOf { RollingBall(edge, moved, sections.getValue(edge), name, tolerance) }.orNull()
        }
        OverStrip.of(edge, usersOf(edge), uses, tolerance, rolled)?.let { edge to it }
    }.toMap()
    private val buried: Set<Face> =
        overStrips.values.mapTo(LinkedHashSet()) { it.strip } + steps.map { it.face } + passedOver.values.flatMap { it.gone }
    private val pastStrips: Map<Edge, Edge> =
        overStrips.entries.associate { (edge, over) -> over.past to edge } + passedOver.values.associate { it.past to it.edge }
    private val balls: Map<Edge, RollingBall> = curved.filter {
        it !in bands
    }.associateWith { edge ->
        val moved = overStrips[edge]?.uses ?: passedOver[edge]?.uses(usersOf(edge))
        moved?.let { RollingBall(edge, it, sections.getValue(edge), name, tolerance) } ?: plainBall(edge)
            ?: RollingBall(edge, usersOf(edge), sections.getValue(edge), name, tolerance)
    }
    private val openBalls = balls.filterKeys { !it.isClosed }
    private val rims: Map<Edge, Rim> = built.filter {
        (it.curve is Circle || it in pinned) && it !in curved && it !in varying && it !in varyingRims && it !in overRolls
    }.associateWith(::rim)
    private val arcs = rims.filterKeys { !it.isClosed }
    private val sweeps: Map<Edge, Sweep> = built
        .filterNot { it in rims || it in curved || it in varying || it in varyingRims || it in overRolls }
        .associateWith(::sweep)
    private val turns = LinkedHashMap<Vertex, List<Turn>>()

    /**
     * The turns of the faces round [vertex] there, each loop's use arriving at it and the next, leaving it: found for
     * the vertices a blend's corners are made at, and not for every vertex of a body of hundreds of faces.
     */
    private fun turnsAt(vertex: Vertex): List<Turn> = turns.getOrPut(vertex) {
        body.turnsAt(vertex).also { BlendWork.turned(it.size) }
    }

    /** Both uses of a wall's seam end at the same vertex of its new rim. */
    private fun seamJoint(band: ChamferBand): Pair<Vertex, Joint>? {
        val rim = band.edge
        val vertex = rim.startVertex
        val at = turnsAt(vertex)
        val ends = at.mapNotNull { turn ->
            val seam = turn.arriving
            if (turn.leaving.edge !== rim || seam.edge.isClosed) return@mapNotNull null
            val returns = at.any {
                it.face === turn.face && it.arriving.edge === rim && it.leaving.edge === seam.edge && it.leaving.forward != seam.forward
            }
            if (!returns) return@mapNotNull null
            val contact = band.contactUse(turn.face) ?: return@mapNotNull null
            seam.edge to contact.startVertex
        }.toMap()
        if (ends.isEmpty()) return null
        return vertex to Joint(ends = ends, contacts = emptyMap(), blendEnds = emptyMap())
    }

    private val ended = sweeps.keys + arcs.keys + openBalls.keys + varying.keys + openBands.keys + varyingRims.keys + overRolls.keys
    private val joints: Map<Vertex, Joint> = ended.flatMap { listOf(it.startVertex, it.endVertex) }.distinct().let { vertices ->
        val alone = openBalls.mapValues { it.value.ending } + varying.mapValues { it.value.ending } +
            openBands.mapValues { it.value.ending } + varyingRims.mapValues { it.value.ending }
        val (fit, held) = tolerance.over(body) to tolerance.heldOn(body)
        val corners = Corners(sweeps, arcs, alone, name, tolerance, fit, held, ::turnsAt) { looselyLaid(body, it) }
        val atEnds = (vertices + heldJoints.keys + stop?.joints.orEmpty().keys).distinct().associateWith { vertex ->
            heldJoints[vertex] ?: steps.firstNotNullOfOrNull { it.jointAt(vertex) } ?: overs?.jointAt(vertex)
                ?: passedOver.values.firstNotNullOfOrNull { it.jointAt(body, vertex, balls.getValue(it.edge), tolerance) }
                ?: stop?.joints?.get(vertex)
                ?: corners.joint(vertex, turnsAt(vertex))
        }
        atEnds + bands.values.filter { it.edge.isClosed && it.edge.startVertex !in atEnds }.mapNotNull(::seamJoint)
    }
    private val contacts: Map<Pair<Edge, Face>, Stretch> = sweeps.values.flatMap { sweep ->
        listOf(sweep.forward, sweep.backward).map { face -> (sweep.edge to face) to contactStretch(sweep, face) }
    }.toMap() + arcs.values.flatMap { arc ->
        listOfNotNull((arc.plane to arc.planeCircle).takeUnless { arc.closesToApex }, arc.wall to arc.wallCircle).map { (face, circle) ->
            val from = joints.getValue(arc.edge.startVertex).contactOf(arc.edge, face, arc.edge.startVertex, section.noun)
            val to = joints.getValue(arc.edge.endVertex).contactOf(arc.edge, face, arc.edge.endVertex, section.noun)
            val start = circle.parameter(from.position)
            (arc.edge to face) to Stretch(circle, start, start + wrapped(circle.parameter(to.position) - start, 0.0, TWO_PI), from, to)
        }
    }.toMap() +
        (openBalls.values.map { it.ending } + openBands.values.map { it.ending } + varyingRims.values.map { it.ending }).flatMap { ending ->
            listOf(ending.first, ending.second).map { face ->
                val from = joints.getValue(ending.edge.startVertex).contactOf(ending.edge, face, ending.edge.startVertex, section.noun)
                val to = joints.getValue(ending.edge.endVertex).contactOf(ending.edge, face, ending.edge.endVertex, section.noun)
                val rail = stop?.rails?.get(face) ?: along(ending.contactOn(face), from, to, ending.edge.midpoint, ending.centre)
                (ending.edge to face) to Stretch(rail)
            }
        }.toMap() + overRolls.values.flatMap { roll ->
            val from = joints.getValue(roll.edge.startVertex).contactOf(roll.edge, roll.floor, roll.edge.startVertex, section.noun)
            val to = joints.getValue(roll.edge.endVertex).contactOf(roll.edge, roll.floor, roll.edge.endVertex, section.noun)
            listOf(
                (roll.edge to roll.floor) to Stretch(along(roll.floorContact, from, to, roll.edge.midpoint, roll.nearCentre)),
                (roll.edge to roll.wall) to Stretch(roll.rim),
            )
        }.toMap() + varying.values.flatMap { cone ->
            listOf(cone.forward, cone.backward).map { face ->
                val from = joints.getValue(cone.edge.startVertex).contactOf(cone.edge, face, cone.edge.startVertex, section.noun)
                val to = joints.getValue(cone.edge.endVertex).contactOf(cone.edge, face, cone.edge.endVertex, section.noun)
                val line = cone.contact(face)
                (cone.edge to face) to Stretch(line, line.parameter(from.position), line.parameter(to.position), from, to)
            }
        }.toMap()
    private val past: Map<Vertex, Past> = joints.values.flatMap { it.past?.all.orEmpty() }.associateBy { it.at }.also { past ->
        past.keys.firstOrNull { it in joints }?.let {
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "a blend rolled on past a corner onto another blend's corner is not built yet",
                listOf(it.position),
            )
        }
    }
    private val gone: Set<Edge> = past.values.flatMap { it.gone }.toSet() + joints.values.flatMap { it.gone } + steps.flatMap { it.gone }
    private val reEndings: Map<Edge, Stretch> =
        (joints.values.flatMap { it.ends.keys } + past.values.flatMap { it.ends.keys }).distinct().associateWith(::reEnd)

    /**
     * What the check finds of [blended] that [body] did not have. Where a fillet narrows to nothing, its contacts end
     * on the vertex as closely as the faces there touch; so do those a joint across a file's faces running on into
     * each other ends as nearly as they meet ([Joint.loose]).
     */
    private fun foundOn(blended: Body): List<Finding> {
        val localLooseness = chosen.mapNotNull { edge ->
            maxOf(edge.endGap, body.facesOn(edge).maxOfOrNull { it.strays[edge] ?: 0.0 } ?: 0.0)
                .takeIf { gap -> gap > tolerance.linear }
        }.maxOrNull()?.coerceAtMost(LOOSEST_FIT)
        val extraCarried = if (localLooseness != null) {
            val built = contactEdges.values + reEnded.values +
                joints.values.flatMap { it.blendEnds.values.flatten() + it.links.values.flatten() }
            built.associateWith { localLooseness }
        } else {
            emptyMap()
        }
        return BodyCheck.newFindings(
            blended,
            listOf(body),
            tolerance.over(body),
            loosened = (balls.values.flatMap { it.vanishingGaps.entries } + joints.values.flatMap { it.loose.entries })
                .associate { (end, gap) -> end to gap },
            carried = extraCarried + joints.values.flatMap { it.looseEdges.entries }.associate { (edge, gap) -> edge to gap },
        )
    }

    /** The edges of [contacts] and [reEndings], made once every one has been found to keep a length ([requireRoom]). */
    private val contactEdges by lazy { contacts.mapValues { edgeOf(it.value) } }
    private val reEnded by lazy { reEndings.mapValues { edgeOf(it.value) } }

    fun result(): Body {
        requireRoom()
        // An edge the ball rolls on across, or one blended itself, is no edge for a ball to run into: what is made is checked.
        val rolledAcross = past.values.flatMap { it.ends.keys }.toSet() + chosen + pastStrips.keys + steps.flatMap { it.gone + it.passed } +
            overs?.rims.orEmpty() + held.flatMap { it.ended } + passes.flatMap { it.seams }
        // A ball ending where it rolls off a face is handed on there to the blend past the step ([OverStep]).
        val handed = joints.filterValues { joint -> joint.contacts.keys.map { it.first }.distinct().size > 1 }.keys +
            steps.flatMap { it.ends }
        // A smooth edge from a corner of the blended edges, as a round's rail on the wall it runs on into, is rolled across
        // there where the run of blended edges turns past a short one.
        val corners = chosen.flatMapTo(LinkedHashSet()) { listOf(it.startVertex, it.endVertex) }
        // A ball rolls as far as its corner joints end its contacts along the edge.
        balls.values.forEach { ball ->
            val endsAt = listOf(ball.edge.startVertex, ball.edge.endVertex).mapNotNull { corner ->
                joints[corner]?.contacts?.filterKeys { it.first === ball.edge }?.values?.map { it.position }
                    ?.takeIf { it.isNotEmpty() }?.let { corner to it }
            }.toMap()
            ball.requireRoom(rolledAcross, handed, endsAt) { edge ->
                (edge.startVertex in corners || edge.endVertex in corners) &&
                    body.facesOn(edge).let { faces -> faces.size == 2 && smoothAlong(edge, faces[0], faces[1], tolerance) }
            }
        }
        // A face whose whole boundary closes to an apex is gone, and so is a ring a ball rolls over.
        // Each face made anew is kept with what it was made as, so the body made carries the lookups of this one.
        val changing = changing()
        val replaced = replacedAmong(changing)
        val flat = changing.filter { it.surface is Plane && touched(it) }.mapTo(LinkedHashSet()) { it.name }
        val swept = sweptFaces()
        // Blends that meet across a face leave it no room: what each made where they meet is made one.
        val appended = swept + joints.values.flatMap(Joint::corners)
        val blended = MetAcross(
            carriedBody(body, replaced, appended),
            swept.mapTo(LinkedHashSet()) {
                it.name
            },
            tolerance,
        ).result()
        // A flat face the blends changed is whole once what met across it is one: one left with contacts that run on
        // into its boundary elsewhere has no room for the blend.
        blended.facesCalledAny(flat).filter { it.surface is Plane }.forEach(ClearOfItself(tolerance, section.noun)::require)
        val findings = foundOn(blended)
        if (findings.isNotEmpty()) {
            // Each fault said once, however many places have it: where, by the points and faces given with it.
            val said = findings.map { it.said }.distinct()
            val more = if (said.size > 1) Message.of(", and ${said.size - 1} more like it") else Message.of("")
            fail(
                FailureKind.INVALID_RESULT,
                Message.of("the blend produced an invalid solid: ") + said.first() + more,
                findings.mapNotNull { it.at },
                findings.flatMap { it.faces }.distinct(),
                Message.of("use a smaller ${section.noun}"),
            )
        }
        return blended
    }

    /** The blend's own faces, but those at its corners. */
    fun sweptFaces(): List<Face> {
        val closed =
            rims.values.filter { it.edge.isClosed }.map(Rim::face) + balls.values.filter { it.edge.isClosed }.map(RollingBall::band) +
                bands.values.filter { it.edge.isClosed }.map(ChamferBand::band)
        val straight = sweeps.values.map { sweptFace(it.edge, it.forward, it.backward, it.surface, it.surfaceForward) }
        val round = arcs.values.map { sweptFace(it.edge, it.plane, it.wall, it.surface, it.surfaceForward) }
        val rolled = openBalls.values.map { sweptFace(it.edge, it.first, it.second, it.surface, it.surfaceForward) }
        val conical = varying.values.map { sweptFace(it.edge, it.forward, it.backward, it.surface, it.surfaceForward) }
        val chamfered = openBands.values.map { sweptFace(it.edge, it.first, it.second, it.surface, it.forward) }
        val canals = varyingRims.values.map { sweptFace(it.edge, it.plane, it.wall, it.surface, it.surfaceForward) }
        val overRims = overRolls.values.map { sweptFace(it.edge, it.first, it.second, checkNotNull(overs).surfaceOf(it), false) }
        return named(straight + round + rolled + conical + chamfered + canals + overRims + closed)
    }

    /** The body less what the blend takes off it ([BlendTool]), its faces run on past their borders where the blend ends past them. */
    fun cutAway(): Body {
        if (balls.isEmpty() || balls.values.any { !it.convex }) {
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "only a fillet rolled along convex edges is cut off in one piece",
                chosen.map { it.midpoint },
            )
        }
        val taken = BlendTool(body, chosen.toSet(), contactEdges, reEnded, joints)
        val tool = taken.solid(sweptFaces() + joints.values.flatMap(Joint::corners))
        return subtractMeeting(body, tool, tolerance.over(body), taken.meeting(tool)).orFail()
    }

    /** The two uses of [edge], one each way, by the faces either side of it. */
    private fun usersOf(edge: Edge): List<Pair<Face, Coedge>> {
        val users = uses[edge] ?: fail(FailureKind.INVALID_INPUT, "an edge to blend is not an edge of the body", listOf(edge.midpoint))
        if (users.size != 2 || users.count { it.second.forward } != 1) {
            fail(
                FailureKind.INVALID_INPUT,
                "an edge to blend is not shared by exactly two faces",
                listOf(edge.midpoint),
                users.map { it.first.name },
            )
        }
        return users
    }

    private fun sweep(edge: Edge): Sweep {
        val users = usersOf(edge)
        val forward = users.single { it.second.forward }.first
        val backward = users.single { !it.second.forward }.first
        if (edge.curve !is Line || forward.surface !is Plane || backward.surface !is Plane) curvedNotBuilt(edge, users)
        return Sweep(edge, forward, backward, sections.getValue(edge), tolerance)
    }

    private fun varyingSweep(edge: Edge): VaryingSweep {
        val users = usersOf(edge)
        if (!straightBetweenPlanes(edge)) {
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "fillets of varying radius on curved edges or beside curved faces are not built yet",
                listOf(edge.midpoint),
                users.map { it.first.name },
            )
        }
        val round = sections.getValue(edge) as Section.Round
        return VaryingSweep(
            edge,
            users.single {
                it.second.forward
            }.first,
            users.single { !it.second.forward }.first,
            round.radius,
            round.endRadius,
        )
    }

    /** A fillet of varying radius round an open arc of a square rim; round a whole circle its radius would have to jump back. */
    private fun varyingRim(edge: Edge): VaryingRim {
        if (edge.isClosed) {
            fail(
                FailureKind.INVALID_INPUT,
                "a fillet round a closed edge must end at the radius it starts with",
                listOf(edge.midpoint),
                usersOf(edge).map { it.first.name },
                remedy = "use one radius round a closed edge",
            )
        }
        val round = sections.getValue(edge) as Section.Round
        return VaryingRim(edge, usersOf(edge), round.radius, round.endRadius)
    }

    private fun rim(edge: Edge): Rim {
        val users = usersOf(edge)
        val surfaces = users.map { it.first.surface }
        if (edge !in pinned && (surfaces.count { it is Plane } != 1 || surfaces.count { it is Cylinder } != 1)) {
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "blends on edges between two curved faces are not built yet: they sweep a pipe along the curve",
                listOf(edge.midpoint),
                users.map { it.first.name },
            )
        }
        return Rim(edge, users, sections.getValue(edge), name, tolerance)
    }

    /** Whether a contact edge runs from where the blend starts to where it ends, the way the blended edge runs. */
    private fun runsAlongEdge(contact: Edge?, edge: Edge, face: Face): Boolean =
        contact == null || contact.startVertex === joints[edge.startVertex]?.contacts?.get(edge to face) || contact.isClosed

    /** Whether [edge] is straight between two planar faces, the case a straight sweep builds. */
    private fun straightBetweenPlanes(edge: Edge): Boolean = edge.curve is Line && usersOf(edge).all { it.first.surface is Plane }

    /** Whether the blend of [edge] touches [face] at an apex only, where its edge on the face closes to that one point. */
    private fun touchesAtApex(edge: Edge, face: Face): Boolean = rims[edge]?.let { it.closesToApex && it.plane === face } == true

    /**
     * The faces the blend may bury or change ([touched]), in the body's order: those at the joints' and the passed
     * corners' vertices and along the edges blended or rolled over, looked up there, never found by walking the body.
     */
    private fun changing(): List<Face> {
        val at = body.facesAt
        val on = body.facesOf
        val near = (joints.keys + past.keys).flatMap { at[it].orEmpty() } +
            (rims.keys + curved + pastStrips.keys + overRolls.keys).flatMap { on[it].orEmpty() }
        return (near.filter(::touched) + buried).toSet().sortedWith(body.inBodyOrder)
    }

    /** Each of [changing] the blend makes anew, with what it makes of it: nothing where it is gone. */
    private fun replacedAmong(changing: List<Face>): Map<Face, List<Face>> = LinkedHashMap<Face, List<Face>>().also { replaced ->
        changing.forEach { face ->
            val gone = face in buried || (touched(face) && face.loops.none { loop -> loop.coedges.any { !touchesAtApex(it.edge, face) } })
            (if (gone) emptyList() else rebuilt(face).filter { it.loops.isNotEmpty() }).also { now ->
                if (now.singleOrNull() !== face) replaced[face] = now
            }
        }
    }

    /** Whether the blend changes [face]'s boundary. */
    private fun touched(face: Face): Boolean = face.loops.any { loop ->
        loop.coedges.any {
            it.endVertex in joints || it.endVertex in past || it.edge in rims || it.edge in curved || it.edge in pastStrips ||
                it.edge in overRolls
        }
    }

    /** The contact line of [sweep] on [face], between where the joints at the edge's two ends stop it. */
    private fun contactStretch(sweep: Sweep, face: Face): Stretch {
        val from = joints.getValue(sweep.edge.startVertex).contactOf(sweep.edge, face, sweep.edge.startVertex, section.noun)
        val to = joints.getValue(sweep.edge.endVertex).contactOf(sweep.edge, face, sweep.edge.endVertex, section.noun)
        val line = sweep.contact(face)
        return Stretch(line, line.parameter(from.position), line.parameter(to.position), from, to)
    }

    /**
     * The edge along [stretch]. One that ends before it starts is no edge: the blend's ends have passed each other
     * there, which is said, of that place, wherever [requireRoom] has not said it of the whole blend already.
     */
    private fun edgeOf(stretch: Stretch): Edge {
        // Blends meeting across an edge take the whole of it: its ends come together, and may pass by a rounding's worth.
        val met = stretch.length < 0.0 && -stretch.length * stretch.curve.derivative(stretch.start).length <= tolerance.linear
        if (met) return Edge(stretch.curve, stretch.start, stretch.start, stretch.from, stretch.to)
        if (stretch.curve.period == null && stretch.length < 0.0) {
            fail(
                FailureKind.INVALID_INPUT,
                "the ${section.noun} is too large for this edge: its two ends would pass each other",
                listOf(stretch.curve.point((stretch.start + stretch.end) / 2)),
                remedy = "use a smaller ${section.noun}",
            )
        }
        return stretch.edge()
    }

    /** An unblended edge with its ends moved to where the joints at them put them. */
    private fun reEnd(edge: Edge): Stretch {
        stop?.kept?.get(edge)?.let { return Stretch(it) }
        val from = joints[edge.startVertex]?.ends?.get(edge) ?: past[edge.startVertex]?.ends?.get(edge) ?: edge.startVertex
        val to = joints[edge.endVertex]?.ends?.get(edge) ?: past[edge.endVertex]?.ends?.get(edge) ?: edge.endVertex
        val curve = reaching(edge, from, to)
        val period = curve.period ?: return Stretch(curve, curve.parameter(from.position), curve.parameter(to.position), from, to)
        // Round a closed curve the span runs on from its start the way the edge did, through zero if the edge did.
        val start = wrapped(curve.parameter(from.position), edge.start - period / 2, period)
        // Ends that come together leave no length of an open edge, not a whole turn where rounding puts one just behind the other.
        val none = if (edge.isClosed) 0.0 else -tolerance.linear / curve.derivative(start).length
        val span = wrapped(curve.parameter(to.position) - start, none, period).coerceAtLeast(0.0)
        return Stretch(curve, start, start + span, from, to)
    }

    /**
     * [edge]'s curve, or, where a joint moves an end of it off the curve, its two faces' meeting traced through both its
     * ends, run the way the edge ran: past the curve's own span, as a file's B-spline edge runs only as far as the file
     * drew it, or round a closed curve the file fitted to faces that meet along no such curve, as an ellipse on a
     * B-spline face, which keeps to their meeting only along the edge it was drawn for.
     */
    private fun reaching(edge: Edge, from: Vertex, to: Vertex): Curve {
        val curve = edge.curve
        val moved = listOf(from, to).filter { it !== edge.startVertex && it !== edge.endVertex }
        val past = moved.any { curve.point(curve.parameter(it.position)).distanceTo(it.position) > tolerance.linear }
        val faces = body.facesOn(edge)
        // A closed curve that keeps to both faces where the end is moved to, as a plane's circle round a cylinder does, is
        // their meeting there too: an end off it lies off the faces' meeting, which no tracing mends.
        // Nor is a meeting through an end that lies off either face traced round it.
        val off = { face: Face, point: Vec3 -> face.surface.point(face.surface.parameters(point)).distanceTo(point) > tolerance.linear }
        val drifts = curve.period == null || moved.any { end ->
            val on = curve.point(curve.parameter(end.position))
            faces.any { off(it, on) } && faces.none { off(it, end.position) }
        }
        if (!past || !drifts || faces.size != 2) return curve
        // Followed from an end moved onto the faces, not from the file's corner, which may lie off them at a face's border.
        val ends = (moved + listOf(from, to).filter { it !in moved }).map { it.position }
        val meeting = { followed: Boolean ->
            tried { sectionNear(faces[0].surface, faces[1].surface, from.position, section.size, tolerance, ends, followed) }
        }
        // Round a closed curve the branch through both ends is only followed: a search of the region about them may come
        // on another branch of the meeting, as of a gear tooth's flank with a round past the circle it was drawn on.
        // A file's edge whose corners stand off the line its faces touch along, along them, is nearer its ends than that line.
        val missed = { by: Curve -> ends.maxOf { by.point(by.parameter(it)).distanceTo(it) } }
        val traced = meeting(curve.period != null)?.takeIf { missed(it) <= missed(curve) } ?: return curve
        val (start, end) = traced.parameter(from.position) to traced.parameter(to.position)
        // An open meeting is turned to run from the start; a closed one, run round from it ([reEnd]), to pass nearer the edge's middle.
        val ahead = traced.period?.let { period ->
            val run = wrapped(end - start, 0.0, period)
            val farFrom = { middle: Double -> traced.point(middle).distanceTo(edge.midpoint) }
            farFrom(start + run / 2) <= farFrom(start + (run - period) / 2)
        } ?: (start <= end)
        return if (ahead) traced else (traced as? IntersectionCurve)?.reversed() ?: runBack(traced) ?: curve
    }

    /**
     * Every shortened edge keeps a length; lengths fall linearly with the blend's size, so the largest size that fits is
     * exact. Asked of the stretches, before an edge is made of any: one whose ends have passed each other has a
     * negative length to read here, and an [Edge] so made would fault when asked for a point's parameter.
     */
    private fun requireRoom() {
        val spans =
            contacts.filterKeys {
                it.first !in openBalls && it.first !in varying && it.first !in openBands && it.first !in varyingRims &&
                    it.first !in overRolls
            }
                .map { (key, stretch) -> key.first to stretch } +
                reEndings.toList()
        // An edge the blends either side take the whole of, meeting across it, has no length left and is gone ([MetAcross]).
        val met = reEndings.filterValues { abs(it.length) * it.curve.derivative(it.start).length <= tolerance.linear }.keys
        val crowded = spans.filter { (was, now) -> was !in met && now.reach <= tolerance.linear }
        val carried = joints.values.flatMapTo(LinkedHashSet()) { joint ->
            joint.ends.keys + joint.gone + joint.past?.all.orEmpty().flatMap { it.ends.keys + it.gone }
        }
        val rimLimits = rims.values.associateWith { it.limit(chosen.toSet(), carried) }
        val crowdedRims = rimLimits.filter { (rim, limit) -> limit - rim.size <= tolerance.linear }.keys
        if (crowded.isEmpty() && crowdedRims.isEmpty()) return
        val largest = spans.map { (was, now) -> (was.end - was.start) to now.length }
            .filter { (was, now) -> was > now }
            .map { (was, now) -> section.size * was / (was - now) } + rimLimits.values
        fail(
            FailureKind.INVALID_INPUT,
            Message.of(
                "the ${section.noun} is too large for these edges: it runs past ${crowded.size + crowdedRims.size} edges beside it",
            ),
            crowded.map { it.first.midpoint } + crowdedRims.map { it.edge.midpoint },
            fix =
            fitting(largest.min())?.takeIf { uniform }?.let { Message.say("use a ${section.noun} under {}", it) }
                ?: Message.of(if (uniform) "use a smaller ${section.noun}" else "use smaller sizes"),
        )
    }

    /**
     * [face] with each blended edge replaced by its contact line, each edge ended where the joints put it, and the links
     * between. A face whose one loop a ball rolled over a rim in the middle of its length takes apart, its rim and its
     * edge gone between where the ball comes to the rim and leaves it, is a face either side of that stretch.
     */
    private fun rebuilt(face: Face): List<Face> {
        if (!touched(face)) return listOf(face)
        // An edge whose blend touches the face at an apex only leaves no edge on it, but the links at its end still follow
        // on from the apex, as where a blend eases down to it ([EasedCorner]).
        // An edge two blends meet over leaves none, but the links at its end still follow on, whichever way the loop runs
        // along it: a face either side of it may reach its far end first.
        // A wall's edges a ball rolls over, and the rim it rolls on, are the blend's, not the wall's.
        val taken = overs?.takenOn(face).orEmpty()
        val kept = { use: Coedge -> use.edge !in gone && use.edge !in taken && !touchesAtApex(use.edge, face) }
        val rebuilt = RemadeLoops(face) { loop ->
            val coedges = loop.coedges
            val start = coedges.indexOfFirst(kept)
            if (start < 0) return@RemadeLoops null
            Loop(
                (coedges.drop(start) + coedges.take(start)).filter { it.edge !in taken }.fold(emptyList()) { made, use ->
                    val links = (joints[use.endVertex]?.links?.get(face) ?: past[use.endVertex]?.links?.get(face)).orEmpty()
                    // An edge a blend rolls on across leaves nothing to follow; one two blends meet over ([PartedCorner]) leaves
                    // the cut at its far end.
                    if (use.edge in gone) {
                        val over = joints[use.endVertex]?.gone?.contains(use.edge) == true
                        return@fold if (over) made + walk(made.last().endVertex, links) else made
                    }
                    if (touchesAtApex(use.edge, face)) return@fold made + walk(made.last().endVertex, links)
                    val replaced = replaced(use, face)
                    made + replaced + walk(replaced.endVertex, links)
                },
            )
        }
        return apart(face, rebuilt.loops).onEach(rebuilt::carryTo)
    }

    /** What takes the place of [use] on [face]: its blend's contact, the edge ended where the joints put it, or itself. */
    private fun replaced(use: Coedge, face: Face): Coedge {
        passedContact(use, face)?.let { return it }
        val blended = contactEdges[use.edge to face] ?: rims[use.edge]?.takeIf { it.edge.isClosed }?.contactOn(face)
        return balls[pastStrips[use.edge] ?: use.edge]?.takeIf { use.edge.isClosed }?.closedContactUse(face)
            ?: bands[use.edge]?.contactUse(face)
            ?: Coedge(blended ?: reEnded[use.edge] ?: use.edge, use.forward == runsAlongEdge(blended, use.edge, face))
    }

    /**
     * Where [use] runs along the far edge of a strip a fillet passes over, on [face], the face beyond the strip, the
     * fillet's contact there in its place, run the way [use] runs; null for any other edge.
     */
    private fun passedContact(use: Coedge, face: Face): Coedge? = passedOver.values.firstOrNull { it.past === use.edge }?.let { over ->
        val contact = contactEdges.getValue(over.edge to face)
        val from = use.startVertex.position
        Coedge(contact, contact.startVertex.position.distanceTo(from) < contact.endVertex.position.distanceTo(from))
    }

    /** [face] with [loops], or a face for each loop its one loop comes apart into, a stretch of its boundary gone ([rebuilt]). */
    private fun apart(face: Face, loops: List<Loop>): List<Face> {
        // A ball rolled over the rim of a hole in the face joins the hole's loop to the one round it: where the loops left
        // do not each close, they are chained anew from all their uses.
        val joined = loops.takeIf { it.size > 1 && it.any { loop -> !loop.chains() } }
            ?.let { chainedLoops(it.flatMap(Loop::coedges), emptyList()) }
        if (joined != null) return listOf(Face(face.surface, face.forward, joined, face.name, face.origins))
        val parted = loops.takeIf { face.loops.size == 1 && it.size == 1 && !it.single().chains() }
            ?.let { chainedLoops(it.single().coedges, emptyList()) }?.takeIf { it.size > 1 }
            ?: return listOf(Face(face.surface, face.forward, loops, face.name, face.origins))
        return disambiguated(parted.map { Face(face.surface, face.forward, listOf(it), face.name, face.origins) })
    }

    /** Whether each use starts where the one before it ends, round the loop. */
    private fun Loop.chains(): Boolean = coedges.indices.all { k -> coedges[k].endVertex === coedges[(k + 1) % coedges.size].startVertex }

    /** The face a blend sweeps along [edge] between [one] and [other]: its two contact edges and the ends the joints give it. */
    private fun sweptFace(edge: Edge, one: Face, other: Face, surface: Surface, forward: Boolean): Face {
        // A blend that closes to an apex on a face touches it at that point only, and has no contact edge there.
        val boundary = listOf(one, other).filterNot { touchesAtApex(edge, it) }.map { contactEdges.getValue(edge to it) } +
            joints.getValue(edge.startVertex).blendEnds.getValue(edge) +
            joints.getValue(edge.endVertex).blendEnds.getValue(edge)
        val patch = (surface as? Pipe)?.onContactArc(boundary, tolerance) ?: surface
        val loop = closedLoop(boundary, patch, forward)
        val faces = listOf(one.name.value, other.name.value).sorted()
        return Face(patch, forward, listOf(loop), FaceName(faces.joinToString("|", "$name[", "]")))
    }

    /** Swept faces that would share a name, as the pieces of a split edge, get an index ordered by position. */
    private fun named(faces: List<Face>): List<Face> = faces.groupBy { it.name }.flatMap { (base, same) ->
        if (same.size == 1) {
            same
        } else {
            same.sortedWith(compareBy({ it.bounds.minX }, { it.bounds.minY }, { it.bounds.minZ }))
                .mapIndexed { index, face -> Face(face.surface, face.forward, face.loops, FaceName("$base#$index")) }
        }
    }
}

// Past the ellipse's tightest bend the nearest ball on the full ellipse can lie outside the swept arc.
private fun Pipe.onContactArc(boundary: List<Edge>, tolerance: Tolerance): Pipe? {
    val path = spine as? Ellipse ?: return null
    if (varies) return null
    val end = boundary.drop(2).singleOrNull()?.curve as? Circle ?: return null
    val (a, b) = boundary
    val short = minOf(abs(path.major), abs(path.minor))
    val long = maxOf(abs(path.major), abs(path.minor))
    val sweeps = radius * long >= short * short && sweptTogether(a, b, tolerance)
    val ends = sweeps && listOf(a.start, a.end).any { path.point(it).distanceTo(end.frame.origin) <= tolerance.linear }
    return if (ends) copy(spine = path.asSpline(a.start, a.end, tolerance.linear)) else null
}

/** Whether [a] and [b] are arcs of two ellipses run through over the same angles, less than a whole turn. */
private fun sweptTogether(a: Edge, b: Edge, tolerance: Tolerance): Boolean {
    val arcs = a.curve is Ellipse && b.curve is Ellipse && a.start < a.end
    return arcs && a.end - a.start < TWO_PI && abs(a.start - b.start) <= tolerance.angular && abs(a.end - b.end) <= tolerance.angular
}

/** [limit], the size at which the blend stops fitting, to the nearest micrometre as a length; null when that is nothing. */
internal fun fitting(limit: Double): Message.Size? {
    val micrometres = round(limit * MICROMETRES_PER_MILLIMETRE).toLong()
    return if (micrometres <= 0) null else Message.Size.ExactLength(Real.of(Rational.of(micrometres, MICROMETRES_PER_MILLIMETRE.toLong())))
}

private const val MICROMETRES_PER_MILLIMETRE = 1000.0

/** The pairs of a blended face's boundary segments whose boxes met and were asked whether they cross: work, counted and never timed. */
internal object BlendWork {
    @Volatile
    var grooveFaces = 0L
        private set

    fun nearGroove(count: Int) {
        grooveFaces += count
    }

    @Volatile
    var sideJoinRetries = 0L
        private set

    fun sideJoinRetry() {
        sideJoinRetries++
    }

    @Volatile
    var cutWholeTries = 0L
        private set

    fun cutWholeTry() {
        cutWholeTries++
    }

    @Volatile
    var pastFacesSkips = 0L
        private set

    fun pastFacesSkip() {
        pastFacesSkips++
    }

    @Volatile
    var coneStops = 0L
        private set

    fun coneStop() {
        coneStops++
    }

    @Volatile
    var pairs = 0L
        private set

    fun count() {
        pairs++
    }

    /** The turns of faces round a corner found for blends, each a face's use of an edge arriving there and the next: counted, never timed. */
    @Volatile
    var turns = 0L
        private set

    fun turned(count: Int) {
        turns += count
    }

    /** The balls rolled along edges to find where a blend touches its faces: counted, never timed. */
    @Volatile
    var balls = 0L
        private set

    fun rolled() {
        balls++
    }

    /** The hollows round an inside corner closed off to be filled ([hollowAt]): counted, never timed. */
    @Volatile
    var hollows = 0L
        private set

    fun closedOff() {
        hollows++
    }
}

private fun curvedNotBuilt(edge: Edge, users: List<Pair<Face, Coedge>>): Nothing = fail(
    FailureKind.UNSUPPORTED_GEOMETRY,
    when {
        users.none { it.first.surface is Plane } ->
            "blends on edges between two curved faces are not built yet: they sweep a pipe along the curve"
        edge.curve is Ellipse ->
            "blends on edges where a plane meets a cylinder at a slant are not built yet: they sweep a pipe round an ellipse"
        edge.curve is Circle ->
            "blends on circular edges that end at corners are not built yet: their ends meet the next faces on a torus"
        else -> "blends on straight edges beside a curved face are not built yet: their corners meet that face on a cylinder"
    },
    listOf(edge.midpoint),
    users.map { it.first.name },
)

// Only the same edit watching the same fitted edges can reuse a try without missing a read of its accuracy.
private data class FilletAttempt(
    val body: Body,
    val picked: List<Edge>,
    val radius: Double,
    val name: String,
    val tolerance: Tolerance,
    val watch: BesideWatch?,
)

/** Why a blend of [edge], between [faces] that run smoothly into each other along it, is refused: there is nothing to [blend]. */
private fun smoothRefused(edge: Edge, faces: List<Face>, blend: String): Nothing {
    val between = faces.joinToString(" and ") { it.name.value }
    fail(
        FailureKind.INVALID_INPUT,
        "the edge between $between is smooth: its faces run into each other with no corner to $blend",
        listOf(edge.midpoint),
        faces.map { it.name },
        remedy = "pick an edge where two faces meet at an angle",
    )
}
