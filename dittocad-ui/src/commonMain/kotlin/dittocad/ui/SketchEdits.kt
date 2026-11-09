package dittocad.ui

import dittocad.model.document.Direction
import dittocad.model.document.Extent
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RevolveAxis
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchDirection
import dittocad.model.document.SketchPlane
import dittocad.model.document.SketchPointId
import dittocad.model.evaluation.planeOf
import dittocad.numbers.Precision

/**
 * Makes a sketch on the flat [face], or on the construction plane [on], or with neither on [plane] through [origin], in
 * the element being edited, and opens it facing the view.
 */
fun Session.newSketch(
    face: FaceReference? = null,
    plane: SketchPlane = SketchPlane.XY,
    origin: List<String> = SketchDefinition().origin,
    on: FeatureId? = null,
) {
    val name = freeName("sketch", part.features.map { it.name })
    val (next, id) = part.adding(name, FeatureDefinition.Sketch(SketchDefinition(plane, origin, face, on = on)), element = view.editing)
    change(next)
    openSketch(id)
}

/**
 * Opens [sketch] for editing in place, the view turned to look straight at its plane: as last solved, or, for one not
 * solved yet, as just made, the plane it is drawn on or the face's, out of the part.
 */
fun Session.openSketch(sketch: FeatureId) {
    view.select(Selection.Feature(sketch))
    view.sketch.open(sketch)
    val frame = evaluation.sketches[sketch]?.frame ?: sketchOf(this, sketch)?.let { definition ->
        definition.face?.let { planeOf(it, evaluation.bodies.values) }
            ?: runCatching { planeOf(definition, evaluation.parameters.inScope) }.getOrNull()
    }
    frame?.let { view.turning = it.z }
}

/** What sweeping a sketch makes: a new volume standing on it, a cut through the part from it, or a volume turned about an axis. */
enum class Sweep(val title: String, val noun: String) {
    EXTRUDE("Extrude", "extrusion"),
    CUT("Cut", "cut"),
    REVOLVE("Revolve", "revolution"),
}

/**
 * Sweeps [sketch]'s regions as [sweep] says, in the element the sketch is in, and selects the feature: a volume [DEPTH]
 * deep along the sketch's normal, or a cut through everything, into the face a sketch on a face lies on, or both ways.
 */
fun Session.sweepSketch(sketch: FeatureId, sweep: Sweep) {
    // The regions picked in the sketch open are what it sweeps; none picked, all of them.
    val open = view.sketch.picked.takeIf { view.sketch.feature == sketch }.orEmpty()
    val picked = open.filterIsInstance<SketchItem.Region>().map { it.name }
    // A revolve turns about the straight line picked in the sketch open, or else the sketch's own y axis.
    val lines = sketchOf(this, sketch)?.curves.orEmpty().filterIsInstance<SketchCurve.Line>().map { it.id }.toSet()
    val axisLine = open.filterIsInstance<SketchItem.Curve>().firstOrNull { it.id in lines }?.id
    view.sketch.open(null)
    val name = freeName(sweep.noun, part.features.map { it.name })
    val feature = part.feature(sketch)
    val onFace = (feature.definition as? FeatureDefinition.Sketch)?.sketch?.face != null
    val profile = ProfileDefinition.Sketched(sketch, picked.takeIf { it.isNotEmpty() })
    val definition = when (sweep) {
        Sweep.REVOLVE -> FeatureDefinition.Revolve(
            profile,
            axisLine?.let { RevolveAxis.Line(it) } ?: RevolveAxis.OfSketch(SketchDirection.Y),
        )
        Sweep.EXTRUDE -> FeatureDefinition.Extrude(profile, DEPTH, operation = Operation.NewBody)
        Sweep.CUT -> FeatureDefinition.Extrude(
            profile,
            DEPTH,
            operation = Operation.Cut(),
            extent = Extent.ThroughAll(if (onFace) Direction.AGAINST else Direction.BOTH),
        )
    }
    val (next, id) = part.adding(name, definition, element = feature.element)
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
 * drawn through it, and points no remaining curve uses go too, with their constraints; a constraint picked goes alone.
 */
fun SketchDefinition.without(items: List<SketchItem>): SketchDefinition {
    val goneConstraints = items.filterIsInstance<SketchItem.Constraint>().map { it.index }.toSet()
    return copy(constraints = constraints.filterIndexed { index, _ -> index !in goneConstraints }).withoutDrawn(items)
}

private fun SketchDefinition.withoutDrawn(items: List<SketchItem>): SketchDefinition {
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
        is SketchConstraint.Collinear -> constraint.a in curves && constraint.b in curves
        is SketchConstraint.Perpendicular -> constraint.a in curves && constraint.b in curves
        is SketchConstraint.Equal -> constraint.a in curves && constraint.b in curves
        is SketchConstraint.OnCurve -> constraint.point in points && constraint.curve in curves
        is SketchConstraint.Tangent -> constraint.line in curves && constraint.curve in curves
        is SketchConstraint.Fixed -> constraint.point in points
        is SketchConstraint.Distance -> constraint.a in points && constraint.b in points
        is SketchConstraint.HorizontalDistance -> constraint.a in points && constraint.b in points
        is SketchConstraint.VerticalDistance -> constraint.a in points && constraint.b in points
        is SketchConstraint.Radius -> constraint.curve in curves
        is SketchConstraint.Angle -> constraint.a in curves && constraint.b in curves
    }

/** A size as a dimension starts out: the length now, to a hundredth of a millimetre, which the solver then holds. */
fun startingSize(length: Double): String = HUNDREDTHS.length(length)

/** An angle as a dimension starts out: the angle now, to a hundredth of a degree, which the solver then holds. */
fun startingAngle(radians: Double): String = HUNDREDTHS.angle(radians)

// How deep a new extrusion starts, of a sketch or of a face, and the finest step a new dimension starts at, through the
// one formatter.
internal const val DEPTH = "10 mm"
private val HUNDREDTHS get() = Units.shown.copy(precision = Precision(decimals = 2, significant = 1, finest = 2))

/**
 * Everything joined to [start] in [sketch]: the curves that share points with it, or that coincidences join to it, on
 * and on, with their points.
 */
fun connected(sketch: SketchDefinition, start: SketchItem): List<SketchItem> {
    val joins = sketch.constraints.filterIsInstance<SketchConstraint.Coincident>()
    fun same(id: SketchPointId): Set<SketchPointId> = joins.filter { it.a == id || it.b == id }.flatMap { listOf(it.a, it.b) }.toSet() + id
    val seeds = when (start) {
        is SketchItem.Point -> same(start.id)
        is SketchItem.Curve -> sketch.curves.firstOrNull { it.id == start.id }?.let(::pointsOf).orEmpty().flatMap(::same).toSet()
        is SketchItem.Constraint, is SketchItem.Region -> return listOf(start)
    }
    val points = generateSequence(seeds) { reached ->
        val next =
            sketch.curves.filter { curve -> pointsOf(curve).any { it in reached } }.flatMap(::pointsOf).flatMap(::same).toSet() + reached
        next.takeIf { it.size > reached.size }
    }.last()
    val curves = sketch.curves.filter { curve -> pointsOf(curve).any { it in points } }
    return curves.map { SketchItem.Curve(it.id) } + (points - SketchPointId.ORIGIN).map { SketchItem.Point(it) }
}
