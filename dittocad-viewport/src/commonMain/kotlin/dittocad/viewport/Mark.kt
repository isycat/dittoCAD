package dittocad.viewport

/** A colour laid over a face's shading, covering it by [weight], from 0 (not at all) to 1 (entirely). */
data class Mark(val color: Rgb, val weight: Double)

/**
 * The frame's colours with each marked face's pixels blended towards its mark; [marks] holds a mark or null per face
 * id, the background's 0 first. Hovering, selecting or dimming a face changes the marks, not the frame, so none of them
 * draws the scene again.
 */
fun RenderedFrame.marked(marks: List<Mark?>): IntArray = IntArray(colors.size) { index ->
    marks.getOrNull(ids[index])?.let { blend(colors[index], it) } ?: colors[index]
}

internal fun blend(argb: Int, mark: Mark): Int {
    fun channel(shift: Int, toward: Int): Int {
        val from = (argb ushr shift) and CHANNEL
        return ((from + (toward - from) * mark.weight).toInt().coerceIn(0, CHANNEL)) shl shift
    }
    return (argb and ALPHA) or channel(RED, mark.color.red) or channel(GREEN, mark.color.green) or channel(0, mark.color.blue)
}

private const val CHANNEL = 0xFF
private const val ALPHA = CHANNEL shl 24
private const val RED = 16
private const val GREEN = 8
