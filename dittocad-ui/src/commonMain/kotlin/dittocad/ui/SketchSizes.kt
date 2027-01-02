package dittocad.ui

import dittocad.code.units.Quantity
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.model.document.FeatureId
import dittocad.model.document.MeasuredAt
import dittocad.model.document.ShownAt
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPointId
import dittocad.model.evaluation.SolvedSketch
import dittocad.model.evaluation.lifted
import dittocad.viewport.Annotation
import dittocad.viewport.Camera
import kotlin.math.abs
import kotlin.math.atan2

/**
 * A size shown on an open sketch, and what setting it does: [set] is the sketch with the size made an expression. A
 * dimension the sketch has is edited in place; what an element measures, where it has no dimension, becomes one. A
 * dimension is dragged to where it reads best: [place] is the sketch with it shown at a point of its plane.
 */
class SketchSize(
    val shown: DrivenSize,
    val place: ((SketchDefinition, Vec2) -> SketchDefinition)? = null,
    /** Points of the sketch's plane on what it measures: it is seen only where all of them are drawn (report 319). */
    val on: List<Vec2> = emptyList(),
    val set: (SketchDefinition, String) -> SketchDefinition,
)

/**
 * Every size an open sketch shows: its dimensions, and what each element without one measures, so no element's size
 * is ever hidden. A measured size is shown muted and, clicked, opens at its value to the micrometre, to become a
 * dimension with Enter; each is keyed by its curve, as two of a kind share a label. Of the level sides of a rectangle,
 * and of its upright sides, one each is measured: the other is the same.
 */
fun sketchSizesShown(sketch: SketchDefinition, solved: SolvedSketch, parameters: Map<String, Quantity>): List<SketchSize> {
    val dimensions = sketchSizes(sketch, solved, parameters).map { (index, size) ->
        fun changed(definition: SketchDefinition, change: (SketchConstraint) -> SketchConstraint) =
            definition.copy(constraints = definition.constraints.mapIndexed { at, old -> if (at == index) change(old) else old })
        val middle = sizeMiddle(sketch.constraints[index], sketch, solved)
        val sector = sectorOf(sketch.constraints[index], sketch, solved)
        SketchSize(
            size,
            on = measuredOn(sketch.constraints[index], sketch, solved),
            set = { definition, expression ->
                if (expression == size.expression) definition else definition.resizedAt(index, sector.converted(expression), solved, parameters)
            },
            place = middle?.let { from ->
                { definition, at -> changed(definition) { shownAt(it, ShownAt(at.x - from.x, at.y - from.y)) } }
            },
        )
    }
    return dimensions + measuredSizes(sketch, solved)
}

/**
 * What a sketch's dimension shown on it is, as an item of the open sketch: picked by a click on it, picked with the
 * menu opened at it by the right button, and taken out with Delete; outside a sketch, nothing.
 */
fun sketchSizeItems(session: Session, menu: (androidx.compose.ui.geometry.Offset) -> Unit): SizeItems {
    val mode = session.view.sketch
    val sketch = mode.feature ?: return SizeItems.NONE
    fun pick(size: DrivenSize) = size.stands?.let { mode.picked = listOf(it) }
    return SizeItems(
        pick = ::pick,
        menu = { size, at ->
            pick(size)
            menu(at)
        },
        remove = { size ->
            size.stands?.let { item ->
                session.editSketch(sketch) { it.without(listOf(item)) }
                mode.picked = emptyList()
            } != null
        },
    )
}

/**
 * The size as shown on sketch [feature]: a dimension dragged on the screen to a point of the sketch's plane, [frame], is
 * shown there, the whole drag one step of undo.
 */
fun SketchSize.dragged(session: Session, feature: FeatureId, frame: Frame): DrivenSize {
    val place = place ?: return shown
    val move = SizeMove(start = session::beginGesture, end = session::endGesture, to = { at, camera, size ->
        onPlane(camera, frame, Vec2(at.x.toDouble(), at.y.toDouble()), size.first, size.second)?.let { point ->
            session.editSketch(feature) { place(it, point) }
        }
    })
    return with(shown) { DrivenSize(label, expression, annotation, measured, move, dimension, drive, key, stands) }
}

