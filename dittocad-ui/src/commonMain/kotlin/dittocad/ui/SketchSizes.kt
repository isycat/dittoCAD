package dittocad.ui

import dittocad.code.units.Quantity
import dittocad.kernel.math.Vec2
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.evaluation.SolvedSketch
import dittocad.numbers.Notation
import dittocad.viewport.Annotation
import kotlin.math.abs

/**
 * A size shown on an open sketch, and what setting it does: [set] is the sketch with the size made an expression. A
 * dimension the sketch has is edited in place; what an element measures, where it has no dimension, becomes one.
 */
class SketchSize(val shown: DrivenSize, val set: (SketchDefinition, String) -> SketchDefinition)

/**
 * Every size an open sketch shows: its dimensions, and what each element without one measures, so no element's size
 * is ever hidden. A measured size is shown muted and, clicked, opens at its value to the hundredth, to become a
 * dimension with Enter. Of the level sides of a rectangle, and of its upright sides, one each is measured: the other
 * is the same.
 */
fun sketchSizesShown(sketch: SketchDefinition, solved: SolvedSketch, parameters: Map<String, Quantity>): List<SketchSize> {
    val dimensions = sketchSizes(sketch, solved, parameters).map { (index, size) ->
        SketchSize(size) { definition, expression ->
            definition.copy(
                constraints = definition.constraints.mapIndexed { at, old ->
                    if (at ==
                        index
                    ) {
                        resized(old, expression)
                    } else {
                        old
                    }
                },
            )
        }
    }
    return dimensions + measuredSizes(sketch, solved)
}

private fun measuredSizes(sketch: SketchDefinition, solved: SolvedSketch): List<SketchSize> {
    val sized = sketch.constraints.flatMap { sizedCurves(it, sketch) }.toSet()
    val unsized = sketch.curves.filter { it.id !in sized }
    val lines = unsized.filterIsInstance<SketchCurve.Line>().filterNot { repeats(it, unsized, sketch, solved) }
    return lines.mapNotNull { measuredLength(it, solved) } + unsized.mapNotNull { measuredRadius(it, solved) }
}

/** The curves a sizing constraint sizes: a line whose two ends it spaces, or the circle or arc whose radius it holds. */
private fun sizedCurves(constraint: SketchConstraint, sketch: SketchDefinition): List<SketchCurveId> {
    val ends = when (constraint) {
        is SketchConstraint.Distance -> setOf(constraint.a, constraint.b)
        is SketchConstraint.HorizontalDistance -> setOf(constraint.a, constraint.b)
        is SketchConstraint.VerticalDistance -> setOf(constraint.a, constraint.b)
        is SketchConstraint.Radius -> return listOf(constraint.curve)
        else -> return emptyList()
    }
    return sketch.curves.filterIsInstance<SketchCurve.Line>().filter { setOf(it.start, it.end) == ends }.map { it.id }
}

/**
 * Whether [line] is held level, or upright, and as long as another such line before it among [unsized]: a
 * rectangle's opposite side, whose size its first side already shows.
 */
private fun repeats(line: SketchCurve.Line, unsized: List<SketchCurve>, sketch: SketchDefinition, solved: SolvedSketch): Boolean {
    val held = heldAs(line.id, sketch) ?: return false
    val length = lengthOf(line, solved) ?: return false
    return unsized.takeWhile { it != line }.filterIsInstance<SketchCurve.Line>().any { other ->
        heldAs(other.id, sketch) == held && lengthOf(other, solved)?.let { abs(it - length) <= SAME * maxOf(1.0, length) } == true
    }
}

/** How a constraint holds a line: level or upright. */
private enum class Held { LEVEL, UPRIGHT }

/** Whether [line] is held level or upright, by a constraint the sketch has, or null for neither. */
private fun heldAs(line: SketchCurveId, sketch: SketchDefinition): Held? = sketch.constraints.firstNotNullOfOrNull {
    when {
        it is SketchConstraint.Horizontal && it.line == line -> Held.LEVEL
        it is SketchConstraint.Vertical && it.line == line -> Held.UPRIGHT
        else -> null
    }
}

