package dittocad.model.evaluation

import dittocad.code.Checked
import dittocad.code.units.Dimension
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.DraftFeature
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FixedPlane
import dittocad.model.document.MirrorFeature
import dittocad.model.document.PlaneCutFeature
import dittocad.model.document.PlaneReference
import dittocad.model.document.SketchFeature

// Planes and lines frozen as numbers are kept in the coordinates of the element they stand in, as every other place is,
// so they go where that element goes.

/** This definition with every plane and line it holds frozen in numbers carried by [move]; the rest as it is. */
internal fun FeatureDefinition.frozenCarried(move: Transform): FeatureDefinition = when (this) {
    is SketchFeature -> sketch.fixed?.let { copy(sketch = sketch.copy(fixed = it.carried(move))) } ?: this
    is ExtrudeFeature -> (extent as? Extent.UpToFixed)?.let { copy(extent = Extent.UpToFixed(it.plane.carried(move))) } ?: this
    is MirrorFeature, is PlaneCutFeature, is DraftFeature ->
        (planeHeld as? PlaneReference.Fixed)?.let { reading(PlaneReference.Fixed(it.plane.carried(move))) } ?: this
    else -> this
}

/** [point], where each of its three is a plain length; null where any is written otherwise, as one typed is. */
internal fun plainPoint(point: List<String>): Vec3? = point.map { expression ->
    val quantity = (evaluateExpression(expression, emptyMap()) as? Checked.Accepted)?.value ?: return null
    quantity.value.takeIf { quantity.dimension == Dimension.LENGTH && it.isFinite() } ?: return null
}.let { (x, y, z) -> Vec3(x, y, z) }

/** This frozen plane carried by [move]. */
internal fun FixedPlane.carried(move: Transform): FixedPlane = copy(
    origin = move.point(origin.vector()).listed(),
    x = move.direction(x.vector()).listed(),
    normal = move.direction(normal.vector()).listed(),
)

private fun List<Double>.vector() = Vec3(this[0], this[1], this[2])

private fun Vec3.listed() = listOf(x, y, z)