internal fun SketchDefinition.released(offer: Unlocking.OfDimension): SketchDefinition {
    if (constraints.getOrNull(offer.index) != offer.constraint) return this
    val free = copy(constraints = constraints.filterIndexed { index, _ -> index != offer.index })
    val at = shownAtOf(offer.constraint) ?: return free
    return sizedCurves(offer.constraint, this).fold(free) { sketch, curve -> sketch.measuredAt(curve, at) }
}

private fun measuredSizes(sketch: SketchDefinition, solved: SolvedSketch): List<SketchSize> {
    val sized = sketch.constraints.flatMap { sizedCurves(it, sketch) }.toSet()
    val unsized = sketch.curves.filter { it.id !in sized }
    // A side is shown once: not again where a side the same way, sized or shown before it, has its length.
    val holds = sketch.heldLines()
    val sizedLines = sketch.curves.filter { it.id in sized }
    val lines = unsized.filterIsInstance<SketchCurve.Line>().filterNot { line ->
        repeats(line, sizedLines + unsized.takeWhile { it != line }, holds, solved)
    }
    return lines.mapNotNull { measuredLength(it, sketch, solved) } + unsized.mapNotNull { measuredRadius(it, sketch, solved) }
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
    return listOfNotNull(sketch.linesBetween[ends])
}

/**
 * Whether [line] is held level, or upright, and as long as another such line among [others]: a rectangle's opposite
 * side, whose size its first side already shows, measured or held by a dimension.
 */
private fun repeats(line: SketchCurve.Line, others: List<SketchCurve>, holds: Map<SketchCurveId, Held>, solved: SolvedSketch): Boolean {
    val held = holds[line.id] ?: return false
    val length = lengthOf(line, solved) ?: return false
    return others.filterIsInstance<SketchCurve.Line>().any { other ->
        holds[other.id] == held && lengthOf(other, solved)?.let { abs(it - length) <= SAME * maxOf(1.0, length) } == true
    }
}

/** How a constraint holds a line: level or upright. */
private enum class Held { LEVEL, UPRIGHT }

private fun SketchDefinition.heldLines(): Map<SketchCurveId, Held> = buildMap {
    val pending = ArrayDeque<SketchCurveId>()
    axisHolds.forEach { (line, index) ->
        put(line, if (constraints[index] is SketchConstraint.Horizontal) Held.LEVEL else Held.UPRIGHT)
        pending.addLast(line)
    }
    while (pending.isNotEmpty()) {
        val line = pending.removeFirst()
        val across = if (getValue(line) == Held.LEVEL) Held.UPRIGHT else Held.LEVEL
        rightAngles[line].orEmpty().filterNot { it in this }.forEach {
            put(it, across)
            pending.addLast(it)
        }
    }
}

private fun lengthOf(line: SketchCurve.Line, solved: SolvedSketch): Double? =
    solved.geometry.at(line.start)?.let { a -> solved.geometry.at(line.end)?.let { b -> a.distanceTo(b) } }

/**
 * What [line] measures, where no dimension holds its length: shown where it was dragged to, from the middle of the
 * line, and dragged there again; set, a dimension shown where it was.
 */
private fun measuredLength(line: SketchCurve.Line, sketch: SketchDefinition, solved: SolvedSketch): SketchSize? {
    val points = solved.geometry.points
    val length = lengthOf(line, solved)?.takeIf { it > 0.0 } ?: return null
    val a = points.getValue(line.start)
    val b = points.getValue(line.end)
    val frame = solved.frame
    val middle = (a + b) * MIDDLE
    val at = sketch.measuredAt.firstOrNull { it.curve == line.id }?.to
    // Its ends in the model: a free end off the plane at its height, so a line in 3D shows its size beside itself.
    val annotation = Annotation.Span(
        inModel(solved, line.start),
        inModel(solved, line.end),
        aside(frame, a, b, solved.geometry.middle),
        Units.onModel.length(length),
        label = at?.let { lifted(frame, middle + Vec2(it.x, it.y)) },
    )
    return SketchSize(
        DrivenSize(LINE_LENGTH, startingSize(length), annotation, measured = true, key = "$LINE_LENGTH ${line.id.value}"),
        place = { definition, to -> definition.measuredAt(line.id, ShownAt(to.x - middle.x, to.y - middle.y)) },
        on = listOf(a, middle, b),
    ) { definition, expression ->
        definition.unmeasured(line.id).constrained(SketchConstraint.Distance(line.start, line.end, expression, at))
    }
}

