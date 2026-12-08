package dittocad.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import dittocad.code.units.Dimension
import dittocad.kernel.math.Vec2
import dittocad.model.document.EquationCurve
import dittocad.model.document.FeatureId
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPointId
import dittocad.model.evaluation.SolvedSketch
import dittocad.numbers.coordinates
import kotlin.math.PI
import kotlin.math.atan2

/** Marks the inspector's section on each point or curve picked in an open sketch. */
const val PICKED_ITEM = "sketch-picked-item"

/** Marks the Construction switch of the curves picked in an open sketch. */
const val CONSTRUCTION_SWITCH = "construction-switch"

/**
 * What is picked in the open sketch [feature], in the inspector in place of the sketch's own: what can be done to it
 * first, then each point and curve with its values and its sizes to edit, then only the constraints that involve it.
 */
@Composable
fun SketchPicksInspector(session: Session, feature: FeatureId, sketch: SketchDefinition, picked: List<SketchItem>) {
    val solved = session.evaluation.sketches[feature]
    val names = SketchNames(sketch, solved)
    val curves = picked.filterIsInstance<SketchItem.Curve>().mapTo(HashSet()) { it.id }
    // A region is what the curves round it enclose: it goes only with them.
    if (picked.any { it !is SketchItem.Region }) {
        InspectorButtons {
            DeleteButton(Language.spoken.deleteWhatIsPickedWithThe()) {
                session.editSketch(feature) { it.without(picked) }
                session.view.sketch.pick(null, adding = false)
            }
        }
    }
    if (curves.isNotEmpty()) {
        val all = sketch.curves.filter { it.id in curves }.all { it.construction }
        SwitchField(Language.spoken.construction(), all, {
            session.editSketch(feature) { it.asConstruction(curves) }
        }, tag = CONSTRUCTION_SWITCH)
    }
    val regions = picked.filterIsInstance<SketchItem.Region>().map { it.name }
    if (solved != null && regions.isNotEmpty()) RegionsSection(session, feature, solved, regions)
    val length = expressionCheck(session.evaluation.parameters.inScope, Dimension.LENGTH)
    val pickedCurves = sketch.curves.filter { it.id in curves }
    // A size a picked curve shows as its own is edited there, not again among the constraints.
    val fielded = pickedCurves.mapNotNullTo(HashSet()) { sizingIndex(sketch, it) }
    picked.forEach { item ->
        key(item) {
            when (item) {
                is SketchItem.Point -> PointSection(names, item.id, solved, sketch)
                is SketchItem.Curve -> sketch.curvesById[item.id]?.let { curve ->
                    if (curve is EquationCurve) {
                        EquationCurveSection(session, feature, curve)
                    } else {
                        CurveSection(session, feature, sketch, solved, names, curve, length)
                    }
                }
                is SketchItem.Text -> sketch.textOf(item.id)?.let { TextSection(session, feature, it) }
                is SketchItem.Constraint, is SketchItem.Region -> Unit
            }
        }
    }
    val involved = constraintsInvolving(sketch, picked)
    if (picked.any { it !is SketchItem.Region }) {
        Heading(Language.spoken.constraints())
        if (involved.isEmpty()) Caption(Language.spoken.none())
        involved.forEach { index ->
            key(index) { ConstraintRow(session, feature, sketch, solved, names, index, editable = index !in fielded) }
        }
    }
}

/** [this] sketch with [curves] made construction curves, or, where all of them already are, bounding regions again. */
fun SketchDefinition.asConstruction(curves: Set<SketchCurveId>): SketchDefinition {
    val all = this.curves.filter { it.id in curves }.all { it.construction }
    return copy(curves = this.curves.map { if (it.id in curves) it.asConstruction(!all) else it })
}

/**
 * The places among [sketch]'s constraints of those that involve [picked]: a constraint picked itself, or one that
 * refers to a point or curve picked, or to a point a picked curve is drawn through, as a line's length spaces its ends.
 */
fun constraintsInvolving(sketch: SketchDefinition, picked: List<SketchItem>): List<Int> {
    val curves = picked.filterIsInstance<SketchItem.Curve>().mapTo(HashSet()) { it.id }
    val items = picked.toSet() +
        sketch.curves.filter { it.id in curves }.flatMap { curve -> curve.points.map { SketchItem.Point(it) } }
    return sketch.constraints.indices.filter { index ->
        SketchItem.Constraint(index) in picked || itemsOf(sketch.constraints[index]).any { it in items }
    }
}

