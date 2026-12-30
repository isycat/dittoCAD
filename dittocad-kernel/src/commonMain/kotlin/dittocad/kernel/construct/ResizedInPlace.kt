package dittocad.kernel.construct

import dittocad.kernel.boolean.coincident
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.checkOffsetFits
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.over
import kotlin.math.abs

/**
 * A fillet resized where it lies, as a face move is made: its faces made anew at the new radius between the faces they
 * round, every round rolled along one of them made anew between its own two after it ([RoundAnew]), and every other
 * face kept on its surface, its edges and corners met anew only where they touch a face made anew ([Resurfacing]).
 * Nothing else of the body is taken off or laid back, and the rounds are read only among the faces beside those made
 * anew: the work follows the faces the resize changes, however many other rounds the body has.
 */
internal object ResizedInPlace {
    /**
     * [faces] at [radius] in place. With [crossed], a round that crosses two others is rolled along them and ends where
     * its ball leaves each ([CrossedRounds]), every round beside it at its exact radius. Where it [runsOut], a round may
     * cross a face it only ends on, though it ran smoothly into it ([ShiftMove.parts]). Where [refilling], the patches a
     * file closes the corners at the fillets' ends with are filled anew ([CornerRefill]).
     */
    fun of(
        given: Body,
        faces: Set<FaceName>,
        radius: Double,
        tolerance: Tolerance,
        crossed: Boolean = false,
        runsOut: Boolean = false,
        refilling: Boolean = false,
        known: Map<FaceName, Round> = emptyMap(),
        filling: Boolean = false,
    ): Outcome<Body> {
        val worked = tolerance.over(given)
        val tries = ambientRoundTries()
        val key = tries?.let {
            val mode = RoundTries.InPlaceMode(crossed, runsOut, refilling, filling, known.mapValues { it.value.key() })
            RoundTries.InPlaceKey(given, faces, radius, tolerance.copy(beside = null), worked, mode)
        }
        key?.let { tries.inPlaceKept(it) }?.let { return it.outcome }
        val probe = TryProbe()
        val mode = RoundTries.InPlaceMode(crossed, runsOut, refilling, filling, emptyMap())
        val made = outcomeOf { compute(given, faces, radius, tolerance, Triple(mode, known, probe to key)) }
        if (key != null) tries.inPlacePut(key, RoundTries.InPlaceResult(made, probe.couldRunOut, probe.staticWallMiss))
        return made
    }

    private fun compute(
        given: Body,
        faces: Set<FaceName>,
        radius: Double,
        tolerance: Tolerance,
        context: Triple<RoundTries.InPlaceMode, Map<FaceName, Round>, Pair<TryProbe, RoundTries.InPlaceKey?>>,
    ): Body {
        val (mode, known, tracked) = context
        val (probe, key) = tracked
        val worked = tolerance.over(given)
        val refill = if (mode.refilling) CornerRefill(given, faces, worked).result() else null
        if (mode.refilling && refill == null) notBuilt(faces.first(), "a fillet no patch closes a corner of")
        val body = refill?.body ?: given
        val facesOf = facesOfEdges(body)
        val roundOf = reading(body, tolerance, mode.crossed, known)
        // A ball where three of the fillets meet at a corner is made anew at the new radius after them ([BallAnew]).
        val named = faces.mapNotNull { body.facesCalled(it).lastOrNull() }
        val (balls, patches) = cornerFaces(named, facesOf, roundOf, worked)
        val asked = (faces - balls.mapTo(LinkedHashSet()) { it.name } - patches.mapTo(LinkedHashSet()) { it.name }).map { name ->
            body.facesCalled(name).lastOrNull()?.let(roundOf) ?: notBuilt(name, "a face resized that is no fillet")
        }
        checkAskedStaticWallsFit(body, asked, radius, worked, Triple(faces to known, roundOf, probe))
        val continued = if (asked.size > 1) RoundSections(body, asked.associateBy { it.face }, radius, worked).continued() else body
        val corners = if (mode.crossed) PartedBalls.of(continued, asked, radius, roundOf, worked) else null
        if (corners != null && (corners.body !== continued || corners.rolled.isNotEmpty())) probe.crossedChanged = true
        val whole = balls.filter { corners?.roundOf(it) == null }
        val (filled, moved) = patches.partition { mode.filling }
        val selection = Selection(
            asked,
            whole,
            moved,
            mode.crossed,
            corners?.rolled.orEmpty(),
            mode.runsOut,
            refill?.patches.orEmpty() + filled,
            known,
            probe,
            key,
        )
        return roll(corners?.body ?: continued, faces, radius, tolerance, selection)
    }

