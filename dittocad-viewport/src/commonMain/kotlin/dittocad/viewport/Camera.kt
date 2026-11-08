package dittocad.viewport

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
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
    /** The direction from the target to the eye. */
    val facing: Vec3 get() = Vec3(cos(pitch) * cos(yaw), cos(pitch) * sin(yaw), sin(pitch))

    val eye: Vec3 get() = target + facing * distance

    internal val forward: Vec3 get() = -facing

    // From the yaw alone, so a view straight down or straight up keeps its bearings.
    internal val right: Vec3 get() = Vec3(-sin(yaw), cos(yaw), 0.0)
    internal val up: Vec3 get() = right cross forward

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

    /** [direction] as the view shows it: how far right and how far up on the screen, for a model-space direction. */
    fun onScreen(direction: Vec3): Vec2 = Vec2(direction dot right, direction dot up)

    fun orbited(dYaw: Double, dPitch: Double) = copy(yaw = yaw + dYaw, pitch = (pitch + dPitch).coerceIn(-MAX_PITCH, MAX_PITCH))

    /** Moved across the view as a drag of [dx], [dy] pixels in a view [height] pixels tall moves what is at the target. */
    fun panned(dx: Double, dy: Double, height: Int): Camera {
        val perPixel = 2.0 * tan(fieldOfView / 2) * distance / height
        return copy(target = target - right * (dx * perPixel) + up * (dy * perPixel))
    }

    /**
     * [factor] times as far away, keeping what is under pixel ([x], [y]) on the plane through the target there, as a
     * wheel zooms towards the pointer.
     */
    fun zoomed(factor: Double, x: Double, y: Double, width: Int, height: Int): Camera {
        val ray = ray(x, y, width, height)
        val point = ray.origin + ray.direction * (distance / (ray.direction dot forward))
        return copy(target = point + (target - point) * factor, distance = distance * factor)
    }

    /**
     * Looking at the target from [direction], as a view cube's face, edge or corner turns the view; straight down and
     * straight up keep the front at the bottom of the screen.
     */
    fun turnedTo(direction: Vec3): Camera {
        val unit = direction.normalized()
        val vertical = abs(unit.x) < POLE && abs(unit.y) < POLE
        return copy(yaw = if (vertical) FRONT_YAW else atan2(unit.y, unit.x), pitch = asin(unit.z.coerceIn(-1.0, 1.0)))
    }

    companion object {
        const val DEFAULT_FIELD_OF_VIEW = 0.7
        private const val NEAR = 1e-3
        const val MAX_PITCH = PI / 2

        // The yaw that looks along +Y, at the front.
        private const val FRONT_YAW = -PI / 2

        // How close to Z a direction is taken as straight up or down; far below any direction a view cube offers.
        private const val POLE = 1e-9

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
