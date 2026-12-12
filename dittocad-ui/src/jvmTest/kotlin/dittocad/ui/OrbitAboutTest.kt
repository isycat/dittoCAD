package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Vec3
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.Camera
import dittocad.viewport.Picking
import dittocad.viewport.Projection
import dittocad.viewport.lockedAbout
import kotlinx.coroutines.runBlocking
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
    private val pickables = Pickables(sample.scene).also { runBlocking { it.warm() } }

    private fun pixel(point: Vec3, camera: Camera = sample.view.camera): Offset {
        val projected = checkNotNull(camera.project(point, size.first, size.second)).pixel
        return Offset(projected.x.toFloat(), projected.y.toFloat())
    }

    // Looking away from the model: none of it drawn.
    private val lookingAway = Camera(Vec3(5000.0, 0.0, 0.0), 300.0, yaw = PI, pitch = 0.0, projection = Projection.PERSPECTIVE)

    private fun aimOf(camera: Camera) = Aim(sample.scene, Picking(sample.scene), camera, size, snap = 10f)

    @Test
    fun theCursorTurnsTheViewAboutWhatIsUnderThePointer() {
        // A point on the plate's top face, well inside it.
        val onTop = Vec3(20.0, 10.0, 20.0)
        val pivot = orbitPivot(sample, aim, pickables, OrbitAbout.CURSOR, pixel(onTop))
        assertTrue(pivot.distanceTo(onTop) < 0.05, "under the pointer: $pivot")
    }

    /** Report 392: the view's centre is the camera's own target, whatever the pointer is over and whatever the model is. */
    @Test
    fun theViewsCentreIsTheCamerasTargetWhateverThePointerIsOver() {
        val target = sample.view.camera.target
        assertEquals(target, orbitPivot(sample, aim, pickables, OrbitAbout.CENTRE), "the view's centre")
        val onModel = orbitPivot(sample, aim, pickables, OrbitAbout.CENTRE, pixel(Vec3(20.0, 10.0, 20.0)))
        assertEquals(target, onModel, "with the pointer on the model")
        assertEquals(target, orbitPivot(sample, aim, pickables, OrbitAbout.CENTRE, Offset(4f, 4f)), "with the pointer over nothing")
        // Looking past the model, at nothing: still the target, on no plane and at no middle of the model.
        val past = Camera(Vec3(500.0, 400.0, 300.0), 250.0, yaw = 0.7, pitch = 0.4, projection = Projection.PERSPECTIVE)
        assertEquals(past.target, orbitPivot(sample, aimOf(past), pickables, OrbitAbout.CENTRE), "looking past the model")
    }

    /** With nothing selected the selection's turning falls back to the pointer's, which with nothing drawn falls back to the view's centre. */
    @Test
    fun withNothingSelectedTheSelectionTurnsAsThePointerDoes() {
        sample.view.select(Selection.Empty)
        val onTop = Vec3(20.0, 10.0, 20.0)
        val pivot = orbitPivot(sample, aim, pickables, OrbitAbout.SELECTION, pixel(onTop))
        assertTrue(pivot.distanceTo(onTop) < 0.05, "nothing selected, the pointer on the model: $pivot")
        val away = orbitPivot(sample, aimOf(lookingAway), pickables, OrbitAbout.SELECTION, Offset(100f, 100f))
        assertEquals(lookingAway.target, away, "and with nothing drawn")
        assertEquals(sample.view.camera.target, orbitPivot(sample, aim, pickables, OrbitAbout.SELECTION), "and with no pointer")
    }

    /** The middle of everything picked, worked out once however many frames turn about it, not once a frame. */
    @Test
    fun theSelectionTurnsAboutItsMiddleWorkedOutOnce() {
        sample.view.select(Selection.Faces(sample.scene.faces))
        val whole = sample.scene.bodies.map { it.body.bounds }.reduce { a, b -> a.union(b) }
        val pivot = orbitPivot(sample, aim, pickables, OrbitAbout.SELECTION)
        assertTrue(pivot.distanceTo(whole.center) < 1e-6, "the middle of what is picked: $pivot")
        val first = pickedBounds(sample, sample.view.selection)
        assertTrue(first === pickedBounds(sample, sample.view.selection), "the next frame asks nothing again")
    }

    /**
     * The pointer over no volume but nearer the model than the origin turns the view about the point of the model drawn
     * nearest it, not the origin, though the origin is in view, nor the view's centre: found nearest first in the trees
     * of the model's edges, a few looks whatever the model's size.
     */
    @Test
    fun theCursorBesideTheModelTurnsAboutTheNearestPointOfIt() {
        val origin = pixel(Vec3.ZERO)
        assertTrue(origin.x in 0f..size.first.toFloat() && origin.y in 0f..size.second.toFloat(), "the origin is in view")
        val middle = sample.scene.bodies.map { it.body.bounds }.reduce { a, b -> a.union(b) }.center
        // The model's corner drawn furthest from its middle: on its outline, nothing beyond it.
        val corner = sample.scene.corners.map { it.second }.maxBy { (pixel(it) - pixel(middle)).getDistance() }
        val away = (pixel(corner) - pixel(middle)).let { it / it.getDistance() }
        val beside = pixel(corner) + away * BESIDE
        val ray = sample.view.camera.ray(beside.x.toDouble(), beside.y.toDouble(), size.first, size.second)
        assertEquals(null, aim.picking.hitAt(ray), "the pointer is over no volume")
        assertTrue((origin - beside).getDistance() > BESIDE + 1f, "the origin is drawn further from the pointer than the model")
        val pivot = orbitPivot(sample, aim, pickables, OrbitAbout.CURSOR, beside)
        assertTrue(pivot != Vec3.ZERO, "not the origin")
        assertTrue(pivot != sample.view.camera.target, "not the view's centre")
        val drawn = (pixel(pivot) - beside).getDistance()
        assertTrue(drawn <= BESIDE + 1f, "drawn $drawn pixels from the pointer, the model's corner $BESIDE: $pivot")
        val bounds = sample.scene.bodies.map { it.body.bounds }.reduce { a, b -> a.union(b) }
        assertTrue(bounds.contains(pivot, 1e-6), "on the model: $pivot")
    }

    /**
     * The pointer over no volume, with the origin of what is opened in view and drawn nearer it than any of the model,
     * turns the view about that origin, about the world's vertical through it, never rolled (owner, 2026-11-26).
     */
    @Test
    fun theCursorOverNothingTurnsAboutTheOriginInView() {
        // A block standing well clear of the origin.
        val block = ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm", origin = listOf("100 mm", "100 mm", "0 mm"))
        val away = Session(Part().adding("block", block).first, "away")
        val camera = Camera(Vec3(50.0, 50.0, 0.0), 400.0, yaw = 0.6, pitch = 0.5, projection = Projection.PERSPECTIVE)
        val view = Aim(away.scene, Picking(away.scene), camera, size, snap = 10f)
        val origin = pixel(Vec3.ZERO, camera)
        assertTrue(origin.x in 0f..size.first.toFloat() && origin.y in 0f..size.second.toFloat(), "the origin is in view")
        val nothing = origin + Offset(2f, 2f)
        val ray = camera.ray(nothing.x.toDouble(), nothing.y.toDouble(), size.first, size.second)
        assertEquals(null, view.picking.hitAt(ray), "the pointer is over no volume")
        val picks = Pickables(away.scene).also { runBlocking { it.warm() } }
        assertTrue(picks.nearestDrawnTo(nothing, view) != null, "the model is drawn")
        val pivot = orbitPivot(away, view, picks, OrbitAbout.CURSOR, nothing)
        assertEquals(Vec3.ZERO, pivot, "about the origin")
        val turned = camera.orbitedAbout(pivot, 0.4, 0.2)
        assertTrue(pixel(Vec3.ZERO, turned).let { (it - origin).getDistance() < 0.01f }, "the origin stays where it is")
        assertTrue(abs(turned.right.z) < 1e-9, "never rolled: the screen's right stays level")
    }

    /** With nothing of the model drawn at all, the pointer turns the view about its centre. */
    @Test
    fun theCursorWithNothingDrawnTurnsAboutTheViewsCentre() {
        val pivot = orbitPivot(sample, aimOf(lookingAway), pickables, OrbitAbout.CURSOR, Offset(100f, 100f))
        assertEquals(lookingAway.target, pivot, "looking away")
    }

    /** Report 391: the pointer meets every volume the view shows, each wherever it is pointed at. */
    @Test
    fun theCursorMeetsEveryVolumeShown() {
        val scene = sample.view.shown
        assertTrue(scene.bodies.size >= 2, "the sample shows several volumes")
        val view = Aim(scene, Picking(scene), sample.view.camera, size, snap = 10f)
        val viewPicks = Pickables(scene).also { runBlocking { it.warm() } }
        scene.bodies.forEach { body ->
            // The middle of one of its triangles seen from the eye with nothing before it, clear of every edge: pointed at
            // there, it is what is met.
            val middles = body.mesh.faces.flatMap { face ->
                face.triangles.toList().chunked(3).map { (a, b, c) ->
                    (face.positions[a] + face.positions[b] + face.positions[c]) *
                        (1.0 / 3)
                }
            }
            val seen = middles.firstOrNull { corner ->
                val (ray, away) = sample.view.camera.sightOf(corner)
                view.picking.hitAt(ray)?.let { (face, distance) -> face.body == body.id && abs(distance - away) < 1e-6 } == true
            }
            checkNotNull(seen) { "no corner of ${body.id} is seen" }
            val pivot = orbitPivot(sample, view, viewPicks, OrbitAbout.CURSOR, pixel(seen))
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

    private companion object {
        // How far beside the model's corner, in pixels, the pointer is.
        const val BESIDE = 30f
    }
}