/** What is picked in an open sketch, as the inspector is titled: the one thing by its name, or how many of each kind. */
fun picksTitle(sketch: SketchDefinition, solved: SolvedSketch?, picked: List<SketchItem>): String {
    val names = SketchNames(sketch, solved)
    picked.singleOrNull()?.let { item ->
        return when (item) {
            is SketchItem.Point -> names.point(item.id)
            is SketchItem.Curve -> names.curve(item.id)
            is SketchItem.Constraint -> sketch.constraints.getOrNull(item.index)?.let(names::constraint) ?: CONSTRAINT
            is SketchItem.Region -> REGION
            is SketchItem.Text -> TEXT
        }
    }
    val kinds = listOf(
        POINT to picked.count { it is SketchItem.Point },
        CURVE to picked.count { it is SketchItem.Curve },
        CONSTRAINT to picked.count { it is SketchItem.Constraint },
        REGION to picked.count { it is SketchItem.Region },
        TEXT to picked.count { it is SketchItem.Text },
    )
    return kinds.filter { it.second > 0 }.joinToString { (word, count) -> "$count ${word.lowercase()}${if (count > 1) "s" else ""}" }
}

/** The inspector's title while something is picked in the open sketch; null otherwise. */
fun sketchPicksTitle(session: Session): String? {
    val mode = session.view.sketch
    val feature = mode.feature ?: return null
    val sketch = sketchOf(session, feature) ?: return null
    return mode.picked.takeIf { it.isNotEmpty() }?.let { picksTitle(sketch, session.evaluation.sketches[feature], it) }
}

@Composable
private fun PointSection(names: SketchNames, point: SketchPointId, solved: SolvedSketch?, sketch: SketchDefinition) {
    val at = if (point == SketchPointId.ORIGIN) Vec2(0.0, 0.0) else solved?.geometry?.points?.get(point)
    Column(Modifier.testTag(PICKED_ITEM)) {
        Heading(names.point(point))
        if (solved != null) Caption(if (point in solved.freedom.points) FREE else DEFINED)
        at?.let {
            ReadOnlyRow("X", Units.shown.length(it.x))
            ReadOnlyRow("Y", Units.shown.length(it.y))
        }
        val through = sketch.curves.filter { point in it.points }
        if (through.isNotEmpty()) ReadOnlyRow(Language.spoken.curves(), "${through.size}")
    }
}

@Composable
private fun CurveSection(
    session: Session,
    feature: FeatureId,
    sketch: SketchDefinition,
    solved: SolvedSketch?,
    names: SketchNames,
    curve: SketchCurve,
    length: (String) -> FieldCheck,
) {
    val points = solved?.geometry?.points.orEmpty()
    val radius = solved?.geometry?.radii?.get(curve.id)
    Column(Modifier.testTag(PICKED_ITEM)) {
        Heading(names.curve(curve.id))
        if (solved != null) Caption(if (curveIsFree(curve, solved)) FREE else DEFINED)
        // A size held by a dimension edits it; one only measured becomes a dimension once typed, as on the model.
        val sizing = sizingIndex(sketch, curve)
        val commit = { expression: String ->
            session.editSketch(feature) { definition ->
                sizing?.let { definition.resizedAt(it, expression) } ?: definition.dimensioned(curve, expression)
            }
        }
        when (curve) {
            is SketchCurve.Line -> {
                val (a, b) = points[curve.start] to points[curve.end]
                val measured = if (a != null && b != null) a.distanceTo(b) else null
                when {
                    sizing != null -> NumberField(LENGTH, sizeOf(sketch.constraints[sizing]).orEmpty(), length, commit)
                    sizedOtherwise(sketch, curve) -> measured?.let { ReadOnlyRow(LENGTH, Units.shown.length(it)) }
                    measured != null -> NumberField(LENGTH, startingSize(measured), length, commit)
                }
                if (a != null && b != null) {
                    ReadOnlyRow(Language.spoken.angle(), Units.shown.angle(directionOf(b - a)))
                    ReadOnlyRow(Language.spoken.start(), Units.shown.coordinates(a.x, a.y))
                    ReadOnlyRow(Language.spoken.end(), Units.shown.coordinates(b.x, b.y))
                }
            }
            is SketchCurve.Circle, is SketchCurve.Arc -> {
                when {
                    sizing != null -> NumberField(RADIUS, sizeOf(sketch.constraints[sizing]).orEmpty(), length, commit)
                    radius != null -> NumberField(RADIUS, startingSize(radius), length, commit)
                }
                curve.centre?.let(points::get)?.let { ReadOnlyRow(Language.spoken.centre(), Units.shown.coordinates(it.x, it.y)) }
                if (curve is SketchCurve.Arc && radius != null) {
                    val centre = points[curve.centre]
                    val (start, end) = points[curve.start] to points[curve.end]
                    if (centre != null && start != null && end != null) {
                        val swept = sweepOf(directionOf(start - centre), directionOf(end - centre))
                        ReadOnlyRow(Language.spoken.sweep(), Units.shown.angle(swept))
                        ReadOnlyRow(LENGTH, Units.shown.length(swept * radius))
                    }
                }
            }
            is EquationCurve, is SketchCurve.Spline -> Unit
        }
    }
}

