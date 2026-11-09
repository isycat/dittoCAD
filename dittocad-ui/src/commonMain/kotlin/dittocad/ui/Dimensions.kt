package dittocad.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dittocad.kernel.math.Vec3
import dittocad.viewport.Annotation
import dittocad.viewport.Camera
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToInt

/** Marks each size a definition drives, by its field's label, and the field that edits one on the model. */
const val DRIVEN_SIZE = "driven-size"
const val SIZE_EDITOR = "size-editor"

/**
 * Sizes drawn at the geometry they measure, as drawings dimension a part: a length beside its edge with extension
 * lines and arrows, a diameter across its circle, a radius from its centre, an area in its face. Each reads in the
 * colour of its arrows, with no chip behind it, parallel to its arrow and upright: in a gap in the middle of an arrow
 * long enough to hold it, beside a shorter one. Lengths go without the part's unit. A size that would lie under one of
 * [avoid]'s points is moved clear of it. The [driven] sizes, those a definition drives, are edited on the model: a
 * click on one opens the one number field there, with its expression as written, which [check] checks as it is typed
 * and Enter gives to [onSet]; Escape leaves it.
 */
@Composable
fun Dimensions(
    annotations: List<Annotation>,
    camera: Camera,
    width: Int,
    height: Int,
    driven: List<DrivenSize> = emptyList(),
    check: (DrivenSize) -> (String) -> FieldCheck = { { text -> FieldCheck.Valid(null, text.trim()) } },
    onSet: (DrivenSize, String) -> Unit = { _, _ -> },
    avoid: List<Pair<Offset, Offset>> = emptyList(),
    editing: String? = null,
    edit: (String?) -> Unit = {},
) {
    val measurer = rememberTextMeasurer()
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val text = MaterialTheme.typography.labelMedium.copy(shadow = halo(colors.background))
    val style = Style(colors.primary, text.copy(color = colors.primary), measurer)
    // What the geometry measures, where nothing drives it yet, is drawn muted: it is information, not a dimension.
    val muted = Style(colors.outline, text.copy(color = colors.onSurfaceVariant), measurer)
    val project = { p: Vec3 -> camera.project(p, width, height)?.pixel?.let { Offset(it.x.toFloat(), it.y.toFloat()) } }
    val clear = Clear(avoid, with(density) { CLEAR.toPx() }, camera.facing)
    Canvas(Modifier.fillMaxSize()) {
        annotations.forEach { drawAnnotation(it, project, style, labelled = true, clear) }
        driven.forEach { drawAnnotation(it.annotation, project, if (it.measured) muted else style, labelled = false, clear) }
    }
    driven.forEach { size ->
        val shown = if (size.measured) muted else style
        val place = placeLabel(size.annotation, project, density, shown.size(size.annotation.text), clear) ?: return@forEach
        Centred(place.centre) {
            if (editing == size.label) {
                SizeEditor(size, check(size), onSet = { onSet(size, it) }, close = { edit(null) })
            } else {
                Text(
                    size.annotation.text,
                    style = shown.text,
                    modifier = Modifier.rotate(place.angle).testTag("$DRIVEN_SIZE:${size.label}").pointerHoverIcon(PointerIcon.Hand)
                        .clickable { edit(size.label) }
                        .padding(horizontal = 2.dp),
                )
            }
        }
    }
}

/** The one number field, open on the model at a size: focused at once; Enter takes what checks, Escape or leaving closes it. */
@Composable
private fun SizeEditor(size: DrivenSize, check: (String) -> FieldCheck, onSet: (String) -> Unit, close: () -> Unit) {
    val focus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh, shadowElevation = 8.dp) {
        NumberField(
            size.label,
            size.expression,
            check,
            onCommit = {
                onSet(it)
                close()
            },
            // A measured size is not a dimension yet: Enter makes it one, at the value it opened with.
            takesUnchanged = size.measured,
            modifier = Modifier.width(EDITOR_WIDTH).padding(horizontal = 10.dp, vertical = 4.dp).testTag(SIZE_EDITOR)
                .focusRequester(focus)
                .onFocusChanged { state ->
                    if (focused && !state.hasFocus) close()
                    focused = state.hasFocus
                }
                .onPreviewKeyEvent { event ->
                    val escape = event.type == KeyEventType.KeyDown && event.key == Key.Escape
                    if (escape) close()
                    escape
                },
        )
    }
}

