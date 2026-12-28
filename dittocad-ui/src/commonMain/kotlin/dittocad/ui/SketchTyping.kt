package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.utf16CodePoint
import dittocad.code.units.Dimension
import dittocad.kernel.math.Vec2
import dittocad.model.document.Axis
import dittocad.model.document.FeatureId
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPointId
import dittocad.model.evaluation.evaluateExpression
import dittocad.model.evaluation.lifted

/**
 * Whether a size can be typed for what the tool draws in [session]'s open sketch now: once its first point is placed,
 * the next is placed at a size, a line's length, a circle's or an arc's radius, a rectangle's width and height.
 */
fun typesSize(session: Session): Boolean {
    val mode = session.view.sketch
    return mode.feature != null && (mode.drawingSize || mode.offsetting != null || mode.sizing != null || session.patternTyped() != null)
}

/**
 * What [event] does to the size typed in [session]'s open sketch: a character types it, Backspace takes one back,
 * Enter places the point at it, Escape stops typing; true where it did one of those.
 */
fun typedSize(session: Session, event: KeyEvent): Boolean {
    val typing = session.view.sketch.typed != null
    return when {
        event.isCtrlPressed || event.isAltPressed -> false
        event.key == Key.Tab -> session.nextDrawingSize(event.isShiftPressed)
        typing && (event.key == Key.Enter || event.key == Key.NumPadEnter) -> true.also { session.placeTyped() }
        typing && event.key == Key.Backspace -> session.untypeSize()
        typing && event.key == Key.Escape -> true.also { session.view.sketch.typed = null }
        else -> event.utf16CodePoint.takeIf { it > 0 }?.toChar()?.let(session::typeSize) == true
    }
}

internal fun Session.nextDrawingSize(backwards: Boolean = false): Boolean {
    val mode = view.sketch
    if (!mode.drawingSize || mode.threeD) return false
    val values = evaluation.parameters.inScope
    val open = mode.drawingInput
    val input = open ?: DrawingInput(mode.tool, "", 0, values)
    val next = when {
        open != null -> (open.active + if (backwards) -1 else 1).mod(open.fieldCount)
        backwards -> input.fieldCount - 1
        else -> 0
    }
    mode.drawingInput = DrawingInput(mode.tool, input.text, next, values)
    return true
}

internal fun Session.editDrawingSize(value: String) {
    val mode = view.sketch
    val input = mode.drawingInput
    val text = input?.replaced(value) ?: value
    val active = (input?.active ?: 0) + value.count { it == ',' }
    val next = DrawingInput(mode.tool, text, active, evaluation.parameters.inScope)
    if (active >= next.fieldCount || (mode.threeD && active != 0)) return
    if (text.isEmpty() && value.isEmpty()) mode.typed = null else mode.drawingInput = next
}

fun Session.typeSize(char: Char): Boolean {
    val mode = view.sketch
    val typed = mode.typed
    // Drawing in 3D, X, Y or Z tapped before any size holds the next segment along that axis.
    val axis = Axis.entries.firstOrNull { it.name.equals(char.toString(), ignoreCase = true) }
    return when {
        picksPlaneWith(char) -> true.also { pickPlaneInSpace() }
        !typesSize(this) -> false.also { mode.typed = null }
        typed == null && axis != null && typesInSpace(this) -> true.also { lockInSpace(axis) }
        mode.drawingSize && !char.isISOControl() -> typeDrawingSize(char)
        typed == null && (char.isDigit() || char == '.') -> true.also { mode.typed = char.toString() }
        typed != null && !char.isISOControl() -> true.also { mode.typed = typed + char }
        else -> false
    }
}

/** Types [char] in the field open at a size, which a digit, a point or a bracket opens. */
private fun Session.typeDrawingSize(char: Char): Boolean {
    val current = view.sketch.drawingInput?.current
    if (current == null && !char.isDigit() && char !in ".(") return false
    editDrawingSize(current.orEmpty() + char)
    return true
}

/**
 * Whether [char] is P drawing in 3D with the Line tool, nothing typed: it asks for a flat face to draw on, or, with one,
 * draws in space again, before any point is placed too.
 */
private fun Session.picksPlaneWith(char: Char): Boolean {
    val mode = view.sketch
    return mode.typed == null && char.equals('p', ignoreCase = true) && mode.feature != null && mode.threeD && mode.tool == SketchTool.LINE
}

/** Takes back the last character typed; with none left, typing stops. */
fun Session.untypeSize(): Boolean {
    val mode = view.sketch
    val input = mode.drawingInput
    return when {
        input == null -> mode.typed?.let { mode.typed = it.dropLast(1).ifEmpty { null } } != null
        input.current.isEmpty() && input.text.isNotEmpty() -> nextDrawingSize(backwards = true)
        else -> true.also { editDrawingSize(input.current.dropLast(1)) }
    }
}

