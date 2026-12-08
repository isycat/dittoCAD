package dittocad.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The marks drawn on a bug report's screenshot and the part of it kept, in the screenshot's own pixels: what the
 * report dialog's markup edits (ported from moonshine's bug report, which drew it first). Marks stay editable (picked,
 * moved, resized, recoloured, deleted) until the report is filed, when they are drawn into its picture
 * ([MarkupPainter.flatten]). Every change, the crop included, is one named step of its own undo history, apart from
 * the document's; the pick ([selected]) is not a change.
 */
class Markup(val width: Int, val height: Int) {
    /** The marks, bottom first, and the part of the picture kept (all of it where null). */
    var state: MarkupState by mutableStateOf(MarkupState(emptyList(), null))
        private set

    val marks: List<Mark> get() = state.marks
    val crop: Crop? get() = state.crop

    /** The mark picked, by id, or null. */
    var selected: Int? by mutableStateOf(null)

    /** The text mark being typed into, by id, or null. */
    var editing: Int? by mutableStateOf(null)

    private var undone by mutableStateOf(emptyList<Step>())
    private var redone by mutableStateOf(emptyList<Step>())

    /** One change: its name, and the state before and after it. */
    private class Step(val name: String, val before: MarkupState, val after: MarkupState)

    val canUndo: Boolean get() = undone.isNotEmpty() || gestureFrom != null || editing != null
    val canRedo: Boolean get() = redone.isNotEmpty() && gestureFrom == null

    /** What Undo and Redo would take back or do again, for their tooltips. */
    val undoName: String? get() = undone.lastOrNull()?.name
    val redoName: String? get() = redone.lastOrNull()?.name

    private var nextId = 1

    /** A new mark's id, never one given before. */
    fun id(): Int = nextId++

    val selectedMark: Mark? get() = selected?.let(::markOf)

    /** The state as a gesture started, which [commit] records the change from. */
    private var gestureFrom: MarkupState? = null

    /** Whether the gesture begun was taken back (Escape or Undo mid-drag): the rest of its drag changes nothing. */
    private var abandoned = false

    /** Whether a drag or a text being typed is under way, which Escape and Undo take back first. */
    val gestureOpen: Boolean get() = gestureFrom != null

    /** Starts a gesture (a drag): changes through [live] show as they are made and undo as one, once [commit]ted. */
    fun begin() {
        gestureFrom = state
        abandoned = false
    }

    /** Shows [next] while a gesture is under way, recording nothing yet. */
    fun live(next: MarkupState) {
        if (abandoned) return
        if (gestureFrom == null) gestureFrom = state
        state = next
    }

    /** Ends the gesture begun: where it changed anything, one undo step named [name]. */
    fun commit(name: String) {
        val from = gestureFrom ?: return
        gestureFrom = null
        if (from != state) record(Step(name, from, state))
    }

    /** Takes back the gesture begun, as Escape mid-drag does, leaving nothing to undo; the rest of its drag changes nothing. */
    fun abandon() {
        gestureFrom?.let {
            state = it
            abandoned = true
        }
        gestureFrom = null
    }

    /** Changes the state to [next] at once, as one undo step named [name]; nothing where it is no change. */
    fun change(name: String, next: MarkupState) {
        if (next == state) return
        val step = Step(name, state, next)
        state = next
        record(step)
    }

    private fun record(step: Step) {
        undone = undone + step
        redone = emptyList()
    }

    fun undo() {
        // Undo while typing a text takes the typing back; while dragging, the drag.
        if (editing != null) {
            editing = null
            if (editingNew) selected = null
        }
        if (gestureFrom != null) return abandon()
        val step = undone.lastOrNull() ?: return
        undone = undone.dropLast(1)
        redone = redone + step
        state = step.before
        forgetGone()
    }

    fun redo() {
        if (gestureFrom != null) return
        val step = redone.lastOrNull() ?: return
        redone = redone.dropLast(1)
        undone = undone + step
        state = step.after
        forgetGone()
    }

    /** Lets go of a pick or a text being typed whose mark an undo took away. */
    private fun forgetGone() {
        if (selected?.let(::markOf) == null) selected = null
        if (editing?.let(::markOf) == null) editing = null
    }

    /** Whether the text being typed was made by this typing, so that left empty it leaves nothing behind. */
    private var editingNew = false

    /** Starts typing into [mark], a text mark: [new], or one already on the picture. One undo step until [finishText]. */
    fun startText(mark: TextMark, new: Boolean) {
        finishText()
        begin()
        if (new) live(state.copy(marks = marks + mark))
        selected = mark.id
        editing = mark.id
        editingNew = new
    }