/** Places [content] with its middle at [at]. */
@Composable
internal fun Centred(at: Offset, content: @Composable () -> Unit) {
    Layout(content) { measurables, constraints ->
        val placeables = measurables.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
        layout(constraints.maxWidth, constraints.maxHeight) {
            placeables.forEach { it.place(IntOffset((at.x - it.width / 2f).roundToInt(), (at.y - it.height / 2f).roundToInt())) }
        }
    }
}

/** A soft glow in [colour] round text, so it reads over the model without a chip behind it. */
fun halo(colour: Color): Shadow = Shadow(colour, Offset.Zero, HALO)

/** How sizes are drawn: the colour of their lines and arrows, and their text, in the same colour, measured by [measurer]. */
private class Style(val line: Color, val text: TextStyle, val measurer: TextMeasurer) {
    fun size(label: String): IntSize = measurer.measure(label, text).size
}

/**
 * The handles a note may stand at, each its foot and the direction its arrow points on screen, how far from a foot a
 * note keeps, and the direction the view looks from.
 */
private class Clear(val points: List<Pair<Offset, Offset>>, val distance: Float, val facing: Vec3) {
    /**
     * Where a note meant for [at] goes where a handle is shown: on the tail side of the nearest handle's arrow, opposite
     * where it points, [distance] clear of its foot past the note's own [reach] along the arrow. The note and the handle
     * each have their one place, and neither moves for the other.
     */
    fun away(at: Offset, reach: (Offset) -> Float): Offset = points.minByOrNull { (foot, _) -> (at - foot).getDistance() }
        ?.let { (foot, along) -> foot - along * (distance + reach(along)) } ?: at
}

/** Where a size's text goes: its [centre], its [angle] in degrees, and whether it sits in a [gap] in its line. */
private class LabelPlace(val centre: Offset, val angle: Float, val gap: Boolean, val printed: Matrix? = null)

/** Where a size's line is drawn: on its geometry, or set off beside it, with the ends of its extension lines. */
private class SpanLine(val from: Offset, val to: Offset, val start: Offset, val end: Offset, val side: Offset?)

private fun spanLine(span: Annotation.Span, project: (Vec3) -> Offset?, density: Density, facing: Vec3): SpanLine? = with(density) {
    val from = project(span.from) ?: return null
    val to = project(span.to) ?: return null
    val along = to - from
    if (along.getDistance() < MIN_SPAN.toPx()) return null
    val away = span.away ?: return SpanLine(from, to, from, to, null)
    val length = along.getDistance()
    val square = Offset(-along.y, along.x) / length
    // The set-off direction in the face's plane, as seen.
    val inPlane = project(span.from + away.normalized() * span.from.distanceTo(span.to))?.minus(from)?.takeIf { it.getDistance() > 0f }
    val toward = if (inPlane != null && (inPlane.x * square.x + inPlane.y * square.y) < 0) -square else square
    // In the plane, turning square to the view only as the plane turns edge-on, smoothly: no jump as the view turns.
    val inPlaneWeight = planeWeight((span.to - span.from) cross away, facing)
    val blended = inPlane?.let { toward * (1 - inPlaneWeight) + it / it.getDistance() * inPlaneWeight } ?: toward
    val side = blended / blended.getDistance()
    val gap = side * GAP.toPx()
    SpanLine(from, to, from + gap, to + gap, side)
}

/** The line a size's text goes along: a span's, or a radius's from its centre; null for a note. */
private fun lineOf(annotation: Annotation, project: (Vec3) -> Offset?, density: Density, facing: Vec3): Triple<Offset, Offset, Offset?>? =
    when (annotation) {
        is Annotation.Span -> spanLine(annotation, project, density, facing)?.let { Triple(it.start, it.end, it.side) }
        is Annotation.Radius -> project(annotation.centre)?.let { centre -> project(annotation.to)?.let { Triple(centre, it, null) } }
        is Annotation.Note, is Annotation.Angle -> null
    }

