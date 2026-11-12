package dittocad.viewport

import dittocad.kernel.math.Vec3

/** A line of the grid, from [from] to [to], in [argb], its alpha the most of it that shows. */
class GridLine(val from: Vec3, val to: Vec3, val argb: Int)

/**
 * The grid under the model: its [lines], each [width] pixels wide, full near [centre] and fading smoothly to nothing
 * [reach] from it, as [fadeAt] says.
 */
class GridLines(val lines: List<GridLine>, val centre: Vec3, val reach: Double, val width: Float) {
    /** How much of a line shows at [point]: all of it near the centre, falling smoothly to none at the reach. */
    fun fadeAt(point: Vec3): Float {
        val left = 1f - ((point - centre).length / reach).coerceIn(0.0, 1.0).toFloat()
        return left * left * (1 + 2 * (1 - left))
    }

    /**
     * Whether this grid draws as [other] does: the same list of lines, fading from the same centre over the same
     * reach, at the same width. A grid made again for the same view is another object that draws the same.
     */
    fun drawsAs(other: GridLines?): Boolean =
        other != null && other.lines === lines && other.centre == centre && other.reach == reach && other.width == width
}
