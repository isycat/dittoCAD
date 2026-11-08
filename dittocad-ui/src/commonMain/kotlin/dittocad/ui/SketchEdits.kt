package dittocad.ui

import dittocad.model.document.ExtrudeOperation
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPlane
import dittocad.model.document.SketchPointId
import dittocad.numbers.Notation
import dittocad.numbers.Precision

/**
 * Makes a sketch on the flat [face], or with none on [plane] through [origin], in the element being edited, and opens it
 * facing the view.
 */
fun Session.newSketch(face: FaceReference? = null, plane: SketchPlane = SketchPlane.XY, origin: List<String> = SketchDefinition().origin) {
    val name = freeName("sketch", document.features.map { it.name })
    val (next, id) = document.adding(name, FeatureDefinition.Sketch(SketchDefinition(plane, origin, face)), element = view.editing)
    change(next)
    openSketch(id)
}

/** Opens [sketch] for editing in place, the view turned to look straight at its plane. */
fun Session.openSketch(sketch: FeatureId) {
    view.select(Selection.Feature(sketch))
    view.sketch.open(sketch)
    evaluation.sketches[sketch]?.let { view.turning = it.frame.z }
}

/** Sweeps [sketch]'s regions into a new body, in the element the sketch is in, and selects that feature. */
fun Session.extrudeSketch(sketch: FeatureId) {
    view.sketch.open(null)
    val name = freeName("extrusion", document.features.map { it.name })
    val element = document.feature(sketch).element
    val (next, id) = document.adding(
        name,
        FeatureDefinition.Extrude(ProfileDefinition.Sketched(sketch), DEPTH, operation = ExtrudeOperation.NewBody),
        element = element,
    )
    change(next)
    view.select(Selection.Feature(id))
}

/**
 * Changes sketch [feature] as [change] says, from where it is solved now: an edit, and what solving does after it,
 * start from the shape on screen.
 */
fun Session.editSketch(feature: FeatureId, change: (SketchDefinition) -> SketchDefinition) = update(feature) { current ->
    val definition = (current.definition as FeatureDefinition.Sketch).sketch
    val geometry = evaluation.sketches[feature]?.geometry
    val settled = if (geometry == null) {
        definition
    } else {
        definition.copy(
            points = definition.points.map { point -> geometry.points[point.id]?.let { point.copy(x = it.x, y = it.y) } ?: point },
            curves = definition.curves.map { curve -> geometry.radii[curve.id]?.let { curve.withRadius(it) } ?: curve },
        )
    }
    current.copy(definition = FeatureDefinition.Sketch(change(settled)))
}

private fun SketchCurve.withRadius(radius: Double): SketchCurve = when (this) {
    is SketchCurve.Circle -> copy(radius = radius)
    is SketchCurve.Arc -> copy(radius = radius)
    is SketchCurve.Line -> this
}

/**
 * The sketch without [items] and what depends on them: a curve's constraints go with it, a point takes the curves
 * drawn through it, and points no remaining curve uses go too, with their constraints.
 */
fun SketchDefinition.without(items: List<SketchItem>): SketchDefinition {
    val gonePoints = items.filterIsInstance<SketchItem.Point>().map { it.id }.toSet()
    val goneCurves =
        items.filterIsInstance<SketchItem.Curve>().map { it.id }.toSet() +
            curves.filter { curve -> pointsOf(curve).any { it in gonePoints } }.map { it.id }
    val keptCurves = curves.filterNot { it.id in goneCurves }
    val used = keptCurves.flatMap(::pointsOf).toSet()
    val keptPoints = points.filter { it.id in used }
    val known = keptPoints.map { it.id }.toSet() + SketchPointId.ORIGIN
    return copy(
        points = keptPoints,
        curves = keptCurves,
        constraints = constraints.filter { constraint -> refersOnlyTo(constraint, known, keptCurves.map { it.id }.toSet()) },
    )
}

/** The points [curve] is drawn through. */
fun pointsOf(curve: SketchCurve): List<SketchPointId> = when (curve) {
    is SketchCurve.Line -> listOf(curve.start, curve.end)
    is SketchCurve.Circle -> listOf(curve.centre)
    is SketchCurve.Arc -> listOf(curve.centre, curve.start, curve.end)
}

private fun refersOnlyTo(constraint: SketchConstraint, points: Set<SketchPointId>, curves: Set<SketchCurveId>): Boolean =
    when (constraint) {
        is SketchConstraint.Coincident -> constraint.a in points && constraint.b in points
        is SketchConstraint.Horizontal -> constraint.line in curves
        is SketchConstraint.Vertical -> constraint.line in curves
        is SketchConstraint.Parallel -> constraint.a in curves && constraint.b in curves
        is SketchConstraint.Perpendicular -> constraint.a in curves && constraint.b in curves
        is SketchConstraint.Equal -> constraint.a in curves && constraint.b in curves
        is SketchConstraint.OnCurve -> constraint.point in points && constraint.curve in curves
        is SketchConstraint.Tangent -> constraint.line in curves && constraint.curve in curves
        is SketchConstraint.Fixed -> constraint.point in points
        is SketchConstraint.Distance -> constraint.a in points && constraint.b in points
        is SketchConstraint.HorizontalDistance -> constraint.a in points && constraint.b in points
        is SketchConstraint.VerticalDistance -> constraint.a in points && constraint.b in points
        is SketchConstraint.Radius -> constraint.curve in curves
    }

/** A size as a dimension starts out: the length now, to a hundredth of a millimetre, which the solver then holds. */
fun startingSize(length: Double): String = HUNDREDTHS.length(length)

// How deep an extrusion of a sketch starts, and the finest step a new dimension starts at, through the one formatter.
private const val DEPTH = "10 mm"
private val HUNDREDTHS = Notation(precision = Precision(decimals = 2, significant = 1, finest = 2))
