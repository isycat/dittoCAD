package dittocad.ui

import dittocad.kernel.math.Vec2
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPointId
import kotlin.math.abs

internal val constraintTools = listOf(
    ConstraintKind.HORIZONTAL,
    ConstraintKind.PARALLEL,
    ConstraintKind.PERPENDICULAR,
    ConstraintKind.COLLINEAR,
    ConstraintKind.EQUAL,
    ConstraintKind.COINCIDENT,
    ConstraintKind.ON_CURVE,
    ConstraintKind.MIDPOINT,
    ConstraintKind.TANGENT,
    ConstraintKind.CONCENTRIC,
    ConstraintKind.SYMMETRIC,
    ConstraintKind.FIXED,
    ConstraintKind.DIMENSION,
)

internal val ConstraintKind.toolTitle get() = if (this == ConstraintKind.HORIZONTAL) Language.spoken.levelOrUpright() else title
internal val ConstraintKind.toolIcon get() = if (this == ConstraintKind.HORIZONTAL) Glyphs.LevelOrUpright else icon

internal fun turnedLine(sketch: SketchDefinition, level: SketchConstraint.Horizontal, index: Int?): SketchDefinition {
    val line = sketch.curvesById.getValue(level.line) as SketchCurve.Line
    val fixedEnd = line.end == SketchPointId.ORIGIN || SketchConstraint.Fixed(line.end) in sketch.constraints
    val start = if (fixedEnd) line.end else line.start
    val end = if (fixedEnd) line.start else line.end
    fun at(id: SketchPointId) = sketch.pointsById[id]?.let { Vec2(it.x, it.y) } ?: Vec2(0.0, 0.0)
    val from = at(start)
    val way = at(end) - from
    val upright = SketchConstraint.Vertical(line.id)
    if (index == null) return sketch.constrained(if (abs(way.x) >= abs(way.y)) level else upright)
    val next = if (sketch.constraints[index] is SketchConstraint.Horizontal) upright else level
    // A perpendicular start would solve by shrinking the line to a point.
    val to = from + Vec2(-way.y, way.x)
    return sketch.copy(
        points = sketch.points.map { if (it.id == end) it.copy(x = to.x, y = to.y) else it },
        constraints = sketch.constraints.toMutableList().apply { set(index, next) },
    )
}
