package dittocad.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.Icon
import com.isycat.compose.ditto.LocalMaths
import com.isycat.compose.ditto.OnModelField
import com.isycat.compose.ditto.Tooltip
import dittocad.kernel.math.Vec3
import dittocad.viewport.Annotation
import dittocad.viewport.Camera
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sign
import kotlin.math.sin

/** Marks each size a definition drives, by its field's label, and the field that edits one on the model. */
const val DRIVEN_SIZE = "driven-size"
const val SIZE_EDITOR = "size-editor"

/**
 * Sizes drawn at the geometry they measure, as drawings dimension a part: a length beside its edge with extension
 * lines and arrows, a diameter across its circle, a radius from its centre, an area in its face. Each reads in the
 * colour of its arrows, with no chip behind it: grey for [annotations], which only say what is there, the sizes' own
 * colour for [live] ones, being set now by a drag or a tool, and [driven] ones, which are edited; parallel to its arrow and upright: in a gap in the middle of an arrow
 * long enough to hold it, beside a shorter one. Lengths go without the part's unit. A size that would lie under one of
 * [avoid]'s points is moved clear of it, and one whose text would stand under what [covered] holds, the panels over the
 * viewport, moved clear of them where it can be. The [driven] sizes, those a definition drives, are edited on the model: a
 * click on one opens the one number field there, with its expression as written, which [check] checks as it is typed
 * and Enter gives to [onSet]; Escape leaves it, and calls [escaped], as a tool open there is cancelled. A size that [DrivenSize.stands] for an item, a sketch's dimension, is
 * that item as [items] says: a click picks it as it opens, the right button picks it and opens the menu on it, and
 * Delete removes it, its field open or not. While [passive], as a constraint waits for its picks, the sizes are only drawn and
 * every click goes through them to the geometry beneath. The size [editing] with no place on the view once it is
 * [still] is [unplaced].
 */
@Composable
fun Dimensions(
    annotations: List<Annotation>,
    camera: Camera,
    width: Int,
    height: Int,
    live: List<Annotation> = emptyList(),
    driven: List<DrivenSize> = emptyList(),
    check: (DrivenSize) -> (String) -> FieldCheck = { { text -> FieldCheck.Valid(null, text.trim()) } },
    onSet: (DrivenSize, String) -> Unit = { _, _ -> },
    avoid: List<Pair<Offset, Offset>> = emptyList(),
    covered: List<Rect> = emptyList(),
    editing: String? = null,
    edit: (String?) -> Unit = {},
    items: SizeItems = SizeItems.NONE,
    passive: Boolean = false,
    lock: (DrivenSize) -> Unlocking? = { null },
    unlock: (Unlocking) -> Unit = {},
    typing: () -> Unit = {},
    escaped: () -> Unit = {},
    opened: () -> Unit = {},
    closed: (kept: Boolean) -> Unit = {},
    still: Boolean = true,
    liveEditing: Int? = null,
    liveField: @Composable () -> Unit = {},
    unplaced: () -> Unit = {},
) {
    SideEffect { PanelWork.seen(Language.spoken.dimensions()) }
    val measurer = rememberTextMeasurer()
    val colors = Ditto.colors
    val density = LocalDensity.current
    val baseText = Ditto.type.small
    val text = remember(baseText, colors) { baseText.copy(shadow = halo(colors.surface)) }
    val project = { p: Vec3 -> camera.project(p, width, height)?.pixel?.let { Offset(it.x.toFloat(), it.y.toFloat()) } }
    val sight = sightOf(camera)
    val clear = with(density) { Clear(avoid, CLEAR.toPx(), HANDLE_REACH.toPx(), sight) }
    val shown = (annotations + live).map { seenSquare(it, sight) }
    val all = shown + driven.map { seenSquare(it.annotation, sight) }
    // One look for one kind: a size that can be typed into or dragged, or one being set now, in the sizes' colour; one
    // that only says what is there, grey, the colour of what cannot be acted on.
    val looks = remember(colors, text, measurer) {
        SizeLook.entries.associateWith { look ->
            Style(lineColour(look, colors), text.copy(color = textColour(look, colors)), measurer)
        }
    }
    val styles = SizeLook.of(annotations.size, live.size, driven.size).map(looks::getValue)
    // A value that follows another, a parameter or a link, is marked so before its text (report 629's batch).
    val names = LocalParameterNames.current
    val linked = remember(driven, names) {
        driven.map { it.drive != null || NAME.findAll(it.expression).any { name -> name.value in names } }
    }
    val currentLabels = all.mapTo(HashSet()) { it.text }
    looks.values.forEach { it.keep(currentLabels) }
    val padding = with(density) { SIZE_PADDING.roundToPx() * 2 }
    val mark = with(density) { SIZE_MARK.roundToPx() }
    val space = with(density) { LINK_SPACE.roundToPx() }
    val locks = remember(driven, lock) { driven.map(lock) }
    val lockBox = with(density) { LOCK_BOX.roundToPx() }
    val sizes = all.mapIndexed { index, annotation ->
        val textSize = styles[index].size(annotation.text)
        if (index < shown.size) return@mapIndexed textSize
        val link = linked[index - shown.size]
        val before = if (link) mark + space else 0
        val after = if (locks[index - shown.size] != null) lockBox else 0
        IntSize(textSize.width + padding + before + after, maxOf(textSize.height, if (link) mark else 0, after))
    }
    val labels = all.mapIndexed { index, annotation ->
        val size = sizes[index]
        LabelPlacing(placeOf(annotation, project, density, size, clear), size, fixed = labelOf(annotation) != null)
    }
    val ends = all.flatMap { arcEnds(it, project, density) }
    val places = with(density) {
        apart(labels, APART.toPx(), covered.map { it.inflate(OVERLAY_OUTLINE.toPx()) }, ends)
    }
    val active = liveEditing?.takeIf { it in live.indices }?.plus(annotations.size)
    // The size open for typing with nowhere to stand, under a panel or seen edge on, once the view is [still]: it is
    // [unplaced], so the value is typed somewhere it shows and the keyboard never goes nowhere.
    val editingAt = driven.indexOfFirst { it.key == editing }
    if (still && editingAt >= 0 && places[shown.size + editingAt] == null) LaunchedEffect(editing) { unplaced() }
    val boxes = remember { Path() }
    Canvas(Modifier.fillMaxSize()) {
        // No line is ever drawn through text, a size's own or another's: every line stops at every text's box.
        boxes.rewind()
        places.forEachIndexed { index, place -> place?.let { boxes.textBox(it, sizes[index], GAP_PAD.toPx()) } }
        clipPath(boxes, ClipOp.Difference) {
            all.forEachIndexed { index, annotation ->
                drawAnnotation(annotation, project, styles[index], Shown(places[index], labelled = false), clear, sizes[index])
            }
        }
        // A size's text, not its lines nor arrows, drawn twice: stroked in black a pixel wider all round, then in its
        // own colour over that, so it reads on a light face, a dark one or one picked.
        val outline = OVERLAY_OUTLINE.toPx()
        shown.forEachIndexed { index, annotation ->
            if (index != active) places[index]?.let { drawLabel(annotation.text, it, styles[index], outline) }
        }
        shown.forEachIndexed { index, annotation ->
            if (index != active) places[index]?.let { drawLabel(annotation.text, it, styles[index], 0f) }
        }
    }
    // Each size is the same box by its key, wherever it stands in the list: one open for typing keeps the keyboard and
    // what is typed as the sizes beside it come and go while the model is made again.
    driven.forEachIndexed { index, size ->
        val place = places[shown.size + index] ?: return@forEachIndexed
        key(size.key) {
            val centre by rememberUpdatedState(place.centre)
            Centred(place.centre) {
                if (editing == size.key) {
                    SizeEditor(size, check(size), onSet = {
                        onSet(size, it)
                    }, close = { edit(null) }, remove = { items.remove(size) }, typing, escaped, opened, closed)
                } else if (passive) {
                    SizeText(
                        size.annotation.text,
                        styles[shown.size + index],
                        linked[index],
                        locks[index],
                        null,
                        Modifier.rotate(place.angle).testTag("$DRIVEN_SIZE:${size.key}"),
                    )
                } else {
                    SizeText(
                        size.annotation.text,
                        styles[shown.size + index],
                        linked[index],
                        locks[index],
                        unlock,
                        Modifier.then(size.move?.let { dragged(size.key, it, camera, width to height) { centre } } ?: Modifier)
                            .rotate(place.angle).testTag("$DRIVEN_SIZE:${size.key}").pointerHoverIcon(PointerIcon.Hand)
                            .then(
                                if (size.stands == null ||
                                    items === SizeItems.NONE
                                ) {
                                    Modifier
                                } else {
                                    menuOn(size.key) { items.menu(size, centre) }
                                },
                            )
                            .pointerTarget()
                            .clickable {
                                items.pick(size)
                                edit(size.key)
                            },
                    )
                }
            }
        }
    }
    if (active != null) {
        val anchor = when (val size = all[active]) {
            is Annotation.Span -> size.to
            is Annotation.Radius -> size.to
            is Annotation.Angle -> size.vertex
            is Annotation.Note -> size.at
        }
        val at = places[active]?.centre ?: project(anchor) ?: Offset(width / 2f, height / 2f)
        Centred(at, keepInside = true, content = liveField)
    }
}

