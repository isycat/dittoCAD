package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Draws marks in a screenshot's own pixels: in the dialog under its scale, and into the picture as a report is filed
 * ([flatten]), the same code both times, so what is filed is what was seen. [measurer] lays text out at one pixel a
 * unit; a pixelated area shows the picture averaged over squares [block] pixels wide, worked out once, when first drawn.
 */
class MarkupPainter(private val picture: ImageBitmap, private val measurer: TextMeasurer, val block: Int) {
    private val columns = (picture.width + block - 1) / block
    private val rows = (picture.height + block - 1) / block

    /** Each square's average colour, as ARGB, row by row. */
    private val squares: IntArray by lazy { averaged(picture, block) }

    /** [mark] with its laid-out size, where it is text whose words or height changed; others as they are. */
    fun fitted(mark: Mark): Mark = if (mark is TextMark) {
        val laid = layout(mark)
        mark.copy(size = Size(max(laid.size.width.toFloat(), mark.width * HALF), laid.size.height.toFloat()))
    } else {
        mark
    }

    private fun layout(mark: TextMark): TextLayoutResult = measurer.measure(
        AnnotatedString(mark.text.ifEmpty { " " }),
        TextStyle(
            color = mark.colour,
            fontSize = mark.width.sp,
            fontWeight = FontWeight.SemiBold,
            // A dark shadow, light under black words, so the words read on any picture.
            shadow = Shadow(
                if (mark.colour.luminance() > DARK) Color.Black.copy(alpha = SHADOW) else Color.White.copy(alpha = SHADOW),
                Offset(0f, mark.width / SHADOW_DROP),
                mark.width / SHADOW_BLUR,
            ),
        ),
        constraints = Constraints(),
        density = UNIT,
    )

    /** Draws [marks] in picture pixels, bottom first, leaving out the one of id [skip] (text being typed, drawn by its field). */
    fun DrawScope.marks(marks: List<Mark>, skip: Int? = null) {
        for (mark in marks) if (mark.id != skip) mark(mark)
    }

    private fun DrawScope.mark(mark: Mark) {
        when (mark) {
            is BoxMark -> when (mark.kind) {
                MarkKind.RECTANGLE -> drawRect(
                    mark.colour,
                    mark.area.topLeft,
                    mark.area.size,
                    style = Stroke(mark.width, join = StrokeJoin.Miter),
                )
                MarkKind.ELLIPSE -> drawOval(mark.colour, mark.area.topLeft, mark.area.size, style = Stroke(mark.width))
                MarkKind.REDACT -> drawRect(mark.colour.copy(alpha = 1f), mark.area.topLeft, mark.area.size)
                else -> pixelate(mark)
            }
            is ArrowMark -> arrow(mark)
            is LineMark -> line(mark)
            is TextMark -> drawText(layout(mark), topLeft = mark.at)
        }
    }

    /** The area in squares of [block], laid on the picture's own grid so a move never shimmers, cut to the area. */
    private fun DrawScope.pixelate(mark: BoxMark) {
        val area = mark.area
        val left = max(0, floor(area.left / block).toInt())
        val top = max(0, floor(area.top / block).toInt())
        val right = min(columns, ceil(area.right / block).toInt())
        val bottom = min(rows, ceil(area.bottom / block).toInt())
        if (right <= left || bottom <= top) return
        val colours = squares
        val side = Size(block.toFloat(), block.toFloat())
        clipRect(area.left, area.top, area.right, area.bottom) {
            for (row in top until bottom) {
                for (column in left until right) {
                    drawRect(Color(colours[row * columns + column]), Offset((column * block).toFloat(), (row * block).toFloat()), side)
                }
            }
        }
    }