    private fun cornerFaces(
        named: List<Face>,
        facesOf: Map<Edge, List<Face>>,
        roundOf: (Face) -> Round?,
        worked: Tolerance,
    ): Pair<List<Face>, List<Face>> {
        val nonRound = named.filter { it.surface !is Plane && roundOf(it) == null }
        val balls = nonRound.filter { BallAnew.sphereOf(it) != null }
        val patches = nonRound.filter { BallAnew.sphereOf(it) == null && cornerPatch(it, facesOf, roundOf, worked) }
        return balls to patches
    }

    /** Tracks whether [crossed] changed the move built, [runsOut] could differ, or a static curved wall failed to fit. */
    private class TryProbe {
        var crossedChanged: Boolean = false
        var couldRunOut: Boolean = false
        var staticWallMiss: Boolean = false
    }

    /**
     * Fails in O(asked) before section continuations, parted balls, and resurfacing when an asked round's new [radius]
     * cannot fit inside an unmoved non-round analytic curved wall (preserving torus [PinnedResize] at its minor radius).
     */
    private fun checkAskedStaticWallsFit(
        body: Body,
        asked: List<Round>,
        radius: Double,
        worked: Tolerance,
        context: Triple<Pair<Set<FaceName>, Map<FaceName, Round>>, (Face) -> Round?, TryProbe>,
    ) {
        val (selection, roundOf, probe) = context
        val (faces, known) = selection
        asked.filter { it.face !in known && radius > it.radius }.forEach { round ->
            val roundFace = body.facesCalled(round.face).lastOrNull() ?: return@forEach
            val mid = (round.rails.firstOrNull() ?: roundFace.edges.firstOrNull())?.midpoint ?: return@forEach
            val centre = mid - roundFace.normalAt(mid) * (if (round.arc.convex) round.radius else -round.radius)
            listOf(round.sides.first, round.sides.second).mapNotNull { side ->
                side.firstOrNull()?.let { body.facesCalled(it).lastOrNull() }
            }.filter { support ->
                support.name !in faces && roundOf(support) == null &&
                    (support.surface as? Torus)?.let { abs(it.minor - radius) <= worked.linear } != true
            }.forEach { support ->
                if (support.surface.signedDistance(centre) <= -round.radius / 2.0) {
                    probe.staticWallMiss = true
                    support.surface.checkOffsetFits(-radius)
                    probe.staticWallMiss = false
                }
            }
        }
    }

    /** The fillets of [body] as read; [parted] where one is crossed by others, which are rolled along it and are no sides of it. */
    private fun reading(body: Body, tolerance: Tolerance, parted: Boolean, known: Map<FaceName, Round>): (Face) -> Round? {
        val worked = tolerance.over(body)
        val read = { face: Face -> if (face.surface is Plane) null else known[face.name] ?: Rounds.roundOf(body, face.name, tolerance) }
        if (!parted) return read
        return { face ->
            read(face)?.let { round ->
                val rolledOn = { side: Face -> read(side)?.let { round.face in it.sides.first || round.face in it.sides.second } == true }
                val beside = (round.sides.first + round.sides.second).map(body::roundFace)
                val sides = bySurface(beside.filterNot(rolledOn), worked).map { side -> side.mapTo(LinkedHashSet()) { it.name } }
                if (sides.size == 2) Round(round.face, sides.first() to sides.last(), round.arc, round.rails, round.chain) else round
            }
        }
    }

    private data class Selection(
        val rounds: List<Round>,
        val balls: List<Face>,
        val patches: List<Face>,
        val crossed: Boolean,
        val corners: List<PartedBalls.Rolled>,
        val runsOut: Boolean,
        val refilled: List<Face>,
        val known: Map<FaceName, Round>,
        val probe: TryProbe,
        val key: RoundTries.InPlaceKey?,
    )