/**
 * [annotation] as it is drawn seen from [facing]: a whole circle's radius not put anywhere by hand runs to the side of
 * the circle square to the view, so it shows its full length; anything else as it is.
 */
internal fun seenSquare(annotation: Annotation, facing: (Vec3) -> Vec3): Annotation {
    val radius = annotation as? Annotation.Radius ?: return annotation
    val axis = radius.round?.takeIf { radius.label == null } ?: return annotation
    val sideways = (axis cross facing(radius.centre)).takeIf { it.length > SQUARE_LEAST } ?: return annotation
    return radius.copy(to = radius.centre + sideways.normalized() * radius.centre.distanceTo(radius.to))
}

/** A driven size's [text] in [style], after a link mark where it is [linked]: it follows a parameter or a link. */
@Composable
private fun SizeText(text: String, style: Style, linked: Boolean, lock: Unlocking?, unlock: ((Unlocking) -> Unit)?, modifier: Modifier) {
    Row(modifier.padding(horizontal = SIZE_PADDING), verticalAlignment = Alignment.CenterVertically) {
        if (linked) {
            Icon(
                Icons.Outlined.Link,
                LINKED,
                Modifier.testTag(SIZE_LINK),
                size = SIZE_MARK,
                tint = style.text.color,
            )
            Spacer(Modifier.width(LINK_SPACE))
        }
        OutlinedText(text, style.text)
        if (lock != null) SizeLock(style.text.color, lock, unlock)
    }
}

private val LOCK_BOX = 20.dp

@Composable
private fun SizeLock(colour: Color, lock: Unlocking, unlock: ((Unlocking) -> Unit)?) {
    if (unlock == null) {
        LockMark(colour, open = false, modifier = Modifier)
    } else {
        val source = remember { MutableInteractionSource() }
        val over by source.collectIsHoveredAsState()
        Tooltip(UNLOCK_TITLE) {
            LockMark(
                colour,
                over,
                Modifier.testTag(SIZE_LOCK).pointerHoverIcon(PointerIcon.Hand).hoverable(source).pointerTarget()
                    .clickable { unlock(lock) },
            )
        }
    }
}

internal const val SIZE_LOCK = "size-lock"

@Composable
private fun LockMark(colour: Color, open: Boolean, modifier: Modifier) {
    val icon = if (open) Icons.Outlined.LockOpen else Icons.Outlined.Lock
    Box(modifier.size(LOCK_BOX).padding(start = LINK_SPACE), contentAlignment = Alignment.CenterStart) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, null, size = SIZE_MARK + OVERLAY_OUTLINE * 2, tint = Color.Black)
            Icon(icon, UNLOCK_TITLE, size = SIZE_MARK, tint = if (open) HANDLE_LIT else colour)
        }
    }
}

/**
 * [text] in [style] with a black outline [OVERLAY_OUTLINE] wide round each letter, under its shadow, so it reads on any face:
 * the letters stroked in black first, then drawn over that in their own colour.
 */
@Composable
internal fun OutlinedText(text: String, style: TextStyle, modifier: Modifier = Modifier) {
    val width = with(LocalDensity.current) { OVERLAY_OUTLINE.toPx() * 2 }
    Box(modifier) {
        // The outline is no text of its own: the words are read once.
        Text(
            text,
            Modifier.clearAndSetSemantics {},
            style = style.copy(color = Color.Black, drawStyle = Stroke(width, join = StrokeJoin.Round)),
        )
        Text(text, style = style.copy(shadow = Shadow.None))
    }
}

/**
 * What sizes that stand for items do besides opening: [pick] picks one's item, [menu] picks it and opens the menu there,
 * at a point of the view, and [remove] removes it, saying whether it did.
 */
class SizeItems(val pick: (DrivenSize) -> Unit, val menu: (DrivenSize, Offset) -> Unit, val remove: (DrivenSize) -> Boolean) {
    companion object {
        val NONE = SizeItems({}, { _, _ -> }, { false })
    }
}