/**
 * Places the next point of what the tool draws at the size typed, from the point placed, the way the pointer is from
 * it, and holds it there with a dimension: a line's length, a circle's radius, a rectangle's width and, after a comma,
 * height. An arc's start goes at the radius typed, which holds the arc once it is drawn. False, typing on, where what is
 * typed is no length.
 */
fun Session.placeTyped(): Boolean {
    val mode = view.sketch
    val feature = mode.feature ?: return false
    val input = mode.drawingInput ?: return placeTypedSize(feature)
    return when {
        !input.ready -> false
        typesInSpace(this) -> typedInSpace(feature, checkNotNull(input.first))
        else -> {
            val from = mode.placed.firstOrNull()
            val point = mode.previewPoint()
            from != null && point != null && point != from.at && Typed(this, feature, from, input, point).place()
        }
    }
}

/** Sets the size typed of the pattern, the offset or the corner just made. */
private fun Session.placeTypedSize(feature: FeatureId): Boolean {
    val mode = view.sketch
    val typed = mode.typed ?: return false
    if (patternTyped() != null) return placePattern(feature, typed)
    // Each size kept as a field keeps it: a bare number in the length unit shown, a parameter by its name.
    val values = evaluation.parameters.inScope
    val written = definitionOf(typed, Dimension.LENGTH, values)
    val length = evaluateExpression(written, values).valueOrNull()?.takeIf { it.dimension == Dimension.LENGTH && it.value > 0.0 }
    val sets = length != null && (mode.offsetting != null || mode.sizing != null)
    if (sets) if (mode.offsetting != null) placeOffset(feature, written) else placeSize(feature, written)
    return sets
}

private fun Session.typedInSpace(feature: FeatureId, length: DrawingValue): Boolean {
    val mode = view.sketch
    val start = evaluation.sketches[feature]?.let { inModel(it, checkNotNull(mode.chainedFrom)) }
    val aim = mode.spaceAim?.takeIf { start != null && it.at != start } ?: return false
    mode.typed = null
    placeInSpace(feature, aim, length.written to length.value)
    return true
}

/** The fillet's radius or the chamfer's distance just made set to [written], typed straight after the click. */
private fun Session.placeSize(feature: FeatureId, written: String) {
    val index = view.sketch.sizing ?: return
    view.sketch.typed = null
    view.sketch.sizing = null
    editSketch(feature) { sketch ->
        sketch.copy(constraints = sketch.constraints.mapIndexed { at, held -> if (at == index) resized(held, written) else held })
    }
}

private class Typed(val session: Session, val feature: FeatureId, val from: Placed, val input: DrawingInput, val point: Vec2) {
    private val mode = session.view.sketch
    private val first get() = checkNotNull(input.first).written

    private fun through(): Boolean {
        val other = mode.placed.last()
        if (from.at.distanceTo(other.at) / 2 > checkNotNull(input.first).value || circleCentre(from.at, other.at, point) == null) {
            return false
        }
        session.editSketch(feature) { sketch ->
            val drawn = drawnSo(sketch, mode) {
                val via = Placed.Free(point)
                val round = if (mode.tool == SketchTool.ARC_3_POINTS) {
                    it.withArcThrough(from, other, via)
                } else {
                    it.withCircleThrough(mode.placed + via)
                }
                checkNotNull(round)
            }
            drawn.constrained(SketchConstraint.Radius(drawn.curves.last().id, first))
        }
        return true
    }

    private fun tangentArc(): Boolean {
        val start = from as? Placed.OnPoint ?: return false
        val solved = session.evaluation.sketches[feature] ?: return false
        val sketch = sketchOf(session, feature) ?: return false
        val tangent = tangentStart(sketch, solved, start.id) ?: return false
        var end: SketchPointId? = null
        session.editSketch(feature) { before ->
            drawnSo(before, mode) {
                val (drawn, id) = it.withTangentArc(tangent, Placed.Free(point)) ?: return@drawnSo it
                end = id
                drawn.constrained(SketchConstraint.Distance(start.id, id, first))
            }
        }
        val made = end ?: return false.also { session.refuse(tangentArcInLine(lifted(solved.frame, point))) }
        mode.placed = listOf(Placed.OnPoint(made, point))
        return true
    }

    fun place(): Boolean {
        if (mode.tool == SketchTool.ARC || (mode.tool == SketchTool.SLOT && mode.placed.size == 1)) {
            if (mode.tool == SketchTool.ARC) mode.arcRadius = first else mode.slotLength = first
            mode.typed = null
            mode.placed = listOf(from, Placed.Free(point))
            return true
        }
        if (!drew()) return false
        mode.typed = null
        if (mode.tool != SketchTool.LINE && mode.tool != SketchTool.TANGENT_ARC) mode.placed = emptyList()
        mode.drawn()
        return true
    }

