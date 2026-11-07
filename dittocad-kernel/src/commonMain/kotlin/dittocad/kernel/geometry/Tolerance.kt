package dittocad.kernel.geometry

/**
 * The model resolution: two points closer than [linear] millimetres are one point, and two directions closer than
 * [angular] radians are one direction. Coincidence of larger entities is always tested on their extents in [linear]
 * terms, so a result does not depend on how far from the origin the model sits.
 */
data class Tolerance(val linear: Double = 1e-7, val angular: Double = 1e-10) {
    companion object {
        val DEFAULT = Tolerance()
    }
}
