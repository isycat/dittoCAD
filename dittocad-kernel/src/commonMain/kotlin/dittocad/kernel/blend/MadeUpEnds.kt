package dittocad.kernel.blend

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Heals
import dittocad.kernel.construct.OneSeam
import dittocad.kernel.construct.SMOOTH_NORMALS
import dittocad.kernel.construct.creasesSince
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.facesSince
import dittocad.kernel.topology.heldOn
import dittocad.kernel.topology.holds
import dittocad.kernel.topology.over
import kotlin.math.abs

/**
 * The flat ends and sides of its cutter that a fillet of [radius] of [edges] called [name] left standing in the part made of
 * [body]:
 * none of them is a face of the part's or of the fillet's own. A fillet ends on the part's faces, so each is taken off
 * and the faces round it, the fillet's among them, run on until they meet, as they do round a face deleted ([Heals]).
 */
internal class MadeUpEnds(
    private val body: Body,
    private val edges: List<Edge>,
    private val radius: Double,
    private val name: String,
    private val tolerance: Tolerance,
) {
    /** As nearly as [body]'s own edges and corners meet, which those of faces run on do no nearer. */
    private val fit = tolerance.over(body)

    /** [made] with any cutter end closed ([off]), and refusing a 180-degree folded cutter side when [checkFolds] is set. */
    fun cleaned(made: Outcome<Body>, checkFolds: Boolean = true): Outcome<Body> = when (made) {
        is Outcome.Done -> outcomeOf { off(made.value).let { if (checkFolds) it.withoutCutterFolds(body, name) else it } }
        is Outcome.Failed -> made
    }

    /**
     * [made] with any cutter end closed or run on ([offOrGoneOn]), falling back to [cutWhole] or [hollowFilled] where
     * [made] failed or still leaves a side of its cutter folded back at 180 degrees, and refusing if a fold remains.
     */
    fun finished(made: Outcome<Body>, cutWhole: () -> Body?): Body {
        val tooLarge = (made as? Outcome.Failed)?.failure?.kind == FailureKind.INVALID_INPUT
        val refused = edges.singleOrNull()?.takeIf { made is Outcome.Failed }
        val whole = (if (tooLarge) cutWhole() else null)?.takeUnless { it.foldsCutter(body, name) }
            ?: refused?.let { body.hollowFilled(it, Section.Round(radius), name, tolerance) }
                ?.takeUnless { it.foldsCutter(body, name) }
        val result = whole ?: offOrGoneOn(made.orFail())
        return result.withoutCutterFolds(body, name)
    }

    /**
     * [made] without them ([off]), or, where one edge's still shows some, run on past the edge ([CarriedCut.goneOn], [hollowFilled]).
     * One whose run ends at a tip is made for that first ([TipEnd]): the faces round its ends never close over them.
     */
    fun offOrGoneOn(made: Body): Body {
        val toTip = if (made.showsCutter(body, name)) TipEnd(body, edges, radius, name, tolerance).made() else null
        if (toTip != null && !toTip.foldsCutter(body, name)) return toTip
        val left = off(made)
        val alone = edges.singleOrNull()?.takeIf { left.showsCutter(body, name) }
        val round = Section.Round(radius)
        val next = alone?.let {
            CarriedCut.goneOn(body, it, round, name, tolerance)?.takeUnless { cut -> cut.foldsCutter(body, name) }
                ?: body.hollowFilled(it, round, name, tolerance)?.takeUnless { cut -> cut.foldsCutter(body, name) }
        } ?: OverLowWalls(body, edges, radius, name, tolerance)
            .takeIf { left.showsCutter(body, name) }?.made()?.takeUnless { it.foldsCutter(body, name) }
        return next ?: left
    }

    /** Close over a folded end before clipping it, only where no side of the cutter or new crease remains. */
    fun cleanClosure(made: Body): Body? = off(made).takeUnless { it.keepsCutter(body, name) || it.creasesSince(body).isNotEmpty() }

    /**
     * [made] without them. Those that touch each other are taken off together. Where the faces round them do not close,
     * or the fillet would draw back from its edge to meet them ([keepsFillet]), they stay.
     */
    fun off(made: Body): Body {
        if (made === body) return made
        val groups = groups(standing(made)).filter(::atOneEnd).ifEmpty { return made }
        val without = groups.fold(made) { left, group -> closed(left, group) ?: left }
        if (stands(made, without)) return without
        return groups.fold(made) { left, group -> closed(left, group)?.takeIf { stands(made, it) } ?: left }
    }

    // One end after another is asked for again where all at once do not stand: what was closed and judged then is kept.
    private val closings = LinkedHashMap<Pair<Body, List<Face>>, Body?>()
    private val verdicts = LinkedHashMap<Body, Boolean>()

    /** Whether [closed] stands for [made]: the fillet still there, on its own piece of a split edge, and no new fault. */
    private fun stands(made: Body, closed: Body): Boolean = verdicts.getOrPut(closed) {
        keepsFillet(made, closed) && closed.keepsOtherPieces(body, edges, tolerance) && isCleaner(made, closed)
    }

    /** Whether the faces run on to close [closed] bound it without faults [made] did not have, as an edge drawn across another. */
    private fun isSound(made: Body, closed: Body): Boolean = closed === made || BodyCheck.wholeSince(closed, listOf(body), fit)

    /**
     * [isSound], and where [closed] is so only as nearly as the part's own edges meet, with no crease more than [made]: a
     * fillet may end aslant on a face, but one that misses it as well does not end there.
     */
    private fun isCleaner(made: Body, closed: Body): Boolean = closed === made || BodyCheck.wholeSince(closed, listOf(body), tolerance) ||
        (isSound(made, closed) && !creasedMore(made, closed))

    private fun creasedMore(made: Body, closed: Body): Boolean = closed.creasesSince(made).size > made.creasesSince(closed).size

    private fun standing(made: Body): List<Face> = made.facesSince(body).filter(::isEnd)

    /** Whether [face] is one of the cutter's ends and sides, and not a face of the part's as well, merged with one in its plane. */
    private fun isEnd(face: Face): Boolean = face.name.value.startsWith(name) && roleOf(face.name) in ENDS && !face.answersTo(body)

    /** What [face] was on the cutter. */
    private fun roleOf(face: FaceName): String = face.value.substringBefore('~').substringAfterLast(']').removePrefix(name)

    /**
     * Whether the faces of [group] are what one end of the fillet can leave of its cutter: each of its sides once, and one
     * of its two ends. Otherwise the cutter was left standing along the part, which the faces round it do not close over,
     * and each way of taking some of them off is another search.
     */
    private fun atOneEnd(group: List<Face>): Boolean = group.map { roleOf(it.name) }.let { roles ->
        roles.distinct().size == roles.size && !roles.containsAll(BOTH_ENDS)
    }

    private fun groups(ends: List<Face>): List<List<Face>> = ends.fold(emptyList()) { groups, end ->
        val corners = cornersOf(end)
        val (touching, apart) = groups.partition { group -> group.any { cornersOf(it).any(corners::contains) } }
        apart + listOf(touching.flatten() + end)
    }

    private fun cornersOf(face: Face) = face.edges.flatMapTo(LinkedHashSet()) { listOf(it.startVertex, it.endVertex) }

    /**
     * [made] without the ends [group]: by the one edge the two faces round them meet in ([OneSeam]), or by the fewest of
     * them the faces round close over, as closing over one may close over the others too, and taking more of them moves
     * faces that need not. Null where none closes over them all.
     */
    private fun closed(made: Body, group: List<Face>): Body? {
        val asked = made to group
        if (asked !in closings) closings[asked] = closedAnew(made, group)
        return closings[asked]
    }

    private fun closedAnew(made: Body, group: List<Face>): Body? {
        val names = group.map { it.name }
        // Where two faces alone lie round them, those meet in one edge: taking some of the ends off could leave a piece of it doubled.
        val ends = made.faces.filterTo(LinkedHashSet()) { it.name in names }
        OneSeam(made, ends, fit).result()?.takeIf { isSound(made, it) }?.let { return it }
        return subsets(names).firstNotNullOfOrNull { some ->
            Heals.closedOver(made, some, tolerance)?.takeIf { left -> left.faces.none { it.name in names } }
        }
    }

    /** The parts of [names] with any in them, the fewest first. */
    private fun subsets(names: List<FaceName>): Sequence<Set<FaceName>> =
        (1..names.size).asSequence().flatMap { count -> chosen(names, count) }

    private fun chosen(names: List<FaceName>, count: Int): Sequence<Set<FaceName>> = when {
        count == 0 -> sequenceOf(emptySet())
        names.size < count -> emptySequence()
        else -> chosen(names.drop(1), count - 1).map { it + names.first() } + chosen(names.drop(1), count)
    }

    /**
     * Whether [closed] still has every other face of [made], and the fillet gave up no more of its own area than the ends
     * taken off had, or gave it up beside its edges' ends alone ([goesAsFar]): it may end aslant on the faces it now
     * meets, but one that draws back along its edge to reach them is no fillet of that edge.
     */
    private fun keepsFillet(made: Body, closed: Body): Boolean {
        val left = closed.faces.flatMapTo(LinkedHashSet()) { it.origins + it.name }
        return made.faces.all { it.name in left || isEnd(it) } &&
            (givenUp(made, closed, ends = false) <= givenUp(made, closed, ends = true) || goesAsFar(made, closed))
    }

    private fun givenUp(made: Body, closed: Body, ends: Boolean): Double = areaOf(made, ends) - areaOf(closed, ends)

    /**
     * Whether the fillet comes as near every end of its [edges] in [closed] as in [made], but for the ball's radius it may
     * end aslant by, and no piece of those edges stands again. One whose boundary runs back along itself has drawn back
     * all the same: past where it turns it is a spike of no width. So has one that leaves a crease more than there was.
     */
    private fun goesAsFar(made: Body, closed: Body): Boolean {
        if (creasedMore(made, closed)) return false
        val had = made.edges.toSet()
        val stands = closed.edges.filter { it !in had }.any { piece -> edges.any { it.distanceTo(piece.midpoint) <= fit.linear } }
        val (was, now) = roundOf(made) to roundOf(closed)
        val spiked = now.any { edge -> now.any { it !== edge && it.distanceTo(edge.midpoint) <= fit.linear } }
        return !stands && !spiked && edges.flatMap { listOf(it.startVertex, it.endVertex) }.distinct().all { end ->
            val before = was.minOfOrNull { it.distanceTo(end.position) } ?: return false
            now.any { it.distanceTo(end.position) <= before + radius }
        }
    }

    /** The edges of the fillet's own faces in [of]. */
    private fun roundOf(of: Body): Set<Edge> =
        of.faces.filter { it.name.value.startsWith(name) && !isEnd(it) }.flatMapTo(LinkedHashSet()) { it.edges }

    /** The area of the fillet's faces in [of], or of its cutter's [ends] there. */
    private fun areaOf(of: Body, ends: Boolean): Double =
        of.faces.filter { it.name.value.startsWith(name) && isEnd(it) == ends }.sumOf { abs(it.measure.area) }

    private companion object {
        val BOTH_ENDS = setOf(".low", ".high")

        /** What a cutter's ends and sides are called after the fillet they cut. */
        val ENDS =
            setOf(".low", ".high", ".first", ".second", ".past.top", ".past.bottom")
    }
}