/** The right button pressed on a size's text, which [open]s the menu on it. */
private fun menuOn(key: String, open: () -> Unit): Modifier = Modifier.pointerPresses(key) { step ->
    if (step.kind == StepKind.PRESS && step.buttons.isSecondaryPressed) {
        step.consume()
        open()
    }
}

/**
 * A size's text dragged by [move], from where it stands, [centre], as the drag starts, in an image [image] pixels seen
 * through [camera]: the whole drag one change, moved once a frame.
 */
@Composable
private fun dragged(key: String, move: SizeMove, camera: Camera, image: Pair<Int, Int>, centre: () -> Offset): Modifier {
    // Where the text stood as the drag started, kept across the compositions the drag makes.
    val from = remember(key) { arrayOf(Offset.Zero) }
    return Modifier.dragEachFrame(key, started = {
        from[0] = centre()
        move.start()
    }, dragged = { gone -> move.to(from[0] + gone, camera, image) }, ended = move.end)
}

/** What a size's text is to be placed at: where it reads best, [size] pixels, and whether it was put there by hand. */
private class LabelPlacing(val place: LabelPlace?, val size: IntSize, val fixed: Boolean)

internal fun badgesApart(centres: List<Offset?>, diameter: Int): List<Offset?> {
    val size = IntSize(diameter, diameter)
    val labels = centres.map { centre ->
        LabelPlacing(centre?.let { LabelPlace(it, 0f, gap = false) }, size, fixed = false)
    }
    return apart(labels, 0f, emptyList()).map { it?.centre }
}

/**
 * [placings] kept apart, so no size's text is drawn over another's or under what [covered] holds: those put by hand
 * where they were put, first, then each other where it reads best or, where that is taken, moved square to its line,
 * [step] pixels at a time beyond its own height, to the nearest place that is free, as far as it takes to come out from
 * under what covers it; where none is near, where it reads best.
 */
private fun apart(placings: List<LabelPlacing>, step: Float, covered: List<Rect>, ends: List<Rect> = emptyList()): List<LabelPlace?> {
    val order = placings.indices.sortedBy { !placings[it].fixed }
    val reserved = covered + ends
    return order.fold(emptyMap<Int, LabelPlace>() to reserved) { (placed, taken), index ->
        val placing = placings[index]
        val place = placing.place ?: return@fold placed to taken
        // Text lying in its plane stays there, unless it would stand over what covers the view there, as the move
        // handle: then it moves off it, upright, as other text does.
        val box = boxOf(place, placing.size)
        val chosen = if ((placing.fixed || place.printed != null) && reserved.none { it.overlaps(box) }) {
            place
        } else {
            val radians = place.angle * PI.toFloat() / HALF_TURN
            val unit = placing.size.height + step
            val square = Offset(-sin(radians), cos(radians)) * unit
            val tries = reserved.filter { it.overlaps(box) }.maxOfOrNull { ceil(max(it.width, it.height) / unit).toInt() + 1 }
                ?.coerceAtLeast(TRIES) ?: TRIES
            (listOf(0) + (1..tries).flatMap { listOf(it, -it) }).asSequence()
                .map {
                    if (it == 0 &&
                        place.printed == null
                    ) {
                        place
                    } else {
                        LabelPlace(place.centre + square * it.toFloat(), place.angle, gap = false)
                    }
                }
                .firstOrNull { tried ->
                    val candidate = boxOf(tried, placing.size)
                    taken.none { it.overlaps(candidate) }
                } ?: besidePanel(place, box, covered, taken, step) ?: outsideArrows(place, box, ends, step)
        }
        (placed + (index to chosen)) to (taken + boxOf(chosen, placing.size))
    }.first.let { placed -> placings.indices.map { placed[it] } }
}

// A panel can cover every position square to a size's line. Try the nearest clear edge of what covers the size.
private fun besidePanel(place: LabelPlace, box: Rect, covered: List<Rect>, taken: List<Rect>, step: Float): LabelPlace? =
    covered.asSequence().filter { it.overlaps(box) }.flatMap { panel ->
        sequenceOf(
            Offset(panel.left - box.right - step, 0f),
            Offset(panel.right - box.left + step, 0f),
            Offset(0f, panel.top - box.bottom - step),
            Offset(0f, panel.bottom - box.top + step),
        )
    }.filter { shift ->
        val shifted = box.translate(shift)
        taken.none { it.overlaps(shifted) }
    }.minByOrNull { it.getDistanceSquared() }?.let { LabelPlace(place.centre + it, place.angle, gap = false) }

private fun outsideArrows(place: LabelPlace, box: Rect, ends: List<Rect>, step: Float): LabelPlace {
    if (ends.none { it.overlaps(box) }) return place
    val top = ends.filter { it.left < box.right && box.left < it.right }.minOf { it.top }
    return LabelPlace(place.centre + Offset(0f, top - box.bottom - step), place.angle, gap = false)
}

internal fun arcEnds(annotation: Annotation, project: (Vec3) -> Offset?, density: Density): List<Rect> {
    if (annotation !is Annotation.Radius || !annotation.onArc) return emptyList()
    val tip = project(annotation.to) ?: return emptyList()
    val centre = project(annotation.centre) ?: return emptyList()
    return with(density) {
        val dot = (CENTRE_DOT + GAP_PAD).toPx()
        val head = (ARROW_LENGTH + ARROW_HALF_WIDTH + GAP_PAD).toPx()
        listOf(Rect(centre, dot), Rect(tip, head))
    }
}

/** The screen's upright box round text [size] pixels at [place], turned as it is drawn. */
private fun boxOf(place: LabelPlace, size: IntSize): Rect {
    val radians = place.angle * PI.toFloat() / HALF_TURN
    val (c, s) = abs(cos(radians)) to abs(sin(radians))
    val half = Offset(c * size.width + s * size.height, s * size.width + c * size.height) / 2f
    return Rect(place.centre - half, place.centre + half)
}

/** Where a size was dragged to, its text's place in model space; null where it reads best of itself. */
private fun labelOf(annotation: Annotation): Vec3? = when (annotation) {
    is Annotation.Span -> annotation.label
    is Annotation.Radius -> annotation.label
    is Annotation.Angle -> annotation.label
    is Annotation.Note -> null
}

/**
 * The one number field, open on the model at a size: focused at once; what is typed is taken live and the box stays
 * open and focused; Enter takes what checks and closes it, all it took one edit; Escape cancels the whole edit, the
 * document as it was when it [opened], nothing left to undo, and calls [escaped]; leaving keeps what was taken; Delete takes out the item the size stands for, where [remove] does.
 */
