package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Vec3
import dittocad.viewport.Camera
import dittocad.viewport.Picking
import dittocad.viewport.Projection
import dittocad.viewport.lockedAbout
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * What the view turns about: its own centre, the selection's middle, or what is under the pointer; and never a point the
 * user neither pointed at nor looks at (owner reports 390 to 393).
 */
class OrbitAboutTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)
    private val size = 1024 to 768
    private val aim = Aim(sample.scene, Picking(sample.scene), sample.view.camera, size, snap = 10f)

    private fun pixel(point: Vec3, camera: Camera = sample.view.camera): Offset {
        val projected = checkNotNull(camera.project(point, size.first, size.second)).pixel
        return Offset(projected.x.toFloat(), projected.y.toFloat())
    }

    private fun aimOf(camera: Camera) = Aim(sample.scene, Picking(sample.scene), camera, size, snap = 10f)

    @Test
    fun theCursorTurnsTheViewAboutWhatIsUnderThePointer() {
        // A point on the plate's top face, well inside it.
        val onTop = Vec3(20.0, 10.0, 20.0)
        val pivot = orbitPivot(sample, aim, OrbitAbout.CURSOR, pixel(onTop))
        assertTrue(pivot.distanceTo(onTop) < 0.05, "under the pointer: $pivot")
    }

    /** Report 392: the view's centre is the camera's own target, whatever the pointer is over and whatever the model is. */
    @Test
    fun theViewsCentreIsTheCamerasTargetWhateverThePointerIsOver() {
        val target = sample.view.camera.target
        assertEquals(target, orbitPivot(sample, aim, OrbitAbout.CENTRE), "the view's centre")
        assertEquals(target, orbitPivot(sample, aim, OrbitAbout.CENTRE, pixel(Vec3(20.0, 10.0, 20.0))), "with the pointer on the model")
        assertEquals(target, orbitPivot(sample, aim, OrbitAbout.CENTRE, Offset(4f, 4f)), "with the pointer over nothing")
        // Looking past the model, at nothing: still the target, on no plane and at no middle of the model.
        val past = Camera(Vec3(500.0, 400.0, 300.0), 250.0, yaw = 0.7, pitch = 0.4, projection = Projection.PERSPECTIVE)
        assertEquals(past.target, orbitPivot(sample, aimOf(past), OrbitAbout.CENTRE), "looking past the model")
    }

    /** Report 390: with nothing selected the selection's turning is about the view's centre, not about a point of the model's. */
    @Test
    fun withNothingSelectedTheSelectionTurnsAboutTheViewsCentre() {
        sample.view.select(Selection.Empty)
        val past = Camera(Vec3(500.0, 400.0, 300.0), 250.0, yaw = 0.7, pitch = 0.4, projection = Projection.PERSPECTIVE)
        assertEquals(past.target, orbitPivot(sample, aimOf(past), OrbitAbout.SELECTION, Offset(100f, 100f)), "nothing selected")
    }

    /** The middle of everything picked, worked out once however many frames turn about it, not once a frame. */
    @Test
    fun theSelectionTurnsAboutItsMiddleWorkedOutOnce() {
        sample.view.select(Selection.Faces(sample.scene.faces))
        val whole = sample.scene.bodies.map { it.body.bounds }.reduce { a, b -> a.union(b) }
        val pivot = orbitPivot(sample, aim, OrbitAbout.SELECTION)
        assertTrue(pivot.distanceTo(whole.center) < 1e-6, "the middle of what is picked: $pivot")
        val first = pickedBounds(sample, sample.view.selection)
        assertTrue(first === pickedBounds(sample, sample.view.selection), "the next frame asks nothing again")
    }

    @Test
    fun theCursorOverNothingTurnsAboutTheGroundUnderIt() {
        val at = Offset(4f, size.second - 4f)
        val pivot = orbitPivot(sample, aim, OrbitAbout.CURSOR, at)
        assertEquals(0.0, pivot.z, 1e-9, "on the XY plane: $pivot")
        val back = pixel(pivot)
        assertTrue(abs(back.x - at.x) < 0.5 && abs(back.y - at.y) < 0.5, "and under the pointer: $back")
    }

    /**
     * Report 391: the pointer meets no plane but the ground. Level, above the part, looking along Y, its ray meets neither
     * the ground nor the model: the view turns about the point under the pointer as far off as its centre, which lies on
     * neither the XZ nor the YZ plane the ray passes through.
     */
    @Test
    fun theCursorMeetsNoPlaneButTheGround() {
        // Its centre 50 before the XZ plane, which the pointer's ray goes on through.
        val level = Camera(Vec3(100.0, 50.0, 200.0), 300.0, yaw = -PI / 2, pitch = 0.0, projection = Projection.PERSPECTIVE)
        val at = Offset(size.first * 0.25f, size.second * 0.3f)
        val pivot = orbitPivot(sample, aimOf(level), OrbitAbout.CURSOR, at)
        val back = pixel(pivot, level)
        assertTrue(abs(back.x - at.x) < 0.5 && abs(back.y - at.y) < 0.5, "under the pointer: $back for $at")
        assertEquals(300.0, (pivot - level.eye) dot -level.facing, 1e-6, "as far off as the view's centre")
        assertTrue(abs(pivot.y) > 1.0 && abs(pivot.x) > 1.0, "on neither the XZ nor the YZ plane: $pivot")
    }

    /** Report 391: the pointer meets every volume the view shows, each wherever it is pointed at. */
    @Test
    fun theCursorMeetsEveryVolumeShown() {
        val scene = sample.view.shown
        assertTrue(scene.bodies.size >= 2, "the sample shows several volumes")
        val view = Aim(scene, Picking(scene), sample.view.camera, size, snap = 10f)
        scene.bodies.forEach { body ->
            // A corner of one of its triangles seen from the eye with nothing before it: pointed at there, it is what is met.
            val seen = body.mesh.faces.flatMap { it.positions }.firstOrNull { corner ->
                val (ray, away) = sample.view.camera.sightOf(corner)
                view.picking.hitAt(ray)?.let { (face, distance) -> face.body == body.id && abs(distance - away) < 1e-6 } == true
            }
            checkNotNull(seen) { "no corner of ${body.id} is seen" }
            val pivot = orbitPivot(sample, view, OrbitAbout.CURSOR, pixel(seen))
            assertTrue(pivot.distanceTo(seen) < 0.5, "pointing at ${body.id} at $seen turns about it: $pivot")
        }
    }

    /**
     * Report 393: turned face-on about a point far nearer than the view's target, the view locks parallel with that point
     * where it was and as large as it was, not at the size of what lies as far off as the target.
     */
    @Test
    fun lockingFaceOnKeepsWhatIsTurnedAboutAtItsSize() {
        val nearly = Camera(
            Vec3(0.0, 0.0, -400.0),
            900.0,
            yaw = 0.3,
            pitch = PI / 2 - 0.01,
            projection = Projection.PERSPECTIVE_WITH_ORTHO_FACES,
            orthoWhenFaceOn = true,
            faceOnWithin = 0.05,
        )
        val pivot = Vec3(20.0, 10.0, 20.0)
        val beside = pivot + nearly.right * 10.0
        val before = pixel(beside, nearly) - pixel(pivot, nearly)
        val locked = nearly.lockedAbout(pivot)
        assertTrue(locked.orthographic, "locked, the view is parallel")
        val after = pixel(locked.right * 10.0 + pivot, locked) - pixel(pivot, locked)
        assertEquals(before.getDistance(), after.getDistance(), before.getDistance() * 0.02f, "ten millimetres beside the pivot, in pixels")
        val moved = pixel(pivot, locked) - pixel(pivot, nearly)
        assertTrue(moved.getDistance() < 1f, "the pivot stays where it is: moved $moved")
    }
}
