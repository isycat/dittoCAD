package dittocad.viewport

import dittocad.kernel.math.Vec3

/**
 * A see-through sheet painted in depth with the scene, as a construction plane is: [corners] joined three by three as
 * [triangles] list them. It is seen from both sides, unlit, flat in the colour the [Look] gives it, as see-through
 * everywhere: its edges are where its fill stops, with no stroke of their own and nothing fading towards them.
 */
class Sheet(val corners: List<Vec3>, val triangles: IntArray) {
    init {
        require(triangles.size % CORNERS == 0) { "three corners to a triangle" }
    }

    companion object {
        /** The square about [centre] across [x] and [y], unit and square to each other, [half] out each way. */
        fun square(centre: Vec3, x: Vec3, y: Vec3, half: Double): Sheet = Sheet(
            SQUARE.map { (u, v) -> centre + x * (u * half) + y * (v * half) },
            SQUARE_TRIANGLES,
        )

        // A square's corners, as shares of its half each way, in turn about it, and its two triangles.
        private val SQUARE = listOf(-1.0 to -1.0, 1.0 to -1.0, 1.0 to 1.0, -1.0 to 1.0)
        private val SQUARE_TRIANGLES = intArrayOf(0, 1, 2, 0, 2, 3)
    }
}

/** Corners of a triangle. */
private const val CORNERS = 3
