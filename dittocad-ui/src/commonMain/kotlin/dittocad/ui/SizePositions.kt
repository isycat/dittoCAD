package dittocad.ui

import dittocad.model.document.ShownAt
import dittocad.model.document.SketchConstraint

/** Where a sizing constraint's size was dragged to, or null. */
fun shownAtOf(constraint: SketchConstraint): ShownAt? = when (constraint) {
    is SketchConstraint.Distance -> constraint.shownAt
    is SketchConstraint.HorizontalDistance -> constraint.shownAt
    is SketchConstraint.VerticalDistance -> constraint.shownAt
    is SketchConstraint.Radius -> constraint.shownAt
    is SketchConstraint.Angle -> constraint.shownAt
    is SketchConstraint.Offset -> constraint.shownAt
    is SketchConstraint.PointGap -> constraint.shownAt
    is SketchConstraint.CurveGap -> constraint.shownAt
    is SketchConstraint.LinearPattern -> constraint.shownAt
    is SketchConstraint.CircularPattern -> constraint.shownAt
    else -> null
}

/** [constraint] with its size shown [at]; one with no size as it is. */
fun shownAt(constraint: SketchConstraint, at: ShownAt): SketchConstraint = when (constraint) {
    is SketchConstraint.Distance -> constraint.copy(shownAt = at)
    is SketchConstraint.HorizontalDistance -> constraint.copy(shownAt = at)
    is SketchConstraint.VerticalDistance -> constraint.copy(shownAt = at)
    is SketchConstraint.Radius -> constraint.copy(shownAt = at)
    is SketchConstraint.Angle -> constraint.copy(shownAt = at)
    is SketchConstraint.Offset -> constraint.copy(shownAt = at)
    is SketchConstraint.PointGap -> constraint.copy(shownAt = at)
    is SketchConstraint.CurveGap -> constraint.copy(shownAt = at)
    is SketchConstraint.LinearPattern -> constraint.copy(shownAt = at)
    is SketchConstraint.CircularPattern -> constraint.copy(shownAt = at)
    else -> constraint
}
