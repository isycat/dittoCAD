package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Vec3
import dittocad.viewport.Camera
import dittocad.viewport.Picking
import dittocad.viewport.Projection
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What the view turns about: what is at the view's centre, the selection's middle, or what is under the pointer. */
class OrbitAboutTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)
    private val size = 1024 to 768
    private val aim = Aim(sample.scene, Picking(sample.scene), sample.view.camera, size, snap = 10f)

    private fun pixel(point: Vec3): Offset {
        val projected = checkNotNull(sample.view.camera.project(point, size.first, size.second)).pixel
        return Offset(projected.x.toFloat(), projected.y.toFloat())
    }

    @Test
    fun theCursorTurnsTheViewAboutWhatIsUnderThePointer() {
        // A point on the plate's top face, well inside it.
        val onTop = Vec3(20.0, 10.0, 20.0)
        val pivot = orbitPivot(sample, aim, OrbitAbout.CURSOR, pixel(onTop))
        assertTrue(pivot.distanceTo(onTop) < 0.05, "under the pointer: $pivot")
        val centre = orbitPivot(sample, aim, OrbitAbout.CENTRE, pixel(onTop))
        assertEquals(orbitPivot(sample, aim, OrbitAbout.CENTRE), centre, "the view's centre ignores the pointer")
        assertTrue(centre.distanceTo(onTop) > 1.0, "and is somewhere else: $centre")
    }

    @Test
    fun theCursorOverNothingTurnsAboutTheGroundUnderIt() {
        val pivot = orbitPivot(sample, aim, OrbitAbout.CURSOR, Offset(4f, size.second - 4f))
        assertEquals(0.0, pivot.z, 1e-9, "on the XY plane: $pivot")
    }

    @Test
    fun theCentreOverNothingTurnsAboutTheNearestOfTheThreePlanes() {
        // Level, above the part, looking along Y: the centre never meets the XY plane, nor the YZ plane it runs along.
        val level = Camera(Vec3(100.0, 0.0, 200.0), 300.0, yaw = -PI / 2, pitch = 0.0, projection = Projection.PERSPECTIVE)
        val across = Aim(sample.scene, Picking(sample.scene), level, size, snap = 10f)
        val pivot = orbitPivot(sample, across, OrbitAbout.CENTRE)
        assertEquals(0.0, pivot.y, 1e-9, "on the XZ plane: $pivot")
        assertTrue(pivot.distanceTo(Vec3(100.0, 0.0, 200.0)) < 1e-6, "where the centre meets it: $pivot")
        // Turned to look along X from beyond it, the YZ plane is the one met first.
        val alongX = Camera(Vec3(0.0, 300.0, 150.0), 400.0, yaw = 0.0, pitch = 0.1, projection = Projection.PERSPECTIVE)
        val first = orbitPivot(sample, Aim(sample.scene, Picking(sample.scene), alongX, size, snap = 10f), OrbitAbout.CENTRE)
        assertEquals(0.0, first.x, 1e-9, "on the YZ plane, met before the XY plane: $first")
    }
}