/** Whether this, a fillet called [name] of [body], keeps a flat end or side of what cut it, which lies on no face of the part. */
internal fun Body.showsCutter(body: Body, name: String): Boolean = facesSince(body).any { face ->
    face.name.value.startsWith(name) && CUTTER_SIDE.containsMatchIn(face.name.value) && !face.answersTo(body)
}

/** Whether this keeps such a face by its own name, whatever the faces are called that a blend's name says it runs between. */
internal fun Body.keepsCutter(body: Body, name: String): Boolean = facesSince(body).any { it.isCutterSide(body, name) }

/**
 * The edges new to this fillet called [name] of [body] where a face of its cutter meets another face folded back at
 * 180 degrees, leaving a thin fin along it. A flat end that meets its neighbours at an angle is not folded.
 */
internal fun Body.cutterFolds(body: Body, name: String): List<Edge> {
    val sides = facesSince(body).filter { it.isCutterSide(body, name) }.ifEmpty { return emptyList() }
    return sides.asSequence().flatMap { it.edges.asSequence() }.distinct().filter { edge ->
        !body.holds(edge) && facesOn(edge).let { pair ->
            pair.size == 2 && (pair[0].normalAtMiddleOf(edge) + pair[1].normalAtMiddleOf(edge)).length <= SMOOTH_NORMALS
        }
    }.toList()
}

