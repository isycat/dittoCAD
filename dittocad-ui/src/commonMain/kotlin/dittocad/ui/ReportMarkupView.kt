package dittocad.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.BlurOn
import androidx.compose.material.icons.outlined.BorderColor
import androidx.compose.material.icons.outlined.Crop
import androidx.compose.material.icons.outlined.CropSquare
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.NearMe
import androidx.compose.material.icons.outlined.NorthEast
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Square
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import com.isycat.compose.components.HoverTooltip
import com.isycat.compose.components.SquareButton
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/** A tool of the report's markup bar: its command, name and icon, and the kind of mark it draws (none for select and crop). */
enum class MarkupTool(private val titleSaid: () -> String, val icon: ImageVector, val kind: MarkKind?, val keys: String) {
    SELECT({ Language.spoken.selectMarks() }, Icons.Outlined.NearMe, null, "S"),
    CROP({ Language.spoken.crop() }, Icons.Outlined.Crop, null, "C"),
    PEN({ Language.spoken.pen() }, Icons.Outlined.Draw, MarkKind.PEN, "P"),
    HIGHLIGHTER({ Language.spoken.highlighter() }, Icons.Outlined.BorderColor, MarkKind.HIGHLIGHTER, "H"),
    ARROW({ Language.spoken.arrow() }, Icons.Outlined.NorthEast, MarkKind.ARROW, "A"),
    RECTANGLE({ Language.spoken.rectangle() }, Icons.Outlined.CropSquare, MarkKind.RECTANGLE, "R"),
    ELLIPSE({ Language.spoken.ellipse() }, Icons.Outlined.RadioButtonUnchecked, MarkKind.ELLIPSE, "E"),
    TEXT({ Language.spoken.text() }, Icons.Outlined.TextFields, MarkKind.TEXT, "T"),
    PIXELATE({ Language.spoken.pixelate() }, Icons.Outlined.BlurOn, MarkKind.PIXELATE, "X"),
    REDACT({ Language.spoken.redact() }, Icons.Outlined.Square, MarkKind.REDACT, "D"),
    ;

    /** The words, in the language spoken now. */
    val title: String get() = titleSaid()

    /** The command that chooses it, which its keys run. */
    val command: String get() = "report.tool.${name.lowercase()}"
}

/**
 * How the next mark is drawn, kept from one report to the next as every annotator keeps its tools: the [tool], its
 * [colour] (each tool its own, the highlighter's yellow and the others' red at first) and the [widthStep] (thin,
 * medium or thick).
 */
class MarkupStyle {
    var tool: MarkupTool by mutableStateOf(MarkupTool.CROP)
    var widthStep: Int by mutableStateOf(1)

    private var colours: Map<MarkupTool, Color> by mutableStateOf(mapOf(MarkupTool.HIGHLIGHTER to MARK_COLOURS[2]))

    /** The colour the chosen tool draws in. */
    var colour: Color
        get() = colours[tool] ?: MARK_COLOURS[0]
        set(value) {
            colours = colours + (tool to value)
        }

    /** The width a mark of [kind] is drawn [step] wide, in the picture's pixels, [density] of them to a dp. */
    fun width(kind: MarkKind, step: Int = widthStep, density: Float): Float = WIDTHS.getValue(kind)[step] * density

    private companion object {
        /** Widths in dp for each kind, thin to thick; for text, its letters' height. */
        val WIDTHS: Map<MarkKind, FloatArray> = buildMap {
            for (kind in MarkKind.entries) put(kind, floatArrayOf(2f, 4f, 8f))
            put(MarkKind.HIGHLIGHTER, floatArrayOf(12f, 20f, 32f))
            put(MarkKind.TEXT, floatArrayOf(14f, 20f, 30f))
        }
    }
}

/** The colours marks are drawn in: strong, distinct hues that read on dark and light pictures alike, then white and black. */
val MARK_COLOURS: List<Color> = listOf(
    Color(0xFFF03A3A),
    Color(0xFFFF8A1F),
    Color(0xFFFFD60A),
    Color(0xFF2ECC71),
    Color(0xFF3D8BFF),
    Color(0xFFC04CFD),
    Color(0xFFFFFFFF),
    Color(0xFF111111),
)