/**
 * Where a size's text goes, [size] pixels: along its line, upright, in a gap in the middle where the line is long
 * enough to hold it with room for both arrows, else beside the line, on its outer side; a note where it is, kept
 * [clear] of handles.
 */
private fun placeLabel(annotation: Annotation, project: (Vec3) -> Offset?, density: Density, size: IntSize, clear: Clear): LabelPlace? {
    if (annotation is Annotation.Angle) return anglePlace(annotation, project, density, size)
    if (annotation is Annotation.Note) {
        return project(annotation.at)?.let { at ->
            val shape = printedOn(annotation, project, clear.facing, Offset.Zero)
            val centre = clear.away(at) { along -> reachOf(shape, size, along) }
            LabelPlace(centre, 0f, gap = false, printed = printedOn(annotation, project, clear.facing, centre))
        }
    }
    val (start, end, side) = lineOf(annotation, project, density, clear.facing) ?: return null
    val along = end - start
    val length = along.getDistance()
    if (length == 0f) return null
    val unit = along / length
    val angle = upright((atan2(along.y, along.x) * DEGREES_PER_RADIAN / PI).toFloat())
    val middle = (start + end) / 2f
    val room = with(density) { size.width + 2 * GAP_PAD.toPx() + 2 * ARROW_LENGTH.toPx() }
    if (length >= room) return LabelPlace(middle, angle, gap = true)
    // Beside a short line: on the side it is set off to, or above it on the screen.
    val square = side ?: Offset(unit.y, -unit.x).let { if (it.y > 0) -it else it }
    return LabelPlace(middle + square * (size.height / 2f + with(density) { BESIDE.toPx() }), angle, gap = false)
}

/** Where an angle's text goes, [size] pixels: just outside its arc's middle, away from its vertex, upright. */
private fun anglePlace(angle: Annotation.Angle, project: (Vec3) -> Offset?, density: Density, size: IntSize): LabelPlace? {
    val vertex = project(angle.vertex) ?: return null
    val middle = project(angle.at(ARC_MIDDLE)) ?: return null
    val out = (middle - vertex).let { if (it.getDistance() == 0f) Offset(0f, -1f) else it / it.getDistance() }
    val reach = (abs(out.x) * size.width + abs(out.y) * size.height) / 2 + with(density) { BESIDE.toPx() }
    return LabelPlace(middle + out * reach, 0f, gap = false)
}

/**
 * How much a size or note on a plane with [normal] lies in it rather than square to the view from [facing]: wholly in
 * it until the plane is seen nearly edge-on, then turning to the view, smoothly.
 */
private fun planeWeight(normal: Vec3, facing: Vec3): Float {
    if (normal.length == 0.0 || facing.length == 0.0) return 0f
    val faceOn = kotlin.math.abs(normal.normalized() dot facing.normalized()).toFloat()
    val t = ((faceOn - EDGE_ON) / (FACE_ON - EDGE_ON)).coerceIn(0f, 1f)
    // Smooth at both ends: t squared times three less twice t.
    return t * t * (1 + 2 * (1 - t))
}

/**
 * How a note is drawn centred at [centre]: printed on its face, along the face's [Annotation.Note.along], as the face
 * is seen there, reading left to right and never mirrored; turning to upright and square to the view only as the face
 * turns edge-on. Upright where the note has no face.
 */
private fun printedOn(note: Annotation.Note, project: (Vec3) -> Offset?, facing: Vec3, centre: Offset): Matrix {
    val normal = note.normal ?: return placed(Offset(1f, 0f), Offset(0f, 1f), centre)
    val (across, down) = faceAxes(note, normal, project) ?: return placed(Offset(1f, 0f), Offset(0f, 1f), centre)
    // Its turn, width, slant and height, each blended from upright by how much it lies in the plane.
    val weight = planeWeight(normal, facing)
    val turn = atan2(across.y, across.x) * weight
    val width = 1f + (across.getDistance() - 1f) * weight
    val unit = across / across.getDistance()
    val slant = (down.x * unit.x + down.y * unit.y) * weight
    val height = 1f + ((-unit.y * down.x + unit.x * down.y) - 1f) * weight
    val turned = Offset(kotlin.math.cos(turn), kotlin.math.sin(turn))
    val square = Offset(-turned.y, turned.x)
    return placed(turned * width, turned * slant + square * height, centre)
}

