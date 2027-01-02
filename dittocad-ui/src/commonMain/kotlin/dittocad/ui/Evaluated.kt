package dittocad.ui

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Transform
import dittocad.model.document.Document
import dittocad.model.document.DrawingId
import dittocad.model.document.PartId
import dittocad.model.evaluation.EditedMap
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Problem
import dittocad.model.evaluation.edited
import kotlin.time.Duration

/** Every part's result, how long the run that made them took, and how much of it went on evaluating them, meshing apart. */
internal class Evaluated(
    val parts: Map<PartId, Session.PartResult>,
    val time: Duration,
    val drawings: Map<DrawingId, Session.MadeDrawing> = emptyMap(),
    val making: Duration = Duration.ZERO,
    val placing: JointPlacing? = null,
    /** The other parts' volumes placed as the window draws them, by the engine with the evaluation. */
    val placedAhead: Map<PartId, PlacedAhead> = emptyMap(),
    /**
     * What every part takes up, placed as the view it was placed for draws them ([everyPartsBounds]), and that view: found
     * with the evaluation a document opens with, which frames it, and for any other only where asked for.
     */
    val framing: Pair<SeenFrom, Lazy<Aabb?>>? = null,
    /**
     * What the next evaluation carries on from ([Session.evaluate]): the document evaluated, null where [parts] are not
     * its evaluation as made, and of its parts those made as their features make them and the mirror images.
     */
    document: Document? = null,
    val made: Map<PartId, Session.PartResult> = emptyMap(),
    val mirrored: Map<PartId, Session.PartResult> = emptyMap(),
    /** Whether it was evaluated at rest, never as a step of a drag: every part's result then is ([Session.PartResult.atRest]). */
    val atRest: Boolean = false,
    // The evaluation these parts were edited from, if they were ([EditedMap]): what was found of the others carried on.
    previous: Evaluated? = null,
    // The parts not at rest, where known already: those of the evaluation these parts are another form of.
    unsettled: Set<PartId>? = null,
) {
    /**
     * The document evaluated: the one asked for, or, where the numbers the evaluation solved links to were written into
     * it as it was shown, that one, which it is the evaluation of as well.
     */
    var document: Document? = document
        internal set

    /**
     * The parts made again for this evaluation, those of [previous] standing as they were; null where that is not known.
     * An evaluation only placed again ([placedFrom]) has those of the evaluation it places.
     */
    val partsChanged: Set<PartId>? = previous?.let { if (it.parts === parts) it.partsChanged else partsChangedSince(it) }

    /**
     * The parts whose results are not as opening the document shows them ([Session.PartResult.atRest]): those a step of
     * a drag made, which the evaluation at rest after it makes again. Carried on from [previous] for the parts made again
     * alone, never found by going through every part but where nothing is known of what was made.
     */
    val unsettled: Set<PartId> = unsettled ?: previous?.let { before ->
        partsChanged?.let { changed ->
            if (changed.isEmpty()) before.unsettled else before.unsettled - changed + changed.filter { parts[it]?.atRest == false }
        }
    } ?: parts.filterValues { !it.atRest }.keys

    val provisional: Boolean = this.unsettled.any { parts[it]?.evaluation?.provisional == true }

    // Each part's result by its id's text: a part looked up by its id in [parts] boxes the id, once for every part of a
    // large file each time it is drawn (the RC buggy's 642 at each step of a drag, 2026-11-20). Made with the result,
    // behind the window; carried on from [previous] where only some parts changed.
    private val byText: Map<String, Session.PartResult> = previous?.let { earlier ->
        partsChangedSince(earlier)?.let { changed -> earlier.byText.edited(changed.associate { it.value to parts[it] }) }
    } ?: HashMap<String, Session.PartResult>(parts.size * 2).also { made -> parts.forEach { (id, result) -> made[id.value] = result } }

    /**
     * The parts whose results are not [earlier]'s: none where these are its parts, those the edit that made these of its
     * changed ([EditedMap]); null where that is not known, when any may differ.
     */
    fun partsChangedSince(earlier: Evaluated?): Set<PartId>? = when {
        earlier == null -> null
        earlier.parts === parts -> emptySet()
        else -> (parts as? EditedMap)?.changedFrom(earlier.parts)
    }

    // The parts [now] places otherwise than [earlier], where it is [earlier] with only theirs changed; null where not known.
    private fun placedSince(earlier: Map<PartId, Transform>, now: Map<PartId, Transform>): Set<PartId>? = when {
        earlier === now -> emptySet()
        else -> (now as? EditedMap)?.changedSince(earlier)
    }

    /** Part [part]'s result; null where it has none. */
    fun resultOf(part: PartId): Session.PartResult? = byText[part.value]

    /** [this] with [parts] for its own, all else as it is but where the parts take up. */
    fun withParts(parts: Map<PartId, Session.PartResult>) =
        Evaluated(parts, time, drawings, making, placing, placedAhead, unsettled = unsettled)

    /**
     * [this] with part [id]'s result [result] in its place, and that part left to be made again at rest ([unsettled]):
     * what the next evaluation carries on from is as it was.
     */
    fun withResult(id: PartId, result: Session.PartResult) = Evaluated(
        parts.edited(mapOf(id to result)), time, drawings, making, placing, placedAhead, framing, document, made, mirrored,
        atRest, this, unsettled + id,
    )

    /** [this] with its parts placed as the view [seen] from draws them, those [before] placed so kept ([placedAhead]). */
    fun placedFrom(seen: SeenFrom, before: Evaluated? = null): Evaluated {
        val placements = placing?.joined?.placements.orEmpty()
        // Only the parts changed or placed elsewhere since [before] are placed anew. The others stand where the assembly
        // places them, wherever the view stands: a view put elsewhere places again only the part seen from, as it was and
        // as it is (PERF-67).
        val reseen = before?.framing?.first?.let { was -> if (was == seen) emptySet() else setOf(was.seenAs, seen.seenAs) }
        val changed = partsChangedSince(before)?.let { made ->
            placedSince(before?.placing?.joined?.placements.orEmpty(), placements)?.let { placed ->
                reseen?.let { made + placed + it }
            }
        }
        val placed = placedAhead(parts.keys, parts, placements, seen, before?.placedAhead, changed)
        // Asked for only as a document opens, to frame it: every part looked at once, there and then, behind the window; a
        // drag's every step looked at every part for a box nothing read (PERF-60).
        val bounds = lazy { boundsSeen(parts, placements, seen, placed) }
        if (before == null) bounds.value
        val framing = seen to bounds
        return Evaluated(parts, time, drawings, making, placing, placed, framing, document, made, mirrored, atRest, this, unsettled)
    }
}

