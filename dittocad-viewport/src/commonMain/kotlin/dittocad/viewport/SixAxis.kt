package dittocad.viewport

import kotlin.math.abs

/** One of a six-axis controller's axes: three translations and three rotations, in the order HID numbers them. */
enum class MotionAxis { TX, TY, TZ, RX, RY, RZ }

/**
 * How far a six-axis controller's cap is pushed, each axis from -1 to 1, in the device's frame as 3Dconnexion reports
 * it: x to the right, y towards the user, z down, and the rotations right-handed about those.
 */
data class SixAxis(
    val tx: Double = 0.0,
    val ty: Double = 0.0,
    val tz: Double = 0.0,
    val rx: Double = 0.0,
    val ry: Double = 0.0,
    val rz: Double = 0.0,
) {
    operator fun get(axis: MotionAxis): Double = when (axis) {
        MotionAxis.TX -> tx
        MotionAxis.TY -> ty
        MotionAxis.TZ -> tz
        MotionAxis.RX -> rx
        MotionAxis.RY -> ry
        MotionAxis.RZ -> rz
    }

    /** As it is, with [axis] at [value]. */
    fun with(axis: MotionAxis, value: Double): SixAxis = when (axis) {
        MotionAxis.TX -> copy(tx = value)
        MotionAxis.TY -> copy(ty = value)
        MotionAxis.TZ -> copy(tz = value)
        MotionAxis.RX -> copy(rx = value)
        MotionAxis.RY -> copy(ry = value)
        MotionAxis.RZ -> copy(rz = value)
    }

    /** Whether every axis is within the dead zone, as a cap left alone is. */
    val still: Boolean get() = MotionAxis.entries.all { abs(this[it]) < DEAD_ZONE }

    companion object {
        val STILL = SixAxis()

        /** How far an axis may read off zero with the cap left alone: a sensor's drift, not a push. */
        const val DEAD_ZONE = 0.04
    }
}