/**
 * [note]'s face's directions as drawn at the note, along it and down it, scaled so the less foreshortened is a pixel
 * for a pixel, reading left to right and never mirrored; null where the view cannot draw them.
 */
private fun faceAxes(note: Annotation.Note, normal: Vec3, project: (Vec3) -> Offset?): Pair<Offset, Offset>? {
    val along = note.along?.normalized()
    val at = project(note.at)
    val step = note.at.length.coerceAtLeast(1.0) * PRINT_STEP
    val a = along?.let { project(note.at + it * step) }?.let { ahead -> at?.let { ahead - it } }
    val d = along?.let { project(note.at + (normal.normalized() cross it) * step) }?.let { below -> at?.let { below - it } }
    val scale = maxOf(a?.getDistance() ?: 0f, d?.getDistance() ?: 0f)
    if (a == null || d == null || scale == 0f) return null
    var across = a / scale
    var down = d / scale
    if (across.x < 0f) {
        across = -across
        down = -down
    }
    if (across.x * down.y - across.y * down.x < 0f) down = -down
    return across to down
}

/** How far text [size] pixels drawn through [shape] reaches from its middle along the screen direction [along]. */
private fun reachOf(shape: Matrix, size: IntSize, along: Offset): Float {
    val across = abs(shape.values[Matrix.ScaleX] * along.x + shape.values[Matrix.SkewY] * along.y)
    val down = abs(shape.values[Matrix.SkewX] * along.x + shape.values[Matrix.ScaleY] * along.y)
    return (across * size.width + down * size.height) / 2
}

/** The drawing transform taking text's x to [across], its y to [down], and its origin to [centre]. */
private fun placed(across: Offset, down: Offset, centre: Offset) = Matrix().apply {
    values[Matrix.ScaleX] = across.x
    values[Matrix.SkewY] = across.y
    values[Matrix.SkewX] = down.x
    values[Matrix.ScaleY] = down.y
    values[Matrix.TranslateX] = centre.x
    values[Matrix.TranslateY] = centre.y
}

/** [degrees] turned by a half turn where text at it would read upside down. */
private fun upright(degrees: Float): Float = when {
    degrees > QUARTER -> degrees - HALF_TURN
    degrees <= -QUARTER -> degrees + HALF_TURN
    else -> degrees
}

private fun DrawScope.drawAnnotation(annotation: Annotation, project: (Vec3) -> Offset?, style: Style, labelled: Boolean, clear: Clear) {
    val size = style.size(annotation.text)
    val place = placeLabel(annotation, project, this, size, clear)
    // The gap left in the line for the text: its half width with a little room either side, or none.
    val gap = place?.takeIf { it.gap }?.let { size.width / 2f + GAP_PAD.toPx() }
    when (annotation) {
        is Annotation.Span -> spanLine(annotation, project, this, clear.facing)?.let { span(it, gap, style) }
        is Annotation.Radius -> radius(annotation, project, gap, style)
        is Annotation.Note -> Unit
        is Annotation.Angle -> angle(annotation, project, style)
    }
    if (labelled && place != null) {
        val layout = style.measurer.measure(annotation.text, style.text)
        val printed = place.printed
        if (printed != null) {
            withTransform({ transform(printed) }) { drawText(layout, topLeft = Offset(-layout.size.width / 2f, -layout.size.height / 2f)) }
        } else {
            rotate(place.angle, pivot = place.centre) {
                drawText(layout, topLeft = place.centre - Offset(layout.size.width / 2f, layout.size.height / 2f))
            }
        }
    }
}

/** A length: on its geometry with arrows at both ends, or set off beside it with extension lines back to it; [gap] wide open in the middle for its text. */
private fun DrawScope.span(line: SpanLine, gap: Float?, style: Style) {
    line.side?.let { side ->
        val overshoot = side * EXTENSION_OVERSHOOT.toPx()
        val start = side * EXTENSION_START.toPx()
        drawLine(style.line, line.from + start, line.start + overshoot, THIN.toPx())
        drawLine(style.line, line.to + start, line.end + overshoot, THIN.toPx())
    }
    gapped(line.start, line.end, gap, style.line)
    arrow(line.end, line.end - line.start, style.line)
    arrow(line.start, line.start - line.end, style.line)
}

