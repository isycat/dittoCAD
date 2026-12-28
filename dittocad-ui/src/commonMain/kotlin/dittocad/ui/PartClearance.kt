package dittocad.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Transform
import dittocad.kernel.topology.PlacedSolid
import dittocad.kernel.topology.SolidIndex
import dittocad.kernel.topology.SurfaceClearance
import dittocad.kernel.topology.SurfaceGap
import dittocad.model.document.PartId
import dittocad.viewport.Annotation
import dittocad.viewport.InPart
import dittocad.viewport.MeshPlacing
import dittocad.viewport.Nearest
import dittocad.viewport.Scene
import dittocad.viewport.drawnPlacement

internal fun Session.partClearance(): Nearest? {
    val (a, b) = partsToJoin() ?: return null
    val placements = joined().placements
    fun placed(part: PartId) = PartClearance.Part(resultOf(part), placements[part] ?: Transform.IDENTITY)
    val visible = if (view.hidden.isEmpty()) null else PartClearance.Visible(view.shown, view.drawing, a, b)
    return clearance.of(placed(a), placed(b), visible)?.takeIf { it.distance > Tolerance.DEFAULT.linear }
}

internal fun Session.partClearanceText(): String? = partClearance()?.let { Units.onModel.length(it.distance) }

internal fun Session.partClearanceShown(): List<Annotation> = partClearance()?.let {
    listOf(Annotation.Span(it.from, it.to, null, Units.onModel.length(it.distance)))
}.orEmpty()

internal class PartClearance(private val evaluations: Evaluations) {
    data class Part(val result: Session.PartResult, val at: Transform)

    data class Visible(val scene: Scene, val drawing: Drawing, val a: PartId, val b: PartId) {
        @OptIn(InPart::class, MeshPlacing::class)
        fun solids(part: PartId) = SolidIndex(
            drawing.bodiesOf(part).mapNotNull { id ->
                val index = scene.indexOf(id.value) ?: return@mapNotNull null
                PlacedSolid(scene.bodies[index].body, scene.drawnPlacement(index) ?: Transform.IDENTITY)
            },
        )
    }

    private data class Request(val a: Part, val b: Part, val visible: Visible?)

    private class Answer(val gap: SurfaceGap?, val measured: Int)

    private var asked: Request? = null
    private var shown: Pair<Request, Answer>? by mutableStateOf(null)

    var measured = 0
        private set

    fun of(a: Part, b: Part, visible: Visible?): Nearest? {
        val request = Request(a, b, visible)
        if (asked != request) {
            asked = request
            evaluations.runAside({ measure(request) }) { answer ->
                measured += answer.measured
                if (asked === request) shown = request to answer
            }
        }
        return shown?.takeIf { it.first == request }?.second?.gap?.let { Nearest(it.distance, it.from, it.to, exact = true) }
    }

    private fun measure(request: Request): Answer {
        val (a, b, visible) = request
        val search = SurfaceClearance()
        val best = if (visible == null) {
            search.between(a.result.solids, b.result.solids, a.at, b.at)
        } else {
            search.between(visible.solids(visible.a), visible.solids(visible.b), Transform.IDENTITY, Transform.IDENTITY)
        }
        return Answer(best, search.measured)
    }
}
