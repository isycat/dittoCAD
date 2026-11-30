package dittocad.ui

import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.model.document.ProfileDefinition

/** [polygon]'s count of sides and the angle of its first corner, in radians; null where either is not a number it can be. */
internal fun cornersOf(polygon: ProfileDefinition.Polygon, parameters: Map<String, Quantity>): Corners? {
    val sides = quantityOf(polygon.sides, parameters, Dimension.NONE)?.value?.takeIf { it >= LEAST_SIDES && it == kotlin.math.floor(it) }
    val angle = quantityOf(polygon.angle, parameters, Dimension.ANGLE)?.value
    return if (sides == null || angle == null) null else Corners(sides.toInt(), angle)
}

/** A regular polygon's corners: how many [sides] it has, the first turned [angle] radians from its plane's x axis. */
internal class Corners(val sides: Int, val angle: Double) {
    /** The turn of each corner from the plane's x axis, the first first. */
    val turns: List<Double> get() = (0 until sides).map { angle + 2 * kotlin.math.PI * it / sides }
}