@Composable
private fun SizeEditor(
    size: DrivenSize,
    check: (String) -> FieldCheck,
    onSet: (String) -> Unit,
    close: () -> Unit,
    remove: () -> Boolean,
    typing: () -> Unit,
    escaped: () -> Unit,
    opened: () -> Unit,
    closed: (kept: Boolean) -> Unit,
) {
    val home = LocalHome.current
    val confirm = LocalConfirmTool.current
    // Whether anything typed was taken.
    val set = remember { booleanArrayOf(false) }
    // Escape cancels the whole edit: all taken live goes back as one, leaving nothing to undo.
    val cancelled = remember { booleanArrayOf(false) }
    DisposableEffect(Unit) {
        opened()
        onDispose { closed(!cancelled[0]) }
    }
    val kept = rememberKeptValue(size.expression, check) { written ->
        set[0] = true
        onSet(written)
    }
    val shown = kept.shown
    val keyboard = keyboardIn(entered = {}, left = close)
    CompositionLocalProvider(LocalMaths provides kept.maths) {
        // Select a new handle value once it is displayed, keeping the same field and keyboard.
        val offered = shown.number to shown.sum
        var displayed by remember { mutableStateOf(offered) }
        if (displayed != offered) SideEffect { displayed = offered }
        Box(Modifier.testTag(SIZE_EDITOR)) {
            OnModelField(
                shown.number,
                // The keyboard leaving a cancelled edit takes nothing of what was typed.
                { if (!cancelled[0]) kept.set(it) },
                size.label,
                Modifier.testTag("$NUMBER_FIELD:${size.label}")
                    .typingField { it.hasFocus }
                    .then(keyboard)
                    .leavesForHistory()
                    .onPreviewKeyEvent { event ->
                        // A character typed is a value given by text: whatever waited for a click on the model stops (report 490).
                        if (event.type == KeyEventType.KeyDown && event.utf16CodePoint > 0 && event.key != Key.Escape) typing()
                        if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                            cancelled[0] = true
                            kept.putBack()
                            escaped()
                            close()
                            home?.requestFocus()
                            return@onPreviewKeyEvent true
                        }
                        val removed = event.type == KeyEventType.KeyDown && event.key == Key.Delete && size.stands != null && remove()
                        if (removed) {
                            close()
                            home?.requestFocus()
                        }
                        removed
                    },
                unit = shown.unit,
                // A measured size is not a dimension yet: only Enter makes it one, never typing that pauses.
                onLive = if (size.measured) ({}) else kept::live,
                onApply = {
                    if (size.measured && !set[0]) onSet(size.expression)
                    close()
                    confirm?.invoke()
                    // Gone with the editor, the keyboard goes back to the window, so its keys keep working.
                    home?.requestFocus()
                },
                decimals = VALUE_PLACES,
                sum = shown.sum,
                onSum = { if (!cancelled[0]) kept.sum(it) },
                word = size.label,
                // As wide as its text, as the size being drawn is.
                width = Dp.Unspecified,
                focused = displayed == offered,
                error = shown.wrong,
            )
        }
    }
}

/**
 * [layout] drawn at [topLeft] as every text on the model is: stroked in black a pixel wide round each letter, with its
 * shadow, then in its own colour over that, so it reads on a light face, a dark one or one picked.
 */
internal fun DrawScope.drawOutlinedText(layout: TextLayoutResult, topLeft: Offset) {
    drawText(layout, Color.Black, topLeft, drawStyle = Stroke(OVERLAY_OUTLINE.toPx() * 2, join = StrokeJoin.Round))
    drawText(layout, topLeft = topLeft, shadow = Shadow.None)
}

/** A soft glow in [colour] round text, so it reads over the model without a chip behind it. */
fun halo(colour: Color): Shadow = Shadow(colour, Offset.Zero, HALO)

/** How many dimension labels were measured with Skia's text measurer: counted, never timed. */
internal var dimensionLayoutsMeasured = 0L
    private set

/** How sizes are drawn: the colour of their lines and arrows, and their text, in the same colour, measured by [measurer]. */
private class Style(val line: Color, val text: TextStyle, val measurer: TextMeasurer) {
    private val measured = HashMap<String, TextLayoutResult>()

    fun keep(labels: Set<String>) {
        if (measured.isNotEmpty()) measured.keys.retainAll(labels)
    }

    fun layout(label: String): TextLayoutResult = measured.getOrPut(label) {
        dimensionLayoutsMeasured++
        measurer.measure(labelText(label), text)
    }

    fun size(label: String): IntSize = layout(label).size
}

/**
 * The direction from a point towards the viewer of [camera]: towards its eye, or for a parallel view the way the view
 * looks from. In perspective a plane off the middle of the view is seen at another angle than the view's own.
 */
internal fun sightOf(camera: Camera): (Vec3) -> Vec3 =
    if (camera.orthographic) { _ -> camera.facing } else { point -> (camera.eye - point).normalized() }

/**
 * The handles a note may stand at, each its foot and the direction its arrow points on screen, how far from a handle
 * a size's text keeps, how far a handle [reach]es from its foot, and the direction from a point towards the viewer.
 */
internal class Clear(val points: List<Pair<Offset, Offset>>, val distance: Float, val reach: Float, val facing: (Vec3) -> Vec3) {
    /**
     * Where a note meant for [at] goes where a handle is shown: on the tail side of the nearest handle's arrow, opposite
     * where it points, [distance] clear of its foot past the note's own [reach] along the arrow. The note and the handle
     * each have their one place, and neither moves for the other.
     */
    fun away(at: Offset, reach: (Offset) -> Float): Offset = points.minByOrNull { (foot, _) -> (at - foot).getDistance() }
        ?.let { (foot, along) -> foot - along * (distance + reach(along)) } ?: at

    /**
     * Where a size's text meant for [centre] goes, [half] pixels either side of it along its line's unit direction
     * [unit] and [across] pixels either side of the line: slid along the line, at most [limit] either way, the least
     * that keeps it [distance] clear of every handle, foot to the end of its reach; where it fits nowhere, where it is.
     */
    fun along(centre: Offset, unit: Offset, limit: Float, half: Float, across: Float): Offset {
        val square = Offset(-unit.y, unit.x)
        fun dot(a: Offset, b: Offset) = a.x * b.x + a.y * b.y
        // Of each handle near enough the line through the centre, the slides that would put the text on it.
        val blocked = points.mapNotNull { (foot, along) ->
            val (a, b) = (foot - centre) to (foot - centre + along * reach)
            val near = within(dot(a, square), dot(b, square), across + distance) ?: return@mapNotNull null
            val (ta, tb) = dot(a, unit) to dot(b, unit)
            val ends = near.map { ta + (tb - ta) * it }
            ends.min() - half - distance to ends.max() + half + distance
        }
        val clear = { slide: Float -> abs(slide) <= limit && blocked.none { (low, high) -> slide > low && slide < high } }
        val slide = (listOf(0f) + blocked.flatMap { listOf(it.first, it.second) }).filter(clear).minByOrNull(::abs) ?: 0f
        return centre + unit * slide
    }