/** The colours' names, for their tooltips. */
private val COLOUR_NAMES get() =
    listOf(
        Language.spoken.red(),
        Language.spoken.orange(),
        Language.spoken.yellow(),
        Language.spoken.green(),
        Language.spoken.blue(),
        Language.spoken.purple(),
        Language.spoken.white(),
        Language.spoken.black(),
    )

/** Chooses [tool]: a text being typed is finished, and the pick kept only where the tool can change it. */
fun chooseTool(markup: Markup, style: MarkupStyle, tool: MarkupTool) {
    markup.finishText()
    style.tool = tool
    if (tool == MarkupTool.CROP) markup.selected = null
}

/**
 * The markup's bar: its tools, the colours and widths, Delete for the mark picked, and Undo and Redo; each button's
 * keys in its tooltip, as the keymap binds them. A colour or width chosen with a mark picked changes that mark too.
 */
@Composable
internal fun MarkupBar(
    markup: Markup,
    style: MarkupStyle,
    painter: MarkupPainter,
    density: Float,
    keys: (String) -> String?,
    done: () -> Unit,
) {
    fun tip(title: String, command: String) = keys(command)?.let { "$title ($it)" } ?: title
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag(MARKUP_BAR)) {
        for (tool in MarkupTool.entries) {
            PanelButton(tool.icon, tip(tool.title, tool.command), selected = style.tool == tool) {
                chooseTool(markup, style, tool)
                done()
            }
            if (tool == MarkupTool.CROP || tool == MarkupTool.TEXT) Divide()
        }
        Divide()
        val picked = markup.selectedMark
        MARK_COLOURS.forEachIndexed { index, colour ->
            Swatch(colour, (picked?.colour ?: style.colour) == colour, COLOUR_NAMES[index]) {
                style.colour = colour
                picked?.let { markup.replace("Recolour ${it.kind.title.lowercase()}", it.recoloured(colour)) }
                done()
            }
        }
        Divide()
        val kind = picked?.kind ?: style.tool.kind
        val stepNow = picked?.let { mark -> (0..2).minBy { abs(style.width(mark.kind, it, density) - mark.width) } } ?: style.widthStep
        WIDTH_NAMES.forEachIndexed { step, name ->
            WidthButton(step, stepNow == step, if (kind == MarkKind.TEXT) "$name text" else "$name lines") {
                style.widthStep = step
                picked?.let { mark ->
                    markup.replace(
                        Language.spoken.changeWidth(mark.kind.title.lowercase()),
                        painter.fitted(mark.widened(style.width(mark.kind, step, density))),
                    )
                }
                done()
            }
        }
        Divide()
        PanelButton(Icons.Outlined.Delete, tip(DELETE_MARK, ReportMarkupCommands.DELETE), enabled = picked != null) {
            picked?.let { markup.delete(it.id) }
            done()
        }
        PanelButton(
            Icons.AutoMirrored.Outlined.Undo,
            tip(markup.undoName?.let { "Undo $it" } ?: Language.spoken.undo(), ReportMarkupCommands.UNDO),
            enabled = markup.canUndo,
        ) {
            markup.undo()
            done()
        }
        PanelButton(
            Icons.AutoMirrored.Outlined.Redo,
            tip(markup.redoName?.let { "Redo $it" } ?: Language.spoken.redo(), ReportMarkupCommands.REDO),
            enabled = markup.canRedo,
        ) {
            markup.redo()
            done()
        }
    }
}

@Composable
private fun Divide() {
    Spacer(Modifier.width(6.dp))
    VerticalDivider(Modifier.height(18.dp))
    Spacer(Modifier.width(6.dp))
}

