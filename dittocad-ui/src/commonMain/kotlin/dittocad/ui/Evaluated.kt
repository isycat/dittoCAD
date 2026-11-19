package dittocad.ui

import dittocad.kernel.math.Transform
import dittocad.model.document.DrawingId
import dittocad.model.document.PartId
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
) {
    /** [this] with [parts] for its own, all else as it is. */
    fun withParts(parts: Map<PartId, Session.PartResult>) = Evaluated(parts, time, drawings, making, placing, placedAhead)

    /** [this] with its parts placed as the view [seen] from draws them, those [before] placed so kept ([placedAhead]). */
    fun placedFrom(seen: Pair<Transform?, PartId>, before: Evaluated? = null) = Evaluated(
        parts,
        time,
        drawings,
        making,
        placing,
        placedAhead(parts.keys.toList(), parts, placing?.joined?.placements.orEmpty(), seen, before?.placedAhead),
    )
}
