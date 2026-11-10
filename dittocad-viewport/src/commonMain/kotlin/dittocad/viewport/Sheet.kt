package dittocad.viewport

import dittocad.kernel.math.Vec3
import kotlin.math.sqrt

/**
 * A see-through sheet painted in depth with the scene, as a construction plane is: [corners] joined three by three as
 * [triangles] list them, each corner [fades] of the sheet's own opacity, so a sheet can fade out towards its reach.
 * It is seen from both sides, unlit, in the colour the [Look] gives it, and has no edges of its own.
 */
class Sheet(val corners: List<Vec3>, val fades: List<Double>, val triangles: IntArray) {
    init {
        require(corners.size == fades.size) { "a fade for each corner" }
        require(triangles.size % PaintMesh.CORNERS == 0) { "three corners to a triangle" }
    }

    companion object {
        /**
         * The square about [centre] across [x] and [y], unit and square to each other, [half] out each way, in [cells]
         * by [cells]: fully there within [solid] of its half from the centre, fading smoothly to nothing at its half, so
         * it reads as without bounds.
         */
        fun fading(centre: Vec3, x: Vec3, y: Vec3, half: Double, cells: Int = CELLS, solid: Double = SOLID): Sheet {
            val side = cells + 1
            val corners = ArrayList<Vec3>(side * side)
            val fades = ArrayList<Double>(side * side)
            for (row in 0..cells) {
                for (column in 0..cells) {
                    val (u, v) = (column * 2.0 / cells - 1) to (row * 2.0 / cells - 1)
                    corners += centre + x * (u * half) + y * (v * half)
                    fades += fadeAt(sqrt(u * u + v * v), solid)
                }
            }
            val triangles = (0 until cells).flatMap { row ->
                (0 until cells).flatMap { column ->
                    val a = row * side + column
                    listOf(a, a + 1, a + side + 1, a, a + side + 1, a + side)
                }
            }
            return Sheet(corners, fades, triangles.toIntArray())
        }

        /**
         * How much of a [fading] sheet's opacity shows [out] from its centre, as a share of its half: all of it within
         * [solid], easing to none at its half and past it. What draws a sheet and what picks one both read this.
         */
        fun fadeAt(out: Double, solid: Double = SOLID): Double = 1 - smooth(((out - solid) / (1 - solid)).coerceIn(0.0, 1.0))

        /** [t], 0 to 1, eased at both ends: no ring where a fade starts, none where it ends. */
        private fun smooth(t: Double) = t * t * (EASE - 2 * t)

        // A plane's square in so many cells each way, and fully there within this share of its half from its middle.
        private const val CELLS = 16
        private const val SOLID = 0.25
        private const val EASE = 3.0
    }
}
