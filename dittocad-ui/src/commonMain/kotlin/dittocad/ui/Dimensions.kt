package dittocad.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import dittocad.kernel.math.Vec3
import dittocad.viewport.Annotation
import dittocad.viewport.Camera

/**
 * The selection's sizes drawn at the geometry they measure, as drawings dimension a part: a length beside its edge
 * with extension lines and arrows, a diameter across its circle, a radius from its centre, an area in its face.
 */
@Composable
fun Dimensions(annotations: List<Annotation>, camera: Camera, width: Int, height: Int) {
    val measurer = rememberTextMeasurer()
    val colors = MaterialTheme.colorScheme
    val style = Style(
        line = colors.primary,
        chip = colors.surfaceContainerHighest.copy(alpha = CHIP_ALPHA),
        text = MaterialTheme.typography.labelLarge.copy(color = colors.onSurface),
        measurer = measurer,
    )
    Canvas(Modifier.fillMaxSize()) {
        val project = { p: Vec3 -> camera.project(p, width, height)?.pixel?.let { Offset(it.x.toFloat(), it.y.toFloat()) } }
        annotations.forEach { annotation ->
            when (annotation) {
                is Annotation.Span -> span(annotation, project, style)
                is Annotation.Radius -> radius(annotation, project, style)
                is Annotation.Note -> project(annotation.at)?.let { label(annotation.text, it, style) }
            }
        }
    }
}

private class Style(val line: Color, val chip: Color, val text: TextStyle, val measurer: TextMeasurer)

/** A length: on its geometry with arrows at both ends, or set off beside it with extension lines back to it. */
private fun DrawScope.span(span: Annotation.Span, project: (Vec3) -> Offset?, style: Style) {
    val from = project(span.from) ?: return
    val to = project(span.to) ?: return
    val along = to - from
    if (along.getDistance() < MIN_SPAN.toPx()) return
    val away = span.away
    val (start, end) = if (away == null) {
        from to to
    } else {
        val square = Offset(-along.y, along.x) / along.getDistance()
        val hint = project(span.from + away * (span.from.distanceTo(span.to) * HINT))?.minus(from)
        val side = if (hint != null && (hint.x * square.x + hint.y * square.y) < 0) -square else square
        val gap = side * GAP.toPx()
        drawLine(style.line, from + side * EXTENSION_START.toPx(), from + gap + side * EXTENSION_OVERSHOOT.toPx(), THIN.toPx())
        drawLine(style.line, to + side * EXTENSION_START.toPx(), to + gap + side * EXTENSION_OVERSHOOT.toPx(), THIN.toPx())
        (from + gap) to (to + gap)
    }
    drawLine(style.line, start, end, LINE.toPx())
    arrow(end, end - start, style.line)
    arrow(start, start - end, style.line)
    label(span.text, (start + end) / 2f, style)
}

/** A radius: from a dot at the centre to an arrow on the arc. */
private fun DrawScope.radius(radius: Annotation.Radius, project: (Vec3) -> Offset?, style: Style) {
    val centre = project(radius.centre) ?: return
    val to = project(radius.to) ?: return
    if ((to - centre).getDistance() < MIN_SPAN.toPx()) return
    drawCircle(style.line, CENTRE_DOT.toPx(), centre)
    drawLine(style.line, centre, to, LINE.toPx())
    arrow(to, to - centre, style.line)
    label(radius.text, (centre + to) / 2f, style)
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
