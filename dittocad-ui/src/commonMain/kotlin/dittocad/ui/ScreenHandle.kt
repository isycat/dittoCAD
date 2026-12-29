package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Vec3
import dittocad.viewport.Camera

/**
 * How far along [handle], in millimetres, [pixels] on the screen reach at its foot as [camera] shows it in a [width] by
 * [height] image, as if the handle were seen square on: so its arrow is the same length on the screen however near.
 */
fun gizmoReach(handle: Handle, camera: Camera, width: Int, height: Int, pixels: Float): Double? {
    val foot = camera.project(handle.at, width, height)?.pixel ?: return null
    val aside = camera.project(handle.at + camera.right, width, height)?.pixel ?: return null
    val perMillimetre = (aside - foot).length.takeIf { it > 0.0 } ?: return null
    return pixels / perMillimetre
}

/** Where a handle is on the screen: its foot, the unit direction its arrow points, and how many pixels a millimetre along it is. */
class ScreenHandle(val at: Offset, val along: Offset, val pixelsPerMillimetre: Float)

/** [handle] as [camera] shows it in a [width] by [height] image, or null where it is behind the eye or seen end on. */
fun onScreen(handle: Handle, camera: Camera, width: Int, height: Int): ScreenHandle? {
    fun pixel(point: Vec3) = camera.project(point, width, height)?.pixel?.let { Offset(it.x.toFloat(), it.y.toFloat()) }
    val foot = pixel(handle.at) ?: return null
    val ahead = pixel(handle.at + handle.direction) ?: return null
    val step = ahead - foot
    val pixels = step.getDistance()
    return if (pixels < END_ON) null else ScreenHandle(foot, step / pixels, pixels)
}
