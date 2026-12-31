package dittocad.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.sp
import com.isycat.compose.ditto.Ditto
import dittocad.exchange.sheet.SheetMark
import dittocad.exchange.sheet.SheetPicture
import dittocad.exchange.sheet.TextAlign
import dittocad.kernel.math.Vec2
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** Marks the sheet a drawing is drawn on in its tab. */
const val DRAWING_SHEET = "drawing-sheet"

/**
 * How the sheet stands in its canvas: [zoom] times the size that fits it whole between the [clear] pixels kept free at
 * the canvas's left and right, where panels stand, its middle moved [pan] pixels.
 */
class SheetFraming {
    var zoom: Float by mutableStateOf(1f)
    var pan: Offset by mutableStateOf(Offset.Zero)
    var clear: Pair<Float, Float> by mutableStateOf(0f to 0f)

    /** Fits the sheet whole in the canvas again. */
    fun fit() {
        zoom = 1f
        pan = Offset.Zero
    }
}

/** Where a point of a sheet [width] by [height] millimetres is in a canvas of [canvas] pixels framed by [framing], and back. */
class SheetToScreen(private val width: Double, private val height: Double, canvas: IntSize, framing: SheetFraming) {
    /** Pixels to a millimetre of paper. */
    private val room = (canvas.width - framing.clear.first - framing.clear.second).coerceAtLeast(canvas.width * LEAST_ROOM)
    val scale: Float = min(room / width.toFloat(), canvas.height / height.toFloat()) * FITS * framing.zoom
    private val origin = Offset(
        framing.clear.first.coerceAtMost(canvas.width - room) + room / 2f - width.toFloat() * scale / 2 + framing.pan.x,
        canvas.height / 2f - height.toFloat() * scale / 2 + framing.pan.y,
    )

    fun screen(at: Vec2): Offset = Offset(origin.x + at.x.toFloat() * scale, origin.y + (height - at.y).toFloat() * scale)

    fun sheet(at: Offset): Vec2 = Vec2(((at.x - origin.x) / scale).toDouble(), height - ((at.y - origin.y) / scale).toDouble())

    /** [by] pixels as millimetres of paper, up the sheet where the screen goes down. */
    fun along(by: Offset): Vec2 = Vec2((by.x / scale).toDouble(), (-by.y / scale).toDouble())
}

/** What a press on the sheet does, told where it went, and what is drawn over the sheet. */
interface SheetHand {
    /** A click at [at] on the sheet, in millimetres. */
    fun click(at: Vec2)

    /** Whether a drag from [at] carries something; false pans the sheet. */
    fun grab(at: Vec2): Boolean

    /** The thing grabbed moved [by] millimetres of paper. */
    fun carry(by: Vec2)

    fun release()

    /** What is drawn over the sheet, as [map] places it. */
    fun DrawScope.over(map: SheetToScreen)
}

/**
 * [picture] on paper in the canvas: the paper white and its marks black as printed, framed by [framing], zoomed with
 * the wheel about the pointer and panned by a drag where [hand] grabs nothing; two fingers do both.
 */
@Composable
fun SheetCanvas(picture: SheetPicture, framing: SheetFraming, hand: SheetHand, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer()
    val slop = LocalViewConfiguration.current.touchSlop
    val shownPicture by rememberUpdatedState(picture)
    val shownHand by rememberUpdatedState(hand)
    val desk = Ditto.colors.surfaceLowest
    // Where the press under way went down and was last, and whether it moved past the slop and grabbed a mark.
    val sheetDown = remember { arrayOfNulls<Offset>(1) }
    val sheetLast = remember { arrayOfNulls<Offset>(1) }
    val sheetMoved = remember { booleanArrayOf(false) }
    val sheetGrabbed = remember { booleanArrayOf(false) }
    var canvas by remember { mutableStateOf(IntSize.Zero) }
    val mapNow = { SheetToScreen(shownPicture.width, shownPicture.height, canvas, framing) }
    Canvas(
        modifier.testTag(DRAWING_SHEET).onSizeChanged { canvas = it }.pinchSteps(
            givesWay = {
                if (sheetGrabbed[0]) shownHand.release()
                sheetDown[0] = null
                sheetGrabbed[0] = false
            },
            over = {},
        ) { pinch ->
            framing.pan += pinch.moved
            zoomAbout(framing, pinch.at, pinch.zoom, mapNow)
        }.pointerSteps(framing) { step ->
            val map = mapNow()
            when (step.kind) {
                StepKind.SCROLL -> zoomAbout(framing, step.position, ZOOM_STEP.pow(-step.notches), mapNow)
                // A second finger's press is the pinch's.
                StepKind.PRESS -> if (!step.consumed) {
                    sheetDown[0] = step.position
                    sheetLast[0] = step.position
                    sheetMoved[0] = false
                }
                StepKind.MOVE -> sheetDown[0]?.let { from ->
                    if (!sheetMoved[0] && (step.position - from).getDistance() > slop) {
                        sheetMoved[0] = true
                        // Taken hold of as the drag starts, so a press that turns into a pinch picks nothing.
                        sheetGrabbed[0] = shownHand.grab(map.sheet(from))
                    }
                    if (sheetMoved[0]) {
                        val by = step.position - checkNotNull(sheetLast[0])
                        if (sheetGrabbed[0]) shownHand.carry(map.along(by)) else framing.pan += by
                        sheetLast[0] = step.position
                    }
                }
                StepKind.RELEASE -> {
                    if (sheetDown[0] != null && !sheetMoved[0]) shownHand.click(map.sheet(step.position))
                    if (sheetGrabbed[0]) shownHand.release()
                    sheetDown[0] = null
                    sheetGrabbed[0] = false
                }
                else -> Unit
            }
        },
    ) {
        drawRect(desk)
        val map = SheetToScreen(picture.width, picture.height, IntSize(size.width.toInt(), size.height.toInt()), framing)
        val corner = map.screen(Vec2(0.0, picture.height))
        drawRect(Color.White, corner, Size(picture.width.toFloat() * map.scale, picture.height.toFloat() * map.scale))
        picture.marks.forEach { mark(it, map, measurer) }
        with(hand) { over(map) }
    }
}

