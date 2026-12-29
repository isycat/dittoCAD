package dittocad.viewport

import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import kotlin.math.pow

/** All of a line near, falling smoothly to none at [share] one of the way out. */
private fun smooth(share: Double): Float {
    val left = 1f - share.coerceIn(0.0, 1.0).toFloat()
    return left * left * (1 + 2 * (1 - left))
}

/**
 * A line of the grid, from [from] to [to], in [argb], its alpha the most of it that shows; of the grid's [level]th ring,
 * whose lines are [GridLines.RING] times as far apart as the ring's inside it and reach as many times as far.
 */
class GridLine(val from: Vec3, val to: Vec3, val argb: Int, val level: Int = 0) {
    /** How many times as far as the first ring's this line's ring reaches. */
    val spread: Float get() = GridLines.RING.toDouble().pow(level).toFloat()
}

/** The [field] a grid shows in, on the world's ground, where [ground] carries what is drawn. */
class GridShown(val field: GroundField, val ground: Transform = Transform.IDENTITY) {
    /** How much of the grid shows at [point], where it is drawn. */
    fun at(point: Vec3): Float = ground.point(point).let { field.at(it.x, it.y) }

    internal fun drawsAs(other: GridShown?): Boolean = other != null && field.sameAs(other.field) && ground == other.ground
}

/**
 * The grid under the model: its [lines], each [width] pixels wide.
 *
 * Shown in a field, [shown], they are spaced in rings round [centre]: the first ring's lines are full near it and give way
 * at [reach] to the next ring's, [RING] times as far apart, which reach [RING] times as far, as [fadeAt] says; how strong
 * they all are at a place of the ground is the field's to say. Without a field they fall from [centre] with the square of
 * how far off they are, to nothing [reach] from it.
 */
class GridLines(val lines: List<GridLine>, val centre: Vec3, val reach: Double, val width: Float, val shown: GridShown? = null) {
    /** How much of a line of ring [level] shows at [point]: as its ring comes in and fades out, in the field it shows in. */
    fun fadeAt(point: Vec3, level: Int = 0): Float {
        val away = (point - centre).length
        if (shown == null) return (1 - (away / reach).pow(2)).coerceAtLeast(0.0).toFloat()
        val outer = reach * RING.toDouble().pow(level)
        val inner = if (level == 0) 0f else smooth(away / (outer / RING))
        return smooth(away / outer) * (1 - inner) * shown.at(point)
    }

    /** How much of the grid shows at [point] of the ground, its lines there as bright as this share of their own. */
    fun shownAt(point: Vec3): Float {
        val levels = lines.maxOfOrNull { it.level } ?: return 0f
        return 1 - (0..levels).fold(1f) { hidden, level -> hidden * (1 - fadeAt(point, level)) }
    }

    companion object {
        /** How many times as far apart each ring's lines are as the ring's inside it, and how many times as far it reaches. */
        const val RING = 10
    }

    /**
     * Whether this grid draws as [other] does: the same list of lines, fading from the same centre over the same
     * reach, at the same width, in the same field. A grid made again for the same view is another object that draws the same.
     */
    fun drawsAs(other: GridLines?): Boolean =
        other != null && other.lines === lines && other.centre == centre && other.reach == reach && other.width == width &&
            (shown?.drawsAs(other.shown) ?: (other.shown == null))
}
