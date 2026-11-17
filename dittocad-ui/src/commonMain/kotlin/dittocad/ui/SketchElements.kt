package dittocad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dittocad.model.document.EquationCurve
import dittocad.model.document.FeatureId
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve

/** Marks each row of an open sketch's elements in the elements panel, by what it stands for. */
const val SKETCH_ELEMENT_ROW = "sketch-element"

/**
 * What the open sketch [sketch] is composed of, as rows under its own in the elements panel, [indent] in from it: its
 * curves, then its constraints. A row lights what it stands for in the drawing while the pointer is on it, and a click
 * picks it there, Shift adding it to what is picked; picked, it is filled. A constraint that cannot hold with the others
 * is in the error colour.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun SketchElementRows(session: Session, sketch: FeatureId, indent: Dp) {
    val mode = session.view.sketch
    if (mode.feature != sketch) return
    val definition = sketchOf(session, sketch) ?: return
    val solved = session.evaluation.sketches[sketch]
    val conflicting = solved?.conflicting.orEmpty()
    val names = SketchNames(definition, solved)
    val curves = definition.curves.map { curve ->
        val icon = when (curve) {
            is SketchCurve.Line -> SketchCommands.toolIcon(SketchTool.LINE)
            is SketchCurve.Circle -> SketchCommands.toolIcon(SketchTool.CIRCLE)
            is SketchCurve.Arc -> SketchCommands.toolIcon(SketchTool.ARC)
            is EquationCurve, is SketchCurve.Spline -> EQUATION_ICON
        }
        ElementLine(SketchItem.Curve(curve.id), icon, names.curve(curve.id), conflict = false)
    }
    val constraints = definition.constraints.mapIndexed { index, constraint ->
        ElementLine(SketchItem.Constraint(index), kindOf(constraint).icon, names.constraint(constraint), conflict = index in conflicting)
    }
    (curves + constraints).forEach { line ->
        val picked = line.item in mode.picked
        val colors = MaterialTheme.colorScheme
        Row(
            Modifier.fillMaxWidth().heightIn(min = ROW_HEIGHT).testTag("$SKETCH_ELEMENT_ROW:${line.item}")
                .background(if (picked) colors.secondaryContainer else Color.Transparent, MaterialTheme.shapes.small)
                .onPointerEvent(PointerEventType.Enter) { mode.hovered = line.item }
                .onPointerEvent(PointerEventType.Exit) { if (mode.hovered == line.item) mode.hovered = null }
                .onPointerEvent(PointerEventType.Press) { mode.pick(line.item, adding = it.keyboardModifiers.addsToSelection) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Spacer(Modifier.width(indent + NESTED))
            val tint = if (line.conflict) colors.error else colors.onSurfaceVariant
            Icon(line.icon, null, Modifier.padding(horizontal = 6.dp).size(ROW_ICON), tint = tint)
            Text(
                line.text,
                style = MaterialTheme.typography.bodyMedium,
                color = if (line.conflict) colors.error else colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** A row of a sketch's elements: what it stands for, its icon and its text, and whether it cannot hold with the rest. */
private class ElementLine(val item: SketchItem, val icon: ImageVector, val text: String, val conflict: Boolean)

/** The kind of constraint [constraint] is, for its icon: a size of any sort is a dimension. */
internal fun kindOf(constraint: SketchConstraint): ConstraintKind = when (constraint) {
    is SketchConstraint.Horizontal -> ConstraintKind.HORIZONTAL
    is SketchConstraint.Vertical -> ConstraintKind.VERTICAL
    is SketchConstraint.Parallel -> ConstraintKind.PARALLEL
    is SketchConstraint.Collinear -> ConstraintKind.COLLINEAR
    is SketchConstraint.Symmetric -> ConstraintKind.SYMMETRIC
    is SketchConstraint.Perpendicular -> ConstraintKind.PERPENDICULAR
    is SketchConstraint.Equal -> ConstraintKind.EQUAL
    is SketchConstraint.Tangent, is SketchConstraint.RoundsTouching -> ConstraintKind.TANGENT
    is SketchConstraint.Concentric -> ConstraintKind.CONCENTRIC
    is SketchConstraint.Coincident -> ConstraintKind.COINCIDENT
    is SketchConstraint.OnCurve -> ConstraintKind.ON_CURVE
    is SketchConstraint.Midpoint -> ConstraintKind.MIDPOINT
    is SketchConstraint.Fixed, is SketchConstraint.UsesEdge -> ConstraintKind.FIXED
    is SketchConstraint.Distance, is SketchConstraint.HorizontalDistance,
    is SketchConstraint.VerticalDistance, is SketchConstraint.Radius, is SketchConstraint.Angle, is SketchConstraint.Offset,
    is SketchConstraint.PointGap, is SketchConstraint.CurveGap, is SketchConstraint.LinearPattern, is SketchConstraint.CircularPattern,
    -> ConstraintKind.DIMENSION
}

// The elements panel's rows, matched: their height and icon, and how far a sketch's own rows stand in from the sketch's.
private val ROW_HEIGHT = 32.dp
private val ROW_ICON = 18.dp
private val NESTED = 18.dp