    /** Where between 0 and 1 the way from [from] to [to] is at most [band] from nothing, as its two ends; null if nowhere. */
    private fun within(from: Float, to: Float, band: Float): List<Float>? {
        if (from == to) return if (abs(from) <= band) listOf(0f, 1f) else null
        val (one, other) = (-band - from) / (to - from) to (band - from) / (to - from)
        val (low, high) = maxOf(0f, minOf(one, other)) to minOf(1f, maxOf(one, other))
        return if (low <= high) listOf(low, high) else null
    }
}

/** Where a size's text goes: its [centre], its [angle] in degrees, and whether it sits in a [gap] in its line. */
private class LabelPlace(val centre: Offset, val angle: Float, val gap: Boolean, val printed: Matrix? = null)

/** Where a size's line is drawn: on its geometry, or set off beside it, with the ends of its extension lines. */
internal class SpanLine(
    val from: Offset,
    val to: Offset,
    val start: Offset,
    val end: Offset,
    val side: Offset?,
    /** Its extension lines, from near the geometry to past the line's ends, where it is set off: from's, then to's. */
    val witness: List<Pair<Offset, Offset>>? = null,
)

/**
 * Where [span] is drawn, as [project] puts it on the screen and seen as [facing] says from where it is: on its
 * geometry, or set off beside it; null only where its ends are too near on the screen to tell apart. A size is set off in the
 * plane it lies in, turning square to its line as that plane is seen edge-on, to the side its set-off shows on; within
 * a sliver of edge-on, where that side no longer shows, it goes over, quickly but smoothly, to the side the plane faces
 * out of the part, so it lies neither on the part nor on its edge.
 */
internal fun spanLine(span: Annotation.Span, project: (Vec3) -> Offset?, density: Density, facing: (Vec3) -> Vec3): SpanLine? =
    with(density) {
        val from = project(span.from) ?: return null
        val to = project(span.to) ?: return null
        val along = to - from
        val length = along.getDistance()
        // Only a size whose ends cannot be told apart on the screen is left out: however far it is turned toward the
        // line of sight, one that still shows its length is drawn, its arrows pointing in from outside where it is short.
        if (length < MIN_SPAN.toPx()) return null
        val sight = facing((span.from + span.to) * HALF)
        val square = Offset(-along.y, along.x) / length
        // Dragged, the line runs through where its text was put, set off as far from the geometry as that is.
        span.label?.let(project)?.let { label ->
            val off = (label - from).let { it.x * square.x + it.y * square.y }
            return SpanLine(from, to, from + square * off, to + square * off, if (off == 0f) null else square * sign(off))
        }
        val away = span.away ?: return SpanLine(from, to, from, to, null)
        val reach = span.from.distanceTo(span.to)
        val side = setOff(span, away, sight, square) { direction ->
            project(span.from + direction.normalized() * reach)?.minus(from)?.takeIf { it.getDistance() > 0f }
        }
        witnessed(span, away, sight, project, side)
            ?: (side * GAP.toPx()).let { gap -> SpanLine(from, to, from + gap, to + gap, side) }
    }

/**
 * [span] set off by [away] in the plane of the face it measures (report 629's batch): each extension line starts a small
 * gap off the measured edge's end and runs parallel to the face, in the model, on past the size's line, which runs
 * between them parallel to what it measures. Drawn so as the face is seen face-on, going over smoothly to [side], square
 * to the line on the screen, as the face turns edge-on; null where the face's direction cannot be drawn.
 */
private fun Density.witnessed(span: Annotation.Span, away: Vec3, sight: Vec3, project: (Vec3) -> Offset?, side: Offset): SpanLine? {
    val reach = span.from.distanceTo(span.to)
    val ends = listOf(span.from, span.to, span.from + away.normalized() * reach).map(project)
    val (from, to, ahead) = ends.filterNotNull().takeIf { it.size == ends.size } ?: return null
    val seen = ahead - from
    val perUnit = seen.getDistance() / reach.toFloat()
    // The way the size is set off, in the model: the face's direction that shows on the side it is set off to.
    val way = away.normalized() * (if (seen.x * side.x + seen.y * side.y < 0f) -1.0 else 1.0)
    val weight = planeWeight((span.to - span.from) cross away, sight)

    // [at] [pixels] off along the face as the face shows it, blended with [onScreen] off along the side as the face turns edge-on.
    fun off(at: Vec3, onScreen: Offset, pixels: Float): Offset? = project(at + way * (pixels / perUnit).toDouble())?.let { model ->
        onScreen + side * pixels +
            (model - onScreen - side * pixels) * weight
    }
    // At each end: where the line runs, where the extension line starts, and where it ends past the line.
    val reaches = listOf(GAP.toPx(), EXTENSION_START.toPx(), (GAP + EXTENSION_OVERSHOOT).toPx())
    val points = listOf(span.from to from, span.to to to).flatMap { (at, onScreen) -> reaches.map { off(at, onScreen, it) } }
    val (a, b) = points.filterNotNull().takeIf { it.size == points.size && perUnit > 0f }?.chunked(reaches.size) ?: return null
    return SpanLine(from, to, a[0], b[0], side, listOf(a[1] to a[2], b[1] to b[2]))
}

/**
 * Which way on the screen [span] is set off from its line, square to which is [square], seen from [sight]: [away]
 * as [seen] shows a model direction, blended with square to the line as its plane turns edge-on, on the side [away]
 * shows on and, within a sliver of edge-on, the side its [Annotation.Span.normal] does. Of unit length, but for where
 * it goes over from one side to the other, which it does through the line.
 */
private fun setOff(span: Annotation.Span, away: Vec3, sight: Vec3, square: Offset, seen: (Vec3) -> Offset?): Offset {
    fun sideOf(seen: Offset?) = seen?.let { if (it.x * square.x + it.y * square.y < 0) -1f else 1f }
    // The set-off direction in its plane, as seen, and how face-on that plane is seen where the size is.
    val inPlane = seen(away)
    val outward = span.normal?.let(seen)
    val plane = (span.to - span.from) cross away
    val inPlaneWeight = planeWeight(plane, sight)
    val inSide = sideOf(inPlane) ?: sideOf(outward) ?: 1f
    val turn = edgeOnTurn(plane, sight)
    val sideways = inSide * (1 - turn) + (sideOf(outward) ?: inSide) * turn
    val blended = square * sideways * (1 - inPlaneWeight) + (inPlane?.let { it / it.getDistance() } ?: Offset.Zero) * inPlaneWeight
    return blended / maxOf(blended.getDistance(), MIN_SIDE) * minOf(1f, maxOf(abs(sideways), inPlaneWeight) / CROSSING)
}