    /** Ends typing into the text mark being typed: kept as one undo step, or gone where it was left empty. */
    fun finishText() {
        val id = editing ?: return
        editing = null
        val mark = markOf(id) as? TextMark
        when {
            mark == null -> abandon()
            mark.text.isBlank() && editingNew -> {
                abandon()
                selected = null
            }
            mark.text.isBlank() -> {
                live(state.copy(marks = marks.filter { it.id != id }))
                commit(Language.spoken.deleteText())
                selected = null
            }
            else -> commit(if (editingNew) Language.spoken.addText() else Language.spoken.editText())
        }
    }

    companion object {
        val CROP_STEP: String get() = Language.spoken.crop()
        val KEEP_ALL: String get() = Language.spoken.keepTheWholeWindow()
    }
}

/** The marks, bottom first, and the part of the picture kept, all of it where [crop] is null. */
data class MarkupState(val marks: List<Mark>, val crop: Crop?) {
    /** The marks by id, made once for the state as first asked. */
    val byId: Map<Int, Mark> by lazy { marks.associateBy { it.id } }
}

/** What a mark is, as its tool and its undo steps name it. */
enum class MarkKind(private val titleSaid: () -> String) {
    PEN({ Language.spoken.pen() }),
    HIGHLIGHTER({ Language.spoken.highlighter() }),
    ARROW({ Language.spoken.arrow() }),
    RECTANGLE({ Language.spoken.rectangle() }),
    ELLIPSE({ Language.spoken.ellipse() }),
    TEXT({ Language.spoken.text() }),
    PIXELATE({ Language.spoken.pixelate() }),
    REDACT({ Language.spoken.redact() }),
    ;

    /** The words, in the language spoken now. */
    val title: String get() = titleSaid()
}

/**
 * A mark on the picture, in its pixels: its [colour] and its line's [width] (for text, the letters' height). Immutable:
 * a change makes a new one with the same [id].
 */
sealed class Mark {
    abstract val id: Int
    abstract val kind: MarkKind
    abstract val colour: Color
    abstract val width: Float

    /** The area it covers, its line's width included. */
    abstract val bounds: Rect

    /** Whether [at] is on it, within [reach]: on its line for an outline, anywhere inside for a filled area or text. */
    abstract fun hit(at: Offset, reach: Float): Boolean

    abstract fun moved(by: Offset): Mark

    abstract fun recoloured(colour: Color): Mark

    abstract fun widened(width: Float): Mark

    /** Its handles, which a drag resizes it from: a box's corners, an arrow's ends; none for a freehand line or text. */
    open val handles: List<Offset> get() = emptyList()

    /** It with handle [index] dragged to [to]; [square] keeps a box square (a circle) or an arrow at a multiple of 45°. */
    open fun reshaped(index: Int, to: Offset, square: Boolean): Mark = this
}

/** A rectangle, an ellipse, or an area pixelated or covered ([kind]), from corner [a] to the opposite corner [b]. */
data class BoxMark(
    override val id: Int,
    override val kind: MarkKind,
    val a: Offset,
    val b: Offset,
    override val colour: Color,
    override val width: Float,
) : Mark() {
    init {
        require(kind in BOXES) { "$kind is not drawn in a box" }
    }

    val area: Rect get() = Rect(min(a.x, b.x), min(a.y, b.y), max(a.x, b.x), max(a.y, b.y))

    /** Whether it fills its area (pixelate, redact) rather than drawing its outline. */
    val filled: Boolean get() = kind == MarkKind.PIXELATE || kind == MarkKind.REDACT

    override val bounds: Rect get() = if (filled) area else area.inflate(width / 2)

    override fun hit(at: Offset, reach: Float): Boolean {
        val area = area
        if (filled) return area.inflate(reach).contains(at)
        val edge = reach + width / 2
        return when (kind) {
            MarkKind.RECTANGLE -> area.inflate(edge).contains(at) &&
                !area.deflate(edge).let { it.width > 0 && it.height > 0 && it.contains(at) }
            else -> ellipseDistance(area, at) <= edge
        }
    }

    override fun moved(by: Offset) = copy(a = a + by, b = b + by)
    override fun recoloured(colour: Color) = copy(colour = colour)
    override fun widened(width: Float) = copy(width = width)

    override val handles: List<Offset> get() = area.let { listOf(it.topLeft, it.topRight, it.bottomRight, it.bottomLeft) }

    override fun reshaped(index: Int, to: Offset, square: Boolean): Mark {
        val fixed = handles[(index + 2) % 4]
        return copy(a = fixed, b = if (square) squared(fixed, to) else to)
    }

    companion object {
        val BOXES = setOf(MarkKind.RECTANGLE, MarkKind.ELLIPSE, MarkKind.PIXELATE, MarkKind.REDACT)
    }
}

