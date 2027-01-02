package dittocad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import com.isycat.compose.ditto.Action
import com.isycat.compose.ditto.ActionRow
import com.isycat.compose.ditto.ButtonKind
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.DittoIcons
import com.isycat.compose.ditto.Icon
import com.isycat.compose.ditto.IconButton
import com.isycat.compose.ditto.IconSize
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
 * together, one row per curve when several are picked, then only the constraints that involve them.
 */
@Composable
@NonRestartableComposable
internal fun PanelStack.SketchPicksInspector(session: Session, feature: FeatureId, sketch: SketchDefinition, picked: List<SketchItem>) {
    val solved = session.evaluation.sketches[feature]
    val curves = picked.filterIsInstance<SketchItem.Curve>().mapNotNull { sketch.curvesById[it.id] }
    val regions = picked.filterIsInstance<SketchItem.Region>().map { it.name }
    val index = remember(sketch.constraints) { SketchBindings(sketch.constraints) }
    val values = PickValues(session, feature, sketch, solved, index)
    val icon = curves.singleOrNull()?.takeIf { picked.size == 1 }?.let(::sketchIcon)
    InspectorSection(Panel.PICKED, picksTitle(sketch, solved, picked), icon = icon) {
        picked.forEach { item -> key(item) { values.Item(item, compact = picked.size > 1) } }
        if (curves.isNotEmpty()) {
            val all = curves.map { it.construction }.distinct().singleOrNull()
            OnOffRow(Language.spoken.construction(), all, {
                session.editSketch(feature) { it.asConstruction(curves.mapTo(HashSet()) { curve -> curve.id }) }
            }, tag = CONSTRUCTION_SWITCH)
        }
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
        if (solved != null && regions.isNotEmpty()) RegionRows(session, feature, solved, regions)
    }
    if (picked.any { it !is SketchItem.Region }) {
        val fielded = curves.mapNotNullTo(HashSet(), index::sizing)
        SketchConstraints(session, feature, sketch, index.involving(sketch, picked), fielded)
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
fun constraintsInvolving(sketch: SketchDefinition, picked: List<SketchItem>): List<Int> =
    SketchBindings(sketch.constraints).involving(sketch, picked)

/** What is picked in an open sketch, as the inspector is titled: the one thing by its name, or how many of each kind. */
fun picksTitle(sketch: SketchDefinition, solved: SolvedSketch?, picked: List<SketchItem>): String {
    val names = SketchNames(sketch, solved)
    picked.singleOrNull()?.let { item ->
        return when (item) {
            is SketchItem.Point -> names.point(item.id)
            is SketchItem.Curve -> sketch.curvesById[item.id]?.let { it.kind().one() } ?: names.curve(item.id)
            is SketchItem.Constraint -> sketch.constraints.getOrNull(item.index)?.let(names::constraint) ?: CONSTRAINT
            is SketchItem.Region -> REGION
            is SketchItem.Text -> TEXT
        }
    }
    return sketch.counted(picked)
}

@Composable
private fun PointSection(point: SketchPointId, solved: SolvedSketch?) {
    val at = if (point == SketchPointId.ORIGIN) Vec2(0.0, 0.0) else solved?.geometry?.points?.get(point)
    Column(Modifier.testTag(PICKED_ITEM), Arrangement.spacedBy(Ditto.sizes.gap)) {
        at?.let {
            ReadRow("X", Units.shown.length(it.x))
            ReadRow("Y", Units.shown.length(it.y))
        }
    }
}

private class PickValues(
    val session: Session,
    val feature: FeatureId,
    val sketch: SketchDefinition,
    val solved: SolvedSketch?,
    val bindings: SketchBindings,
) {
    private val length = expressionCheck(session.evaluation.parameters.inScope, Dimension.LENGTH)

    @Composable
    fun Item(item: SketchItem, compact: Boolean) {
        when (item) {
            is SketchItem.Point -> PointSection(item.id, solved)
            is SketchItem.Curve -> sketch.curvesById[item.id]?.let { curve ->
                if (curve is EquationCurve) EquationCurveSection(session, feature, curve) else Curve(curve, item, compact)
            }
            is SketchItem.Text -> sketch.textOf(item.id)?.let { TextSection(session, feature, it) }
            is SketchItem.Constraint, is SketchItem.Region -> Unit
        }
    }

    @Composable
    private fun Curve(curve: SketchCurve, item: SketchItem.Curve, compact: Boolean) {
        val mode = session.view.sketch
        val background = if (mode.hovered == item) Ditto.colors.surfaceHighest else Color.Transparent
        val row = Modifier.fillMaxWidth().background(background).lightsSketchItem(mode, feature, item).testTag(PICKED_ITEM)
        val angle = (curve as? SketchCurve.Line)?.let { angleOf(it, solved) }
        if (compact) {
            Row(row, Arrangement.spacedBy(Ditto.sizes.gap), Alignment.CenterVertically) {
                Icon(sketchIcon(curve), null, size = Ditto.sizes.smallIcon)
                Text(curve.kind().one(), style = Ditto.type.body)
                Size(curve, Modifier.weight(1f))
                if (angle != null) Caption(angle)
            }
        } else {
            Column(row, Arrangement.spacedBy(Ditto.sizes.gap)) {
                Size(curve)
                if (angle != null) ReadRow(Language.spoken.angle(), angle)
                if (curve is SketchCurve.Circle || curve is SketchCurve.Arc) RoundDetails(curve, solved)
            }
        }
    }

    @Composable
    private fun Size(curve: SketchCurve, inline: Modifier? = null) {
        val sizing = bindings.sizing(curve)
        val label = if (curve is SketchCurve.Line) LENGTH else RADIUS
        val measured = curve.measure(solved)
        val size = sizing?.let { sizeOf(sketch.constraints[it]) } ?: measured?.let(::startingSize) ?: return
        val commit: (String) -> Unit = { expression ->
            session.editSketch(feature) { definition ->
                sizing?.let { definition.resizedAt(it, expression, solved, session.evaluation.parameters.inScope) }
                    ?: definition.dimensioned(curve, expression)
            }
        }
        when {
            sizing == null && measured != null && curve is SketchCurve.Line && bindings.sizedOtherwise(curve) -> {
                val shown = Units.shown.length(measured)
                if (inline == null) ReadRow(label, shown) else Caption(shown, inline)
            }
            inline == null -> NumberField(label, size, length, commit)
            else -> ValueField(label, size, length, commit, inline)
        }
    }
}

private fun angleOf(line: SketchCurve.Line, solved: SolvedSketch?): String? {
    val points = solved?.geometry?.points.orEmpty()
    val a = points[line.start] ?: return null
    val b = points[line.end] ?: return null
    return Units.shown.angle(directionOf(b - a))
}

@Composable
private fun RoundDetails(curve: SketchCurve, solved: SolvedSketch?) {
    val points = solved?.geometry?.points.orEmpty()
    val centre = curve.centre?.let(points::get) ?: return
    ReadRow(Language.spoken.centre(), Units.shown.coordinates(centre.x, centre.y))
    if (curve is SketchCurve.Arc) {
        val radius = curve.measure(solved)
        val (start, end) = points[curve.start] to points[curve.end]
        if (radius != null && start != null && end != null) {
            val swept = sweepOf(directionOf(start - centre), directionOf(end - centre))
            ReadRow(Language.spoken.sweep(), Units.shown.angle(swept))
            ReadRow(LENGTH, Units.shown.length(swept * radius))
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
    val sector = sectorOf(constraint, sketch, solved)
    val size = sizeOf(constraint)?.takeIf { editable }?.let(sector::displayed)
    return ListItem(
        index,
        wordOf(constraint),
        value = names.subject(constraint).takeIf { size == null }.orEmpty(),
        about = names.subject(constraint).takeIf { size != null }.orEmpty(),
        icon = kindOf(constraint).icon,
        color = if (solved?.conflicting?.contains(index) == true) Ditto.colors.error else Color.Unspecified,
        wrong = if (solved?.redundant?.contains(index) == true && !sketch.rectangleCorner(index)) Language.spoken.repeatsOthers() else "",
        tip = names.constraint(constraint),
        look = NameLook.Strong,
        modifier = Modifier.testTag(CONSTRAINT_ROW).lightsSketchItem(session.view.sketch, feature, SketchItem.Constraint(index)),
        field = size?.let {
            {
                val dimension = if (constraint is SketchConstraint.Angle) Dimension.ANGLE else Dimension.LENGTH
                val check = expressionCheck(session.evaluation.parameters.inScope, dimension)
                ValueField(holdsOf(constraint), it, check, { typed ->
                    session.editSketch(feature) { sketch ->
                        val values = session.evaluation.parameters.inScope
                        if (typed == size) sketch else sketch.resizedAt(index, sector.converted(typed), solved, values)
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

/** Built once per set of constraints. A pick reads only its items and the points they use. */
internal class SketchBindings(constraints: List<SketchConstraint>) {
    private val byItem = constraints.indices.flatMap { index ->
        itemsOf(constraints[index]).map { it to index }
    }.groupBy({ it.first }, { it.second })
    private val lengths = mutableMapOf<Set<SketchPointId>, Int>()
    private val radii = mutableMapOf<SketchCurveId, Int>()
    private val projected = mutableSetOf<Set<SketchPointId>>()

    init {
        constraints.forEachIndexed { index, constraint ->
            when (constraint) {
                is SketchConstraint.Distance -> lengths.getOrPut(setOf(constraint.a, constraint.b)) { index }
                is SketchConstraint.HorizontalDistance -> projected += setOf(constraint.a, constraint.b)
                is SketchConstraint.VerticalDistance -> projected += setOf(constraint.a, constraint.b)
                is SketchConstraint.Radius -> radii.getOrPut(constraint.curve) { index }
                else -> Unit
            }
        }
    }

    fun sizing(curve: SketchCurve): Int? = if (curve is SketchCurve.Line) lengths[setOf(curve.start, curve.end)] else radii[curve.id]

    fun sizedOtherwise(line: SketchCurve.Line): Boolean = setOf(line.start, line.end) in projected

    fun involving(sketch: SketchDefinition, picked: List<SketchItem>): List<Int> = buildSet<Int> {
        picked.forEach { item ->
            if (item is SketchItem.Constraint && item.index in sketch.constraints.indices) add(item.index)
            addAll(byItem[item].orEmpty())
            if (item is SketchItem.Curve) {
                sketch.curvesById[item.id]?.points?.forEach { point -> addAll(byItem[SketchItem.Point(point)].orEmpty()) }
            }
        }
    }.sorted()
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

internal fun directionOf(way: Vec2): Double = atan2(way.y, way.x)

/** How far an arc turns, counterclockwise from [start] to [end]. */
internal fun sweepOf(start: Double, end: Double): Double = (end - start).let { if (it <= 0.0) it + 2 * PI else it }

private val LENGTH: String get() = Language.spoken.length()
private val RADIUS: String get() = Language.spoken.radius()
private val CONSTRAINT: String get() = Language.spoken.constraint()
private val REGION: String get() = Language.spoken.region()
private val TEXT: String get() = Language.spoken.text()
