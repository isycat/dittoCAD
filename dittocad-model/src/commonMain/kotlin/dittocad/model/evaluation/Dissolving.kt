package dittocad.model.evaluation

import dittocad.code.units.Dimension
import dittocad.kernel.math.Transform
import dittocad.model.document.BlendFeature
import dittocad.model.document.CodeFeature
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.DraftFeature
import dittocad.model.document.ElementId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceConstraintFeature
import dittocad.model.document.FaceDeleteFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceRotation
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.ImportedFeature
import dittocad.model.document.LoftFeature
import dittocad.model.document.MirrorFeature
import dittocad.model.document.Part
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.document.PlaneCutFeature
import dittocad.model.document.PlaneReference
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RevolveFeature
import dittocad.model.document.RotationAxis
import dittocad.model.document.ShellFeature
import dittocad.model.document.SketchFeature
import dittocad.model.document.SweepFeature

/**
 * The part with [element] dissolved (regression case 248): what it held, its features and the elements in it, put in its
 * place in what holds it, and the element gone. Each stays where it stood: where the element's location carried what
 * it held, that carry is added to theirs, an element's location, or the numbers a feature places itself by. Each keeps its
 * order among the others held there, at the element's place among those beside it. What it held now acts with what is
 * beside it, as anything there does.
 */
fun Part.dissolving(element: ElementId): Part {
    val held = elements.filter { it.parent == element }.map { it.id }.toSet()
    val lifted = lifting(element, held, features.filter { it.element == element }.map { it.id }.toSet())
    return lifted.copy(elements = lifted.elements.filterNot { it.id == element })
}

/**
 * The definition moved by [by], three lengths: every point it places itself by, its origin, a plane's or a line's
 * point, a sketch's place on a principal plane, a plane or line frozen in numbers. What it reads from other geometry, a
 * face, a sketch, a plane, follows that geometry as it is, so it moves with it already.
 */
internal fun FeatureDefinition.movedBy(by: List<String>): FeatureDefinition =
    placedBy(by).frozenCarried(Transform.translation(Locating.vectorOf(by, Dimension.LENGTH, emptyMap())))

private fun FeatureDefinition.placedBy(by: List<String>): FeatureDefinition = when (this) {
    is ExtrudeFeature -> if (profile is ProfileDefinition.Drawn) {
        copy(origin = plus(origin, by))
    } else {
        this
    }
    is CodeFeature -> copy(origin = plus(origin, by))
    is ConstructionFeature -> copy(datum = datum.movedBy(by))
    is SketchFeature -> sketch.takeIf { listOf(it.on, it.face, it.faceLink, it.parent, it.fixed).all { place -> place == null } }
        ?.let { copy(sketch = it.copy(origin = plus(it.origin, by))) } ?: this
    is MirrorFeature -> copy(plane = plane.movedBy(by))
    is PlaneCutFeature -> copy(plane = plane.movedBy(by))
    is PatternFeature -> (placement as? Placement.Around)?.let { copy(placement = it.copy(origin = plus(it.origin, by))) }
        ?: this
    is ShellFeature -> this
    is DraftFeature -> copy(plane = plane.movedBy(by))
    // A sweep and a loft stand where their sketches and faces do.
    is SweepFeature, is LoftFeature -> this
    is ImportedFeature -> copy(origin = plus(origin, by))
    // An instance stands where its element does, wherever the instance is listed.
    // A rotation about a line through a point moves with that point; about the model's geometry, it follows that.
    is FaceMoveFeature -> copy(
        rotations = rotations.map { rotation ->
            (rotation.about as? RotationAxis.Principal)?.let { rotation.copy(about = it.copy(origin = plus(it.origin, by))) } ?: rotation
        },
    )
    is FaceConstraintFeature, is FaceDeleteFeature, is BlendFeature, is RevolveFeature -> this
}

private fun Datum.movedBy(by: List<String>): Datum = when (this) {
    is Datum.Plane -> copy(origin = plus(origin, by))
    is Datum.Line -> copy(origin = plus(origin, by))
    is Datum.Point -> copy(origin = plus(origin, by))
    is Datum.ThroughPoints -> copy(points = points.map { plus(it, by) })
    // On a face, it follows the face; fixed, it is carried as frozen numbers are.
    is Datum.OnFace, is Datum.Fixed, is Datum.OnAxis, is Datum.FixedLine, is Datum.AtAngle, is Datum.Between, is Datum.Centroid,
    is Datum.Through,
    -> this
}

private fun PlaneReference.movedBy(by: List<String>): PlaneReference = when (this) {
    is PlaneReference.Principal -> copy(origin = plus(origin, by))
    is PlaneReference.Construction, is PlaneReference.Face, is PlaneReference.Fixed -> this
}

/** [point] and [by] added, axis by axis, as expressions, exactly: `a + (b)`, or either alone where the other is nothing. */
internal fun plus(point: List<String>, by: List<String>): List<String> = point.zip(by) { a, b ->
    when {
        isNothing(b) -> a
        isNothing(a) -> b
        else -> "$a + ($b)"
    }
}

/** Whether [expression] is written as a length of nothing. */
internal fun isNothing(expression: String): Boolean = expression.trim().let { it == "0 mm" || it == "0" || it == "0mm" }
