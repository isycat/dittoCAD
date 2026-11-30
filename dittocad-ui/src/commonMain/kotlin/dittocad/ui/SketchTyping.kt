package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.utf16CodePoint
import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.kernel.math.Vec2
import dittocad.model.document.Axis
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPointId
import dittocad.model.evaluation.evaluateExpression

/**
 * Whether a size can be typed for what the tool draws in [session]'s open sketch now: once its first point is placed,
 * the next is placed at a size, a line's length, a circle's or an arc's radius, a rectangle's width and height.
 */
fun typesSize(session: Session): Boolean {
    val mode = session.view.sketch
    val waiting = mode.offsetting != null || mode.sizing != null || session.patternTyped() != null
    return mode.feature != null && ((mode.tool.types && mode.placed.size == 1) || waiting || typesInSpace(session))
}

/**
 * What [event] does to the size typed in [session]'s open sketch: a character types it, Backspace takes one back,
 * Enter places the point at it, Escape stops typing; true where it did one of those.
 */
fun typedSize(session: Session, event: KeyEvent): Boolean {
    val typing = session.view.sketch.typed != null
    return when {
        event.isCtrlPressed || event.isAltPressed -> false
        typing && event.key == Key.Enter -> session.placeTyped()
        typing && event.key == Key.Backspace -> session.untypeSize()
        typing && event.key == Key.Escape -> true.also { session.view.sketch.typed = null }
        else -> event.utf16CodePoint.takeIf { it > 0 }?.toChar()?.let(session::typeSize) == true
    }
}

/** Starts or goes on typing a size with [char], where one can be typed; a size starts with a digit or a point. */
fun Session.typeSize(char: Char): Boolean {
    val mode = view.sketch
    val typed = mode.typed
    // Drawing in 3D, X, Y or Z tapped before any size holds the next segment along that axis.
    val axis = Axis.entries.firstOrNull { it.name.equals(char.toString(), ignoreCase = true) }
    return when {
        picksPlaneWith(char) -> true.also { pickPlaneInSpace() }
        !typesSize(this) -> false.also { mode.typed = null }
        typed == null && axis != null && typesInSpace(this) -> true.also { lockInSpace(axis) }
        typed == null && (char.isDigit() || char == '.') -> true.also { mode.typed = char.toString() }
        typed != null && !char.isISOControl() -> true.also { mode.typed = typed + char }
        else -> false
    }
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
    val typed = mode.typed ?: return false
    mode.typed = typed.dropLast(1).ifEmpty { null }
    return true
}

/**
 * Places the next point of what the tool draws at the size typed, from the point placed, the way the pointer is from
 * it, and holds it there with a dimension: a line's length, a circle's radius, a rectangle's width and, after a comma,
 * height. An arc's start goes at the radius typed, which holds the arc once it is drawn. False, typing on, where what is
 * typed is no length.
 */
fun Session.placeTyped(): Boolean {
    val mode = view.sketch
    val feature = mode.feature
    // Each size kept as a field keeps it: a bare number in the length unit shown, a parameter by its name.
    val values = evaluation.parameters.inScope
    val typed = mode.typed?.let { sidesTaken(mode, it, values) }
    val from = mode.placed.singleOrNull()
    val sizes = typed?.split(',')?.map { definitionOf(it.trim(), Dimension.LENGTH, values) }.orEmpty()
    val lengths = sizes.map { written ->
        evaluateExpression(written, values).valueOrNull()?.takeIf { it.dimension == Dimension.LENGTH && it.value > 0.0 }?.value
    }
    val known = lengths.filterNotNull().takeIf { it.isNotEmpty() && it.size == lengths.size }
    val apart = feature?.let { typedApart(it, typed.orEmpty(), sizes, known) ?: typedInSpace(it, sizes.zip(known.orEmpty())) }
    apart?.let { return it }
    if (feature == null || from == null || known == null) return false
    mode.typed = null
    Typed(this, feature, from, sizes.zip(known)).place(mode.tool)
    return true
}

/**
 * A polygon's size typed with its sides after a comma, "20, 8", and after another its angle, "20, 8, 15": the sides
 * taken for [mode]'s polygon, the angle for the next one alone, read with [values], the size left to place it by.
 * Anything else, as typed. A count that is not a whole number of sides, or an angle that is none, is left to fail as a
 * size.
 */