/** A colour to draw in: a round swatch, ringed while it is the colour in use. */
@Composable
private fun Swatch(colour: Color, chosen: Boolean, name: String, choose: () -> Unit) {
    val ring = MaterialTheme.colorScheme.primary
    val edge = MaterialTheme.colorScheme.outline
    HoverTooltip(tooltip = { Tip(name) }) {
        SquareButton(name, Modifier, true, chosen, width = SWATCH_BUTTON, onClick = choose) { _ ->
            Canvas(Modifier.size(SWATCH)) {
                drawCircle(colour)
                drawCircle(if (chosen) ring else edge, style = Stroke(if (chosen) 2.dp.toPx() else 1.dp.toPx()))
            }
        }
    }
}

/** A width to draw at, shown as a line that wide. */
@Composable
private fun WidthButton(step: Int, chosen: Boolean, name: String, choose: () -> Unit) {
    HoverTooltip(tooltip = { Tip(name) }) {
        SquareButton(name, Modifier, true, chosen, width = SWATCH_BUTTON, onClick = choose) { tint ->
            Canvas(Modifier.size(SWATCH)) {
                val thick = (step + 1) * 1.5f * density
                drawLine(tint, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), thick)
            }
        }
    }
}

/**
 * The screenshot with its marks, fitted to the room and never drawn larger than its own pixels. What a drag does is
 * the [style]'s tool: crop (a drag keeps part, a click the whole), draw a mark (Shift squares a box, keeps an arrow at
 * 45° steps), write text where clicked, or pick, move and resize marks. A drawing tool picks a mark with a click and
 * resizes the one picked from its handles, so a mark is changed without changing tool.
 */
