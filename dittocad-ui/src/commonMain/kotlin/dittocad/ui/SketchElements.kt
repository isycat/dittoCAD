package dittocad.ui

import androidx.compose.ui.graphics.vector.ImageVector
import dittocad.model.document.EquationCurve
import dittocad.model.document.FeatureId
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve

/** Marks each row of an open sketch's elements in the elements panel, by what it stands for. */
const val SKETCH_ELEMENT_ROW = "sketch-element"

/** What the row of [item], which sketch [sketch] is drawn of, says: null where it is no longer there. */
internal fun Session.lineLook(sketch: FeatureId, item: SketchItem): LineLook? {
    val definition = sketchOf(this, sketch) ?: return null
    val solved = evaluation.sketches[sketch]
    val names = SketchNames(definition, solved)
    return when (item) {
        is SketchItem.Curve -> definition.curvesById[item.id]?.let { LineLook(iconOf(it), names.curve(item.id), conflict = false) }
        is SketchItem.Constraint -> definition.constraints.getOrNull(item.index)?.let {
            LineLook(kindOf(it).icon, names.constraint(it), conflict = item.index in solved?.conflicting.orEmpty())
        }
        else -> null
    }
}

private fun iconOf(curve: SketchCurve): ImageVector = when (curve) {
    is SketchCurve.Line -> SketchCommands.toolIcon(SketchTool.LINE)
    is SketchCurve.Circle -> SketchCommands.toolIcon(SketchTool.CIRCLE)
    is SketchCurve.Arc -> SketchCommands.toolIcon(SketchTool.ARC)
    is EquationCurve, is SketchCurve.Spline -> EQUATION_ICON
}

/** A row of a sketch's elements: its icon and its text, and whether it cannot hold with the rest. */
internal data class LineLook(val icon: ImageVector, val text: String, val conflict: Boolean)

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