private fun sidesTaken(mode: SketchMode, typed: String, values: Map<String, Quantity>): String {
    val parts = typed.split(',')
    val sides = parts.getOrNull(1)?.trim()?.toIntOrNull()?.takeIf { it in LEAST_SIDES..MOST_SIDES }
    if (mode.tool != SketchTool.POLYGON || parts.size !in POLYGON_PARTS || sides == null) return typed
    val angle = parts.getOrNull(2)?.let { written ->
        definitionOf(written.trim(), Dimension.ANGLE, values).takeIf {
            evaluateExpression(it, values).valueOrNull()?.dimension ==
                Dimension.ANGLE
        }
            ?: return typed
    }
    mode.sides = sides
    mode.polygonAngle = angle
    return parts.first()
}

/**
 * The 3D line's next segment placed at the one length typed, toward where the pointer aims; false, typing on, where
 * what is typed is not one length or the pointer aims nowhere yet; null where no 3D line is being drawn.
 */
private fun Session.typedInSpace(feature: dittocad.model.document.FeatureId, sizes: List<Pair<String, Double>>): Boolean? {
    if (!typesInSpace(this)) return null
    val mode = view.sketch
    val length = sizes.singleOrNull() ?: return false
    val aim = mode.spaceAim ?: return false
    mode.typed = null
    placeInSpace(feature, aim, length)
    return true
}

/** A polygon's size, its sides, and its angle where one is typed. */
private val POLYGON_PARTS = 2..3

/**
 * What [typed] does where it sizes no point the tool places: a pattern just made, or picked, takes its count, and after
 * a comma its step; an offset being placed takes the one distance typed, as written in [sizes] and known in [known].
 * Null where neither is waiting.
 */
private fun Session.typedApart(
    feature: dittocad.model.document.FeatureId,
    typed: String,
    sizes: List<String>,
    known: List<Double>?,
): Boolean? = when {
    patternTyped() != null -> placePattern(feature, typed)
    view.sketch.offsetting != null -> (known?.size == 1).also { if (it) placeOffset(feature, sizes.single()) }
    view.sketch.sizing != null -> (known?.size == 1).also { if (it) placeSize(feature, sizes.single()) }
    else -> null
}

/** The fillet's radius or the chamfer's distance just made set to [written], typed straight after the click. */
private fun Session.placeSize(feature: dittocad.model.document.FeatureId, written: String) {
    val index = view.sketch.sizing ?: return
    view.sketch.typed = null
    view.sketch.sizing = null
    editSketch(feature) { sketch ->
        sketch.copy(constraints = sketch.constraints.mapIndexed { at, held -> if (at == index) resized(held, written) else held })
    }
}