/** What a circle or an arc measures, where no dimension holds its radius, as [measuredLength] a line's, from its centre. */
private fun measuredRadius(curve: SketchCurve, sketch: SketchDefinition, solved: SolvedSketch): SketchSize? {
    if (curve is SketchCurve.Line) return null
    val radius = solved.geometry.radii[curve.id] ?: return null
    val centre = curve.centre?.let(solved.geometry.points::get) ?: return null
    val at = sketch.measuredAt.firstOrNull { it.curve == curve.id }?.to
    val annotation = radiusOf(curve, solved, "R ${Units.onModel.length(radius)}", at) ?: return null
    val label = if (curve is SketchCurve.Circle) Language.spoken.pickerRadiusOfCircle() else Language.spoken.pickerRadiusOfArc()
    return SketchSize(
        DrivenSize(label, startingSize(radius), annotation, measured = true, key = "$label ${curve.id.value}"),
        place = { definition, to -> definition.measuredAt(curve.id, ShownAt(to.x - centre.x, to.y - centre.y)) },
        on = pointsOn(curve, solved),
    ) { definition, expression ->
        definition.unmeasured(curve.id).constrained(SketchConstraint.Radius(curve.id, expression, at))
    }
}

/** [this] sketch with the size it measures of [curve] shown [at]. */
private fun SketchDefinition.measuredAt(curve: SketchCurveId, at: ShownAt) =
    copy(measuredAt = unmeasured(curve).measuredAt + MeasuredAt(curve, at))

/** [this] sketch with no place kept for the size it measures of [curve]. */
internal fun SketchDefinition.unmeasured(curve: SketchCurveId) = copy(measuredAt = measuredAt.filterNot { it.curve == curve })

/** The two ends of what a distance measures, on the sketch's plane: a level or upright one's along its axis. */
internal fun measuredBetween(constraint: SketchConstraint, sketch: SketchDefinition, solved: SolvedSketch): Pair<Vec2, Vec2>? {
    val points = solved.geometry.points
    fun between(a: SketchPointId, b: SketchPointId): Pair<Vec2, Vec2>? = points[a]?.let { from -> points[b]?.let { from to it } }
    return when (constraint) {
        is SketchConstraint.Distance -> between(constraint.a, constraint.b)
        is SketchConstraint.HorizontalDistance -> between(constraint.a, constraint.b)?.let { (a, b) -> a to Vec2(b.x, a.y) }
        is SketchConstraint.VerticalDistance -> between(constraint.a, constraint.b)?.let { (a, b) -> a to Vec2(a.x, b.y) }
        is SketchConstraint.Offset -> offsetBetween(constraint, sketch, solved)
        is SketchConstraint.PointGap, is SketchConstraint.CurveGap -> Nearest.ofGap(constraint, sketch, solved)
        is SketchConstraint.LinearPattern -> patternStep(constraint, solved)
        else -> null
    }
}

/** One step of a linear pattern: from the first point it copies a step on towards that point's first copy. */
private fun patternStep(pattern: SketchConstraint.LinearPattern, solved: SolvedSketch): Pair<Vec2, Vec2>? =
    firstCopyOf(pattern, solved.geometry.points)?.let { it.from to it.from + (it.to - it.from) * (1.0 / it.number) }

/**
 * What an offset measures: from the middle of the offset line square across to the line it is offset from, or from
 * one circle to the other up and to the right of their centre.
 */
