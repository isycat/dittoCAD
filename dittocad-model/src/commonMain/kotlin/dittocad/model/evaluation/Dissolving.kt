package dittocad.model.evaluation

import dittocad.model.document.Datum
import dittocad.model.document.ElementId
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.Part
import dittocad.model.document.Placement
import dittocad.model.document.PlaneReference
import dittocad.model.document.ProfileDefinition

/**
 * The part with [element] dissolved (owner report 248): what it held, its features and the elements in it, put in its
 * place in what holds it, and the element gone. Each stays where it stood: where the element's origin moved what it
 * held, that origin is added to theirs, an element's origin, or the numbers a feature places itself by. Each keeps its
 * order among the others held there, at the element's place among those beside it. What it held now acts with what is
 * beside it, as anything there does.
 */
fun Part.dissolving(element: ElementId): Part {
    val gone = element(element)
    val by = gone.origin.takeIf { origin -> origin.any { !isNothing(it) } }
    return copy(
        elements = elements.filterNot { it.id == element }.map { held ->
            if (held.parent != element) {
                held
            } else {
                held.copy(
                    parent = gone.parent,
                    priority = gone.priority + held.priority,
                    origin =
                    by?.let { plus(held.origin, it) } ?: held.origin,
                )
            }
        },
        features = features.map { held ->
            if (held.element != element) {
                held
            } else {
                held.copy(
                    element = gone.parent,
                    priority = gone.priority + held.priority,
                    definition = by?.let { held.definition.movedBy(it) } ?: held.definition,
                )
            }
        },
    )
}

/**
 * The definition moved by [by], three lengths: every point it places itself by, its origin, a plane's or a line's
 * point, a sketch's place on a principal plane. What it reads from other geometry, a face, a sketch, a plane, follows
 * that geometry as it is, so it moves with it already.
 */
internal fun FeatureDefinition.movedBy(by: List<String>): FeatureDefinition = when (this) {
    is FeatureDefinition.Extrude -> if (profile is ProfileDefinition.Rectangle || profile is ProfileDefinition.Circle) {
        copy(origin = plus(origin, by))
    } else {
        this
    }
    is FeatureDefinition.Code -> copy(origin = plus(origin, by))
    is FeatureDefinition.Construction -> copy(datum = datum.movedBy(by))
    is FeatureDefinition.Sketch -> sketch.takeIf { listOf(it.on, it.face, it.faceLink, it.parent, it.fixed).all { place -> place == null } }
        ?.let { copy(sketch = it.copy(origin = plus(it.origin, by))) } ?: this
    is FeatureDefinition.Mirror -> copy(plane = plane.movedBy(by))
    is FeatureDefinition.PlaneCut -> copy(plane = plane.movedBy(by))
    is FeatureDefinition.Pattern -> (placement as? Placement.Around)?.let { copy(placement = it.copy(origin = plus(it.origin, by))) }
        ?: this
    is FeatureDefinition.Shell -> this
    is FeatureDefinition.Draft -> copy(origin = plus(origin, by))
    // A sweep stands where its sketches do.
    is FeatureDefinition.Sweep -> this
    // A STEP file's solids stand where the file put them, whatever holds them.
    is FeatureDefinition.PressPull, is FeatureDefinition.Blend, is FeatureDefinition.Revolve, is FeatureDefinition.Imported -> this
}

private fun Datum.movedBy(by: List<String>): Datum = when (this) {
    is Datum.Plane -> copy(origin = plus(origin, by))
    is Datum.Line -> copy(origin = plus(origin, by))
    is Datum.Point -> copy(origin = plus(origin, by))
    is Datum.ThroughPoints -> copy(points = points.map { plus(it, by) })
    // On a face, it follows the face; fixed, it stays where the face it was linked to lay.
    is Datum.OnFace, is Datum.Fixed -> this
}

private fun PlaneReference.movedBy(by: List<String>): PlaneReference = when (this) {
    is PlaneReference.Principal -> copy(origin = plus(origin, by))
    is PlaneReference.Construction, is PlaneReference.Face, is PlaneReference.Fixed -> this
}

/** [point] and [by] added, axis by axis, as expressions, exactly: `a + (b)`, or either alone where the other is nothing. */
private fun plus(point: List<String>, by: List<String>): List<String> = point.zip(by) { a, b ->
    when {
        isNothing(b) -> a
        isNothing(a) -> b
        else -> "$a + ($b)"
    }
}

/** Whether [expression] is written as a length of nothing. */
private fun isNothing(expression: String): Boolean = expression.trim().let { it == "0 mm" || it == "0" || it == "0mm" }
