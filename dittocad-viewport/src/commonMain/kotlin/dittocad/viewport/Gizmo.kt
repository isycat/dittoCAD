package dittocad.viewport

import dittocad.kernel.math.Vec3

/**
 * The move handle as the model view draws it, as a thing in the model: its [parts] laid out about its [origin] in units of
 * [scale] millimetres, an arrow one unit long, so it stands the same size on the screen at any zoom. Drawn in front of
 * the model, its parts cover each other pixel by pixel by how near the eye each is, from any side.
 */
data class Gizmo(val origin: Vec3, val scale: Double, val parts: List<GizmoPart>)

/** A part of the [Gizmo], in [colour] at [alpha], in its units about its origin. */
sealed interface GizmoPart {
    val colour: Rgb
    val alpha: Float

    /** An arrow along [axis]: its shaft [shaft] across from [from] on, its head [head] long and [headWidth] across to [to]. */
    data class Arrow(
        val axis: Vec3,
        val from: Double,
        val to: Double,
        val shaft: Double,
        val head: Double,
        val headWidth: Double,
        override val colour: Rgb,
        override val alpha: Float,
    ) : GizmoPart

    /** A square through its four [corners], filled at [alpha], with an edge round it [edge] across. */
    data class Square(val corners: List<Vec3>, val edge: Double, override val colour: Rgb, override val alpha: Float) : GizmoPart

    /** A cube [half] each way from the origin, its faces square to [axes]. */
    data class Cube(val axes: List<Vec3>, val half: Double, override val colour: Rgb, override val alpha: Float) : GizmoPart
}
