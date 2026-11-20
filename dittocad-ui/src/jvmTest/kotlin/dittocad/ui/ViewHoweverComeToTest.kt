package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Vec3
import dittocad.viewport.Camera
import dittocad.viewport.Picking
import dittocad.viewport.Projection
import dittocad.viewport.depthOf
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * One view, the eye in one place looking one way, behaves the same however it was come to: a pan moves what was grabbed
 * as far, a wheel zooms towards what is under the pointer as fast, and the view's own centre is what it looks at. The
 * camera kept a point it turned about and a distance to it, left behind by a pan or a turn, that set how far a pan and
 * a zoom went (2026-11-20).
 */
class ViewHoweverComeToTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)
    private val size = 1024 to 768

    private fun aimOf(camera: Camera) = Aim(sample.scene, Picking(sample.scene), camera, size, snap = 10f)

    /** The sample's view, looked at from the same place the same way, its target left far behind it. */
    private val near = Camera(Vec3(20.0, 10.0, 10.0), 160.0, yaw = 0.6, pitch = 0.5, projection = Projection.PERSPECTIVE)
    private val far = near.copy(target = near.eye + (near.target - near.eye) * 9.0, distance = near.distance * 9.0)

    private fun Camera.sameAs(other: Camera) = eye.distanceTo(other.eye) < NEAR && facing.distanceTo(other.facing) < NEAR

    @Test
    fun theTwoCamerasAreOneView() {
        assertTrue(near.sameAs(far), "one view: ${near.eye}, ${far.eye}")
    }

    /** What is under the pointer is the same, on the model and on the ground, and a zoom towards it the same. */
    @Test
    fun aZoomGoesAsFastHoweverTheViewWasComeTo() {
        listOf(Offset(512f, 384f), Offset(300f, 600f), Offset(900f, 700f)).forEach { at ->
            val (a, b) = lookedAt(sample, aimOf(near), at) to lookedAt(sample, aimOf(far), at)
            assertTrue(a != null && b != null && a.distanceTo(b) < NEAR, "under $at: $a, $b")
            val zoomedNear = near.zoomed(0.7, at.x.toDouble(), at.y.toDouble(), size.first, size.second, a)
            val zoomedFar = far.zoomed(0.7, at.x.toDouble(), at.y.toDouble(), size.first, size.second, b)
            assertTrue(zoomedNear.sameAs(zoomedFar), "zoomed at $at: ${zoomedNear.eye}, ${zoomedFar.eye}")
        }
    }

    /** A pan at the depth of what was grabbed moves the same view the same way. */
    @Test
    fun aPanGoesAsFarHoweverTheViewWasComeTo() {
        val at = Offset(400f, 420f)
        val (a, b) = lookedAt(sample, aimOf(near), at) to lookedAt(sample, aimOf(far), at)
        val pannedNear = near.panned(37.0, -21.0, size.second, near.depthOf(checkNotNull(a)))
        val pannedFar = far.panned(37.0, -21.0, size.second, far.depthOf(checkNotNull(b)))
        assertTrue(pannedNear.sameAs(pannedFar), "panned: ${pannedNear.eye}, ${pannedFar.eye}")
    }

    /** Let go, the view looks at what is at its middle: both cameras come to one target, so turning about it is one turn. */
    @Test
    fun aViewLetGoLooksAtWhatIsAtItsMiddle() {
        val targets = listOf(near, far).map { camera ->
            sample.view.camera = camera
            sample.lookingAtMiddle(aimOf(camera))
            assertTrue(sample.view.camera.sameAs(camera), "the view did not move")
            sample.view.camera
        }
        assertTrue(targets[0].target.distanceTo(targets[1].target) < NEAR, "one target: ${targets.map { it.target }}")
        val middle = checkNotNull(lookedAt(sample, aimOf(near), Offset(size.first / 2f, size.second / 2f)))
        assertTrue(targets[0].target.distanceTo(middle) < NEAR, "what is at the middle: ${targets[0].target}, $middle")
    }
}

private const val NEAR = 1e-6