private fun offsetBetween(offset: SketchConstraint.Offset, sketch: SketchDefinition, solved: SolvedSketch): Pair<Vec2, Vec2>? {
    val (curve, from) = listOf(offset.curve, offset.from).map { id -> sketch.curvesById[id] }
    return when {
        curve is SketchCurve.Line && from is SketchCurve.Line -> linesBetween(curve, from, solved.geometry.points)
        curve != null && from != null && curve !is SketchCurve.Line && from !is SketchCurve.Line -> roundsBetween(curve, from, solved)
        else -> null
    }
}

/** From the middle of [line] square across to the line [from]. */
private fun linesBetween(line: SketchCurve.Line, from: SketchCurve.Line, points: Map<SketchPointId, Vec2>): Pair<Vec2, Vec2>? {
    val (start, end) = (points[line.start] ?: return null) to (points[line.end] ?: return null)
    val (a, b) = (points[from.start] ?: return null) to (points[from.end] ?: return null)
    val middle = (start + end) * MIDDLE
    val way = b - a
    return (a + way * (((middle - a) dot way) / (way dot way))) to middle
}

/** From the circle or arc [from] out to [curve] round the same centre, up and to the right of it. */
private fun roundsBetween(curve: SketchCurve, from: SketchCurve, solved: SolvedSketch): Pair<Vec2, Vec2>? {
    val centre = curve.centre?.let(solved.geometry.points::get)
    val outer = solved.geometry.radii[curve.id]
    val inner = solved.geometry.radii[from.id]
    if (centre == null || outer == null || inner == null) return null
    val toward = Vec2(DIAGONAL, DIAGONAL)
    return (centre + toward * inner) to (centre + toward * outer)
}

/**
 * What a size's place is measured from, on the sketch's plane: the middle of what it measures, a radius's centre, an
 * angle's vertex, where its lines meet.
 */
fun sizeMiddle(constraint: SketchConstraint, sketch: SketchDefinition, solved: SolvedSketch): Vec2? =
    measuredBetween(constraint, sketch, solved)?.let { (a, b) -> (a + b) * MIDDLE }
        ?: (constraint as? SketchConstraint.Radius)?.let { radius -> sketch.curvesById[radius.curve] }
            ?.centre?.let(solved.geometry.points::get)
        ?: (constraint as? SketchConstraint.Angle)?.let { angleVertex(it, sketch, solved) }
        ?: (constraint as? SketchConstraint.CircularPattern)?.let { solved.geometry.points[it.centre] }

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

/**
 * A size the curve being drawn has so far, from [from] to [to] in the sketch's plane, reading [text]: a [radius] from
 * its centre, or a length, set off towards [away] where that is given.
 */
data class LiveSize(
    val from: Vec2,
    val to: Vec2,
    val text: String,
    val radius: Boolean = false,
    val away: Vec2? = null,
    val angle: Boolean = false,
)

/** A polygon's radius to its corner with how many sides it has, which a count typed after a comma changes; else [size]. */
private fun withSides(mode: SketchMode, size: LiveSize): LiveSize =
    if (mode.tool == SketchTool.POLYGON) size.copy(text = Language.spoken.sides2(size.text, mode.previewSides)) else size

/**
 * The sizes of what the drawing tool would draw next, as the pointer moves: a line's length, a rectangle's width and
 * height, a circle's radius, an arc's radius. None until the first point is placed.
 */
