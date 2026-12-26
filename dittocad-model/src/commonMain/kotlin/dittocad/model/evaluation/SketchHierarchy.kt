package dittocad.model.evaluation

import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.LoftFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RevolveAxis
import dittocad.model.document.RevolveFeature
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPointId
import dittocad.model.document.SweepFeature
import kotlin.math.abs
import kotlin.math.roundToLong

/** The sketches lying directly in sketch [sketch], in the part's order. */
fun Part.childSketches(sketch: FeatureId): List<FeatureId> = features.filter { sketchIn(it)?.parent == sketch }.map { it.id }

/**
 * Sketch [sketch] with its [curves] split out into a new sketch lying in it, whose id is returned with the part. The new
 * sketch sits at the parent's origin, in the parent's element, and holds the picked curves and the points they are
 * drawn through, by the same ids; a point the curves left behind also use is in both. A constraint goes with the
 * sketch that holds all it refers to, or with both where each does; one that would span them is dropped, since sketches
 * within sketches never read each other. A feature that swept only regions now in the new sketch sweeps them there.
 */
fun Part.splittingSketch(sketch: FeatureId, curves: Set<SketchCurveId>): Pair<Part, FeatureId> {
    val from = feature(sketch)
    val drawn = requireNotNull(sketchIn(from)) { "$sketch is not a sketch" }
    val (moving, staying) = drawn.curves.partition { it.id in curves }
    val used = { kept: List<SketchCurve> -> kept.flatMap(SketchCurve::points).toSet() }
    val (movingPoints, stayingPoints) = used(moving) to used(staying)
    val child = SketchDefinition(
        points = drawn.points.filter { it.id in movingPoints },
        curves = moving,
        constraints = drawn.constraints.filter { refersOnlyTo(it, movingPoints, moving.map(SketchCurve::id).toSet()) },
        nextId = drawn.nextId,
        parent = sketch,
    )
    val left = drawn.copy(
        points = drawn.points.filter { it.id in stayingPoints || it.id !in movingPoints },
        curves = staying,
        constraints = drawn.constraints.filter { constraint ->
            refersOnlyTo(
                constraint,
                drawn.points.map {
                    it.id
                }.toSet() - (movingPoints - stayingPoints),
                staying.map(SketchCurve::id).toSet(),
            )
        },
    )
    val (added, split) = updating(sketch) { it.copy(definition = SketchFeature(left)) }
        .adding(from.name, SketchFeature(child), element = from.element)
    val moved = movingPoints.map { it.value }.toSet() + curves.map { it.value }
    // A region is named by the ids of its corners and circle, crossings by the curves that cross there and arcs round it
    // by theirs: it moved when every id in its name did.
    val regionMoved = { name: String ->
        ID.findAll(name).map { it.value }.all { it in moved || it == SketchPointId.ORIGIN.value }
    }
    // With no curve left that bounds a region, a sweep of all the sketch's regions sweeps the new sketch's.
    val emptied = staying.none { !it.construction }
    return added.features.fold(added) { part, feature ->
        // The regions a sweep picks moved, or, picking all, nothing that bounds one is left.
        val goes = { regions: List<String>? -> regions?.all(regionMoved) ?: emptied }
        val repointed = repointed(feature.definition, sketch, split, goes, curves)
        if (repointed == null) part else part.updating(feature.id) { it.copy(definition = repointed) }
    } to split
}

/** [definition] sweeping sketch [split] in place of [sketch] where the regions it sweeps [goes] there, or null. */
private fun repointed(
    definition: FeatureDefinition,
    sketch: FeatureId,
    split: FeatureId,
    goes: (List<String>?) -> Boolean,
    curves: Set<SketchCurveId>,
): FeatureDefinition? {
    val moves = { profile: ProfileDefinition ->
        (profile as? ProfileDefinition.Sketched)?.takeIf { it.sketch == sketch && goes(it.regions) }?.copy(sketch = split)
    }
    return when (definition) {
        is ExtrudeFeature -> moves(definition.profile)?.let { definition.copy(profile = it) }
        // A revolve about a line of the sketch moves only when its line went too.
        is RevolveFeature -> moves(definition.profile)?.takeIf {
            (definition.axis as? RevolveAxis.Line)?.line?.let(curves::contains) !=
                false
        }
            ?.let { definition.copy(profile = it) }
        is SweepFeature -> moves(definition.profile)?.let { definition.copy(profile = it) }
        is LoftFeature -> definition.profiles.map { moves(it) ?: it }.takeIf { it != definition.profiles }
            ?.let { definition.copy(profiles = it) }
        else -> null
    }
}

/**
 * The part with sketch [sketch] moved into sketch [parent], or out on its own when that is null, staying where it lies
 * in [evaluation]: within a parent its origin becomes where it lies in the parent's frame, which must have its axes;
 * on its own it lies on its plane fixed there. Null where it cannot: either is not there, the parent lies in it, or the
 * parent's axes are not its own.
 */
fun Part.reparentingSketch(sketch: FeatureId, parent: FeatureId?, evaluation: Evaluation): Part? {
    val moving = featureOrNull(sketch)
    val drawn = moving?.let(::sketchIn)
    val frame = evaluation.sketches[sketch]?.frame
    val element = parent?.let { feature(it).element } ?: moving?.element
    val loose = drawn?.copy(face = null, faceLink = null, on = null, fixed = null)
    val placed = when {
        loose == null || frame == null -> null
        // On its own it lies on its plane fixed there, in the coordinates of the element it stands in.
        parent == null -> loose.copy(
            parent = null,
            fixed = fixedPlane(frame.transformed((evaluation.frames[element] ?: Transform.IDENTITY).inverse()), null),
            origin = ZERO_ORIGIN,
        )
        else -> placedIn(loose, frame, sketch, parent, evaluation)
    }
    return placed?.let { updating(sketch) { it.copy(definition = SketchFeature(placed), element = element) } }
}

