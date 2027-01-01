package dittocad.viewport

import dittocad.kernel.math.Vec3

/**
 * A see-through sheet painted in depth with the scene, as a construction plane is: [corners] joined three by three as
 * [triangles] list them. It is seen from both sides, unlit, flat in the colour the [Look] gives it, as see-through
 * everywhere: its edges are where its fill stops, with no stroke of their own and nothing fading towards them. One with a
 * [raster] shows that picture instead, the colour laid over it, and with [overFaded] over the model's faded layer, nothing
 * of the model before it, as one a sketch is drawn over is seen.
 */
class Sheet(val corners: List<Vec3>, val triangles: IntArray, val raster: Raster? = null, val overFaded: Boolean = false) {
    init {
        require(triangles.size % CORNERS == 0) { "three corners to a triangle" }
    }

    companion object {
        /** The square about [centre] across [x] and [y], unit and square to each other, [half] out each way. */
        fun square(centre: Vec3, x: Vec3, y: Vec3, half: Double): Sheet = rectangle(centre, x * half, y * half)

        /**
         * The rectangle about [centre] reaching [right] and [up] of it and as far the other ways, showing [raster] where it
         * has one, [overFaded] or in depth with the model, its corners in turn from the bottom left.
         */
        fun rectangle(centre: Vec3, right: Vec3, up: Vec3, raster: Raster? = null, overFaded: Boolean = false): Sheet =
            Sheet(SQUARE.map { (u, v) -> centre + right * u + up * v }, SQUARE_TRIANGLES, raster, overFaded)

        // A square's corners, as shares of its half each way, in turn about it, and its two triangles.
        private val SQUARE = listOf(-1.0 to -1.0, 1.0 to -1.0, 1.0 to 1.0, -1.0 to 1.0)
        private val SQUARE_TRIANGLES = intArrayOf(0, 1, 2, 0, 2, 3)
    }
}

/** Corners of a triangle. */
private const val CORNERS = 3