/**
 * One constraint of sketch [feature]: what it holds, marked where it repeats others or cannot hold with them, removable;
 * where it holds a size and [editable], that size to edit.
 */
@Composable
internal fun ConstraintRow(
    session: Session,
    feature: FeatureId,
    sketch: SketchDefinition,
    solved: SolvedSketch?,
    names: SketchNames,
    index: Int,
    editable: Boolean = true,
) {
    val constraint = sketch.constraints[index]
    val conflicting = solved?.conflicting?.contains(index) == true
    val redundant = solved?.redundant?.contains(index) == true
    Row(Modifier.fillMaxWidth().heightIn(min = 30.dp).testTag(CONSTRAINT_ROW), verticalAlignment = Alignment.CenterVertically) {
        Text(
            "${index + 1}. ${names.constraint(constraint)}",
            style = MaterialTheme.typography.bodyMedium,
            color = if (conflicting) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        if (redundant) Caption(Language.spoken.repeatsOthers(), Modifier.padding(end = 4.dp))
        PanelButton(Icons.Outlined.Close, Language.spoken.removeConstraint(index + 1)) {
            session.editSketch(feature) { it.copy(constraints = it.constraints.filterIndexed { at, _ -> at != index }) }
            session.view.sketch.picked = session.view.sketch.picked.filterNot { it is SketchItem.Constraint }
        }
    }
    val size = sizeOf(constraint)
    if (editable && size != null) {
        val dimension = if (constraint is SketchConstraint.Angle) Dimension.ANGLE else Dimension.LENGTH
        NumberField(
            holdsOf(constraint),
            size,
            expressionCheck(session.evaluation.parameters.inScope, dimension),
            { expression -> session.editSketch(feature) { it.resizedAt(index, expression) } },
        )
    }
}

/** What a sizing constraint holds, as its field is labelled: a length, a width across, a height up, a radius, an angle. */
internal fun holdsOf(constraint: SketchConstraint): String = when (constraint) {
    is SketchConstraint.HorizontalDistance -> Language.spoken.across()
    is SketchConstraint.VerticalDistance -> "Up"
    is SketchConstraint.Radius -> Language.spoken.radius()
    is SketchConstraint.Angle -> Language.spoken.angle()
    is SketchConstraint.Offset -> Language.spoken.offset()
    is SketchConstraint.PointGap, is SketchConstraint.CurveGap -> Language.spoken.distance()
    else -> Language.spoken.length()
}

/** The place of the dimension that holds [curve]'s own size: a line's length between its ends, a circle's or an arc's radius. */
private fun sizingIndex(sketch: SketchDefinition, curve: SketchCurve): Int? = sketch.constraints.indexOfFirst { constraint ->
    when (curve) {
        is SketchCurve.Line -> constraint is SketchConstraint.Distance && setOf(constraint.a, constraint.b) == setOf(curve.start, curve.end)
        else -> constraint is SketchConstraint.Radius && constraint.curve == curve.id
    }
}.takeIf { it >= 0 }

/** Whether a level or upright distance between [line]'s ends sizes it, so a length typed for it could not hold with that. */
private fun sizedOtherwise(sketch: SketchDefinition, line: SketchCurve.Line): Boolean = sketch.constraints.any { constraint ->
    val ends = when (constraint) {
        is SketchConstraint.HorizontalDistance -> setOf(constraint.a, constraint.b)
        is SketchConstraint.VerticalDistance -> setOf(constraint.a, constraint.b)
        else -> emptySet()
    }
    ends == setOf(line.start, line.end)
}

/** [this] sketch with [curve]'s measured size made a dimension of [expression], shown where the measured size was. */
private fun SketchDefinition.dimensioned(curve: SketchCurve, expression: String): SketchDefinition {
    val at = measuredAt.firstOrNull { it.curve == curve.id }?.to
    val constraint = when (curve) {
        is SketchCurve.Line -> SketchConstraint.Distance(curve.start, curve.end, expression, at)
        else -> SketchConstraint.Radius(curve.id, expression, at)
    }
    return unmeasured(curve.id).constrained(constraint)
}

private fun directionOf(way: Vec2): Double = atan2(way.y, way.x)

/** How far an arc turns, counterclockwise from [start] to [end]. */
private fun sweepOf(start: Double, end: Double): Double = (end - start).let { if (it <= 0.0) it + 2 * PI else it }

private val LENGTH: String get() = Language.spoken.length()
private val RADIUS: String get() = Language.spoken.radius()
private val FREE: String get() = Language.spoken.freeToMove()
private val DEFINED: String get() = Language.spoken.fullyDefined()
private val POINT: String get() = Language.spoken.point()
private val CURVE: String get() = Language.spoken.curve()
private val CONSTRAINT: String get() = Language.spoken.constraint()
private val REGION: String get() = Language.spoken.region()
private val TEXT: String get() = Language.spoken.text()
