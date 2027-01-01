package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SquareFoot
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dittocad.code.parseMaths
import dittocad.code.readNames
import dittocad.kernel.math.Vec2
import dittocad.model.document.FeatureId
import dittocad.model.evaluation.lengthWritten

/**
 * Scale by dimension, open on [image]: one line drawn on its plane, from [start] to [end], and the length it really has, which
 * sizes the image about its middle. The line is the tool's alone and gone with it, no element and no sketch. Its places
 * are spots of the image, measured from its middle in image widths, so it stays on them as the image grows.
 */
class ImageScaleTool(val image: FeatureId, internal val followed: List<String>) {
    var start: Vec2? by mutableStateOf(null)
    var end: Vec2? by mutableStateOf(null)

    /** Where the pointer is on the image's plane, as a spot. */
    var pointer: Vec2? by mutableStateOf(null)

    /** The length being typed before the line's end is placed; null while none is. */
    internal var typing: DrawingInput? by mutableStateOf(null)

    /** The line's real length as given, null until one is. */
    var length: String? by mutableStateOf(null)

    // The length as its field was opened, which Escape in it goes back to.
    private var asOpened: String? = null

    /** Whether the line's first end is the one dragged; null while neither is. */
    private var draggingStart: Boolean? = null

    /** The line drawn or being drawn, from its start; null before a click starts it. */
    internal val line: Pair<Vec2, Vec2>? get() = start?.let { from -> (end ?: pointer)?.let { from to it } }

    /** Whether its line is still to be drawn, or being drawn. */
    internal val drawing: Boolean get() = end == null

    internal fun opened() {
        asOpened = length
    }

    internal fun putBack() {
        length = asOpened
    }

    /** Takes hold of the end within [reach] of the pointer, [away] telling how far one is; whether there is one. */
    internal fun grab(reach: Float, away: (Vec2) -> Float?): Boolean {
        val (from, to) = (start ?: return false) to (end ?: return false)
        val near = listOf(true to from, false to to).mapNotNull { (first, at) -> away(at)?.let { first to it } }
            .filter { it.second <= reach }.minByOrNull { it.second }
        draggingStart = near?.first
        return near != null
    }

    internal fun dragTo(spot: Vec2) = when (draggingStart) {
        true -> if (spot != end) start = spot else Unit
        false -> if (spot != start) end = spot else Unit
        null -> Unit
    }
}

object ImageCommands {
    const val SCALE_BY_DIMENSION = "image.scale-by-dimension"

    internal val ALL: List<Command> get() = listOf(
        Command(
            SCALE_BY_DIMENSION,
            Language.spoken.scaleByDimension(),
            Commands.EDIT,
            Icons.Outlined.SquareFoot,
            forSelection = true,
            available = { it.front?.canScaleByDimension() == true },
            inputs = listOf(ToolInput.Picks(setOf(PickKind.FEATURE), Language.spoken.pickAnImageToScale())),
        ) {
            it.front?.openScaleByDimension()
        },
    )
}

/** Whether Scale by dimension can open on what is picked: an image alone, no other tool open. */
internal fun Session.canScaleByDimension(): Boolean = !inTool && view.sketch.feature == null && imagePicked() != null

/** Opens Scale by dimension on the image picked, waiting for a line drawn on it. */
fun Session.openScaleByDimension() {
    if (!canScaleByDimension()) return
    val image = checkNotNull(imagePicked())
    val parameters = part.parameters.map { it.name }.toSet()
    val read = parseMaths(checkNotNull(imageOf(image)).size).valueOrNull()?.readNames().orEmpty()
    toolEdit.open()
    view.images.scaling = ImageScaleTool(image, read.filter { it in parameters })
}

/**
 * A click on the image's plane at [spot], [away] telling how far a spot is from it on the screen: it starts the line, and
 * the next ends it, at the length typed where one is. One within [reach] of the start is not taken, nor any once the
 * line is drawn.
 */
internal fun Session.scaleClicked(spot: Vec2, reach: Float, away: (Vec2) -> Float?) {
    val tool = view.images.scaling ?: return
    val start = tool.start
    when {
        start == null -> tool.start = spot
        tool.end == null && (away(start) ?: 0f) > reach -> endScaleLine(spot)
    }
    tool.pointer = spot
}

/** Ends the line at [spot], and gives it the length typed; its length then opens to type, but for one that [applies] at once. */
internal fun Session.endScaleLine(spot: Vec2, applies: Boolean = false) {
    val tool = view.images.scaling ?: return
    val typed = tool.typing
    if (typed?.invalid == true || spot == tool.start) return
    tool.end = spot
    tool.typing = null
    typed?.first?.let { scaleLineTo(it.written) }
    if (applies) applyTool() else view.editingSize = SCALE_LINE
}

/** An end of the line dropped after a drag: with its real length given, the image takes the size the line now gives it. */
internal fun Session.scaleEndDropped() {
    view.images.scaling?.length?.let(::scaleLineTo)
}

/** Gives the line the real length [written], the image growing about its middle so that the line comes to it. */
internal fun Session.scaleLineTo(written: String) {
    val tool = view.images.scaling ?: return
    val (from, to) = (tool.start ?: return) to (tool.end ?: return)
    val real = lengthOf(written, evaluation.parameters.inScope)?.takeIf { it > 0.0 } ?: return
    val image = imageOf(tool.image) ?: return
    val wide = real / from.distanceTo(to)
    val size = lengthWritten(if (image.width.isBlank()) wide * image.picture.high / image.picture.wide else wide)
    update(tool.image) { it.copy(definition = image.sized(size)) }
    // A locked image keeps its size, and the line the length it had.
    if (imageOf(tool.image)?.size == size) tool.length = written
}

/** Makes the size the line gave the image one edit and closes the tool; with no line drawn, it says what it waits for. */
internal fun Session.applyScaleByDimension() {
    val tool = view.images.scaling ?: return
    if (tool.end == null) return view.announce(Language.spoken.drawALineOnTheImage())
    toolEdit.apply(said = Language.spoken.scaleByDimension())
    closeScaleByDimension()
    if (tool.length == null || tool.followed.isEmpty()) return
    val sized = if (imageOf(tool.image)?.width?.isBlank() == true) SizeField.HEIGHT else SizeField.WIDTH
    view.announce(Language.spoken.noLongerFollows(sized.label, tool.followed.joinToString(", ")))
}

/** Takes back all Scale by dimension did and closes it. */
internal fun Session.cancelScaleByDimension() {
    view.images.scaling ?: return
    closeScaleByDimension()
    toolEdit.cancel()
}

private fun Session.closeScaleByDimension() {
    view.images.scaling = null
    if (view.editingSize == SCALE_LINE) view.editingSize = null
}