    private fun roll(body: Body, faces: Set<FaceName>, radius: Double, tolerance: Tolerance, selection: Selection): Body {
        val (asked, balls, patches) = selection
        val worked = tolerance.over(body)
        val facesOf = facesOfEdges(body)
        val beside = { face: Face -> face.edges.flatMap { edge -> facesOf.getValue(edge) }.filter { it !== face }.distinct() }
        val corners = selection.corners.associateBy { it.round.face }
        val read = reading(body, tolerance, selection.crossed, selection.known)
        val roundOf = { face: Face -> corners[face.name]?.round ?: read(face) }
        // A round that ends at a parted ball ends where that ball rolls on, whatever else rounds the walls it lies along.
        val crosses = { round: Round ->
            val face = body.roundFace(round.face)
            selection.crossed && beside(face).none { it.name in corners } && CrossedRounds.crosses(face, body, roundOf, worked)
        }
        val remade = remadeWith(body, asked + corners.values.map { it.round }, beside, roundOf, crosses)
        // A ball the resized fillets alone meet at, at their radius, is resized with them, named or not.
        val atCorners = atCornerBalls(asked, faces, body, facesOf, worked).filter { roundOf(it) == null }
        val patchAnew = patchesAnew(body, facesOf, worked)
        val remadeNames = remade.mapTo(LinkedHashSet()) { it.face }
        val remadeFaces = remade.map { body.roundFace(it.face) }
        val secondary = (remade - asked.toSet()).map { body.roundFace(it.face) }
        val keptBalls = secondaryBalls(secondary, faces + atCorners.map { it.name }, facesOf, roundOf, worked)
        val besideEdges = { face: Face ->
            val known = body.facesCalled(face.name).lastOrNull() ?: face
            known.edges.flatMap { edge -> facesOf[edge].orEmpty().filter { it !== known }.map { edge to it } }
        }
        val supports = asked.flatMapTo(LinkedHashSet()) { it.sides.first + it.sides.second } - remadeNames
        val closed = supports.mapNotNull { SeamedRound.of(body.roundFace(it), remadeNames, besideEdges, worked) }.associateBy { it.face }
        val requested = asked.associateBy { it.face }
        val kept = roundsBeside(remadeFaces, besideEdges, tolerance, worked, partingFrom(requested, roundOf, worked)) - selection.refilled
        val others = adjacentRounds(kept, remadeNames, besideEdges, worked, roundOf)
        val upgraded = closed.values + others.filterNot { it.face in closed }
        val support = { name: FaceName -> closed[name]?.support ?: body.roundFace(name) }
        val pinned = asked.mapNotNull { PinnedResize.of(body, it, requested, radius, worked) }.associateBy { it.face }
        val anew = upgraded + ordered(remade, asked).map { round ->
            val face = body.roundFace(round.face)
            checkNoSeam(face, facesOf)
            val between = round.sides.first.map(support) to round.sides.second.map(support)
            when {
                round.face in corners -> corners.getValue(round.face).let { RolledRound(face, between, worked, it.size, passing = it.near) }
                round in asked -> pinned[round.face]
                    ?: (selection.known[round.face]?.radius).let { own -> RolledRound(face, between, worked, own ?: radius, rolls = own) }
                !crosses(round) && cornerPatch(face, facesOf, roundOf, worked) -> patchAnew(face)
                else -> secondaryAnew(face, between, worked, selection)
            }
        } + patches.map(patchAnew) + selection.refilled.map { refilledAnew(it, body, facesOf, worked) } + (balls + atCorners).map { ball ->
            ballAnew(ball, facesOf, remadeNames, worked, radius)
        } + keptBalls.map { it.second }
        val crossedRounds = remade.filter(crosses)
        val moving = anew.mapTo(LinkedHashSet()) { it.face } + crossedRounds.map { it.face }
        anew.forEach { if (it is RolledRound) it.checkStaticWallsFit(moving) }
        val result = resurface(body, requested, radius, tolerance, Triple(anew, crossedRounds to pinned, selection to roundOf))
        val neighbours = (remadeFaces + patches + selection.refilled + balls + atCorners + keptBalls.map { it.first })
            .flatMapTo(LinkedHashSet()) { beside(it).map { face -> face.name } }
        checkPlanarHoles(result, body, neighbours, worked)
        return result
    }