/** [loose], lying at [frame], placed in sketch [parent] where it lies; null where it cannot be. */
private fun Part.placedIn(
    loose: SketchDefinition,
    frame: Frame,
    sketch: FeatureId,
    parent: FeatureId,
    evaluation: Evaluation,
): SketchDefinition? = when {
    parent == sketch || sketch in ancestorsOf(parent) -> null
    else -> evaluation.sketches[parent]?.frame?.takeIf { sameAxes(frame, it) }?.let { into ->
        val at = into.toLocal(frame.origin)
        loose.copy(parent = parent, origin = listOf(at.x, at.y, at.z).map(::millimetres))
    }
}

/** The sketches [sketch] lies in, the nearest first. */
private fun Part.ancestorsOf(sketch: FeatureId): List<FeatureId> = generateSequence(featureOrNull(sketch)?.let(::sketchIn)?.parent) { id ->
    featureOrNull(id)?.let(::sketchIn)?.parent
}.take(features.size).toList()

internal fun sketchIn(feature: Feature): SketchDefinition? = (feature.definition as? SketchFeature)?.sketch

private fun sameAxes(a: Frame, b: Frame): Boolean = a.x.distanceTo(b.x) <= SAME_AXES && a.z.distanceTo(b.z) <= SAME_AXES

/** Whether [constraint] refers only to [points], the sketch's origin and [curves]. */
private fun refersOnlyTo(constraint: SketchConstraint, points: Set<SketchPointId>, curves: Set<SketchCurveId>): Boolean {
    val (pointsRead, curvesRead) = referencesOf(constraint)
    return pointsRead.all { it in points || it == SketchPointId.ORIGIN } && curvesRead.all { it in curves }
}

/** The points and curves [constraint] refers to. */
private fun referencesOf(constraint: SketchConstraint): Pair<List<SketchPointId>, List<SketchCurveId>> = when (constraint) {
    is SketchConstraint.Coincident -> listOf(constraint.a, constraint.b) to emptyList()
    is SketchConstraint.Horizontal -> emptyList<SketchPointId>() to listOf(constraint.line)
    is SketchConstraint.Vertical -> emptyList<SketchPointId>() to listOf(constraint.line)
    is SketchConstraint.Parallel -> emptyList<SketchPointId>() to listOf(constraint.a, constraint.b)
    is SketchConstraint.Offset -> emptyList<SketchPointId>() to listOf(constraint.curve, constraint.from)
    is SketchConstraint.Symmetric -> listOf(constraint.a, constraint.b) to listOf(constraint.line)
    is SketchConstraint.Collinear -> emptyList<SketchPointId>() to listOf(constraint.a, constraint.b)
    is SketchConstraint.Perpendicular -> emptyList<SketchPointId>() to listOf(constraint.a, constraint.b)
    is SketchConstraint.Equal -> emptyList<SketchPointId>() to listOf(constraint.a, constraint.b)
    is SketchConstraint.OnCurve -> listOf(constraint.point) to listOf(constraint.curve)
    is SketchConstraint.Midpoint -> listOf(constraint.point) to listOf(constraint.line)
    is SketchConstraint.Tangent -> listOfNotNull(constraint.at) to listOf(constraint.line, constraint.curve)
    is SketchConstraint.RoundsTouching -> emptyList<SketchPointId>() to listOf(constraint.a, constraint.b)
    is SketchConstraint.Concentric -> emptyList<SketchPointId>() to listOf(constraint.a, constraint.b)
    is SketchConstraint.PointGap -> listOf(constraint.point) to listOf(constraint.curve)
    is SketchConstraint.CurveGap -> emptyList<SketchPointId>() to listOf(constraint.a, constraint.b)
    is SketchConstraint.Fixed -> listOf(constraint.point) to emptyList()
    is SketchConstraint.Distance -> listOf(constraint.a, constraint.b) to emptyList()
    is SketchConstraint.HorizontalDistance -> listOf(constraint.a, constraint.b) to emptyList()
    is SketchConstraint.VerticalDistance -> listOf(constraint.a, constraint.b) to emptyList()
    is SketchConstraint.Radius -> emptyList<SketchPointId>() to listOf(constraint.curve)
    is SketchConstraint.Angle -> emptyList<SketchPointId>() to listOf(constraint.a, constraint.b)
    is SketchConstraint.UsesEdge -> emptyList<SketchPointId>() to listOf(constraint.curve)
    is SketchConstraint.LinearPattern -> constraint.points + constraint.copies.flatten() to listOfNotNull(constraint.along)
    is SketchConstraint.CircularPattern -> constraint.points + constraint.copies.flatten() + constraint.centre to emptyList()
}

/** [value] millimetres written to the millionth, with no trailing zeros: no rounding noise reaches the document. */
private fun millimetres(value: Double): String {
    val millionths = (value * MILLIONTHS).roundToLong()
    val whole = abs(millionths) / MILLIONTHS.toLong()
    val fraction = (abs(millionths) % MILLIONTHS.toLong()).toString().padStart(PLACES, '0').trimEnd('0')
    val sign = if (millionths < 0) "-" else ""
    return "$sign$whole${if (fraction.isEmpty()) "" else ".$fraction"} mm"
}

// A point's or a curve's id in a region's name: a letter and its number, or the origin's.
private val ID = Regex("[A-Z][0-9]+|O")
private val ZERO_ORIGIN = listOf("0 mm", "0 mm", "0 mm")
private const val SAME_AXES = 1e-9
private const val MILLIONTHS = 1e6
private const val PLACES = 6
