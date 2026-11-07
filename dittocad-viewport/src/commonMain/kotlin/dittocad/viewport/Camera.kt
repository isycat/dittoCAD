package dittocad.viewport

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/** A ray in model space, from a pixel into the scene. */
data class Ray(val origin: Vec3, val direction: Vec3)

/**
 * A perspective camera orbiting [target] at [distance], turned by [yaw] about Z and tilted by [pitch] above the XY
 * plane; Z is up, as in the model. [fieldOfView] is vertical, in radians.
 */
data class Camera(
    val target: Vec3,
    val distance: Double,
    val yaw: Double,
    val pitch: Double,
    val fieldOfView: Double = DEFAULT_FIELD_OF_VIEW,
) {
    val eye: Vec3 get() = target + Vec3(cos(pitch) * cos(yaw), cos(pitch) * sin(yaw), sin(pitch)) * distance

    private val forward: Vec3 get() = (target - eye).normalized()
    private val right: Vec3 get() = (forward cross Vec3.Z).normalized()
    private val up: Vec3 get() = right cross forward

    /** The pixel a point projects to in a [width] by [height] image, with its depth along the view, or null behind. */
    fun project(p: Vec3, width: Int, height: Int): Projected? {
        val offset = p - eye
        val depth = offset dot forward
        if (depth <= NEAR) return null
        val scale = height / (2.0 * tan(fieldOfView / 2) * depth)
        return Projected(Vec2(width / 2.0 + (offset dot right) * scale, height / 2.0 - (offset dot up) * scale), depth)
    }

    /** The ray through the centre of pixel ([x], [y]). */
    fun ray(x: Double, y: Double, width: Int, height: Int): Ray {
        val scale = 2.0 * tan(fieldOfView / 2) / height
        val direction = forward + right * ((x - width / 2.0) * scale) - up * ((y - height / 2.0) * scale)
        return Ray(eye, direction.normalized())
    }

    fun orbited(dYaw: Double, dPitch: Double) =
        copy(yaw = yaw + dYaw, pitch = (pitch + dPitch).coerceIn(-MAX_PITCH, MAX_PITCH))

    companion object {
        const val DEFAULT_FIELD_OF_VIEW = 0.7
        private const val NEAR = 1e-3
        private const val MAX_PITCH = 1.5

        /** A camera that frames [bounds] from the front-right, above. */
        fun framing(bounds: Aabb, yaw: Double = FRAMING_YAW, pitch: Double = FRAMING_PITCH): Camera {
            val radius = bounds.size.length / 2
            return Camera(bounds.center, radius / sin(DEFAULT_FIELD_OF_VIEW / 2) * FRAMING_MARGIN, yaw, pitch)
        }

        private const val FRAMING_MARGIN = 1.15
        private const val FRAMING_YAW = -0.9
        private const val FRAMING_PITCH = 0.55
    }
}

data class Projected(val pixel: Vec2, val depth: Double)
