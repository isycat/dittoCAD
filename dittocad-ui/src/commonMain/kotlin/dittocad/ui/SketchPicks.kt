package dittocad.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import com.isycat.compose.ditto.Action
import com.isycat.compose.ditto.ActionRow
import com.isycat.compose.ditto.ButtonKind
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.DittoIcons
import com.isycat.compose.ditto.IconButton
import com.isycat.compose.ditto.IconSize
import com.isycat.compose.ditto.ItemList
import com.isycat.compose.ditto.ListItem
import com.isycat.compose.ditto.NameLook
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
@NonRestartableComposable
internal fun PanelStack.SketchPicksInspector(session: Session, feature: FeatureId, sketch: SketchDefinition, picked: List<SketchItem>) {
    val solved = session.evaluation.sketches[feature]
    val names = SketchNames(sketch, solved)
    val curves = picked.filterIsInstance<SketchItem.Curve>().mapTo(HashSet()) { it.id }
    val regions = picked.filterIsInstance<SketchItem.Region>().map { it.name }
    val length = expressionCheck(session.evaluation.parameters.inScope, Dimension.LENGTH)
    val alone = picked.size == 1
    val item = picked.singleOrNull()
    InspectorSection(Panel.PICKED, picksTitle(sketch, solved, picked)) {
        // A region is what the curves round it enclose: it goes only with them.
        if (picked.any { it !is SketchItem.Region }) {
            ActionRow(
                listOf(
                    Action(DELETE_TITLE, DittoIcons.Delete, ButtonKind.Delete) {
                        session.editSketch(feature) { it.without(picked) }
                        session.view.sketch.pick(null, adding = false)
                    },
                ),
            )
        }
        if (curves.isNotEmpty()) {
            val all = sketch.curves.filter { it.id in curves }.map { it.construction }.distinct().singleOrNull()
            OnOffRow(Language.spoken.construction(), all, {
                session.editSketch(feature) { it.asConstruction(curves) }
            }, tag = CONSTRUCTION_SWITCH)
        }
        if (solved != null && regions.isNotEmpty()) RegionRows(session, feature, solved, regions)
        if (alone && item != null) {
            PickedItem(session, feature, sketch, solved, item, length)
        } else {
            // Several, each by its name with its own values.
            val named = picked.mapNotNull { each -> names.of(each)?.let { each to it } }
            ItemList(
                named.map { (each, name) ->
                    ListItem(each, name, settings = { PickedItem(session, feature, sketch, solved, each, length) }, open = true)
                },
                picked = null,
                onPick = {},
            )
        }
    }
    // A size a picked curve shows as its own is edited there, not again among the constraints.
    val fielded = sketch.curves.filter { it.id in curves }.mapNotNullTo(HashSet()) { sizingIndex(sketch, it) }
    if (picked.any { it !is SketchItem.Region }) SketchConstraints(session, feature, sketch, constraintsInvolving(sketch, picked), fielded)
}

/** What [item] is called as one of several picked, or null for one with no values of its own. */
private fun SketchNames.of(item: SketchItem): String? = when (item) {
    is SketchItem.Point -> point(item.id)
    is SketchItem.Curve -> curve(item.id)
    is SketchItem.Text -> TEXT
    is SketchItem.Constraint, is SketchItem.Region -> null
}