    private fun secondaryAnew(face: Face, between: Pair<List<Face>, List<Face>>, worked: Tolerance, selection: Selection): RoundAnew {
        if (selection.crossed) selection.probe.crossedChanged = true
        return RoundAnew.of(face, between, worked, exact = selection.crossed)
    }

    private fun resurface(
        body: Body,
        requested: Map<FaceName, Round>,
        radius: Double,
        tolerance: Tolerance,
        plan: Triple<List<RoundAnew>, Pair<List<Round>, Map<FaceName, PinnedResize>>, Pair<Selection, (Face) -> Round?>>,
    ): Body {
        val (anew, details, context) = plan
        val (crossedRounds, pinned) = details
        val (selection, roundOf) = context
        if (crossedRounds.isNotEmpty()) selection.probe.crossedChanged = true
        val worked = tolerance.over(body)
        val rolling = rolling(body, requested, radius, worked, anew, selection.runsOut)
        val (whole, move) = parted(body, rolling, crossedRounds, roundOf, worked)
        val joined = if (pinned.isEmpty()) whole else EdgeCollapses(whole, pinned.values.map { it.rail }).result()
        val tries = ambientRoundTries()
        val reuseKey = tries?.takeIf { !selection.probe.crossedChanged && pinned.isEmpty() && selection.refilled.isEmpty() }?.let {
            RoundTries.ResurfaceKey(joined, selection.rounds.map(Round::key), anew.map(RoundAnew::face), radius, worked, selection.runsOut)
        }
        if (tries != null && reuseKey != null) {
            tries.resurfacedKept(reuseKey)?.let { kept ->
                selection.probe.couldRunOut = kept.couldRunOut
                return kept.outcome.orFail()
            }
        }
        RoundWork.inPlaceTries++
        val outcome = outcomeOf { Resurfacing(joined, move, tolerance).result() }
        selection.probe.couldRunOut = move.couldRunOut
        if (tries != null && reuseKey != null) tries.resurfacedPut(reuseKey, RoundTries.InPlaceResult(outcome, move.couldRunOut))
        return outcome.orFail()
    }

    private fun refilledAnew(patch: Face, body: Body, facesOf: Map<Edge, List<Face>>, worked: Tolerance): RefilledPatch {
        val around by lazy { facesAtVertices(body) }
        val beyond = patch.edges.associateWith { edge -> facesOf.getValue(edge).first { it !== patch } }
        return RefilledPatch(patch, beyond, around::getValue, worked)
    }

    /** How a corner patch is made anew between the faces beside it. */
    private fun patchesAnew(body: Body, facesOf: Map<Edge, List<Face>>, worked: Tolerance): (Face) -> BlendPatchAnew {
        val around by lazy { facesAtVertices(body) }
        return { patch ->
            val beside = patch.edges.map { edge -> edge to facesOf.getValue(edge).first { it !== patch } }
            BlendPatchAnew(patch, beside, around::getValue, worked)
        }
    }

    /**
     * The rounds made anew with [asked]: those rolled along a face made anew, each between it and another, after it, and so
     * on; and a file's rounds that one that [crosses] others runs on from.
     */
    private fun remadeWith(
        body: Body,
        asked: List<Round>,
        beside: (Face) -> List<Face>,
        roundOf: (Face) -> Round?,
        crosses: (Round) -> Boolean,
    ): List<Round> {
        val following = { rounds: List<Round> -> remadeRounds(rounds, body, beside, roundOf) }
        val written = { round: Round -> beside(body.roundFace(round.face)).filter { it.surface is BSplineSurface }.mapNotNull(roundOf) }
        return CrossedRounds.runOn(following(asked), crosses, written, following)
    }

    /** [body] and its [rolling] with the faces a ball rolls between made beside the [crossed] rounds. */
    private fun parted(
        body: Body,
        rolling: ShiftMove,
        crossed: List<Round>,
        roundOf: (Face) -> Round?,
        worked: Tolerance,
    ): Pair<Body, ShiftMove> {
        if (crossed.isEmpty()) return body to rolling
        val parted = CrossedRounds(body, rolling, roundOf, worked).parted(crossed.map { body.roundFace(it.face) })
        return parted.body to rolling.with(parted.anew, parted.sections)
    }

