package dittocad.ui

import dittocad.kernel.math.Vec3
import dittocad.viewport.Camera
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The grid's spacing follows the zoom, how near the view is, and never where it is panned to. */
class GridTest {
    private val size = 1200 to 800

    private fun stepOf(camera: Camera) = checkNotNull(gridStep(camera, size.first, size.second, APART))

    @Test
    fun panningUpAndDownNearlyLevelKeepsTheSpacing() {
        // Nearly level, where a pan up or down moves where the view's centre meets the XY plane far away or near.
        val level = Camera(Vec3(0.0, 0.0, 10.0), 200.0, yaw = -PI / 2, pitch = 0.05)
        val steps = (0..6).map { stepOf(level.panned(0.0, it * PAN, size.second)) }.toSet()
        assertEquals(1, steps.size, "one spacing whatever the pan: $steps")
    }

    @Test
    fun zoomingInMakesItFinerAndOutCoarser() {
        val camera = Camera(Vec3.ZERO, 200.0, yaw = 0.3, pitch = 0.6)
        val near = stepOf(camera.copy(distance = 20.0))
        val far = stepOf(camera.copy(distance = 2000.0))
        assertTrue(near < stepOf(camera) && stepOf(camera) < far, "$near, ${stepOf(camera)}, $far")
    }

    private companion object {
        const val APART = 28f
        const val PAN = 120.0
    }
}