/**
 * The failures in [result] of each part that has any, shown: the part being edited's but those only paused, which are
 * not filed (report 693). A part without one is left out: a map and a list for each of the RC buggy's 642 parts, made
 * at each step of a drag, held nothing (2026-11-20).
 */
internal fun Session.failedOf(result: Evaluated): Map<PartId, List<Problem>> {
    val kept = failedKept
    // Where only some parts were made anew since the failures were last found, those alone, and the part being edited
    // then and now, are looked at again: every part of the RC buggy's was, at each step of a chamfer's drag (2026-11-27).
    val changed = kept?.let { if (result.parts === it.parts) emptySet() else (result.parts as? EditedMap)?.changedSince(it.parts) }
    val failed = HashMap<PartId, List<Problem>>()
    if (kept != null && changed != null) {
        failed.putAll(kept.failed)
        for (id in changed + active + kept.active) {
            val problems = result.parts[id]?.let { problemsOf(id, it) }.orEmpty()
            if (problems.isEmpty()) failed.remove(id) else failed[id] = problems
        }
    } else {
        for ((id, it) in result.parts) problemsOf(id, it).takeIf { it.isNotEmpty() }?.let { failed[id] = it }
    }
    failedKept = FailedKept(result.parts, active, failed)
    return failed
}

/** The failures of part [id] in its result [it], shown: the part being edited's but those only paused. */
private fun Session.problemsOf(id: PartId, it: Session.PartResult): List<Problem> {
    PartsLooked.count++
    return if (id == active && it.evaluation === evaluation) failedProblems() else it.evaluation.problems
}

/** The failures [failed] found in the results [parts], [active] the part being edited as they were found. */
internal class FailedKept(val parts: Map<PartId, Session.PartResult>, val active: PartId, val failed: Map<PartId, List<Problem>>)

/**
 * [this], where a step of a drag made part [id] fail, with [good], its last result that built, in its place, marked
 * with the step's own refusal alone: the part keeps its shape while the pointer is past where it builds, and what failed
 * only for want of what the step took away says nothing until the drag is let go there.
 */
internal fun Evaluated.keptGood(id: PartId, good: Session.PartResult?): Evaluated {
    if (good == null) return this
    val refused = resultOf(id)?.takeIf { !it.holds } ?: return this
    return withResult(id, good.withEvaluation(good.evaluation.withProblemsOnly(refusalOf(refused.evaluation))))
}

// The problems of the first step in [evaluation]'s order that failed: what the others failed for.
private fun refusalOf(evaluation: Evaluation): List<Problem> {
    val first = evaluation.order.firstOrNull { step -> evaluation.problems.any { it.feature == step } }
        ?: return evaluation.problems
    return evaluation.problems.filter { it.feature == first }
}

// [this] with [problems] in place of its own, all else as it is.
private fun Evaluation.withProblemsOnly(problems: List<Problem>) = Evaluation(
    order, bodies, parameters, outcomes, tools, problems, elementBodies, sketches, scripts, featureBodies, datums,
    scriptHandles, derived, frames, reads, materials, givenColours, faceMakers, placed, orders, inOrder, joins, links, acted, provisional,
    regionProblems,
)