@Composable
internal fun MarkupPicture(
    picture: androidx.compose.ui.graphics.ImageBitmap,
    markup: Markup,
    painter: MarkupPainter,
    style: MarkupStyle,
    focus: FocusRequester,
    height: Dp,
) = BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
    val colors = MaterialTheme.colorScheme
    var focused by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val room = with(density) { Size(maxWidth.toPx(), height.toPx()) }
    val scale = min(1f, min(room.width / picture.width, room.height / picture.height))
    val shown = Size(picture.width * scale, picture.height * scale)
    val corner = with(density) { MARK_HANDLE_REACH.toPx() }
    val pixelsPerDp = density.density
    fun toPicture(at: Offset) =
        Offset((at.x / scale).coerceIn(0f, picture.width.toFloat()), (at.y / scale).coerceIn(0f, picture.height.toFloat()))
    // The press under way: what it does, where it went down, and whether it has become a drag.
    val pressing = remember { arrayOfNulls<Pressing>(1) }
    Box(Modifier.size(with(density) { shown.width.toDp() }, with(density) { shown.height.toDp() })) {
        Canvas(
            Modifier.matchParentSize()
                .testTag(BUG_REPORT_SCREENSHOT)
                .focusRequester(focus)
                .onFocusChanged { focused = it.isFocused }
                .focusable()
                .pointerHoverIcon(
                    when (style.tool) {
                        MarkupTool.SELECT -> PointerIcon.Default
                        MarkupTool.TEXT -> PointerIcon.Text
                        else -> PointerIcon.Crosshair
                    },
                )
                .pointerSteps(scale to style.tool) { step ->
                    val shift = step.keyboardModifiers.isShiftPressed
                    fun follow(press: Pressing, at: Offset) {
                        val to = toPicture(at)
                        when (val gesture = press.gesture) {
                            is MarkGesture.Cropping -> markup.live(
                                markup.state.copy(crop = gesture.cropped(to, markup.crop, picture.width, picture.height)),
                            )
                            is MarkGesture.Reshape -> markup.live(
                                markup.withMark(painter.fitted(gesture.mark.reshaped(gesture.handle, to, shift))),
                            )
                            is MarkGesture.Move -> markup.live(markup.withMark(gesture.mark.moved(to - gesture.from)))
                            is MarkGesture.Draw -> {
                                val drawn = gesture.extend(
                                    markup.marks.firstOrNull {
                                        it.id == gesture.id
                                    },
                                    to,
                                    shift,
                                    style,
                                    pixelsPerDp,
                                )
                                markup.live(markup.withMark(drawn))
                                markup.selected = gesture.id
                            }
                            MarkGesture.None -> Unit
                        }
                    }
                    when (step.kind) {
                        StepKind.PRESS -> if (!step.consumed && step.pressed) {
                            focus.requestFocus()
                            markup.finishText()
                            val at = step.position
                            val point = toPicture(at)
                            val reach = HIT_REACH * pixelsPerDp / scale
                            val tool = style.tool
                            val picked = markup.selectedMark
                            // A handle of the mark picked, under the pointer: any tool but crop resizes from it.
                            val handle = if (tool == MarkupTool.CROP) {
                                -1
                            } else {
                                picked?.handles?.indexOfFirst { h ->
                                    abs(h.x * scale - at.x) <= corner &&
                                        abs(h.y * scale - at.y) <= corner
                                }
                                    ?: -1
                            }
                            val under = markup.markAt(point, reach)
                            val gesture: MarkGesture = when {
                                tool == MarkupTool.CROP -> cropGesture(markup.crop, point, at, scale, corner)
                                handle >= 0 && picked != null -> MarkGesture.Reshape(picked, handle)
                                tool == MarkupTool.SELECT && under != null -> MarkGesture.Move(under, point)
                                tool == MarkupTool.TEXT && under is TextMark -> MarkGesture.Move(under, point)
                                tool.kind == null || tool == MarkupTool.TEXT -> MarkGesture.None
                                else -> MarkGesture.Draw(tool.kind, point, markup.id())
                            }
                            pressing[0] = Pressing(gesture, point, under, picked)
                            step.consume()
                            claim()
                        }
                        StepKind.DRAGGED -> pressing[0]?.let { press ->
                            press.dragging = true
                            markup.begin()
                            (press.gesture as? MarkGesture.Move)?.let { markup.selected = it.mark.id }
                            follow(press, step.position)
                        }
                        StepKind.MOVE -> pressing[0]?.takeIf { it.dragging }?.let { follow(it, step.position) }
                        StepKind.RELEASE -> pressing[0]?.let { press ->
                            pressing[0] = null
                            if (press.dragging) {
                                finishDrag(markup, press.gesture, pixelsPerDp)
                            } else {
                                click(markup, painter, style, press, pixelsPerDp)
                            }
                        }
                        else -> Unit
                    }
                },
        ) {
            drawImage(
                picture,
                dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                filterQuality = FilterQuality.Medium,
            )
            withTransform({ scale(scale, scale, Offset.Zero) }) {
                with(painter) { marks(markup.marks, skip = markup.editing) }
            }
            markup.crop?.let { crop ->
                val kept = Rect(crop.left * scale, crop.top * scale, crop.right * scale, crop.bottom * scale)
                val shade = colors.scrim.copy(alpha = OUTSIDE_CROP)
                drawRect(shade, Offset.Zero, Size(size.width, kept.top))
                drawRect(shade, Offset(0f, kept.bottom), Size(size.width, size.height - kept.bottom))
                drawRect(shade, Offset(0f, kept.top), Size(kept.left, kept.height))
                drawRect(shade, Offset(kept.right, kept.top), Size(size.width - kept.right, kept.height))
                drawRect(colors.primary, kept.topLeft, kept.size, style = Stroke(CROP_EDGE.toPx()))
                if (style.tool ==
                    MarkupTool.CROP
                ) {
                    handles(listOf(kept.topLeft, kept.topRight, kept.bottomLeft, kept.bottomRight), colors.primary)
                }
            }
            if (focused) drawRect(colors.primary.copy(alpha = FOCUS_RING), Offset.Zero, size, style = Stroke(CROP_EDGE.toPx()))
            // The mark picked: its bounds dashed, and its handles where it has any.
            markup.selectedMark?.takeIf { markup.editing != it.id }?.let { mark ->
                val b = mark.bounds
                val line = 1.dp.toPx()
                val pad = 3.dp.toPx()
                val box = Rect(b.left * scale - pad, b.top * scale - pad, b.right * scale + pad, b.bottom * scale + pad)
                val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))
                drawRect(Color.Black.copy(alpha = SHADE), box.topLeft, box.size, style = Stroke(line * 2))
                drawRect(Color.White, box.topLeft, box.size, style = Stroke(line, pathEffect = dash))
                handles(mark.handles.map { it * scale }, Color.White)
            }
        }
        markup.editing?.let { id ->
            (markup.markOf(id) as? TextMark)?.let { TextMarkField(markup, painter, it, scale, focus) }
        }
    }
}