fun liveSizes(mode: SketchMode): List<LiveSize> {
    val pointer = mode.previewPoint() ?: return emptyList()
    val placed = mode.placed.map { it.at }
    fun length(a: Vec2, b: Vec2) = LiveSize(a, b, Units.onModel.length(a.distanceTo(b)))
    fun radius(centre: Vec2, rim: Vec2) = LiveSize(centre, rim, "R ${Units.onModel.length(centre.distanceTo(rim))}", radius = true)
    return when (mode.tool) {
        SketchTool.SELECT, SketchTool.TRIM, SketchTool.SPLIT, SketchTool.EXTEND, SketchTool.FILLET, SketchTool.CHAMFER,
        SketchTool.OFFSET, SketchTool.USE_EDGE,
        SketchTool.TEXT,
        -> emptyList()
        SketchTool.CIRCLE_3_POINTS, SketchTool.ARC_3_POINTS -> placed.getOrNull(1)?.let { end ->
            val centre = circleCentre(placed.first(), end, pointer)
            listOf(radius(centre ?: pointer, pointer))
        }.orEmpty()
        SketchTool.CIRCLE_2_POINTS, SketchTool.TANGENT_ARC -> listOfNotNull(placed.firstOrNull()?.let { length(it, pointer) })
        SketchTool.LINE -> placed.lastOrNull()?.let { listOfNotNull(length(it, pointer), turnTyped(mode, it, pointer)) }.orEmpty()
        SketchTool.SLOT -> slotSizes(placed, pointer)
        SketchTool.RECTANGLE -> placed.firstOrNull()?.let { rectangleSides(it, pointer) }.orEmpty()
        // Its whole width and height, the corner across from the pointer's as far the other side of the centre.
        SketchTool.CENTRE_RECTANGLE -> placed.firstOrNull()?.let { rectangleSides(it * 2.0 - pointer, pointer) }.orEmpty()
        SketchTool.CIRCLE, SketchTool.POLYGON -> listOfNotNull(placed.firstOrNull()?.let { withSides(mode, radius(it, pointer)) })
        SketchTool.ARC -> listOfNotNull(placed.firstOrNull()?.let { centre -> radius(centre, placed.getOrNull(1) ?: pointer) })
    }.filter { shows(mode, it) }
}

// A size of nothing shows only where one is being typed.
private fun shows(mode: SketchMode, size: LiveSize) = size.from != size.to || mode.drawingInput != null

/** A slot's length from centre to centre, then its width, square across it through the pointer. */
private fun slotSizes(placed: List<Vec2>, pointer: Vec2): List<LiveSize> {
    val ends = if (placed.size < 2) placed.firstOrNull()?.let { it to pointer } else slotAcross(placed[0], placed[1], pointer)
    return listOfNotNull(ends?.let { (from, to) -> LiveSize(from, to, Units.onModel.length(from.distanceTo(to))) })
}

/** The angle a line from [start] to [pointer] is drawn at, while it is being typed or once it is. */
private fun turnTyped(mode: SketchMode, start: Vec2, pointer: Vec2): LiveSize? {
    val input = mode.drawingInput ?: return null
    if (input.active != 1 && input.angle == null) return null
    val delta = pointer - start
    return LiveSize(start, pointer, Units.onModel.angle(atan2(delta.y, delta.x)), angle = true)
}

/** A rectangle's width and height from [corner] to [pointer], each set off away from it, outside the shape it measures. */
private fun rectangleSides(corner: Vec2, pointer: Vec2): List<LiveSize> {
    fun length(a: Vec2, b: Vec2, away: Vec2) = LiveSize(a, b, Units.onModel.length(a.distanceTo(b)), away = away)
    val turn = Vec2(pointer.x, corner.y)
    return listOf(
        length(corner, turn, Vec2(0.0, if (corner.y >= pointer.y) 1.0 else -1.0)),
        length(turn, pointer, Vec2(if (pointer.x >= corner.x) 1.0 else -1.0, 0.0)),
    )
}

private val LINE_LENGTH: String get() = Language.spoken.lengthOfTheLine()

// Up and to the right, a unit long: where an offset between circles is measured.
private const val DIAGONAL = 0.7071067811865476

// What a size's place is measured from: halfway between the two ends it measures.
private const val MIDDLE = 0.5

// Two lengths this close, relative to their size, are one length: the solver's own tolerance is far finer.
private const val SAME = 1e-9

/** Point [id] of [solved] in the model: a flat one on its plane, a free one off it at its height. */
internal fun inModel(solved: SolvedSketch, id: SketchPointId): dittocad.kernel.math.Vec3 =
    solved.frame.toWorld(checkNotNull(solved.geometry.at(id)))