    private fun rolling(
        body: Body,
        asked: Map<FaceName, Round>,
        radius: Double,
        worked: Tolerance,
        anew: List<RoundAnew>,
        runsOut: Boolean = false,
    ): ShiftMove {
        val sections = if (asked.size > 1) RoundSections(body, asked, radius, worked) else null
        return ShiftMove(emptySet(), Vec3.ZERO, worked, body.bounds.size.length, anew = anew, sections = sections, runsOut = runsOut)
    }

    private fun checkNoSeam(face: Face, facesOf: Map<Edge, List<Face>>) {
        if (face.edges.any { edge -> facesOf.getValue(edge).all { it === face } }) {
            notBuilt(face.name, "a round closed on a seam edge")
        }
    }

    /** Rounds rolled along [asked] (and transitively along those), stopping before circling back to their supports. */
    private fun remadeRounds(asked: List<Round>, body: Body, beside: (Face) -> List<Face>, roundOf: (Face) -> Round?): List<Round> =
        generateSequence(asked to asked) { (known, fresh) ->
            val names = known.mapTo(LinkedHashSet()) { it.face }
            val supports = known.flatMapTo(LinkedHashSet()) { it.sides.first + it.sides.second }
            val more = fresh.flatMap { beside(body.roundFace(it.face)) }.distinct().filter { it.name !in names && it.name !in supports }
                .mapNotNull(roundOf).filter { round -> (round.sides.first + round.sides.second).any(names::contains) }
            if (more.isEmpty()) null else (known + more) to more
        }.last().first

    /** [rounds] in the order they are made anew: each after the rounds it runs between, those resized first where two run between each other. */
    private fun ordered(rounds: List<Round>, asked: List<Round>): List<Round> =
        generateSequence(emptyList<Round>() to rounds) { (placed, left) ->
            if (left.isEmpty()) return@generateSequence null
            val waiting = left.filterNot { it in asked }.mapTo(LinkedHashSet()) { it.face }
            val next = left.filter { round -> (round.sides.first + round.sides.second).none(waiting::contains) }
                .ifEmpty { left.filter { it in asked } }
            if (next.isEmpty()) notBuilt(left.first().face, "a round that runs between rounds made anew in turn")
            (placed + next) to (left - next.toSet())
        }.last().first

    /**
     * The ball [ball] made anew at [radius] after the rounds it lies between, every one of them among those [remade]:
     * pieces of one round, coincident, are one side of it.
     */
    private fun ballAnew(
        ball: Face,
        facesOf: Map<Edge, List<Face>>,
        remade: Set<FaceName>,
        tolerance: Tolerance,
        radius: Double,
    ): BallAnew {
        val sides = ballSides(ball, facesOf, tolerance)
        if (sides.size != BallAnew.SIDES || sides.flatten().any { it.name !in remade }) {
            notBuilt(ball.name, "a ball whose rounds are not all resized with it")
        }
        return BallAnew(ball, checkNotNull(BallAnew.sphereOf(ball)), sides, tolerance, radius)
    }

    /** Corner balls where only resized rounds meet at their shared radius, resized alongside them. */
    private fun atCornerBalls(
        asked: List<Round>,
        faces: Set<FaceName>,
        body: Body,
        facesOf: Map<Edge, List<Face>>,
        worked: Tolerance,
    ): List<Face> {
        val resized = asked.mapTo(LinkedHashSet()) { it.face }
        val neighboursOf = { face: Face -> face.edges.flatMap { edge -> facesOf.getValue(edge) }.filter { it !== face }.distinct() }
        return asked.flatMap { neighboursOf(body.roundFace(it.face)) }.distinct().filter { ball ->
            val sphere = BallAnew.sphereOf(ball)
            ball.name !in faces && ball.surface !is Plane && sphere != null &&
                asked.any { abs(it.radius - sphere.radius) <= maxOf(worked.linear, LOOSEST_FIT) } &&
                neighboursOf(ball).all { it.name in resized }
        }
    }

