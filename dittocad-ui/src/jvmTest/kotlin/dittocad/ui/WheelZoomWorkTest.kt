package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.Camera
import dittocad.viewport.Picking
import dittocad.viewport.Projection
import dittocad.viewport.lookingAt
import kotlin.math.exp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * What a wheel step asks of the picking, counted in rays, never timed: the pointer's and the zoomed view's middle, two a
 * step however many steps and however large the model, where it cast up to five, the view's middle looked for again
 * before each step and once more through the volumes it had just missed.
 */
class WheelZoomWorkTest {
    private val size = 1024 to 768

    private fun blocks(): Session {
        var part = Part()
        repeat(ROWS * ROWS) { i ->
            val at = listOf("${i % ROWS * SPACING} mm", "${i / ROWS * SPACING} mm", "0 mm")
            part = part.adding("block $i", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm", origin = at)).first
        }
        return Session(part, "blocks")
    }

    /** The rays each of [STEPS] notches at [pointer] casts, with the cameras they come to. */
    private fun steps(pointer: (Aim) -> Offset): Pair<List<Long>, List<Camera>> {
        val session = blocks()
        val scene = session.scene
        val middle = scene.bodies.map { it.body.bounds }.reduce { a, b -> a.union(b) }.center
        val picking = Picking(scene)
        var aim = Aim(scene, picking, Camera(middle, VIEWED, yaw = 0.6, pitch = 0.5, projection = Projection.PERSPECTIVE), size, snap = 10f)
        val at = pointer(aim)
        val wheel = WheelZoom(session)
        val rays = ArrayList<Long>()
        val cameras = ArrayList<Camera>()
        repeat(STEPS) {
            // As the view asked it before: the view's middle looked for anew before and after each step.
            val under = session.viewPointAt(aim, at)
            val zoomed = aim.camera.zoomed(exp(NOTCH * WheelZoom.RATE), at.x.toDouble(), at.y.toDouble(), size.first, size.second, under)
            val after = Aim(scene, Picking(scene), zoomed, size, aim.snap, aim.snaps)
            val was = session.viewCentre(after)?.let(zoomed::lookingAt) ?: zoomed
            val before = picking.rays.count
            val camera = wheel.step(aim, NOTCH, 0f, at)
            rays += picking.rays.count - before
            assertEquals(was, camera, "the step comes where it came")
            cameras += camera
            aim = Aim(scene, picking, camera, size, aim.snap, aim.snaps)
        }
        return rays to cameras
    }

    private fun overVolume(aim: Aim, at: Offset) =
        aim.picking.hitAt(aim.camera.ray(at.x.toDouble(), at.y.toDouble(), size.first, size.second)) != null

    @Test
    fun aStepOverAVolumeCastsTwoRays() {
        val (rays, _) = steps { aim -> Offset(size.first / 2f, size.second / 2f).also { assertTrue(overVolume(aim, it), "over a block") } }
        assertTrue(rays.all { it <= 2 }, "rays a step: $rays")
    }

    @Test
    fun aStepOverNothingCastsTwoRaysPastTheFirst() {
        // Over the ground beside the model, the middle of the view over a block or between blocks.
        val (rays, _) = steps { aim -> Offset(EDGE, EDGE).also { assertTrue(!overVolume(aim, it), "over no volume") } }
        assertTrue(rays.first() <= 3, "the first step's rays: ${rays.first()}")
        assertTrue(rays.drop(1).all { it <= 2 }, "rays a step: $rays")
    }

    private companion object {
        const val ROWS = 6
        const val SPACING = 30
        const val VIEWED = 600.0
        const val STEPS = 12
        const val NOTCH = -1f
        const val EDGE = 8f
    }
}