/** The values and sizes of [item], a point, a curve or a text of [sketch], to edit. */
@Composable
private fun PickedItem(
    session: Session,
    feature: FeatureId,
    sketch: SketchDefinition,
    solved: SolvedSketch?,
    item: SketchItem,
    length: (String) -> FieldCheck,
) {
    when (item) {
        is SketchItem.Point -> PointSection(item.id, solved, sketch)
        is SketchItem.Curve -> sketch.curvesById[item.id]?.let { curve ->
            if (curve is EquationCurve) {
                EquationCurveSection(session, feature, curve)
            } else {
                CurveSection(session, feature, sketch, solved, curve, length)
            }
        }
        is SketchItem.Text -> sketch.textOf(item.id)?.let { TextSection(session, feature, it) }
        is SketchItem.Constraint, is SketchItem.Region -> Unit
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

@Composable
private fun PointSection(point: SketchPointId, solved: SolvedSketch?, sketch: SketchDefinition) {
    val at = if (point == SketchPointId.ORIGIN) Vec2(0.0, 0.0) else solved?.geometry?.points?.get(point)
    Column(Modifier.testTag(PICKED_ITEM), Arrangement.spacedBy(Ditto.sizes.gap)) {
        if (solved != null) Caption(if (point in solved.freedom.points) FREE else DEFINED)
        at?.let {
            ReadRow("X", Units.shown.length(it.x))
            ReadRow("Y", Units.shown.length(it.y))
        }
        val through = sketch.curves.filter { point in it.points }
        if (through.isNotEmpty()) ReadRow(Language.spoken.curves(), "${through.size}")
    }
}

@Composable
private fun CurveSection(
    session: Session,
    feature: FeatureId,
    sketch: SketchDefinition,
    solved: SolvedSketch?,
    curve: SketchCurve,
    length: (String) -> FieldCheck,
) {
    val points = solved?.geometry?.points.orEmpty()
    val radius = solved?.geometry?.radii?.get(curve.id)
    Column(Modifier.testTag(PICKED_ITEM), Arrangement.spacedBy(Ditto.sizes.gap)) {
        if (solved != null) Caption(if (curveIsFree(curve, solved)) FREE else DEFINED)
        // A size held by a dimension edits it; one only measured becomes a dimension once typed, as on the model.
        val sizing = sizingIndex(sketch, curve)
        val commit = { expression: String ->
            session.editSketch(feature) { definition ->
                sizing?.let { definition.resizedAt(it, expression, solved, session.evaluation.parameters.inScope) }
                    ?: definition.dimensioned(curve, expression)
            }
        }
        when (curve) {
            is SketchCurve.Line -> {
                val (a, b) = points[curve.start] to points[curve.end]
                val measured = if (a != null && b != null) a.distanceTo(b) else null
                when {
                    sizing != null -> NumberField(LENGTH, sizeOf(sketch.constraints[sizing]).orEmpty(), length, commit)
                    sizedOtherwise(sketch, curve) -> measured?.let { ReadRow(LENGTH, Units.shown.length(it)) }
                    measured != null -> NumberField(LENGTH, startingSize(measured), length, commit)
                }
                if (a != null && b != null) {
                    ReadRow(Language.spoken.angle(), Units.shown.angle(directionOf(b - a)))
                    ReadRow(Language.spoken.start(), Units.shown.coordinates(a.x, a.y))
                    ReadRow(Language.spoken.end(), Units.shown.coordinates(b.x, b.y))
                }
            }
            is SketchCurve.Circle, is SketchCurve.Arc -> {
                when {
                    sizing != null -> NumberField(RADIUS, sizeOf(sketch.constraints[sizing]).orEmpty(), length, commit)
                    radius != null -> NumberField(RADIUS, startingSize(radius), length, commit)
                }
                curve.centre?.let(points::get)?.let { ReadRow(Language.spoken.centre(), Units.shown.coordinates(it.x, it.y)) }
                if (curve is SketchCurve.Arc && radius != null) {
                    val centre = points[curve.centre]
                    val (start, end) = points[curve.start] to points[curve.end]
                    if (centre != null && start != null && end != null) {
                        val swept = sweepOf(directionOf(start - centre), directionOf(end - centre))
                        ReadRow(Language.spoken.sweep(), Units.shown.angle(swept))
                        ReadRow(LENGTH, Units.shown.length(swept * radius))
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
internal fun constraintItem(
    session: Session,
    feature: FeatureId,
    sketch: SketchDefinition,
    solved: SolvedSketch?,
    names: SketchNames,
    index: Int,
    editable: Boolean = true,
): ListItem<Int> {
    val constraint = sketch.constraints[index]
    val size = sizeOf(constraint).takeIf { editable }
    return ListItem(
        index,
        wordOf(constraint),
        value = names.subject(constraint).takeIf { size == null }.orEmpty(),
        about = names.subject(constraint).takeIf { size != null }.orEmpty(),
        icon = kindOf(constraint).icon,
        color = if (solved?.conflicting?.contains(index) == true) Ditto.colors.error else Color.Unspecified,
        wrong = if (solved?.redundant?.contains(index) == true) Language.spoken.repeatsOthers() else "",
        tip = names.constraint(constraint),
        look = NameLook.Strong,
        modifier = Modifier.testTag(CONSTRAINT_ROW).lightsSketchItem(session.view.sketch, feature, SketchItem.Constraint(index)),
        field = size?.let {
            {
                val dimension = if (constraint is SketchConstraint.Angle) Dimension.ANGLE else Dimension.LENGTH
                val check = expressionCheck(session.evaluation.parameters.inScope, dimension)
                ValueField(holdsOf(constraint), it, check, { typed ->
                    session.editSketch(feature) { sketch ->
                        sketch.resizedAt(index, typed, session.evaluation.sketches[feature], session.evaluation.parameters.inScope)
                    }
                }, Modifier.weight(1f))
            }
        },
        trail = {
            IconButton(DittoIcons.Delete, Language.spoken.removeConstraint(index + 1), {
                session.editSketch(feature) { it.copy(constraints = it.constraints.filterIndexed { at, _ -> at != index }) }
                session.view.sketch.picked = session.view.sketch.picked.filterNot { it is SketchItem.Constraint }
            }, size = IconSize.Small)
        },
    )
}

internal fun Modifier.lightsSketchItem(mode: SketchMode, feature: FeatureId, item: SketchItem): Modifier {
    if (mode.feature != feature) return this
    return pointerPresses(mode to item) { step ->
        when (step.kind) {
            StepKind.ENTER -> mode.hovered = item
            StepKind.EXIT -> if (mode.hovered == item) mode.hovered = null
            else -> Unit
        }
    }
}

/** What [constraint] is called in its list: a dimension by what it sizes, any other by its kind. */
private fun wordOf(constraint: SketchConstraint): String = when (kindOf(constraint)) {
    ConstraintKind.DIMENSION -> holdsOf(constraint)
    else -> kindOf(constraint).title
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
