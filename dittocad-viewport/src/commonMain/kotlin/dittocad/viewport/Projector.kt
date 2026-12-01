package dittocad.viewport

import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.tan

/**
 * [camera]'s projection into a [width] by [height] pixel image, its basis worked out once: what projects the many
 * points of a frame, where [Camera.project] works it out again for each.
 */
class Projector private constructor(
    private val sight: Sight,
    private val parallel: Boolean,
    private val focal: Double,
    private val distance: Double,
    val width: Int,
    val height: Int,
) {
    /** Where the eye is, and the axes it looks along and across. */
    private class Sight(val eye: Vec3, val forward: Vec3, val right: Vec3, val up: Vec3)

    constructor(camera: Camera, width: Int, height: Int) : this(
        Sight(camera.eye, camera.forward, camera.right, camera.right cross camera.forward),
        camera.orthographic,
        height / (2.0 * tan(camera.fieldOfView / 2)),
        camera.distance,
        width,
        height,
    )

    private val eye = sight.eye
    private val forward = sight.forward
    private val right = sight.right
    private val up = sight.up
    private val middleX = width / 2.0
    private val middleY = height / 2.0

    /**
     * What projects a point as this projects it moved by [move], a rigid motion or one in a mirror: the eye and its axes
     * carried back instead, so what a placed body holds in its own frame is put on the screen with no point of it moved.
     */
    fun movedBy(move: Transform): Projector = move.inverse().let { back ->
        Projector(
            Sight(back.point(eye), back.direction(forward), back.direction(right), back.direction(up)),
            parallel,
            focal,
            distance,
            width,
            height,
        )
    }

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
