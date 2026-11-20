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
    /** [this] with [parts] for its own, all else as it is but where the parts take up. */
    fun withParts(parts: Map<PartId, Session.PartResult>) = Evaluated(parts, time, drawings, making, placing, placedAhead)

    /** [this] with its parts placed as the view [seen] from draws them, those [before] placed so kept ([placedAhead]). */
    fun placedFrom(seen: SeenFrom, before: Evaluated? = null) = Evaluated(
        parts,
        time,
        drawings,
        making,
        placing,
        placedAhead(parts.keys.toList(), parts, placing?.joined?.placements.orEmpty(), seen, before?.placedAhead),
        seen to boundsSeen(parts, placing?.joined?.placements.orEmpty(), seen),
    )
}

/** Each part's failures in [result], shown: the part being edited's but those only paused, which are not filed (report 693). */
internal fun Session.failedOf(result: Evaluated): Map<PartId, List<Problem>> =
    result.parts.mapValues { (id, it) -> if (id == active && it.evaluation === evaluation) failedProblems() else it.evaluation.problems }