/** An angle's arc, from one arm round to the other, with an arrow at each end pointing along the arc. */
private fun DrawScope.angle(angle: Annotation.Angle, project: (Vec3) -> Offset?, style: Style) {
    val points = (0..ARC_STEPS).mapNotNull { project(angle.at(it.toDouble() / ARC_STEPS)) }
    if (points.size <= ARC_ENDS) return
    // A line along each arm from where they meet, past the arc.
    val vertex = project(angle.vertex)
    listOf(angle.from, angle.to).forEach { arm ->
        val reach = project(angle.vertex + arm * (angle.radius * ARM))
        if (vertex != null && reach != null) drawLine(style.line, vertex, reach, LINE.toPx())
    }
    points.zipWithNext().forEach { (a, b) -> drawLine(style.line, a, b, LINE.toPx()) }
    arrow(points.first(), points.first() - points[1], style.line)
    arrow(points.last(), points.last() - points[points.size - 2], style.line)
}

/** A radius: from a dot at the centre to an arrow on the arc, [gap] wide open in the middle for its text. */
private fun DrawScope.radius(radius: Annotation.Radius, project: (Vec3) -> Offset?, gap: Float?, style: Style) {
    val centre = project(radius.centre) ?: return
    val to = project(radius.to) ?: return
    if ((to - centre).getDistance() < MIN_SPAN.toPx()) return
    drawCircle(style.line, CENTRE_DOT.toPx(), centre)
    gapped(centre, to, gap, style.line)
    arrow(to, to - centre, style.line)
}

/** A line from [from] to [to], open for [gap] either side of its middle where there is a gap. */
private fun DrawScope.gapped(from: Offset, to: Offset, gap: Float?, colour: Color) {
    if (gap == null) {
        drawLine(colour, from, to, LINE.toPx())
        return
    }
    val middle = (from + to) / 2f
    val unit = (to - from) / (to - from).getDistance()
    drawLine(colour, from, middle - unit * gap, LINE.toPx())
    drawLine(colour, middle + unit * gap, to, LINE.toPx())
}

/** An arrowhead with its tip at [tip], pointing along [direction]. */
private fun DrawScope.arrow(tip: Offset, direction: Offset, color: Color) {
    val unit = direction / direction.getDistance()
    val base = tip - unit * ARROW_LENGTH.toPx()
    val square = Offset(-unit.y, unit.x) * ARROW_HALF_WIDTH.toPx()
    val head = Path().apply {
        moveTo(tip.x, tip.y)
        lineTo(base.x + square.x, base.y + square.y)
        lineTo(base.x - square.x, base.y - square.y)
        close()
    }
    drawPath(head, color)
}

private const val HALO = 4f
private const val DEGREES_PER_RADIAN = 180.0
private const val QUARTER = 90f
private const val HALF_TURN = 180f
private val MIN_SPAN = 6.dp
private val GAP = 28.dp
private val GAP_PAD = 4.dp
private val BESIDE = 4.dp

// Seen at least this face-on (the cosine between its normal and the view) a plane holds its sizes and notes wholly;
// below the first, they stand square to the view.
private const val EDGE_ON = 0.08f
private const val FACE_ON = 0.35f

// A step this share of a point's distance from the origin, and never under a micrometre, finds a face's
// directions on the screen.
private const val PRINT_STEP = 1e-3

// An angle's arc is drawn in this many straight pieces; it needs more points than its two ends.
private const val ARC_STEPS = 32
private const val ARC_ENDS = 2
private const val ARC_MIDDLE = 0.5

// How far an angle's arm lines run, as a share of its arc's radius.
private const val ARM = 1.5

private val CLEAR = 14.dp
private val EXTENSION_START = 4.dp
private val EXTENSION_OVERSHOOT = 6.dp
private val THIN = 1.dp
private val LINE = 1.2.dp
private val ARROW_LENGTH = 8.dp
private val ARROW_HALF_WIDTH = 3.dp
private val CENTRE_DOT = 2.5.dp
private val EDITOR_WIDTH = 280.dp
