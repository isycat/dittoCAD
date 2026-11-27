package dittocad.viewport

/**
 * A colour laid over a face's shading, covering it by [weight], from 0 (not at all) to 1 (entirely); the face is
 * painted with [opacity], from 0 (unseen) to 1 (hiding what is behind it), so what is behind shows through by the rest.
 * The lines along the face's edges are blended towards the colour by [edgeWeight], as much as the face unless said.
 * A face in the [MarkLayer.FADED] layer is drawn with the rest of that layer, as one see-through sheet ([Look.fadedOpacity]).
 */
data class Mark(
    val color: Rgb,
    val weight: Double,
    val opacity: Double = 1.0,
    val edgeWeight: Double = weight,
    val layer: MarkLayer = MarkLayer.MODEL,
)

/**
 * Where a marked face is drawn: with the model, or in the faded layer, which is laid over the model whole: only its
 * nearest surface shows at each pixel, so its faces never show through one another, and the model shows through it.
 */
enum class MarkLayer { MODEL, FADED }

/**
 * The frame's colours with each marked face's pixels blended towards its mark; [marks] holds a mark or null per face
 * id, the background's 0 first. Hovering, selecting or dimming a face changes the marks, not the frame, so none of them
 * draws the scene again. Where the frame has a faded layer, its pixels, marked as theirs, are laid over the model's,
 * hiding [fadedOpacity] of it.
 */
fun RenderedFrame.marked(marks: List<Mark?>, fadedOpacity: Double = FADED_OPACITY): IntArray = IntArray(colors.size) { index ->
    val model = markedAt(colors[index], ids[index], marks)
    val layer = faded?.takeIf { it.showsAt(index) } ?: return@IntArray model
    over(model, markedAt(layer.colors[index], layer.ids[index], marks), fadedOpacity)
}

private fun markedAt(argb: Int, id: Int, marks: List<Mark?>): Int = marks.getOrNull(id)?.let { blend(argb, it) } ?: argb

/** [layer] laid over [under], hiding [opacity] of it: opaque. */
private fun over(under: Int, layer: Int, opacity: Double): Int {
    fun channel(shift: Int): Int {
        val (from, to) = (under ushr shift and CHANNEL) to (layer ushr shift and CHANNEL)
        return (from + (to - from) * opacity).toInt().coerceIn(0, CHANNEL) shl shift
    }
    return ALPHA or channel(RED) or channel(GREEN) or channel(0)
}

internal fun blend(argb: Int, mark: Mark): Int {
    fun channel(shift: Int, toward: Int): Int {
        val from = (argb ushr shift) and CHANNEL
        return ((from + (toward - from) * mark.weight).toInt().coerceIn(0, CHANNEL)) shl shift
    }
    val alpha = if (mark.opacity >= 1.0) argb and ALPHA else (mark.opacity.coerceAtLeast(0.0) * CHANNEL).toInt() shl ALPHA_SHIFT
    return alpha or channel(RED, mark.color.red) or channel(GREEN, mark.color.green) or channel(0, mark.color.blue)
}

private const val CHANNEL = 0xFF
private const val ALPHA_SHIFT = 24
private const val ALPHA = CHANNEL shl ALPHA_SHIFT
private const val RED = 16
private const val GREEN = 8

/**
 * Marks by face id that can say of a run of ids that they are the very marks another such list gives them, without a
 * face asked: so a view given new marks writes again only the faces of the bodies whose marks are others.
 */
interface MarkRuns {
    /**
     * True where every face of ids [first] to [last] has here the very mark [other] gives it, known without asking each
     * face; false where that is not known so, the faces then asked one by one.
     */
    fun markedAs(other: List<Mark?>, first: Int, last: Int): Boolean
}