    private fun DrawScope.arrow(mark: ArrowMark) {
        val d = mark.to - mark.from
        val length = hypot(d.x, d.y)
        if (length < HALF) return
        val along = d / length
        val across = Offset(-along.y, along.x)
        val head = min(mark.headLength, length)
        // The line stops inside the head, so its square end never shows past the head's sides.
        drawLine(mark.colour, mark.from, mark.to - along * (head * LINE_INTO_HEAD), mark.width, StrokeCap.Round)
        val base = mark.to - along * head
        val path = Path().apply {
            moveTo(mark.to.x, mark.to.y)
            lineTo(base.x + across.x * head * HALF, base.y + across.y * head * HALF)
            lineTo(base.x - across.x * head * HALF, base.y - across.y * head * HALF)
            close()
        }
        drawPath(path, mark.colour)
    }

    private fun DrawScope.line(mark: LineMark) {
        val colour = if (mark.kind == MarkKind.HIGHLIGHTER) mark.colour.copy(alpha = HIGHLIGHTER_ALPHA) else mark.colour
        val points = mark.points
        if (points.size == 1) {
            drawCircle(colour, mark.width / 2, points[0])
            return
        }
        // Through the midpoints, each point a curve's control: smooth, and one path, so a highlighter crossing itself is no darker.
        val path = Path().apply {
            moveTo(points[0].x, points[0].y)
            for (i in 1 until points.size - 1) {
                val mid = (points[i] + points[i + 1]) / 2f
                quadraticTo(points[i].x, points[i].y, mid.x, mid.y)
            }
            lineTo(points.last().x, points.last().y)
        }
        drawPath(path, colour, style = Stroke(mark.width, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }

    /** The picture with [marks] drawn into it, at its own size: text laid out as the dialog lays it. */
    fun flatten(marks: List<Mark>): ImageBitmap {
        val out = ImageBitmap(picture.width, picture.height)
        CanvasDrawScope().draw(UNIT, LayoutDirection.Ltr, Canvas(out), Size(picture.width.toFloat(), picture.height.toFloat())) {
            drawImage(picture)
            marks(marks)
        }
        return out
    }

    private companion object {
        val UNIT = Density(1f)
        const val HIGHLIGHTER_ALPHA = 0.42f
        const val HALF = 0.5f
        const val LINE_INTO_HEAD = 0.6f
        const val DARK = 0.05f
        const val SHADOW = 0.8f
        const val SHADOW_DROP = 16f
        const val SHADOW_BLUR = 8f
    }
}

/** [picture]'s colour averaged over squares [block] pixels wide, row by row, as ARGB; the last row and column take what is left. */
internal fun averaged(picture: ImageBitmap, block: Int): IntArray {
    val width = picture.width
    val height = picture.height
    val pixels = IntArray(width * height)
    picture.readPixels(pixels)
    val columns = (width + block - 1) / block
    val rows = (height + block - 1) / block
    val out = IntArray(columns * rows)
    val sums = LongArray(columns * CHANNELS)
    for (row in 0 until rows) {
        sums.fill(0)
        val y0 = row * block
        val y1 = min(height, y0 + block)
        for (y in y0 until y1) {
            for (x in 0 until width) {
                val p = pixels[y * width + x]
                val s = (x / block) * CHANNELS
                sums[s + ALPHA] += (p ushr ALPHA_SHIFT and BYTE).toLong()
                sums[s + RED] += (p ushr RED_SHIFT and BYTE).toLong()
                sums[s + GREEN] += (p ushr GREEN_SHIFT and BYTE).toLong()
                sums[s + BLUE] += (p and BYTE).toLong()
            }
        }
        for (column in 0 until columns) {
            val count = (min(width, (column + 1) * block) - column * block).toLong() * (y1 - y0)
            fun mean(channel: Int) = ((sums[column * CHANNELS + channel] + count / 2) / count).toInt()
            out[row * columns + column] =
                (mean(ALPHA) shl ALPHA_SHIFT) or (mean(RED) shl RED_SHIFT) or (mean(GREEN) shl GREEN_SHIFT) or mean(BLUE)
        }
    }
    return out
}

private const val CHANNELS = 4

// Where each channel's sum stands among a square's four.
private const val ALPHA = 0
private const val RED = 1
private const val GREEN = 2
private const val BLUE = 3
private const val BYTE = 0xFF
private const val ALPHA_SHIFT = 24
private const val RED_SHIFT = 16
private const val GREEN_SHIFT = 8
