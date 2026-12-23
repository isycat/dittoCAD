package dittocad.exchange.mesh

import dittocad.numbers.Notation
import kotlin.math.PI

/**
 * How finely a volume is meshed for another program: no triangle further than [deviation] millimetres from the exact
 * surface, none turned from the surface's normal by more than [turn] radians, and none with a side longer than
 * [longestSide] millimetres.
 */
data class MeshFineness(val deviation: Double, val turn: Double = DEFAULT_TURN, val longestSide: Double = Double.POSITIVE_INFINITY) {
    /** In words, as a file's header says it. */
    val said: String get() = buildString {
        append("within ${Notation.DEFAULT.length(deviation)} of the exact surfaces")
        append(", normals refined to within ${Notation.DEFAULT.angle(turn)} where the surface is smooth")
        if (longestSide.isFinite()) append(", sides no longer than ${Notation.DEFAULT.length(longestSide)}")
    }

    companion object {
        /** A twelfth of a half turn, as display meshes are bent. */
        const val DEFAULT_TURN = PI / 12.0
    }
}

/** The length a mesh file's numbers count in, its 3MF name, and how many millimetres one is. */
enum class MeshUnit(val title: String, val plural: String, val threeMf: String, val millimetres: Double) {
    MILLIMETRE("mm", "millimetres", "millimeter", 1.0),
    CENTIMETRE("cm", "centimetres", "centimeter", CENTIMETRE_MM),
    METRE("m", "metres", "meter", METRE_MM),
    INCH("in", "inches", "inch", INCH_MM),
    FOOT("ft", "feet", "foot", FOOT_MM),
}

// How many millimetres each unit is: an inch exactly 25.4, a foot twelve of them.
private const val CENTIMETRE_MM = 10.0
private const val METRE_MM = 1000.0
private const val INCH_MM = 25.4
private const val FOOT_MM = 304.8