/** A press on the picture: what it does, where it went down, what was under it and picked then, and whether it is a drag. */
private class Pressing(val gesture: MarkGesture, val point: Offset, val under: Mark?, val picked: Mark?) {
    var dragging = false
}

/** Ends a drag of [gesture]: one undo step, or nothing where the mark drawn is too small to be one. */
private fun finishDrag(markup: Markup, gesture: MarkGesture, pixelsPerDp: Float) {
    when (gesture) {
        is MarkGesture.Cropping -> markup.commit(if (markup.crop == null) Markup.KEEP_ALL else Markup.CROP_STEP)
        is MarkGesture.Reshape -> markup.commit("Resize ${gesture.mark.kind.title.lowercase()}")
        is MarkGesture.Move -> markup.commit("Move ${gesture.mark.kind.title.lowercase()}")
        is MarkGesture.Draw -> {
            val drawn = markup.markOf(gesture.id)
            if (drawn == null || maxOf(drawn.bounds.width, drawn.bounds.height) < MIN_MARK * pixelsPerDp) {
                markup.abandon()
                markup.selected = null
            } else {
                markup.commit("Add ${gesture.kind.title.lowercase()}")
            }
        }
        MarkGesture.None -> markup.abandon()
    }
}

/** A click, not a drag: crop keeps all, text starts typing, and any other tool picks what is under it. */
private fun click(markup: Markup, painter: MarkupPainter, style: MarkupStyle, press: Pressing, pixelsPerDp: Float) {
    val under = press.under
    when (style.tool) {
        MarkupTool.CROP -> markup.cropTo(null)
        MarkupTool.TEXT -> if (under is TextMark) {
            markup.startText(under, new = false)
        } else {
            val width = style.width(MarkKind.TEXT, density = pixelsPerDp)
            val made = TextMark(markup.id(), press.point - Offset(0f, width * TEXT_RISE), "", style.colour, width)
            markup.startText(painter.fitted(made) as TextMark, new = true)
        }
        // A click on a text already picked types into it, with any tool that picks.
        else -> if (under is TextMark && under.id == press.picked?.id) markup.startText(under, new = false) else markup.selected = under?.id
    }
}

/** Square handles at [points], outlined so they read on any picture. */
private fun DrawScope.handles(points: List<Offset>, colour: Color) {
    val size = 7.dp.toPx()
    for (p in points) {
        drawRect(Color.Black.copy(alpha = SHADE), Offset(p.x - size / 2 - 1, p.y - size / 2 - 1), Size(size + 2, size + 2))
        drawRect(colour, Offset(p.x - size / 2, p.y - size / 2), Size(size, size))
    }
}

/**
 * The field a text mark is typed in, over where it is drawn, as large as it is drawn; the keyboard goes to it at once.
 * Enter ends it, as Escape does ([endEscape]), and the picture takes the keyboard back.
 */
