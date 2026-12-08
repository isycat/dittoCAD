package dittocad.ui

import dittocad.model.document.Direction
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLink
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.PathReference
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RevolveAxis
import dittocad.model.document.RevolveFeature
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchDirection
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPlane
import dittocad.model.document.SketchPointId
import dittocad.model.document.SweepFeature
import dittocad.model.evaluation.isWithin
import dittocad.model.evaluation.laidOutView
import dittocad.model.evaluation.levelFor
import dittocad.model.evaluation.planeAmong
import dittocad.model.evaluation.planeOf
import kotlin.math.abs
import kotlin.math.sign

/**
 * Makes a sketch on the flat [face], or on the construction plane [on], or with neither on [plane] through [origin], in
 * the innermost element holding what it is drawn on, and opens it facing the view.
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
    // In the innermost element holding what it is drawn on, as any feature made (owner reports 450, 458).
    val level = part.levelFor(SketchFeature(definition), view.editing, evaluation)
    val (next, id) = part.adding(name, SketchFeature(definition), element = level)
    change(next)
    if (!part.isWithin(level, view.editing)) view.enter(level)
    openSketch(id)
    // On a face, it asks whether to use the face's outline (docs/ux-standards.md §9).
    if (faceLink != null) view.outlineOffer = id
}

/**
 * Opens [sketch] for editing in place, the view turned to look straight at its plane: as last solved, or, for one not
 * solved yet, as just made, the plane it is drawn on or the face's, out of the part.
 */
fun Session.openSketch(sketch: FeatureId) {
    view.select(Selection.Feature(sketch))
    view.sketch.open(sketch)
    val frame = evaluation.sketches[sketch]?.frame ?: sketchOf(this, sketch)?.let { definition ->
        // Read off each solid where it stands, the plane alone carried into the part.
        definition.face?.let { planeAmong(it, evaluation.bodies.laidOutView()) }
            ?: definition.faceLink?.let { link ->
                planeAmong(FaceReference(link.made), evaluation.bodies.filterKeys { it == link.body }.laidOutView())
            }
            ?: runCatching { planeOf(definition, evaluation.parameters.inScope) }.getOrNull()
    }
    // Facing it, with its x axis to the right, so what it holds level reads level.
    frame?.let {
        view.turningRight = it.x
        view.turning = it.z
    }
}

/**
 * Turns the view square to [sketch]'s own plane, whichever way it lies, keeping the view it had; asked again while so,
 * back to that view.
 */
fun Session.lookAtPlane(sketch: FeatureId) {
    val mode = view.sketch
    mode.lookedFrom?.let {
        view.camera = it
        mode.lookedFrom = null
        return
    }
    val frame = evaluation.sketches[sketch]?.frame ?: return
    mode.lookedFrom = view.camera
    view.turningRight = frame.x
    view.turning = frame.z
}

/** What sweeping a sketch makes: a new volume standing on it, a cut through the part from it, or a volume turned about an axis. */
enum class Sweep(private val titleSaid: () -> String, val noun: String) {
    EXTRUDE({ Language.spoken.extrude() }, "extrusion"),
    CUT({ Language.spoken.cut() }, "cut"),
    REVOLVE({ Language.spoken.revolve() }, "revolution"),
    SWEEP({ Language.spoken.sweep() }, "sweep"),
    ;

    /** The words, in the language spoken now. */
    val title: String get() = titleSaid()

    /**
     * What it makes of [profile] as it starts: a volume [DEPTH] deep; a cut through everything, into the face a sketch
     * on a face lies on where [onFace], else both ways; a revolve about [axis]; a sweep along [path].
     */
    fun makes(
        profile: ProfileDefinition,
        path: PathReference,
        axis: RevolveAxis = RevolveAxis.OfSketch(SketchDirection.Y),
        onFace: Boolean = false,
    ) = when (this) {
        REVOLVE -> RevolveFeature(profile, axis)
        EXTRUDE -> ExtrudeFeature(profile, DEPTH, operation = Operation.NewBody)
        SWEEP -> SweepFeature(profile, path)
        CUT -> ExtrudeFeature(
            profile,
            DEPTH,
            operation = Operation.Cut(),
            extent = Extent.ThroughAll(if (onFace) Direction.AGAINST else Direction.BOTH),
        )
    }
}

/**
 * Sweeps [sketch]'s regions as [sweep] says, in the element the sketch is in, and selects the feature: a volume [DEPTH]
 * deep along the sketch's normal, or a cut through everything, into the face a sketch on a face lies on, or both ways;
 * or carried along the path of another sketch's curves ([pathFor]), where there is one.
 */