/** Whether this fillet called [name] of [body] leaves a face of its cutter folded back at 180 degrees against another face. */
internal fun Body.foldsCutter(body: Body, name: String): Boolean = cutterFolds(body, name).isNotEmpty()

internal const val CUTTER_FOLD_MESSAGE = "the fillet leaves a side of its cutter folded back against the solid"

/** This fillet outcome with any cutter end closed ([MadeUpEnds.off]), and refusing folded cutter sides when [checkFolds] is set. */
internal fun Outcome<Body>.cleanedOf(
    body: Body,
    radii: Map<Edge, Double>,
    name: String,
    tolerance: Tolerance,
    checkFolds: Boolean = true,
): Outcome<Body> {
    val maxRadius = radii.values.maxOrNull() ?: return this
    return MadeUpEnds(body, radii.keys.toList(), maxRadius, name, tolerance).cleaned(this, checkFolds)
}

/** This fillet called [name] of [body], or a refusal where a side of its cutter stays folded back against the solid. */
internal fun Body.withoutCutterFolds(body: Body, name: String): Body {
    val folds = cutterFolds(body, name)
    if (folds.isEmpty()) return this
    val sides = folds.flatMap { facesOn(it) }.map { it.name }.distinct()
    fail(FailureKind.UNSUPPORTED_GEOMETRY, CUTTER_FOLD_MESSAGE, folds.map { it.midpoint }, sides)
}

