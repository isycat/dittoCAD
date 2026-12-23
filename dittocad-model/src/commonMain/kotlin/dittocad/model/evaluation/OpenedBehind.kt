package dittocad.model.evaluation

import dittocad.kernel.construct.CutStart
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.topology.Body
import dittocad.model.document.BodyId
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Operation
import dittocad.model.document.TargetMode

/**
 * How far behind the plane it is drawn in [definition] begins, cutting these bodies by [tool]: at the plane, or, drawn on a
 * plane touching the wall of a hollow, out in the hollow, so it opens there and leaves no cavity closed off ([CutStart]).
 */
internal fun Watched.openedBehind(definition: ExtrudeFeature, tool: Body, frame: Frame, distance: Double, tolerance: Tolerance): Double {
    if (definition.extent is Extent.ThroughAll) return 0.0
    val scope = (definition.operation as? Operation.Cut)?.targets ?: return 0.0
    val start = if (distance < 0.0) Frame(frame.origin, frame.x, -frame.y) else frame
    val found = LinkedHashMap<BodyId, Double>()
    havingVolumes("hollows touched by ${start.origin} along ${start.z} $scope") { id, volume ->
        val cut = id !in scope.exclude && (scope.mode == TargetMode.INFERRED || id in scope.include)
        val behind = if (cut) {
            CutStart.behind(volume.solid, volume.standingTool(tool), volume.standingPlane(start), tolerance)
        } else {
            null
        }
        behind?.also { found[id] = it } != null
    }
    return found.values.maxOrNull() ?: 0.0
}