@Composable
private fun TextMarkField(markup: Markup, painter: MarkupPainter, mark: TextMark, scale: Float, picture: FocusRequester) {
    val focus = remember(mark.id) { FocusRequester() }
    LaunchedEffect(mark.id) { focus.requestFocus() }
    val density = LocalDensity.current
    val fontSize = with(density) { (mark.width * scale).toSp() }
    BasicTextField(
        mark.text,
        onValueChange = { typed ->
            // Enter types no new line: it ends the text.
            val ended = '\n' in typed
            markup.live(markup.withMark(painter.fitted(mark.copy(text = typed.replace("\n", "")))))
            if (ended) {
                markup.finishText()
                picture.requestFocus()
            }
        },
        modifier = Modifier
            .offset { IntOffset((mark.at.x * scale).roundToInt(), (mark.at.y * scale).roundToInt()) }
            .widthIn(min = with(density) { (mark.width * scale).toDp() })
            .border(1.dp, Color.White.copy(alpha = SHADE))
            .focusRequester(focus)
            .typingField()
            .testTag(TEXT_MARK),
        textStyle = TextStyle(
            color = mark.colour,
            fontSize = fontSize,
            fontWeight = FontWeight.SemiBold,
            lineHeight = TextUnit.Unspecified,
        ),
        cursorBrush = SolidColor(mark.colour),
    )
}

/**
 * What Escape does to [markup] before it closes the report: ends the text being typed (the picture, by [picture],
 * taking the keyboard back), takes back a drag, lets go of the mark picked; false where none of those is under way.
 */
fun endEscape(markup: Markup, picture: FocusRequester): Boolean = when {
    markup.editing != null -> true.also {
        markup.finishText()
        picture.requestFocus()
    }
    markup.gestureOpen -> true.also { markup.abandon() }
    markup.selected != null -> true.also { markup.selected = null }
    else -> false
}

/** What a drag across the picture is doing. */
private sealed interface MarkGesture {
    /** Choosing the part to keep: drawn out [from] a point, or the kept part [moving] by where it goes from. */
    class Cropping(val from: Offset, val moving: Crop?) : MarkGesture {
        fun cropped(to: Offset, now: Crop?, width: Int, height: Int): Crop? = if (moving == null) {
            Crop.between(from.x.roundToInt() to from.y.roundToInt(), to.x.roundToInt() to to.y.roundToInt(), width, height) ?: now
        } else {
            val dx = (to.x - from.x).roundToInt().coerceIn(-moving.left, width - moving.right)
            val dy = (to.y - from.y).roundToInt().coerceIn(-moving.top, height - moving.bottom)
            Crop(moving.left + dx, moving.top + dy, moving.right + dx, moving.bottom + dy)
        }
    }

    /** Dragging handle [handle] of [mark]. */
    class Reshape(val mark: Mark, val handle: Int) : MarkGesture

    /** Moving [mark] by where it goes [from]. */
    class Move(val mark: Mark, val from: Offset) : MarkGesture

    /** Drawing a new mark of [kind], id [id], [from] a point. */
    class Draw(val kind: MarkKind, val from: Offset, val id: Int) : MarkGesture {
        fun extend(now: Mark?, to: Offset, square: Boolean, style: MarkupStyle, density: Float): Mark {
            val width = style.width(kind, density = density)
            return when (kind) {
                MarkKind.PEN, MarkKind.HIGHLIGHTER -> {
                    val line = now as? LineMark ?: LineMark(id, kind, listOf(from), style.colour, width)
                    // A point a fraction of a pixel from the last adds nothing but cost.
                    if ((line.points.last() - to).getDistance() < MIN_STEP) line else line.copy(points = line.points + to)
                }
                MarkKind.ARROW -> ArrowMark(id, from, if (square) snapped45(from, to) else to, style.colour, width)
                else -> BoxMark(id, kind, from, if (square) squared(from, to) else to, style.colour, width)
            }
        }
    }

    object None : MarkGesture
}

/** The crop gesture a press at [at] starts: resizing from a corner, moving the kept part, or drawing a new one. */
private fun cropGesture(crop: Crop?, point: Offset, at: Offset, scale: Float, corner: Float): MarkGesture {
    if (crop == null) return MarkGesture.Cropping(point, null)
    val shown = Rect(crop.left * scale, crop.top * scale, crop.right * scale, crop.bottom * scale)
    val corners = listOf(shown.topLeft, shown.topRight, shown.bottomLeft, shown.bottomRight)
    val near = corners.indexOfFirst { abs(it.x - at.x) <= corner && abs(it.y - at.y) <= corner }
    return when {
        near >= 0 -> corners.asReversed()[near].let { MarkGesture.Cropping(Offset(it.x / scale, it.y / scale), null) }
        shown.contains(at) -> MarkGesture.Cropping(point, crop)
        else -> MarkGesture.Cropping(point, null)
    }
}