/** Whether this face is an end or side of the cutter for the fillet called [name], not a face of [body]. */
private fun Face.isCutterSide(body: Body, name: String): Boolean =
    this.name.value.startsWith(name) && CUTTER_SIDE.containsMatchIn(this.name.outsideBrackets()) && !answersTo(body)

/**
 * This, a fillet called [name] of [body], without what it cut off past the faces its ball rolled on: the pieces come loose
 * that keep a side of the cutter and nothing of the round. One of no more pieces than [body] is left as it is.
 */
internal fun Body.withoutCutOff(body: Body, name: String): Body {
    if (shells.size <= body.shells.size) return this
    val (off, kept) = shells.partition { piece -> Body(piece).showsCutter(body, name) && piece.none { it.name.value.startsWith("$name[") } }
    return if (off.isEmpty() || kept.isEmpty()) this else Body(kept.flatten(), motion)
}

/** Whether this face is called as one of [body]'s, or was made of one. */
private fun Face.answersTo(body: Body): Boolean = body.faceCalled(name) != null || origins.any { body.faceCalled(it) != null }

/** This, a fillet called [name] of [body], where [made] is none, where this keeps nothing of its cutter, or where [made] folds its cutter and this does not; null otherwise. */
internal fun Body.insteadOf(made: Outcome<Body>, body: Body, name: String): Body? = takeIf {
    made is Outcome.Failed || !showsCutter(body, name) ||
        ((made as Outcome.Done).value.foldsCutter(body, name) && !foldsCutter(body, name))
}

/**
 * Whether this, a fillet of [edges] of [body] cut away or filled in whole, shows any of the round, or took a face beside
 * every edge away whole, as a ledge lower than the round, with no wall of the cut left: without, it made nothing.
 */
internal fun Body.hasRoundOf(body: Body, edges: List<Edge>, name: String): Boolean {
    val shown = edges.any { edge ->
        val round = body.facesOn(edge).map { it.name.value }.sorted().joinToString("|", "$name[", "]")
        faces.any { it.name.value.startsWith(round) }
    }
    if (shown || faces.any { it.name.value.startsWith("$name.") }) return shown
    return edges.all { edge -> body.facesOn(edge).any { facesAnswering(it.name).isEmpty() } }
}

/** This name without the faces it says in brackets, whose own names, as an extrusion's sides', may read like a cutter's. */
private fun FaceName.outsideBrackets(): String = value.fold(0 to "") { (depth, said), char ->
    when (char) {
        '[' -> depth + 1 to said
        ']' -> depth - 1 to said
        else -> depth to (if (depth == 0) said + char else said)
    }
}.second

/** What the ends and sides of a section swept along an edge, and of a wedge carried past it, are called after the fillet. */
private val CUTTER_SIDE = Regex("""\.(start|end|side\d+|low|high|first|second|past\.(top|bottom|side\d+))(~|#|$)""")
