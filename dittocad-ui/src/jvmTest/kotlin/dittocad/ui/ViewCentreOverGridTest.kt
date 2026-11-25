package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Vec3
import dittocad.viewport.Camera
import dittocad.viewport.Picking
import dittocad.viewport.Projection
import dittocad.viewport.depthOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Geometry always comes before the grid (owner, 2026-11-25): with the middle of the view over the far ground and the
 * model drawn nearer, the view's centre, which it turns about, and what a pan grabs and a wheel zooms towards over the
 * ground are at the model's depth, never at the far grid's.
 */
class ViewCentreOverGridTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)
    private val size = 1024 to 768
    private val middle = Offset(size.first / 2f, size.second / 2f)
    private val model = sample.scene.bodies.map { it.body.bounds }.reduce { a, b -> a.union(b) }.center

    // Looking down a little past the model at the ground far behind it, the model drawn just below the middle.
    private val camera = Camera(
        Vec3(model.x - FAR, model.y + ASIDE, 0.0),
        FAR + BEHIND,
        yaw = 0.0,
        pitch = PITCH,
        projection = Projection.PERSPECTIVE,
    )
    private val aim = Aim(sample.scene, Picking(sample.scene), camera, size, snap = 10f)

    private fun drawn(point: Vec3) = checkNotNull(camera.project(point, size.first, size.second)).pixel.let {
        it.x in 0.0..size.first.toDouble() && it.y in 0.0..size.second.toDouble()
    }

    @Test
    fun theSetUpLooksAtTheFarGroundWithTheModelDrawnNearer() {
        val ray = camera.ray(middle.x.toDouble(), middle.y.toDouble(), size.first, size.second)
        assertEquals(null, aim.picking.hitAt(ray), "the middle meets no volume")
        assertTrue(drawn(model), "the model is drawn")
        val ground = checkNotNull(lookedAt(sample, aim, middle))
        assertTrue(camera.depthOf(ground) > camera.depthOf(model) * 2, "the ground behind the middle is far: $ground")
    }

    @Test
    fun theViewsCentreIsAtTheModelsDepthNotTheFarGrids() {
        sample.view.camera = camera
        sample.lookingAtMiddle(aim)
        val depth = camera.depthOf(sample.view.camera.target)
        assertTrue(depth < camera.depthOf(model) * 1.5, "the centre at depth $depth, the model at ${camera.depthOf(model)}")
    }

    @Test
    fun aPanOrAZoomOverTheGroundGoesByTheModelsDepth() {
        val over = Offset(size.first * 0.5f, size.second * 0.2f)
        val ray = camera.ray(over.x.toDouble(), over.y.toDouble(), size.first, size.second)
        assertEquals(null, aim.picking.hitAt(ray), "over no volume")
        val depth = camera.depthOf(checkNotNull(sample.viewPointAt(aim, over)))
        assertTrue(depth < camera.depthOf(model) * 1.5, "grabbed at depth $depth, the model at ${camera.depthOf(model)}")
    }

    private companion object {
        const val FAR = 600.0
        const val BEHIND = 300.0
        const val ASIDE = 40.0
        const val PITCH = 0.2
    }
}