    /** Corner balls beside secondary rounds made anew at their own radius, re-placed where their three rounds then meet. */
    private fun secondaryBalls(
        secondary: List<Face>,
        skip: Set<FaceName>,
        facesOf: Map<Edge, List<Face>>,
        roundOf: (Face) -> Round?,
        tolerance: Tolerance,
    ): List<Pair<Face, BallAnew>> = secondary.flatMap { face ->
        face.edges.flatMap { edge -> facesOf.getValue(edge) }.filter { it !== face }
    }.distinct().mapNotNull { ball ->
        val sphere = BallAnew.sphereOf(ball) ?: return@mapNotNull null
        val smooth = ball.name !in skip && ball.surface !is Plane && roundOf(ball) == null &&
            ball.edges.all { edge ->
                facesOf.getValue(edge).firstOrNull { it !== ball }?.let { smoothAlong(edge, ball, it, tolerance) } == true
            }
        val sides = if (smooth) ballSides(ball, facesOf, tolerance) else return@mapNotNull null
        if (sides.size != BallAnew.SIDES || sides.flatten().any { it.name in skip }) return@mapNotNull null
        ball to BallAnew(ball, sphere, sides, tolerance)
    }

    private fun ballSides(ball: Face, facesOf: Map<Edge, List<Face>>, tolerance: Tolerance): List<List<Face>> =
        ball.edges.mapNotNull { edge -> facesOf.getValue(edge).firstOrNull { it !== ball } }.distinct()
            .fold(emptyList()) { groups, side ->
                val at = groups.indexOfFirst { coincident(it.first(), side, tolerance) }
                if (at < 0) {
                    groups.plusElement(listOf(side))
                } else {
                    groups.mapIndexed { index, group -> if (index == at) group + side else group }
                }
            }

    /** Whether [face] is a file's patch with three edges, one for each of the rounds meeting at the corner, running smoothly into each. */
    private fun cornerPatch(face: Face, facesOf: Map<Edge, List<Face>>, roundOf: (Face) -> Round?, tolerance: Tolerance): Boolean {
        if (face.surface !is BSplineSurface || face.edges.size != BallAnew.SIDES) return false
        val across = face.edges.map { edge -> edge to (facesOf.getValue(edge).firstOrNull { it !== face } ?: return false) }
        return across.map { it.second }.distinct().size == BallAnew.SIDES &&
            across.all { (edge, other) -> smoothAlong(edge, face, other, tolerance) && roundOf(other) != null }
    }

    private fun notBuilt(face: FaceName, what: String): Nothing = notBuiltInPlace(face, what)
}

/**
 * Whether a face across an end edge of a round among [asked] is a piece of the run that round is a piece of, which keeps
 * the radius the run had: the two part at their joint.
 */
private fun partingFrom(asked: Map<FaceName, Round>, roundOf: (Face) -> Round?, worked: Tolerance): (Edge, Face, Face) -> Boolean =
    { edge, round, other ->
        val had = asked[round.name]?.radius
        had != null && !lengthwise(edge, round, other, worked) && roundOf(other)?.let { abs(it.radius - had) <= worked.linear } == true
    }

/**
 * The rounds beside [remadeFaces], the ones made anew, that keep their radius and are made anew all the same, each running
 * smoothly into the one beside it at both ends of their edge: one the resized one parts from ([parted]), and a file's
 * B-spline that lies loosely on the edge, for its corners to meet where the round it stands for does, not where it sags.
 */
private fun roundsBeside(
    remadeFaces: List<Face>,
    besideEdges: (Face) -> List<Pair<Edge, Face>>,
    tolerance: Tolerance,
    worked: Tolerance,
    parted: (Edge, Face, Face) -> Boolean,
): List<Face> {
    val names = remadeFaces.mapTo(LinkedHashSet()) { it.name }
    val loose = { edge: Edge, face: Face ->
        face.surface is BSplineSurface && edge.curve is Circle && (face.strays[edge] ?: 0.0) > tolerance.linear
    }
    val smooth = { edge: Edge, one: Face, other: Face ->
        listOf(edge.startVertex.position, edge.endVertex.position).all { p ->
            one.normalAt(p).distanceTo(other.normalAt(p)) <= worked.linear.coerceAtLeast(ShiftMove.SMOOTH)
        }
    }
    return remadeFaces.flatMap { round ->
        besideEdges(round).filter { (edge, other) ->
            other.name !in names && smooth(edge, round, other) && (loose(edge, other) || parted(edge, round, other))
        }.map { it.second }
    }.distinct()
}

