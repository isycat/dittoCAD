package dittocad.viewport

/** What [camera] shows in a [width] by [height] image. */
data class Framing(val camera: Camera, val width: Int, val height: Int)

/** What is under the model: [grid] where there is one, on [background]. */
class Backdrop(val background: Rgb, val grid: GridLines?)

/**
 * What one frame of the model view shows: [scene] and its [sheets] as [framing] has them, with [look], over [backdrop],
 * with the [hidden] layers over all of it.
 */
class ModelFrame(
    val scene: Scene,
    val sheets: List<Sheet>,
    val look: Look,
    val framing: Framing,
    val backdrop: Backdrop,
    val hidden: List<HiddenLayer>,
)
