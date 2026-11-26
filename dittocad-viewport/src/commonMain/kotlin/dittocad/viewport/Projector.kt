package dittocad.viewport

import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.tan

/**
 * [camera]'s projection into a [width] by [height] pixel image, its basis worked out once: what projects the many
 * points of a frame, where [Camera.project] works it out again for each.
 */
class Projector(camera: Camera, val width: Int, val height: Int) {
    private val eye = camera.eye
    private val forward = camera.forward
    private val right = camera.right
    private val up = right cross forward
    private val parallel = camera.orthographic
    private val focal = height / (2.0 * tan(camera.fieldOfView / 2))
    private val distance = camera.distance
    private val middleX = width / 2.0
    private val middleY = height / 2.0

    /** The pixel [p] projects to, with its depth along the view from the eye, or null behind the eye; nothing is behind a parallel view. */
    fun project(p: Vec3): Projected? {
        val offset = p - eye
        val depth = offset dot forward
        if (!parallel && depth <= Camera.NEAR) return null
        val scale = focal / (if (parallel) distance else depth)
        return Projected(Vec2(middleX + (offset dot right) * scale, middleY - (offset dot up) * scale), depth)
    }

    /** Writes the pixel [p] projects to into [into] at [at], x then y, and says whether it did: not behind the eye. */
    fun projectInto(p: Vec3, into: FloatArray, at: Int): Boolean = projectInto(p.x, p.y, p.z, into, at)

    /** [projectInto] for the point ([px], [py], [pz]), made of no [Vec3]. */
    fun projectInto(px: Double, py: Double, pz: Double, into: FloatArray, at: Int): Boolean {
        val (x, y, z) = Triple(px - eye.x, py - eye.y, pz - eye.z)
        val depth = x * forward.x + y * forward.y + z * forward.z
        if (!parallel && depth <= Camera.NEAR) return false
        val scale = focal / (if (parallel) distance else depth)
        into[at] = (middleX + (x * right.x + y * right.y + z * right.z) * scale).toFloat()
        into[at + 1] = (middleY - (x * up.x + y * up.y + z * up.z) * scale).toFloat()
        return true
    }
}
