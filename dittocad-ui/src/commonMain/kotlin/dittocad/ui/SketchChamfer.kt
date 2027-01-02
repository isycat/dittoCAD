package dittocad.ui

import dittocad.kernel.math.Vec2
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPointId

private typealias End = Pair<SketchCurveId, SketchPointId>

internal fun List<CornerCut>.compatible(): Boolean {
    val touched = mutableMapOf<End, Vec2>()
    fun accepts(side: CornerSide, at: Vec2): Boolean {
        val line = side.line
        if (touched.put(line.id to side.replaced, at) != null) return false
        val far = if (line.start == side.replaced) line.end else line.start
        val other = touched[line.id to far] ?: return true
        return ((other - at) dot side.towards) > 0.0
    }
    return all { accepts(it.corner.first, it.a) && accepts(it.corner.second, it.b) }
}

internal fun SketchDefinition.withCorners(cuts: List<CornerCut>, written: String, construction: Boolean = false): SketchDefinition {
    val ends = mutableMapOf<End, SketchPointId>()
    val additions = cuts.runningFold(SketchDefinition(nextId = nextId)) { previous, cut ->
        val sketch = SketchDefinition(nextId = previous.nextId)
        val (withFirst, first) = sketch.addingPoint(cut.a.x, cut.a.y)
        val (withBoth, second) = withFirst.addingPoint(cut.b.x, cut.b.y)
        val corner = cut.corner
        ends[corner.first.line.id to corner.first.replaced] = first
        ends[corner.second.line.id to corner.second.replaced] = second
        if (cut.centre == null) {
            withBoth.chamfered(corner, first, second, written)
        } else {
            withBoth.filleted(cut, first, second, written)
        }
    }
    val trimmed = curves.map { curve ->
        if (curve !is SketchCurve.Line) return@map curve
        val a = ends[curve.id to curve.start]
        val b = ends[curve.id to curve.end]
        if (a == null && b == null) curve else curve.copy(start = a ?: curve.start, end = b ?: curve.end)
    }
    val drawn = additions.flatMap { it.curves }
    val made = copy(
        curves = trimmed + if (construction) drawn.map { it.asConstruction(true) } else drawn,
        points = points + additions.flatMap { it.points },
        constraints = constraints + additions.flatMap { it.constraints },
        nextId = additions.last().nextId,
    )
    val retired = ends.keys.map { it.second }.toMutableSet()
    made.curves.forEach { retired.removeAll(it.points) }
    made.texts.forEach { retired.remove(it.anchor) }
    retired.remove(SketchPointId.ORIGIN)
    return if (retired.isEmpty()) made else made.without(retired.map(SketchItem::Point))
}

private fun SketchDefinition.filleted(cut: CornerCut, a: SketchPointId, b: SketchPointId, written: String): SketchDefinition {
    val centre = checkNotNull(cut.centre)
    val (withCentre, middle) = addingPoint(centre.x, centre.y)
    val (start, end) = if (cut.forward) a to b else b to a
    val (withArc, arc) = withCentre.addingCurve { SketchCurve.Arc(it, middle, start, end, cut.size) }
    return withArc
        .constrained(SketchConstraint.Tangent(cut.corner.first.line.id, arc, at = a))
        .constrained(SketchConstraint.Tangent(cut.corner.second.line.id, arc, at = b))
        .constrained(SketchConstraint.Radius(arc, written))
}

private fun SketchDefinition.chamfered(corner: FilletCorner, a: SketchPointId, b: SketchPointId, written: String): SketchDefinition {
    val (base, at) = corner.shared?.let { this to it } ?: addingPoint(corner.at.x, corner.at.y)
    val (withCut, _) = base.addingCurve { SketchCurve.Line(it, a, b) }
    val (withLegA, legA) = withCut.addingCurve { SketchCurve.Line(it, at, a, construction = true) }
    val (withLegs, legB) = withLegA.addingCurve { SketchCurve.Line(it, at, b, construction = true) }
    return withLegs
        .constrained(SketchConstraint.Collinear(corner.first.line.id, legA))
        .constrained(SketchConstraint.Collinear(corner.second.line.id, legB))
        .constrained(SketchConstraint.Equal(legA, legB))
        .constrained(SketchConstraint.Distance(at, a, written))
}