/** The line a size's text goes along: a span's, or a radius's from its centre; null for a note. */
private fun lineOf(
    annotation: Annotation,
    project: (Vec3) -> Offset?,
    density: Density,
    facing: (Vec3) -> Vec3,
): Triple<Offset, Offset, Offset?>? = when (annotation) {
    is Annotation.Span -> spanLine(annotation, project, density, facing)?.let { Triple(it.start, it.end, it.side) }
    is Annotation.Radius -> project(annotation.centre)?.let { centre -> project(annotation.to)?.let { Triple(centre, it, null) } }
    is Annotation.Note, is Annotation.Angle -> null
}

/**
 * Where a size's text goes, [size] pixels: along its line, upright, in a gap in the middle where the line is long
 * enough to hold it with room for both arrows, else beside the line, on its outer side; slid along the line off any
 * handle in the way, as far as the line lets it. A note goes where it is, or beside its point, kept [clear] of handles.
 */
private fun placeLabel(annotation: Annotation, project: (Vec3) -> Offset?, density: Density, size: IntSize, clear: Clear): LabelPlace? {
    if (annotation is Annotation.Angle) return anglePlace(annotation, project, density, size)
    if (annotation is Annotation.Note) return notePlace(annotation, project, density, size, clear)
    val (start, end, side) = lineOf(annotation, project, density, clear.facing) ?: return null
    val along = end - start
    val length = along.getDistance()
    if (length == 0f) return collapsedArcLabel(annotation, end, size, density)
    val unit = along / length
    val angle = upright((atan2(along.y, along.x) * DEGREES_PER_RADIAN / PI).toFloat())
    val middle = (start + end) / 2f
    val (pad, arrow) = with(density) { GAP_PAD.toPx() to ARROW_LENGTH.toPx() }
    val half = size.width / 2f + pad
    val room = 2 * (half + arrow)
    if (length >= room) return LabelPlace(clear.along(middle, unit, (length - room) / 2, half, size.height / 2f), angle, gap = true)
    // Beside a short line: on the side it is set off to, or above it on the screen; where its arrows point in from
    // outside, on past one of them, without sliding.
    val (at, slide) = if (arrowsInside(length, density)) {
        val square = side?.takeIf { it.getDistance() > MIN_SIDE }?.let { it / it.getDistance() }
            ?: Offset(unit.y, -unit.x).let { if (it.y > 0) -it else it }
        middle + square * (size.height / 2f + with(density) { BESIDE.toPx() }) to length / 2
    } else {
        pastEnd(annotation, start, end, with(density) { (ARROW_LENGTH + OUTSIDE_TAIL).toPx() } + pad + half) to 0f
    }
    return LabelPlace(clear.along(at, unit, slide, half, size.height / 2f), angle, gap = false)
}

private fun collapsedArcLabel(annotation: Annotation, tip: Offset, size: IntSize, density: Density): LabelPlace? {
    if (annotation !is Annotation.Radius || !annotation.onArc) return null
    val reach = with(density) { (ARROW_LENGTH + OUTSIDE_TAIL + GAP_PAD).toPx() } + size.width / 2f
    return LabelPlace(tip + Offset(reach, 0f), 0f, gap = false)
}

/** Where text goes past a short line's arrows, [reach] pixels on: past a radius's arc, or past a length's right-hand end. */
private fun pastEnd(annotation: Annotation, start: Offset, end: Offset, reach: Float): Offset {
    val unit = (end - start) / (end - start).getDistance()
    return if (annotation is Annotation.Radius || unit.x >= 0f) end + unit * reach else start - unit * reach
}

/** Where a note's text goes, [size] pixels: where its point is, or beside it, kept [clear] of handles. */
private fun notePlace(note: Annotation.Note, project: (Vec3) -> Offset?, density: Density, size: IntSize, clear: Clear): LabelPlace? =
    project(note.at)?.let { point ->
        // Beside its point: its lower left corner just above and right of it.
        val gap = with(density) { BESIDE_POINT.toPx() }
        val at = if (note.beside) point + Offset(size.width / 2f + gap, -size.height / 2f - gap) else point
        val shape = printedOn(note, project, clear.facing, Offset.Zero)
        val centre = if (note.fixed) at else clear.away(at) { along -> reachOf(shape, size, along) }
        LabelPlace(centre, 0f, gap = false, printed = printedOn(note, project, clear.facing, centre))
    }

/** Where a size's text goes, [size] pixels: where it was dragged to, else where it reads best. */
private fun placeOf(annotation: Annotation, project: (Vec3) -> Offset?, density: Density, size: IntSize, clear: Clear): LabelPlace? =
    labelOf(annotation)?.let(project)?.let { at ->
        lineOf(annotation, project, density, clear.facing)?.let { (start, end, _) ->
            draggedPlace(at, start, end, size.width / 2f + with(density) { GAP_PAD.toPx() })
        }
    } ?: placeLabel(annotation, project, density, size, clear)

/**
 * Where text dragged to [at] stands: there, upright along its line from [start] to [end]; in a gap in the line where
 * it lies on it, [half] its width inside both ends.
 */
private fun draggedPlace(at: Offset, start: Offset, end: Offset, half: Float): LabelPlace {
    val way = end - start
    val length = way.getDistance()
    val unit = if (length == 0f) Offset(1f, 0f) else way / length
    val angle = upright((atan2(way.y, way.x) * DEGREES_PER_RADIAN / PI).toFloat())
    val along = (at - start).let { it.x * unit.x + it.y * unit.y }
    val across = (at - start).let { it.x * unit.y - it.y * unit.x }
    return LabelPlace(at, angle, gap = abs(across) < ON_LINE && along - half > 0f && along + half < length)
}

/** Where an angle's text goes, [size] pixels: just outside its arc's middle, away from its vertex, upright. */
private fun anglePlace(angle: Annotation.Angle, project: (Vec3) -> Offset?, density: Density, size: IntSize): LabelPlace? =
    angle.label?.let(project)?.let { LabelPlace(it, 0f, gap = false) } ?: arcPlace(angle, project, density, size)

