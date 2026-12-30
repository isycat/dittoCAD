package dittocad.viewport

import dittocad.kernel.math.Transform

/** What [camera] shows in a [width] by [height] image. */
data class Framing(val camera: Camera, val width: Int, val height: Int)

/** What is under the model: [grid] where there is one, on [background]. */
class Backdrop(val background: Rgb, val grid: GridLines?)

/** The samples a pixel multisampling takes: the only number above one a WebGPU surface takes. */
private const val MULTISAMPLES = 4

/**
 * How the model's picture is smoothed, where its edges would step from pixel to pixel: [samples] of each pixel taken
 * as it is drawn, the picture drawn [scale] times the size and scaled down, and whether edges are softened in the
 * finished picture, which costs least.
 */
enum class Smoothing(val title: String, val samples: Int, val scale: Int, val fast: Boolean) {
    /** Every pixel one sample, shown as drawn. */
    OFF("Off", 1, 1, false),

    /** Edges softened in the finished picture (FXAA): one more pass over the picture, whatever the model. */
    FAST("Fast", 1, 1, true),

    /** Four samples a pixel where triangles and lines meet (MSAA). */
    MULTISAMPLED("Multisampled 4x", MULTISAMPLES, 1, false),

    /** The picture drawn at twice the size each way and scaled down: four times the pixels to draw. */
    SUPERSAMPLED("Supersampled 2x", 1, 2, false),
}

/**
 * What one frame of the model view shows: [scene] and its [sheets] as [framing] has them, with [look], over [backdrop],
 * with the [hidden] layers over all of it, its picture smoothed as [smoothing] says, and the move handle, the [gizmo],
 * in front of it all where it is open; with [bloom], what glows spreads its light round it.
 *
 * [owner] is what the frame is a view of, as one document's view of its part: frames of one owner follow one another,
 * and the last of them may stand in for the next while that is drawn; a frame of another owner is another picture
 * altogether, and nothing of the last is shown for it.
 */
class ModelFrame(
    val scene: Scene,
    val sheets: List<Sheet>,
    val look: Look,
    val framing: Framing,
    val backdrop: Backdrop,
    val hidden: List<HiddenLayer>,
    val smoothing: Smoothing = Smoothing.OFF,
    val owner: Any? = null,
    val gizmo: Gizmo? = null,
    val bloom: Boolean = false,
    val viewFrame: Transform = Transform.IDENTITY,
)
