package dittocad.ui

import dittocad.model.document.Direction
import dittocad.model.document.Extent
import dittocad.model.document.FaceLink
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
import kotlin.math.abs
import kotlin.math.sign

/**
 * Makes a sketch on the flat [face], or on the construction plane [on], or with neither on [plane] through [origin], in
 * the element being edited, and opens it facing the view.
 */
fun Session.newSketch(
    face: FaceReference? = null,
    plane: SketchPlane = SketchPlane.XY,
    origin: List<String> = SketchDefinition().origin,
    on: FeatureId? = null,
    faceLink: FaceLink? = null,
) {
    val name = freeName("sketch", part.features.map { it.name })
    val definition = SketchDefinition(plane, origin, face, on = on, faceLink = faceLink)
    val (next, id) = part.adding(name, FeatureDefinition.Sketch(definition), element = view.editing)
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
            ?: definition.faceLink?.let { link -> planeOf(FaceReference(link.made), listOfNotNull(evaluation.bodies[link.body])) }
            ?: runCatching { planeOf(definition, evaluation.parameters.inScope) }.getOrNull()
    }
    // Facing it, with its x axis to the right, so what it holds level reads level.
    frame?.let {
        view.turningRight = it.x
        view.turning = it.z
    }
}

/** What sweeping a sketch makes: a new volume standing on it, a cut through the part from it, or a volume turned about an axis. */
enum class Sweep(val title: String, val noun: String) {
    EXTRUDE("Extrude", "extrusion"),
    CUT("Cut", "cut"),
    REVOLVE("Revolve", "revolution"),
    SWEEP("Sweep", "sweep"),
}

/**
 * Sweeps [sketch]'s regions as [sweep] says, in the element the sketch is in, and selects the feature: a volume [DEPTH]
 * deep along the sketch's normal, or a cut through everything, into the face a sketch on a face lies on, or both ways;
 * or carried along the path of another sketch's curves ([pathFor]), where there is one.
 */
fun Session.sweepSketch(sketch: FeatureId, sweep: Sweep) {
    // A sweep runs along another sketch's curves: with none, there is nothing to sweep along.
    val path = if (sweep == Sweep.SWEEP) pathFor(sketch) ?: return else null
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
        Sweep.SWEEP -> FeatureDefinition.Sweep(profile, checkNotNull(path))
        Sweep.CUT -> FeatureDefinition.Extrude(
            profile,
            DEPTH,
            operation = Operation.Cut(),
            extent = Extent.ThroughAll(if (onFace) Direction.AGAINST else Direction.BOTH),
        )
    }
    // Regions apart from each other go on as a sweep each in a composed element, where that is chosen: made so, one change.
    val (next, id) = part.adding(name, definition, element = feature.element)
    val split = splitsRegions.takeIf { it }?.let { splitByRegions(next, id) }
    change(split?.first ?: next)
    made(id)
    // Looked at square on, as a sketch is drawn, what it sweeps would show as its outline, its depth and the handle
    // that drags it pointing at the eye: the view turns three-quarters about the sketch, on the side it was seen from.
    evaluation.sketches[sketch]?.frame?.let { frame ->
        val towards = view.camera.facing dot frame.z
        if (abs(towards) > SQUARE_ON) view.turning = frame.x - frame.y + frame.z * sign(towards)
    }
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
        measuredAt = measuredAt.filter { at -> keptCurves.any { it.id == at.curve } },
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
    itemsOf(constraint).all { item ->
        when (item) {
            is SketchItem.Point -> item.id in points
            is SketchItem.Curve -> item.id in curves
            is SketchItem.Constraint, is SketchItem.Region -> true
        }
    }

/**
 * A size as a dimension or a drag writes it: the length now, to the micrometre, which the solver then holds; the
 * finest a size is shown to, so what is written is what shows (owner report 317).
 */
fun startingSize(length: Double): String = WRITTEN.length(length)

/** An angle as a dimension or a drag writes it: the angle now, to a thousandth of a degree, which the solver then holds. */
fun startingAngle(radians: Double): String = WRITTEN.angle(radians)

// How deep a new extrusion starts, of a sketch or of a face, and the finest step a new dimension starts at, through the
// one formatter.
internal const val DEPTH = "10 mm"

// A view this nearly along a sketch's normal looks at it square on.
private const val SQUARE_ON = 0.97
private val WRITTEN get() = Units.shown.copy(precision = Precision(decimals = 3, significant = 1, finest = 3, ofMillimetres = true))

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
