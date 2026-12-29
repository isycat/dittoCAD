package dittocad.ui

import dittocad.kernel.math.Vec3
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPointId
import dittocad.model.evaluation.SolvedSketch
import dittocad.model.evaluation.point

/** Where every point of [solved] is in the model: flat ones on its plane, free ones off it at their heights. */
fun pointsInModel(solved: SolvedSketch?): Map<SketchPointId, Vec3> =
    solved?.geometry?.points?.keys?.associateWith { solved.frame.toWorld(checkNotNull(solved.geometry.at(it))) }.orEmpty()

/** [sketch]'s free points, off its plane. */
fun freePointsOf(sketch: SketchDefinition?): Set<SketchPointId> = sketch?.points?.filter { it.free }?.mapTo(HashSet()) { it.id }.orEmpty()

/** [sketch]'s lines with a free end, which run off its plane and are drawn and picked in 3D. */
fun freeLinesOf(sketch: SketchDefinition?): List<SketchCurve.Line> {
    val free = freePointsOf(sketch)
    return sketch?.curves?.filterIsInstance<SketchCurve.Line>()?.filter { it.start in free || it.end in free }.orEmpty()
}

/** Whether [item] of [sketch] is off its plane: a free point, or a line with a free end. */
fun isFree(sketch: SketchDefinition?, item: SketchItem): Boolean = when (item) {
    is SketchItem.Point -> item.id in freePointsOf(sketch)
    is SketchItem.Curve -> freeLineOf(sketch, item.id) != null
    else -> false
}

/** Line [id] of [sketch], looked up by its id, where it has a free end; else null. */
internal fun freeLineOf(sketch: SketchDefinition?, id: dittocad.model.document.SketchCurveId): SketchCurve.Line? {
    val line = sketch?.curvesById?.get(id) as? SketchCurve.Line ?: return null
    val points = sketch.pointsById
    return line.takeIf { points[it.start]?.free == true || points[it.end]?.free == true }
}