    /** Whether what the tool draws was drawn at the size typed. */
    private fun drew(): Boolean = when (mode.tool) {
        SketchTool.LINE -> true.also { line() }
        SketchTool.CIRCLE, SketchTool.CIRCLE_2_POINTS -> true.also { circle() }
        SketchTool.RECTANGLE, SketchTool.CENTRE_RECTANGLE ->
            (from.at.x != point.x && from.at.y != point.y).also { if (it) rectangle() }
        SketchTool.POLYGON -> true.also { polygon() }
        SketchTool.SLOT -> true.also { slot() }
        SketchTool.TANGENT_ARC -> tangentArc()
        SketchTool.ARC_3_POINTS, SketchTool.CIRCLE_3_POINTS -> through()
        else -> false
    }

    private fun line() {
        val end = Placed.Free(point)
        var made: SketchPointId? = null
        session.editSketch(feature) { sketch ->
            drawnSo(sketch, mode) {
                val (drawn, id) = it.withLine(from, end, input.angle?.written)
                made = id
                val line = drawn.curves[sketch.curves.size] as SketchCurve.Line
                input.first?.let { length -> drawn.constrained(SketchConstraint.Distance(line.start, line.end, length.written)) } ?: drawn
            }
        }
        mode.placed = listOfNotNull(made?.let { Placed.OnPoint(it, end.at) })
    }

    private fun circle() {
        session.editSketch(feature) { sketch ->
            val across = mode.tool == SketchTool.CIRCLE_2_POINTS
            val drawn = drawnSo(sketch, mode) {
                if (across) checkNotNull(it.withCircleThrough(listOf(from, Placed.Free(point)))) else it.withCircle(from, point)
            }
            drawn.constrained(SketchConstraint.Radius(drawn.curves.last().id, if (across) "($first) / 2" else first))
        }
    }

    private fun polygon() {
        mode.sides = input.sides ?: mode.sides
        session.editSketch(feature) { sketch ->
            drawnSo(sketch, mode) { drawing ->
                val (drawn, circle) = checkNotNull(drawing.withPolygon(from, Placed.Free(point), mode.sides, input.angle?.written))
                drawn.constrained(SketchConstraint.Radius(circle, first))
            }
        }
    }

    private fun slot() {
        session.editSketch(feature) { sketch ->
            drawnSo(sketch, mode) { it.withSlot(from, mode.placed.last(), Placed.Free(point), mode.slotLength, first) }
        }
        mode.slotLength = null
    }

    private fun rectangle() {
        val centred = mode.tool == SketchTool.CENTRE_RECTANGLE
        val start = if (centred) Placed.Free(from.at * 2.0 - point) else from
        session.editSketch(feature) { sketch ->
            val drawn = drawnSo(sketch, mode) {
                if (centred) it.withCentreRectangle(from, Placed.Free(point)) else it.withRectangle(from, Placed.Free(point))
            }
            val (a, b, c) = cornersOf(sketch, drawn, start)
            val wide = input.first?.let { drawn.constrained(SketchConstraint.HorizontalDistance(a, b, it.written)) } ?: drawn
            input.height?.let { wide.constrained(SketchConstraint.VerticalDistance(b, c, it.written)) } ?: wide
        }
    }
}

/** [sketch] with the arc just drawn held at the radius typed for it, if one was; the radius typed is left empty. */
internal fun heldAtTypedRadius(sketch: SketchDefinition, mode: SketchMode): SketchDefinition {
    val radius = mode.arcRadius ?: return sketch
    mode.arcRadius = null
    val arc = sketch.curves.lastOrNull() as? SketchCurve.Arc ?: return sketch
    return sketch.constrained(SketchConstraint.Radius(arc.id, radius))
}

/** [sketch] with what [draw] draws, its curves construction curves while construction drawing is on. */
private fun drawnSo(sketch: SketchDefinition, mode: SketchMode, draw: (SketchDefinition) -> SketchDefinition): SketchDefinition {
    val after = draw(sketch)
    if (!mode.construction) return after
    return after.copy(curves = sketch.curves + after.curves.drop(sketch.curves.size).map { it.asConstruction(true) })
}

/**
 * A rectangle's corner it was started from, [from], the next along its width, and the one across from the first, as
 * [after] drew it on [before].
 */
private fun cornersOf(
    before: SketchDefinition,
    after: SketchDefinition,
    from: Placed,
): Triple<SketchPointId, SketchPointId, SketchPointId> {
    val first = before.points.size
    val start = (from as? Placed.OnPoint)?.id ?: after.points[first].id
    val next = if (from is Placed.OnPoint) first else first + 1
    return Triple(start, after.points[next].id, after.points[next + 1].id)
}