/**
 * Runs the markup command [keys] are bound to in the bug report's dialog, which takes every key while open; plain keys
 * type while a field has the keyboard. Whether one ran.
 */
fun Workspace.runMarkupKeys(keys: String): Boolean {
    if (typing && "Ctrl+" !in keys && "Alt+" !in keys) return false
    val id = keymap.commandFor(keys, setOf(KeyScope.BUG_REPORT))?.takeIf { it in ReportMarkupCommands.IDS } ?: return false
    return runCommand(id)
}

/** The markup's commands, each with keys rebound in Settings as every command's are, acting while a report is open. */
object ReportMarkupCommands {
    const val DELETE = "report.delete-mark"
    const val UNDO = "report.undo-mark"
    const val REDO = "report.redo-mark"
    private val REPORT: String get() = Language.spoken.bugReport()

    val IDS: Set<String> = MarkupTool.entries.mapTo(HashSet()) { it.command } + setOf(DELETE, UNDO, REDO)

    val DEFAULTS: Map<String, String> get() =
        MarkupTool.entries.associate { it.command to it.keys } +
            mapOf(DELETE to Language.spoken.deleteBackspace(), UNDO to "Ctrl+Z", REDO to Language.spoken.ctrlYCtrlShiftZ())

    private fun Workspace.markup(): Pair<Markup, MarkupStyle>? = reporting?.let { r -> r.draft?.markup?.let { it to r.style } }

    val ALL: List<Command> get() = MarkupTool.entries.map { tool ->
        Command(tool.command, Language.spoken.markUp(tool.title), REPORT, tool.icon, inBar = false, available = {
            it.markup() != null
        }) { workspace ->
            workspace.markup()?.let { (markup, style) -> chooseTool(markup, style, tool) }
        }
    } + listOf(
        Command(DELETE, Language.spoken.markUp2(DELETE_MARK), REPORT, Icons.Outlined.Delete, inBar = false, available = {
            it.markup()?.first?.selected !=
                null
        }) {
            it.markup()?.first?.let { markup -> markup.selected?.let(markup::delete) }
        },
        Command(UNDO, Language.spoken.markUpUndo(), REPORT, Icons.AutoMirrored.Outlined.Undo, inBar = false, available = {
            it.markup()?.first?.canUndo ==
                true
        }) {
            it.markup()?.first?.undo()
        },
        Command(REDO, Language.spoken.markUpRedo(), REPORT, Icons.AutoMirrored.Outlined.Redo, inBar = false, available = {
            it.markup()?.first?.canRedo ==
                true
        }) {
            it.markup()?.first?.redo()
        },
    )
}

private val DELETE_MARK: String get() = Language.spoken.deleteMark()
private val WIDTH_NAMES get() = listOf(Language.spoken.thin(), Language.spoken.medium(), Language.spoken.thick())

/** The markup's bar, and the field a text mark is typed in, as a test finds them. */
const val MARKUP_BAR = "bug-report-markup"
const val TEXT_MARK = "bug-report-text-mark"

private val MARK_HANDLE_REACH = 10.dp
private val CROP_EDGE = 2.dp
private val SWATCH = 16.dp
private val SWATCH_BUTTON = 28.dp

/** How near a mark's line, in dp, a click picks it. */
private const val HIT_REACH = 6f

/** The smallest mark a drag makes, in dp: less is let go of. */
private const val MIN_MARK = 4f

/** A freehand line's least step, in picture pixels. */
private const val MIN_STEP = 0.75f

/** How far above where it is clicked a new text's first line starts, as a share of its height. */
private const val TEXT_RISE = 0.6f
private const val OUTSIDE_CROP = 0.55f
private const val SHADE = 0.7f
private const val FOCUS_RING = 0.6f
