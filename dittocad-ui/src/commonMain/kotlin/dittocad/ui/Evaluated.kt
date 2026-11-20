package dittocad.ui

import dittocad.kernel.math.Aabb
import dittocad.model.document.DrawingId
import dittocad.model.document.PartId
import dittocad.model.evaluation.Problem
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
    /** What every part takes up, placed as the view it was placed for draws them ([everyPartsBounds]), and that view. */
    val framing: Pair<SeenFrom, Aabb?>? = null,
) {
    // Each part's result by its id's text: a part looked up by its id in [parts] boxes the id, once for every part of a
    // large file each time it is drawn (the RC buggy's 642 at each step of a drag, 2026-11-20). Made with the result,
    // behind the window.
    private val byText: Map<String, Session.PartResult> = HashMap<String, Session.PartResult>(parts.size * 2).also { made ->
        parts.forEach { (id, result) -> made[id.value] = result }
    }

    /** Part [part]'s result; null where it has none. */
    fun resultOf(part: PartId): Session.PartResult? = byText[part.value]

    /** [this] with [parts] for its own, all else as it is but where the parts take up. */
    fun withParts(parts: Map<PartId, Session.PartResult>) = Evaluated(parts, time, drawings, making, placing, placedAhead)

    /** [this] with its parts placed as the view [seen] from draws them, those [before] placed so kept ([placedAhead]). */
    fun placedFrom(seen: SeenFrom, before: Evaluated? = null): Evaluated {
        val placements = placing?.joined?.placements.orEmpty()
        val placed = placedAhead(parts.keys, parts, placements, seen, before?.placedAhead)
        return Evaluated(parts, time, drawings, making, placing, placed, seen to boundsSeen(parts, placements, seen, placed))
    }
}

/**
 * The failures in [result] of each part that has any, shown: the part being edited's but those only paused, which are
 * not filed (report 693). A part without one is left out: a map and a list for each of the RC buggy's 642 parts, made
 * at each step of a drag, held nothing (2026-11-20).
 */
internal fun Session.failedOf(result: Evaluated): Map<PartId, List<Problem>> {
    val failed = HashMap<PartId, List<Problem>>()
    for ((id, it) in result.parts) {
        val problems = if (id == active && it.evaluation === evaluation) failedProblems() else it.evaluation.problems
        if (problems.isNotEmpty()) failed[id] = problems
    }
    return failed
}
