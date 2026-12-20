package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Vec3
import dittocad.viewport.Camera
import dittocad.viewport.Picking
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The planes through the origin a new sketch is placed on (regression case 493): small squares apart from each other, the
 * same size on the screen at any zoom and with any model, picked where they are drawn, over the part too.
 */
class SketchPlacingTest {
    private val session = Session(SampleModel.document(), SampleModel.TITLE)
    private val size = 800 to 600

    private fun aim(camera: Camera) = Aim(session.scene, Picking(session.scene), camera, size, 8f)

    private fun pixelOf(camera: Camera, point: Vec3) = checkNotNull(camera.project(point, size.first, size.second)).pixel.let {
        Offset(it.x.toFloat(), it.y.toFloat())
    }

    @Test
    fun theOriginPlanesStayTheSameSmallSizeOnTheScreenAtAnyZoom() {
        listOf(50.0, 200.0, 5000.0).forEach { distance ->
            val camera = Camera(Vec3.ZERO, distance, -PI / 2, PI / 2)
            val across = placingSize(camera)
            val (from, to) = pixelOf(camera, Vec3.ZERO) to pixelOf(camera, Vec3.X * across)
            val pixels = (to - from).getDistance()
            assertTrue(pixels in 0.15f * size.second..0.2f * size.second, "at $distance mm the XY plane is $pixels px across")
        }
    }

    @Test
    fun aClickInAnOriginPlanesSquarePicksItWhereItIsNearerThanThePart() {
        val datums = Datums(emptyMap(), DatumReach.of(session))
        // From below the plate, whose bottom is on the XY plane, the plane's square is nearest: it is picked; looking
        // down on the plate's top, its face is in front, and is picked.
        val below = Camera(Vec3.ZERO, 400.0, -PI / 2, -PI / 2 + 1e-3)
        val inside = pixelOf(below, Vec3(1.0, 1.0, 0.0) * (placingSize(below) / 2))
        assertEquals(SketchPlace.OnPlane(OriginPlane.XY), placeAt(aim(below), inside, datums) { true }, "from below")
        val above = Camera(Vec3.ZERO, 400.0, -PI / 2, PI / 2)
        val onTop = pixelOf(above, Vec3(1.0, 1.0, 0.0) * (placingSize(above) / 2))
        assertTrue(placeAt(aim(above), onTop, datums) { true } is SketchPlace.OnFace, "from above, the plate's top")
        // Out of its square, on the other side of the origin, the plane is not there.
        val outside = pixelOf(below, Vec3(-1.0, -1.0, 0.0) * (placingSize(below) / 2))
        assertTrue(placeAt(aim(below), outside, datums) { true } !is SketchPlace.OnPlane, "no plane drawn there")
    }
}