/** Where an angle's text goes of itself, [size] pixels: just outside its arc's middle, away from its vertex, upright. */
private fun arcPlace(angle: Annotation.Angle, project: (Vec3) -> Offset?, density: Density, size: IntSize): LabelPlace? {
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
private fun planeWeight(normal: Vec3, facing: Vec3): Float = 1 - turning(normal, facing, EDGE_ON, FACE_ON)

/**
 * How far a size in a plane with [normal], seen from [facing], has gone over from the side its set-off shows on to the
 * side the plane faces out of the part: not at all until the plane is seen within a sliver of edge-on, wholly edge-on.
 */
private fun edgeOnTurn(normal: Vec3, facing: Vec3): Float = turning(normal, facing, FLIP_EDGE_ON, FLIP_START)

/** One while a plane with [normal] is seen from [facing] at most [edgeOn] face-on, none from [faceOn], smoothly between. */
private fun turning(normal: Vec3, facing: Vec3, edgeOn: Float, faceOn: Float): Float {
    if (normal.length == 0.0 || facing.length == 0.0) return 1f
    val seen = abs(normal.normalized() dot facing.normalized()).toFloat()
    val t = ((seen - edgeOn) / (faceOn - edgeOn)).coerceIn(0f, 1f)
    // Smooth at both ends: t squared times three less twice t.
    return 1 - t * t * (1 + 2 * (1 - t))
}

/**
 * How a note is drawn centred at [centre]: printed on its face, along the face's [Annotation.Note.along], as the face
 * is seen there, reading left to right and never mirrored; turning to upright and square to the view only as the face
 * turns edge-on. Upright where the note has no face.
 */
private fun printedOn(note: Annotation.Note, project: (Vec3) -> Offset?, facing: (Vec3) -> Vec3, centre: Offset): Matrix {
    val normal = note.normal ?: return placed(Offset(1f, 0f), Offset(0f, 1f), centre)
    val (across, down) = faceAxes(note, normal, project) ?: return placed(Offset(1f, 0f), Offset(0f, 1f), centre)
    // Its turn, width, slant and height, each blended from upright by how much it lies in the plane.
    val weight = planeWeight(normal, facing(note.at))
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

/** Where a size's text is placed, and whether it is drawn with its lines or laid out on its own, to be edited. */
private class Shown(val place: LabelPlace?, val labelled: Boolean)

private fun DrawScope.drawAnnotation(
    annotation: Annotation,
    project: (Vec3) -> Offset?,
    style: Style,
    shown: Shown,
    clear: Clear,
    size: IntSize = style.size(annotation.text),
) {
    val place = shown.place
    // The gap left in the line for the text, where the text is: its half width with a little room either side, or none.
    val gap = place?.takeIf { it.gap }?.let { Gap(it.centre, size.width / 2f + GAP_PAD.toPx()) }
    when (annotation) {
        is Annotation.Span -> spanLine(annotation, project, this, clear.facing)?.let { line ->
            span(line, gap, style)
            // Text dragged past either end is reached by the line drawn on to it.
            place?.takeIf { !it.gap && annotation.label != null }?.let { beyond(line, it.centre, size, style) }
        }
        is Annotation.Radius -> {
            val dragged = place?.takeIf { annotation.label != null }
            val beyond = dragged?.takeIf { !it.gap }?.let { Gap(it.centre, size.width / 2f + GAP_PAD.toPx()) }
            radius(annotation, project, gap, style, beyond)
        }
        is Annotation.Note -> Unit
        is Annotation.Angle -> angle(annotation, project, style)
    }
    if (shown.labelled && place != null) drawLabel(annotation.text, place, style)
}

/** A size's [text] where [place] puts it. */
private fun DrawScope.drawLabel(text: String, place: LabelPlace, style: Style, outline: Float = 0f) {
    val layout = style.layout(text)
    val printed = place.printed
    // The outline's pass strokes the letters in black, as wide each side as the outline; the shadow is drawn with it.
    val drawn = { at: Offset ->
        if (outline > 0f) {
            drawText(layout, Color.Black, at, drawStyle = Stroke(outline * 2, join = StrokeJoin.Round))
        } else {
            drawText(layout, topLeft = at, shadow = Shadow.None)
        }
    }
    if (printed != null) {
        withTransform({ transform(printed) }) { drawn(Offset(-layout.size.width / 2f, -layout.size.height / 2f)) }
    } else {
        rotate(place.angle, pivot = place.centre) {
            drawn(place.centre - Offset(layout.size.width / 2f, layout.size.height / 2f))
        }
    }
}

/** Adds the box text [size] pixels takes where [place] puts it, [pad] round it, turned or printed as the text is. */
private fun Path.textBox(place: LabelPlace, size: IntSize, pad: Float) {
    val (halfWidth, halfHeight) = size.width / 2f + pad to size.height / 2f + pad
    val corners =
        listOf(
            Offset(-halfWidth, -halfHeight),
            Offset(halfWidth, -halfHeight),
            Offset(halfWidth, halfHeight),
            Offset(-halfWidth, halfHeight),
        )
    val printed = place.printed
    val turn = place.angle * PI.toFloat() / HALF_TURN
    val drawn = corners.map { corner ->
        printed?.map(corner)
            ?: (place.centre + Offset(corner.x * cos(turn) - corner.y * sin(turn), corner.x * sin(turn) + corner.y * cos(turn)))
    }
    moveTo(drawn[0].x, drawn[0].y)
    drawn.drop(1).forEach { lineTo(it.x, it.y) }
    close()
}

/** A gap left in a size's line for its text: centred where the text is, [half] wide either side. */
private class Gap(val at: Offset, val half: Float)

/** A length: on its geometry with arrows at both ends, or set off beside it with extension lines back to it; open at [gap] for its text. */
private fun DrawScope.span(line: SpanLine, gap: Gap?, style: Style) {
    line.witness?.forEach { (near, past) -> drawLine(style.line, near, past, THIN.toPx()) } ?: line.side?.let { side ->
        val overshoot = side * EXTENSION_OVERSHOOT.toPx()
        val start = side * EXTENSION_START.toPx()
        drawLine(style.line, line.from + start, line.start + overshoot, THIN.toPx())
        drawLine(style.line, line.to + start, line.end + overshoot, THIN.toPx())
    }
    if (arrowsInside((line.end - line.start).getDistance(), this)) {
        gapped(line.start, line.end, gap, style)
        arrow(line.end, line.end - line.start, style)
        arrow(line.start, line.start - line.end, style)
    } else {
        // Too short to hold its arrows: they point in from outside, on its line drawn on past both ends.
        val out = (line.end - line.start) / (line.end - line.start).getDistance()
        val tail = out * (ARROW_LENGTH + OUTSIDE_TAIL).toPx()
        drawLine(style.line, line.start - tail, line.end + tail, LINE.toPx())
        arrow(line.end, -out, style)
        arrow(line.start, out, style)
    }
}

/** Whether a size's line [length] pixels long holds its two arrows between its ends; else they point in from outside. */
private fun arrowsInside(length: Float, density: Density): Boolean = with(density) { length >= (ARROW_LENGTH * 2 + ARROWS_APART).toPx() }

/** An arrow from outside a short line from [other] to [tip], its tip at [tip], the line drawn on past it for its tail. */
private fun DrawScope.pointingIn(tip: Offset, other: Offset, style: Style) {
    val out = (tip - other) / (tip - other).getDistance()
    drawLine(style.line, other, tip + out * (ARROW_LENGTH + OUTSIDE_TAIL).toPx(), LINE.toPx())
    arrow(tip, -out, style)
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
    arrow(points.first(), points.first() - points[1], style)
    arrow(points.last(), points.last() - points[points.size - 2], style)
}

/**
 * A radius: from a dot at the centre to an arrow on the arc, open at [gap] for its text; with its text dragged off the
 * line, past the arc, [beyond], drawn on to the text there.
 */
private fun DrawScope.radius(radius: Annotation.Radius, project: (Vec3) -> Offset?, gap: Gap?, style: Style, beyond: Gap?) {
    val centre = project(radius.centre) ?: return
    val to = project(radius.to) ?: return
    if (radius.onArc) {
        arcRadius(centre, to, gap, style, beyond)
        return
    }
    if ((to - centre).getDistance() < MIN_SPAN.toPx()) return
    drawCircle(style.line, CENTRE_DOT.toPx(), centre)
    if (beyond == null && !arrowsInside((to - centre).getDistance(), this)) {
        pointingIn(to, centre, style)
        return
    }
    val half = beyond?.half ?: 0f
    val out = beyond?.let { it.at - centre }?.takeIf { it.getDistance() > (to - centre).getDistance() + half }
    if (out == null) {
        gapped(centre, to, gap, style)
    } else {
        drawLine(style.line, centre, centre + out * (1 - half / out.getDistance()), LINE.toPx())
    }
    arrow(to, to - centre, style)
}

private fun DrawScope.arcRadius(centre: Offset, tip: Offset, gap: Gap?, style: Style, beyond: Gap?) {
    drawCircle(style.line, CENTRE_DOT.toPx(), centre)
    val length = (tip - centre).getDistance()
    when {
        length == 0f -> {
            drawLine(style.line, tip, tip + Offset((ARROW_LENGTH + OUTSIDE_TAIL).toPx(), 0f), LINE.toPx())
            arrow(tip, Offset(-1f, 0f), style)
        }
        !arrowsInside(length, this) -> pointingIn(tip, centre, style)
        else -> {
            gapped(centre, tip, gap, style)
            arrow(tip, tip - centre, style)
        }
    }
    beyond?.let { leader(tip, it.at, it.half, style) }
}

/** A line on from [line]'s nearer end to text [size] pixels at [at] dragged past it, stopping short of the text. */
private fun DrawScope.beyond(line: SpanLine, at: Offset, size: IntSize, style: Style) {
    val end = listOf(line.start, line.end).minBy { (it - at).getDistance() }
    leader(end, at, size.width / 2f + GAP_PAD.toPx(), style)
}

private fun DrawScope.leader(end: Offset, at: Offset, short: Float, style: Style) {
    val way = at - end
    val length = way.getDistance()
    if (length > short) drawLine(style.line, end, end + way * ((length - short) / length), LINE.toPx())
}

/** A line from [from] to [to], open where there is a [gap]. */
private fun DrawScope.gapped(from: Offset, to: Offset, gap: Gap?, style: Style) {
    if (gap == null) {
        drawLine(style.line, from, to, LINE.toPx())
        return
    }
    val unit = (to - from) / (to - from).getDistance()
    // The gap's place along the line: the text's, which may have slid off the middle.
    val at = from + unit * ((gap.at.x - from.x) * unit.x + (gap.at.y - from.y) * unit.y)
    drawLine(style.line, from, at - unit * gap.half, LINE.toPx())
    drawLine(style.line, at + unit * gap.half, to, LINE.toPx())
}

/** An arrowhead with its tip at [tip], pointing along [direction]. */
private fun DrawScope.arrow(tip: Offset, direction: Offset, style: Style) {
    val unit = direction / direction.getDistance()
    val base = tip - unit * ARROW_LENGTH.toPx()
    val square = Offset(-unit.y, unit.x) * ARROW_HALF_WIDTH.toPx()
    val head = Path().apply {
        moveTo(tip.x, tip.y)
        lineTo(base.x + square.x, base.y + square.y)
        lineTo(base.x - square.x, base.y - square.y)
        close()
    }
    drawPath(head, style.line)
}

private const val HALO = 4f

/** How wide the black outline round a size's lines, arrows and text is, each side. */
internal val OVERLAY_OUTLINE = 1.dp
private const val HALF = 0.5
private const val DEGREES_PER_RADIAN = 180.0
private const val QUARTER = 90f
private const val HALF_TURN = 180f

// A size whose line on the screen is so short its ends cannot be told apart is not drawn. A line too short to hold its
// two arrows this far apart has them point in from outside, each on a tail this long past it.
private val MIN_SPAN = 4.dp

// A circle seen this nearly along its axis (the sine between them) has no side square to the view to tell from another.
private const val SQUARE_LEAST = 1e-9

private val GAP = 28.dp

// Text kept off other text by this much more than its own height, at most this many steps either side; dragged text
// within this many pixels of its line is on it.
private val APART = 2.dp
private const val TRIES = 4
private const val ON_LINE = 1f
private val GAP_PAD = 4.dp

// The link mark before a linked value, and the room after it.
private val SIZE_MARK = 12.dp
private val SIZE_PADDING = 2.dp
private val LINK_SPACE = 2.dp

/** The tag of a linked value's mark on the model. */
const val SIZE_LINK = "size-link"
private val BESIDE = 4.dp

// How far a note beside its point keeps from it, clear of a picked vertex's dot.
private val BESIDE_POINT = 7.dp

// Seen at least this face-on (the cosine between its normal and the view) a plane holds its sizes and notes wholly;
// below the first, they stand square to the view: in the plane until it is seen within 11.5 degrees of edge-on, square
// to the view from 4.6 (from 20.5 before: they turned over too much of an orbit).
private const val EDGE_ON = 0.08f
private const val FACE_ON = 0.2f

// Seen within the second of edge-on (the same cosine), where a size is already square to its line, its plane hardly
// shows which side its set-off is on: by the first, it is set off to the side the plane faces out of the part. Going
// over, a set-off is full length beyond this share of the way from the line, and its direction is taken as none below
// the last.
private const val FLIP_EDGE_ON = 0.03f
private const val FLIP_START = EDGE_ON
private const val CROSSING = 0.25f
private const val MIN_SIDE = 1e-6f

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
private val ARROWS_APART = 4.dp
private val OUTSIDE_TAIL = 6.dp
private val ARROW_HALF_WIDTH = 3.dp
private val CENTRE_DOT = 2.5.dp