fun Session.sweepSketch(sketch: FeatureId, sweep: Sweep) {
    // A sweep runs along another sketch's curves; with none there yet it waits, as a face's does, for the edges or
    // curves clicked next (owner, 2026-11-20: a profile offers Sweep as a face does).
    val path = if (sweep == Sweep.SWEEP) pathFor(sketch) ?: PathReference.Edges(emptyList()) else null
    // The regions picked in the sketch open, or on the model out of it (report 633), are what it sweeps; none picked, all.
    val open = view.sketch.picked.takeIf { view.sketch.feature == sketch }.orEmpty()
    val picked = open.filterIsInstance<SketchItem.Region>().map { it.name }.ifEmpty { regionsPicked(sketch) }
    // A revolve turns about the straight line picked in the sketch open, or else the sketch's own y axis.
    val lines = sketchOf(this, sketch)?.curves.orEmpty().filterIsInstance<SketchCurve.Line>().map { it.id }.toSet()
    val axisLine = open.filterIsInstance<SketchItem.Curve>().firstOrNull { it.id in lines }?.id
    view.sketch.open(null)
    val name = freeName(sweep.noun, part.features.map { it.name })
    val feature = part.feature(sketch)
    val onFace = (feature.definition as? SketchFeature)?.sketch?.face != null
    val profile = ProfileDefinition.Sketched(sketch, picked.takeIf { it.isNotEmpty() })
    val definition = sweep.makes(
        profile,
        path ?: PathReference.Curves(sketch, emptyList()),
        axisLine?.let { RevolveAxis.Line(it) } ?: RevolveAxis.OfSketch(SketchDirection.Y),
        onFace,
    )
    // Regions apart from each other go on as a sweep each in a composed element, where that is chosen: made so, one change.
    val (next, id) = part.made(name, definition, feature.element)
    val split = splitsRegions.takeIf { it }?.let { splitByRegions(next, id) }
    change(split?.first ?: next)
    if (path is PathReference.Edges) {
        view.select(Selection.Feature(id))
        view.pickingCurves = CurvePicking(id, madeAt = historyLength)
        return
    }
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
    current.copy(definition = SketchFeature(change(settledSketch(feature, (current.definition as SketchFeature).sketch))))
}

/** Sketch [feature]'s [definition] where it is solved now: its points and radii as on screen, what an edit starts from. */
internal fun Session.settledSketch(feature: FeatureId, definition: SketchDefinition): SketchDefinition {
    val geometry = evaluation.sketches[feature]?.geometry
    val settled = if (geometry == null) {
        definition
    } else {
        definition.copy(
            points = definition.points.map { point ->
                geometry.points[point.id]?.let { point.copy(x = it.x, y = it.y, z = geometry.heights[point.id] ?: point.z) } ?: point
            },
            curves = definition.curves.map { curve -> geometry.radii[curve.id]?.let { curve.withRadius(it) } ?: curve },
        )
    }
    return settled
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
            curves.filter { curve -> curve.points.any { it in gonePoints } }.map { it.id }
    val keptCurves = curves.filterNot { it.id in goneCurves }
    // A text goes with its anchor, and keeps its anchor while it stays (report 509).
    val goneTexts = items.filterIsInstance<SketchItem.Text>().map { it.id }.toSet()
    val keptTexts = texts.filterNot { it.id in goneTexts || it.anchor in gonePoints }
    val used = keptCurves.flatMap(SketchCurve::points).toSet() + keptTexts.map { it.anchor }
    val keptPoints = points.filter { it.id in used }
    val known = keptPoints.map { it.id }.toSet() + SketchPointId.ORIGIN
    val keptCurveIds = keptCurves.mapTo(HashSet()) { it.id }
    return copy(
        points = keptPoints,
        curves = keptCurves,
        texts = keptTexts,
        measuredAt = measuredAt.filter { at -> at.curve in keptCurveIds },
        constraints = constraints.map { keptOfPattern(it, known) }
            .filter { constraint -> refersOnlyTo(constraint, known, keptCurveIds) },
    )
}

private fun refersOnlyTo(constraint: SketchConstraint, points: Set<SketchPointId>, curves: Set<SketchCurveId>): Boolean =
    itemsOf(constraint).all { item ->
        when (item) {
            is SketchItem.Point -> item.id in points
            is SketchItem.Curve -> item.id in curves
            is SketchItem.Constraint, is SketchItem.Region, is SketchItem.Text -> true
        }
    }

/**
 * A size as a dimension or a drag writes it: the length now, to four places of a millimetre, which the solver then
 * holds; the fewest a size is shown to, so what is written is what shows (owner reports 317 and 353).
 */
fun startingSize(length: Double): String = Units.written.length(length)

/** An angle as a dimension or a drag writes it: the angle now, to four places of a degree, which the solver then holds. */
fun startingAngle(radians: Double): String = Units.written.angle(radians)

// How deep a new extrusion starts, of a sketch or of a face, and the finest step a new dimension starts at, through the
// one formatter.
// It starts at 0, making nothing until dragged or typed, with no failure (owner, 2026-11-20).
internal const val DEPTH = "0 mm"

// A view this nearly along a sketch's normal looks at it square on.
private const val SQUARE_ON = 0.97

/**
 * Everything joined to [start] in [sketch]: the curves that share points with it, or that coincidences join to it, on
 * and on, with their points.
 */
fun connected(sketch: SketchDefinition, start: SketchItem): List<SketchItem> {
    val joins = sketch.constraints.filterIsInstance<SketchConstraint.Coincident>()
    fun same(id: SketchPointId): Set<SketchPointId> = joins.filter { it.a == id || it.b == id }.flatMap { listOf(it.a, it.b) }.toSet() + id
    val seeds = when (start) {
        is SketchItem.Point -> same(start.id)
        is SketchItem.Curve -> sketch.curvesById[start.id]?.points.orEmpty().flatMap(::same).toSet()
        is SketchItem.Constraint, is SketchItem.Region, is SketchItem.Text -> return listOf(start)
    }
    val points = generateSequence(seeds) { reached ->
        val next =
            sketch.curves.filter { curve -> curve.points.any { it in reached } }.flatMap(SketchCurve::points).flatMap(::same).toSet() +
                reached
        next.takeIf { it.size > reached.size }
    }.last()
    val curves = sketch.curves.filter { curve -> curve.points.any { it in points } }
    return curves.map { SketchItem.Curve(it.id) } + (points - SketchPointId.ORIGIN).map { SketchItem.Point(it) }
}