/** An arrow from [from] to its head at [to]. */
data class ArrowMark(override val id: Int, val from: Offset, val to: Offset, override val colour: Color, override val width: Float) :
    Mark() {
    override val kind get() = MarkKind.ARROW

    /** How long its head is along it, and how wide across: from its line's width, never less than a size that reads. */
    val headLength: Float get() = max(width * HEAD_PER_WIDTH, MIN_HEAD)

    override val bounds: Rect
        get() = Rect(min(from.x, to.x), min(from.y, to.y), max(from.x, to.x), max(from.y, to.y)).inflate(headLength / 2)

    override fun hit(at: Offset, reach: Float) = segmentDistance(at, from, to) <= reach + max(width / 2, headLength * HEAD_HIT)

    override fun moved(by: Offset) = copy(from = from + by, to = to + by)
    override fun recoloured(colour: Color) = copy(colour = colour)
    override fun widened(width: Float) = copy(width = width)

    override val handles: List<Offset> get() = listOf(from, to)

    override fun reshaped(index: Int, to: Offset, square: Boolean): Mark {
        val fixed = if (index == 0) this.to else from
        val moved = if (square) snapped45(fixed, to) else to
        return if (index == 0) copy(from = moved) else copy(to = moved)
    }

    private companion object {
        const val MIN_HEAD = 12f
        const val HEAD_PER_WIDTH = 4.5f

        // How far across an arrow's line a press still picks it, as a part of its head's length.
        const val HEAD_HIT = 1f / 3
    }
}

/** A line drawn freehand through [points], with a pen or, translucent and broad, a highlighter ([kind]). */
data class LineMark(
    override val id: Int,
    override val kind: MarkKind,
    val points: List<Offset>,
    override val colour: Color,
    override val width: Float,
) : Mark() {
    init {
        require(kind == MarkKind.PEN || kind == MarkKind.HIGHLIGHTER) { "$kind is not drawn freehand" }
        require(points.isNotEmpty()) { "a line has a point" }
    }

    override val bounds: Rect
        get() = Rect(points.minOf { it.x }, points.minOf { it.y }, points.maxOf { it.x }, points.maxOf { it.y }).inflate(width / 2)

    override fun hit(at: Offset, reach: Float): Boolean {
        val edge = reach + width / 2
        if (points.size == 1) return (points[0] - at).getDistance() <= edge
        return points.zipWithNext().any { (p, q) -> segmentDistance(at, p, q) <= edge }
    }

    override fun moved(by: Offset) = copy(points = points.map { it + by })
    override fun recoloured(colour: Color) = copy(colour = colour)
    override fun widened(width: Float) = copy(width = width)
}

/** Words at [at], the top left of their first line, [width] high, in [colour], [size] large as laid out ([MarkupPainter.fitted]). */
data class TextMark(
    override val id: Int,
    val at: Offset,
    val text: String,
    override val colour: Color,
    override val width: Float,
    val size: Size = Size.Zero,
) : Mark() {
    override val kind get() = MarkKind.TEXT

    override val bounds: Rect get() = Rect(at, size)

    override fun hit(at: Offset, reach: Float) = bounds.inflate(reach).contains(at)

    override fun moved(by: Offset) = copy(at = at + by)
    override fun recoloured(colour: Color) = copy(colour = colour)
    override fun widened(width: Float) = copy(width = width)
}

/** The point [to] moved so the box from [from] to it is square, its side the longer of the two. */
internal fun squared(from: Offset, to: Offset): Offset {
    val dx = to.x - from.x
    val dy = to.y - from.y
    val side = max(abs(dx), abs(dy))
    return Offset(from.x + if (dx < 0) -side else side, from.y + if (dy < 0) -side else side)
}

/** The point [to] turned about [from] to the nearest multiple of 45°, as far away. */
internal fun snapped45(from: Offset, to: Offset): Offset {
    val d = to - from
    val length = hypot(d.x, d.y)
    if (length == 0f) return to
    val step = (PI / 4).toFloat()
    val angle = (atan2(d.y, d.x) / step).roundToInt() * step
    return Offset(from.x + cos(angle) * length, from.y + sin(angle) * length)
}

/** How far [at] is from the segment [p] to [q]. */
internal fun segmentDistance(at: Offset, p: Offset, q: Offset): Float {
    val d = q - p
    val length2 = d.x * d.x + d.y * d.y
    val t = if (length2 == 0f) 0f else (((at.x - p.x) * d.x + (at.y - p.y) * d.y) / length2).coerceIn(0f, 1f)
    return (at - (p + d * t)).getDistance()
}

/**
 * How far [at] is from the outline of the ellipse filling [area], near enough: the radial distance, exact on the axes
 * and within a few per cent elsewhere for the shapes people draw.
 */
internal fun ellipseDistance(area: Rect, at: Offset): Float {
    val rx = area.width / 2
    val ry = area.height / 2
    val c = area.center
    val dx = at.x - c.x
    val dy = at.y - c.y
    if (rx <= 0f || ry <= 0f) return segmentDistance(at, Offset(area.left, area.top), Offset(area.right, area.bottom))
    val k = sqrt((dx * dx) / (rx * rx) + (dy * dy) / (ry * ry))
    if (k == 0f) return min(rx, ry)
    val r = hypot(dx, dy)
    return abs(r - r / k)
}