private fun lengthOf(line: SketchCurve.Line, solved: SolvedSketch): Double? {
    val points = solved.geometry.points
    return points[line.start]?.let { a -> points[line.end]?.let { b -> a.distanceTo(b) } }
}

private fun measuredLength(line: SketchCurve.Line, solved: SolvedSketch): SketchSize? {
    val points = solved.geometry.points
    val length = lengthOf(line, solved)?.takeIf { it > 0.0 } ?: return null
    val a = points.getValue(line.start)
    val b = points.getValue(line.end)
    val frame = solved.frame
    val annotation = Annotation.Span(
        lifted(frame, a),
        lifted(frame, b),
        aside(frame, a, b, middleOf(solved)),
        Notation.ON_MODEL.length(length),
    )
    return SketchSize(DrivenSize("Length of ${line.id}", startingSize(length), annotation, measured = true)) { definition, expression ->
        definition.constrained(SketchConstraint.Distance(line.start, line.end, expression))
    }
}

private fun measuredRadius(curve: SketchCurve, solved: SolvedSketch): SketchSize? {
    if (curve is SketchCurve.Line) return null
    val radius = solved.geometry.radii[curve.id] ?: return null
    val annotation = radiusOf(curve, solved, "R ${Notation.ON_MODEL.length(radius)}") ?: return null
    return SketchSize(DrivenSize("Radius of ${curve.id}", startingSize(radius), annotation, measured = true)) { definition, expression ->
        definition.constrained(SketchConstraint.Radius(curve.id, expression))
    }
}

/**
 * A size the curve being drawn has so far, from [from] to [to] in the sketch's plane, reading [text]: a [radius] from
 * its centre, or a length, set off towards [away] where that is given.
 */
data class LiveSize(val from: Vec2, val to: Vec2, val text: String, val radius: Boolean = false, val away: Vec2? = null)

/**
 * The sizes of what the drawing tool would draw next, as the pointer moves: a line's length, a rectangle's width and
 * height, a circle's radius, an arc's radius. None until the first point is placed.
 */
fun liveSizes(mode: SketchMode): List<LiveSize> {
    val pointer = mode.pointer ?: return emptyList()
    val placed = mode.placed.map { it.at }
    fun length(a: Vec2, b: Vec2, away: Vec2? = null) = LiveSize(a, b, Notation.ON_MODEL.length(a.distanceTo(b)), away = away)
    fun radius(centre: Vec2, rim: Vec2) = LiveSize(centre, rim, "R ${Notation.ON_MODEL.length(centre.distanceTo(rim))}", radius = true)
    return when (mode.tool) {
        SketchTool.SELECT -> emptyList()
        SketchTool.LINE -> listOfNotNull(placed.lastOrNull()?.let { length(it, pointer) })
        // Each side set off away from the rectangle, outside the shape it measures.
        SketchTool.RECTANGLE -> placed.firstOrNull()?.let { corner ->
            val turn = Vec2(pointer.x, corner.y)
            listOf(
                length(corner, turn, Vec2(0.0, if (corner.y >= pointer.y) 1.0 else -1.0)),
                length(turn, pointer, Vec2(if (pointer.x >= corner.x) 1.0 else -1.0, 0.0)),
            )
        }.orEmpty()
        SketchTool.CIRCLE -> listOfNotNull(placed.firstOrNull()?.let { radius(it, pointer) })
        SketchTool.ARC -> listOfNotNull(placed.firstOrNull()?.let { centre -> radius(centre, placed.getOrNull(1) ?: pointer) })
    }.filter { it.from != it.to }
}

// Two lengths this close, relative to their size, are one length: the solver's own tolerance is far finer.
private const val SAME = 1e-9
