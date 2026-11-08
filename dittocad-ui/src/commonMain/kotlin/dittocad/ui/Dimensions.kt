package dittocad.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dittocad.kernel.math.Vec3
import dittocad.viewport.Annotation
import dittocad.viewport.Camera
import kotlin.math.roundToInt

/** Marks each size a definition drives, by its field's label, and the field that edits one on the model. */
const val DRIVEN_SIZE = "driven-size"
const val SIZE_EDITOR = "size-editor"

/**
 * Sizes drawn at the geometry they measure, as drawings dimension a part: a length beside its edge with extension
 * lines and arrows, a diameter across its circle, a radius from its centre, an area in its face. The [driven] sizes,
 * those a definition drives, are edited on the model: a click on one opens the one number field there, with its
 * expression as written, which [check] checks as it is typed and Enter gives to [onSet]; Escape leaves it.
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
) {
    val measurer = rememberTextMeasurer()
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val style = Style(
        line = colors.primary,
        chip = colors.surfaceContainerHighest.copy(alpha = CHIP_ALPHA),
        text = MaterialTheme.typography.labelLarge.copy(color = colors.onSurface),
        measurer = measurer,
    )
    // What the geometry measures, where nothing drives it yet, is drawn muted: it is information, not a dimension.
    val muted = Style(colors.outline, style.chip, style.text, measurer)
    val project = { p: Vec3 -> camera.project(p, width, height)?.pixel?.let { Offset(it.x.toFloat(), it.y.toFloat()) } }
    Canvas(Modifier.fillMaxSize()) {
        annotations.forEach { drawAnnotation(it, project, style, labelled = true) }
        driven.forEach { drawAnnotation(it.annotation, project, if (it.measured) muted else style, labelled = false) }
    }
    var editing by remember(driven.map { it.label to it.expression }) { mutableStateOf<String?>(null) }
    driven.forEach { size ->
        val at = labelPosition(size.annotation, project, density) ?: return@forEach
        Centred(at) {
            if (editing == size.label) {
                SizeEditor(size, check(size), onSet = { onSet(size, it) }, close = { editing = null })
            } else {
                Surface(
                    onClick = { editing = size.label },
                    shape = MaterialTheme.shapes.small,
                    color = if (size.measured) colors.surfaceContainer else colors.surfaceContainerHighest,
                    modifier = Modifier.testTag("$DRIVEN_SIZE:${size.label}"),
                ) {
                    Text(
                        size.annotation.text,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (size.measured) colors.onSurfaceVariant else colors.primary,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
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
private fun Centred(at: Offset, content: @Composable () -> Unit) {
    Layout(content) { measurables, constraints ->
        val placeables = measurables.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
        layout(constraints.maxWidth, constraints.maxHeight) {
            placeables.forEach { it.place(IntOffset((at.x - it.width / 2f).roundToInt(), (at.y - it.height / 2f).roundToInt())) }
        }
    }
}

private class Style(val line: Color, val chip: Color, val text: TextStyle, val measurer: TextMeasurer)

/** Where a size's line is drawn: on its geometry, or set off beside it, with the ends of its extension lines. */
private class SpanLine(val from: Offset, val to: Offset, val start: Offset, val end: Offset, val side: Offset?)

private fun spanLine(span: Annotation.Span, project: (Vec3) -> Offset?, density: Density): SpanLine? = with(density) {
    val from = project(span.from) ?: return null
    val to = project(span.to) ?: return null
    val along = to - from
    if (along.getDistance() < MIN_SPAN.toPx()) return null
    val away = span.away ?: return SpanLine(from, to, from, to, null)
    val square = Offset(-along.y, along.x) / along.getDistance()
    val hint = project(span.from + away * (span.from.distanceTo(span.to) * HINT))?.minus(from)
    val side = if (hint != null && (hint.x * square.x + hint.y * square.y) < 0) -square else square
    val gap = side * GAP.toPx()
    SpanLine(from, to, from + gap, to + gap, side)
}

/** Where a size's label goes: the middle of its line, or of its radius. */
private fun labelPosition(annotation: Annotation, project: (Vec3) -> Offset?, density: Density): Offset? = when (annotation) {
    is Annotation.Span -> spanLine(annotation, project, density)?.let { (it.start + it.end) / 2f }
    is Annotation.Radius -> project(annotation.centre)?.let { centre -> project(annotation.to)?.let { (centre + it) / 2f } }
    is Annotation.Note -> project(annotation.at)
}

private fun DrawScope.drawAnnotation(annotation: Annotation, project: (Vec3) -> Offset?, style: Style, labelled: Boolean) {
    when (annotation) {
        is Annotation.Span -> spanLine(annotation, project, this)?.let { span(it, annotation.text.takeIf { labelled }, style) }
        is Annotation.Radius -> radius(annotation, project, style, labelled)
        is Annotation.Note -> if (labelled) project(annotation.at)?.let { label(annotation.text, it, style) }
    }
}

/** A length: on its geometry with arrows at both ends, or set off beside it with extension lines back to it. */
private fun DrawScope.span(line: SpanLine, text: String?, style: Style) {
    line.side?.let { side ->
        val overshoot = side * EXTENSION_OVERSHOOT.toPx()
        val start = side * EXTENSION_START.toPx()
        drawLine(style.line, line.from + start, line.start + overshoot, THIN.toPx())
        drawLine(style.line, line.to + start, line.end + overshoot, THIN.toPx())
    }
    drawLine(style.line, line.start, line.end, LINE.toPx())
    arrow(line.end, line.end - line.start, style.line)
    arrow(line.start, line.start - line.end, style.line)
    text?.let { label(it, (line.start + line.end) / 2f, style) }
}

/** A radius: from a dot at the centre to an arrow on the arc. */
private fun DrawScope.radius(radius: Annotation.Radius, project: (Vec3) -> Offset?, style: Style, labelled: Boolean) {
    val centre = project(radius.centre) ?: return
    val to = project(radius.to) ?: return
    if ((to - centre).getDistance() < MIN_SPAN.toPx()) return
    drawCircle(style.line, CENTRE_DOT.toPx(), centre)
    drawLine(style.line, centre, to, LINE.toPx())
    arrow(to, to - centre, style.line)
    if (labelled) label(radius.text, (centre + to) / 2f, style)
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

/** [text] on a rounded chip centred at [at], so it reads over the model and the lines. */
private fun DrawScope.label(text: String, at: Offset, style: Style) {
    val layout = style.measurer.measure(text, style.text)
    val padding = Offset(CHIP_PADDING_X.toPx(), CHIP_PADDING_Y.toPx())
    val size = Size(layout.size.width + 2 * padding.x, layout.size.height + 2 * padding.y)
    val corner = at - Offset(size.width / 2, size.height / 2)
    drawRoundRect(style.chip, corner, size, CornerRadius(CHIP_CORNER.toPx()))
    drawText(layout, topLeft = corner + padding)
}

private const val CHIP_ALPHA = 0.92f
private const val HINT = 0.1
private val MIN_SPAN = 6.dp
private val GAP = 28.dp
private val EXTENSION_START = 4.dp
private val EXTENSION_OVERSHOOT = 6.dp
private val THIN = 1.dp
private val LINE = 1.5.dp
private val ARROW_LENGTH = 9.dp
private val ARROW_HALF_WIDTH = 3.5.dp
private val CENTRE_DOT = 2.5.dp
private val CHIP_PADDING_X = 6.dp
private val CHIP_PADDING_Y = 2.dp
private val CHIP_CORNER = 6.dp
private val EDITOR_WIDTH = 280.dp