/**
 * [kept], rounds beside those made anew, [remadeNames], each rolled anew at its own radius between its two sides: those it
 * reads as a round between, or, where it reads as none, the faces it runs smoothly into along its length. One without two
 * sides, or that no ball rolls along, is left as it lies.
 */
private fun adjacentRounds(
    kept: List<Face>,
    remadeNames: Set<FaceName>,
    besideEdges: (Face) -> List<Pair<Edge, Face>>,
    worked: Tolerance,
    roundOf: (Face) -> Round?,
): List<RoundAnew> = kept.mapNotNull { round ->
    val read = roundOf(round)?.let { it.sides.first + it.sides.second }
    val beside = besideEdges(round).filter { (edge, other) ->
        other.name !in remadeNames && (read?.contains(other.name) ?: lengthwise(edge, round, other, worked))
    }.map { it.second }.distinct()
    bySurface(beside, worked).takeIf { it.size == 2 }?.let { (one, other) ->
        outcomeOf { RolledRound(round, one to other, worked) }.orNull()
    }
}

private fun Body.roundFace(name: FaceName): Face = facesCalled(name).lastOrNull() ?: notBuiltInPlace(name, "a missing fillet support")

private fun notBuiltInPlace(face: FaceName, what: String): Nothing =
    fail(FailureKind.UNSUPPORTED_GEOMETRY, "$what is not resized in place yet", faces = listOf(face))

/** Refuses [result] if a planar neighbour in [neighbours] has an inner hole that escaped its outer loop where it lay inside before. */
private fun checkPlanarHoles(result: Body, body: Body, neighbours: Set<FaceName>, worked: Tolerance) {
    val crossed = neighbours.firstOrNull { name ->
        val before = body.facesCalled(name).lastOrNull()?.takeIf { it.surface is Plane && it.loops.size > 1 } ?: return@firstOrNull false
        val after = result.faceCalled(name)?.takeIf { it.surface is Plane && it.loops.size == before.loops.size }
            ?: return@firstOrNull false
        val outerIndex = before.loops.indices.maxBy { loopBounds(before.loops[it]).size.length }
        val outerAfter = Face(after.surface, after.forward, listOf(after.loops[outerIndex]), after.name)
        val outerBefore = Face(before.surface, before.forward, listOf(before.loops[outerIndex]), before.name)
        val axes = holeProbeAxes(after.surface as Plane, outerAfter.edges, worked)
        after.loops.indices.any { index ->
            index != outerIndex && after.loops[index].coedges.any { coedge ->
                edgeProbePoints(coedge.edge, axes, outerAfter.edges, worked).any { point ->
                    outerAfter.locate(point, worked) != Containment.INSIDE && outerBefore.locate(point, worked) == Containment.INSIDE
                }
            }
        }
    }
    if (crossed != null) notBuiltInPlace(crossed, "a resize whose boundary reaches a hole in a face beside it")
}

private fun loopBounds(loop: Loop): Aabb = loop.coedges.map { it.edge.bounds }.reduce(Aabb::union)

private fun holeProbeAxes(plane: Plane, outerEdges: List<Edge>, worked: Tolerance): List<Vec3> =
    listOf(plane.frame.x, plane.frame.y) + outerEdges.mapNotNull { edge ->
        (edge.curve as? Line)?.let { line -> (plane.frame.z cross line.direction).takeIf { it.length > worked.angular }?.normalized() }
    }

private fun edgeProbePoints(edge: Edge, axes: List<Vec3>, outerEdges: List<Edge>, worked: Tolerance): List<Vec3> {
    val radial = (edge.curve as? Circle)?.let { circle ->
        outerEdges.mapNotNull { other ->
            val target = (other.curve as? Circle)?.frame?.origin ?: return@mapNotNull null
            (target - circle.frame.origin).takeIf { it.length > worked.linear }?.normalized()
        }
    }.orEmpty()
    val params = edge.curve.outermost(axes + radial, edge.start, edge.end)
    return listOf(edge.startVertex.position, edge.midpoint) + params.map(edge.curve::point)
}
