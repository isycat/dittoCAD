package dittocad.ui

import dittocad.kernel.math.Vec2
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPointId

/**
 * A rectangle with opposite corners at [first] and [second], and its other two at [across] and [up], each on a point of
 * the sketch where one is there; its sides held level and upright. A side the sketch already has, between the same two
 * points, is not drawn again.
 */
fun SketchDefinition.withRectangle(
    first: Placed,
    second: Placed,
    across: Placed = Placed.Free(Vec2(second.at.x, first.at.y)),
    up: Placed = Placed.Free(Vec2(first.at.x, second.at.y)),
): SketchDefinition {
    val (withA, a) = pointAt(first)
    val (withB, b) = withA.pointAt(across)
    val (withC, c) = withB.pointAt(second)
    val (withD, d) = withC.pointAt(up)
    val corners = listOf(a, b, c, d)
    val (drawn, sides) = corners.indices.fold(withD to emptyList<SketchCurveId>()) { (sketch, ids), side ->
        val (from, to) = corners[side] to corners[(side + 1) % corners.size]
        val there = linesBetween[setOf(from, to)]
        val (next, line) = there?.let { sketch to it } ?: sketch.addingCurve { SketchCurve.Line(it, from, to) }
        next to ids + line
    }
    val level = SketchConstraint.Horizontal(sides.first())
    val rectangle = if (level in constraints) drawn else drawn.constrained(level)
    return sides.indices.fold(rectangle) { sketch, side ->
        val a = sides[side]
        val b = sides[(side + 1) % sides.size]
        if (b in rightAngles[a].orEmpty()) sketch else sketch.constrained(SketchConstraint.Perpendicular(a, b))
    }
}

internal fun SketchDefinition.rectangleCorner(index: Int): Boolean {
    val angle = constraints.getOrNull(index) as? SketchConstraint.Perpendicular ?: return false
    val a = curvesById[angle.a] as? SketchCurve.Line ?: return false
    val b = curvesById[angle.b] as? SketchCurve.Line ?: return false
    val vertex = a.ends.intersect(b.ends.toSet()).singleOrNull() ?: return false
    fun opposite(line: SketchCurve.Line): Set<SketchPointId> {
        val end = line.ends.single { it != vertex }
        return rightAngles[line.id].orEmpty().mapNotNullTo(mutableSetOf()) { id ->
            curvesById[id]?.ends?.takeIf { end in it }?.singleOrNull { it != end && it != vertex }
        }
    }
    return opposite(a).intersect(opposite(b)).any { corner ->
        val c = linesBetween[(a.ends - vertex + corner).toSet()]
        val d = linesBetween[(b.ends - vertex + corner).toSet()]
        c != null && d != null && d in rightAngles[c].orEmpty()
    }
}