/** Makes [framing] [times] as large, keeping the point of the sheet at [at] where it is, as [mapNow] places it. */
private fun zoomAbout(framing: SheetFraming, at: Offset, times: Float, mapNow: () -> SheetToScreen) {
    val held = mapNow().sheet(at)
    framing.zoom = (framing.zoom * times).coerceIn(ZOOM_LEAST, ZOOM_MOST)
    val moved = mapNow().screen(held)
    framing.pan += at - moved
}

/** One mark of a sheet drawn as print would have it, in black on the paper. */
private fun DrawScope.mark(mark: SheetMark, map: SheetToScreen, measurer: TextMeasurer) {
    val ink = Color.Black
    val pen = { layer: dittocad.exchange.sheet.Layer ->
        val width = max(layer.width.millimetres.toFloat() * map.scale, HAIRLINE)
        val breaks = layer.style.breaks.map { max(it.toFloat() * width, HAIRLINE) }.toFloatArray()
        Stroke(width, pathEffect = if (breaks.isEmpty()) null else PathEffect.dashPathEffect(breaks))
    }
    when (mark) {
        is SheetMark.Path -> drawPath(pathThrough(mark.points.map(map::screen), mark.closed), ink, style = pen(mark.layer))
        is SheetMark.Fill -> drawPath(pathThrough(mark.points.map(map::screen), closed = true), ink)
        is SheetMark.Arc -> {
            val centre = map.screen(mark.centre)
            val radius = mark.radius.toFloat() * map.scale
            // The sheet's angles turn counterclockwise with y up; the screen's clockwise with y down.
            val sweep = ((mark.to - mark.from) * DEGREES).toFloat()
            drawArc(
                ink,
                startAngle = (-mark.to * DEGREES).toFloat(),
                sweepAngle = sweep,
                useCenter = false,
                topLeft = centre - Offset(radius, radius),
                size = Size(2 * radius, 2 * radius),
                style = pen(mark.layer),
            )
        }
        is SheetMark.Text -> text(mark, map, measurer, ink)
    }
}

private fun DrawScope.text(mark: SheetMark.Text, map: SheetToScreen, measurer: TextMeasurer, ink: Color) {
    val pixels = mark.height.toFloat() * map.scale / CAP_HEIGHT
    if (pixels < SMALLEST_TEXT) return
    val layout = measurer.measure(mark.text, TextStyle(color = ink, fontSize = (pixels / density / fontScale).sp))
    val at = map.screen(mark.at)
    val across = when (mark.align) {
        TextAlign.LEFT -> 0f
        TextAlign.CENTRE -> layout.size.width / 2f
        TextAlign.RIGHT -> layout.size.width.toFloat()
    }
    rotate((-mark.angle * DEGREES).toFloat(), pivot = at) {
        drawText(layout, topLeft = at - Offset(across, layout.firstBaseline))
    }
}

private fun pathThrough(points: List<Offset>, closed: Boolean): Path = Path().apply {
    points.firstOrNull()?.let { moveTo(it.x, it.y) }
    points.drop(1).forEach { lineTo(it.x, it.y) }
    if (closed) close()
}

/** A view's box on the screen, from its corners on the sheet. */
fun SheetToScreen.box(low: Vec2, high: Vec2): Rect = Rect(screen(Vec2(low.x, high.y)), screen(Vec2(high.x, low.y)))

// The sheet fills this much of its canvas when fitted, a margin of the desk round it.
private const val FITS = 0.94f
private const val ZOOM_STEP = 1.2f

// The least of the canvas's width the sheet is fitted in, however wide the panels beside it.
private const val LEAST_ROOM = 0.3f
private const val ZOOM_LEAST = 0.25f
private const val ZOOM_MOST = 40f

// The narrowest line drawn, in pixels, so a thin line far out stays seen.
private const val HAIRLINE = 1f

// A font's capitals stand about this much of its size; text smaller than this many pixels is left out.
private const val CAP_HEIGHT = 0.72f
private const val SMALLEST_TEXT = 3f
private const val DEGREES = 180 / PI
