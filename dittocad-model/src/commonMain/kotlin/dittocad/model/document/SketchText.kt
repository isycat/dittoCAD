package dittocad.model.document

import kotlinx.serialization.Serializable

/**
 * Text written in a sketch (report 509), its first line's baseline starting at [anchor], a point of the sketch that is
 * constrained and dragged as any other: [text], its lines split at line breaks, its capitals [height] tall, turned
 * [angle] about its anchor. Its letters' outlines bound regions to sweep, a thickness profile; or, a [note], it is only
 * written on the sketch, and bounds nothing. It stays text: the words, the size and which it is change at any time.
 */
@Serializable
data class SketchText(
    val id: String,
    val anchor: SketchPointId,
    val text: String,
    val height: String = "5 mm",
    val angle: String = "0 deg",
    val note: Boolean = false,
) {
    /** Every expression of the text: its height and its angle. */
    val expressions: List<String> get() = listOf(height, angle)
}