/** The [sizes] typed, each as written with its length, for the tool's next point after [from], in sketch [feature]. */
private class Typed(
    val session: Session,
    val feature: dittocad.model.document.FeatureId,
    val from: Placed,
    val sizes: List<Pair<String, Double>>,
) {
    private val mode = session.view.sketch
    private val pointer = mode.pointer ?: (from.at + Vec2(1.0, 1.0))
    private val way = (pointer - from.at).let { if (it.length == 0.0) Vec2(1.0, 0.0) else it * (1.0 / it.length) }
    private val first = sizes.first()

    private fun at(length: Double) = from.at + way * length

    fun place(tool: SketchTool) = when (tool) {
        SketchTool.LINE -> line()
        SketchTool.CIRCLE -> circle()
        SketchTool.RECTANGLE -> rectangle()
        SketchTool.CENTRE_RECTANGLE -> centreRectangle()
        SketchTool.POLYGON -> polygon()
        SketchTool.ARC -> {
            mode.placed = listOf(from, Placed.Free(at(first.second)))
            mode.arcRadius = first.first
        }
        SketchTool.SELECT, SketchTool.TRIM, SketchTool.SPLIT, SketchTool.EXTEND, SketchTool.FILLET, SketchTool.CHAMFER,
        SketchTool.OFFSET, SketchTool.USE_EDGE,
        SketchTool.CIRCLE_2_POINTS, SketchTool.CIRCLE_3_POINTS, SketchTool.ARC_3_POINTS, SketchTool.TEXT, SketchTool.SLOT,
        SketchTool.TANGENT_ARC,
        -> Unit
    }

    private fun line() {
        val end = Placed.Free(at(first.second))
        var made: SketchPointId? = null
        session.editSketch(feature) { sketch ->
            val drawn = drawnSo(sketch, mode) { it.withLine(from, end).also { (_, id) -> made = id }.first }
            val line = drawn.curves.last() as SketchCurve.Line
            drawn.constrained(SketchConstraint.Distance(line.start, line.end, first.first))
        }
        mode.placed = listOfNotNull(made?.let { Placed.OnPoint(it, end.at) })
        mode.drawn()
    }

    private fun circle() {
        session.editSketch(feature) { sketch ->
            val drawn = drawnSo(sketch, mode) { it.withCircle(from, at(first.second)) }
            drawn.constrained(SketchConstraint.Radius(drawn.curves.last().id, first.first))
        }
        mode.placed = emptyList()
        mode.drawn()
    }

    // Its corner at the radius typed, the way the pointer is or at the angle typed, held there where one is, the
    // construction circle its corners lie on held at the radius.
    private fun polygon() {
        val held = mode.polygonAngle
        mode.polygonAngle = null
        val turn = held?.let { evaluateExpression(it, session.evaluation.parameters.inScope).valueOrNull()?.value }
        val corner = turn?.let { from.at + Vec2(kotlin.math.cos(it), kotlin.math.sin(it)) * first.second } ?: at(first.second)
        session.editSketch(feature) { sketch ->
            drawnSo(sketch, mode) { drawing ->
                drawing.withPolygon(from, Placed.Free(corner), mode.sides, held.takeIf { turn != null })?.let { (drawn, circle) ->
                    drawn.constrained(SketchConstraint.Radius(circle, first.first))
                } ?: drawing
            }
        }
        mode.placed = emptyList()
        mode.drawn()
    }

    // A width alone takes its height from the pointer; a width and a height, both.
    private fun rectangle() {
        val height = sizes.getOrNull(1)
        val corner = Vec2(
            from.at.x + first.second * sign(way.x),
            from.at.y + (height?.second ?: kotlin.math.abs(pointer.y - from.at.y)) * sign(way.y),
        )
        session.editSketch(feature) { sketch ->
            val drawn = drawnSo(sketch, mode) { it.withRectangle(from, Placed.Free(corner)) }
            // Its width along the side from the corner started at, its height up the side across from it.
            val (a, b, c) = cornersOf(sketch, drawn, from)
            val wide = drawn.constrained(SketchConstraint.HorizontalDistance(a, b, first.first))
            height?.let { wide.constrained(SketchConstraint.VerticalDistance(b, c, it.first)) } ?: wide
        }
        mode.placed = emptyList()
        mode.drawn()
    }

    // Its whole width, and its height, typed or to the pointer, as far either side of the centre.
    private fun centreRectangle() {
        val height = sizes.getOrNull(1)
        val corner = Vec2(
            from.at.x + first.second / 2 * sign(way.x),
            from.at.y + (height?.second?.div(2) ?: kotlin.math.abs(pointer.y - from.at.y)) * sign(way.y),
        )
        val across = Placed.Free(from.at * 2.0 - corner)
        session.editSketch(feature) { sketch ->
            val drawn = drawnSo(sketch, mode) { it.withCentreRectangle(from, Placed.Free(corner)) }
            val (a, b, c) = cornersOf(sketch, drawn, across)
            val wide = drawn.constrained(SketchConstraint.HorizontalDistance(a, b, first.first))
            height?.let { wide.constrained(SketchConstraint.VerticalDistance(b, c, it.first)) } ?: wide
        }
        mode.placed = emptyList()
        mode.drawn()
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
    val old = sketch.curves.map { it.id }.toSet()
    return after.copy(curves = after.curves.map { if (it.id in old) it else it.asConstruction(true) })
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
    val made = after.points.map { it.id } - before.points.map { it.id }.toSet()
    // Its corners are made in order: the one started from, unless it was a point already, then the next three.
    val start = (from as? Placed.OnPoint)?.id ?: made.first()
    val rest = if (from is Placed.OnPoint) made else made.drop(1)
    return Triple(start, rest[0], rest[1])
}

private fun sign(value: Double) = if (value < 0) -1.0 else 1.0
