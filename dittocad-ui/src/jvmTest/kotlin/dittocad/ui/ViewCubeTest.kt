package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Vec3
import dittocad.viewport.Camera
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals

/** The view cube's faces, edges and corners, found under the pointer as a user points at them. */
class ViewCubeTest {
    private val size = 104f
    private val front = Camera(Vec3.ZERO, 100.0, 0.0, 0.0).turnedTo(StandardView.FRONT.direction)

    @Test
    fun theMiddleOfTheFaceInFrontIsThatFacesView() {
        assertEquals(CubeView(0, -1, 0), viewAt(front, Offset(size / 2, size / 2), size, size))
    }

    @Test
    fun aFacesCornersAndEdgesAreTheViewsAcrossThem() {
        val half = size / 2
        // The front face spans this far either side of the middle, less a pixel to stay on it.
        val reach = half / sqrt(3f) * CUBE_FILL - 1f
        assertEquals(CubeView(-1, -1, 1), viewAt(front, Offset(half - reach, half - reach), size, size), "top left corner")
        assertEquals(CubeView(1, -1, -1), viewAt(front, Offset(half + reach, half + reach), size, size), "bottom right corner")
        assertEquals(CubeView(0, -1, 1), viewAt(front, Offset(half, half - reach), size, size), "top edge")
        assertEquals(null, viewAt(front, Offset(1f, 1f), size, size), "beyond the cube")
    }

    @Test
    fun fromAboveTheTopFacesTheViewerWithTheFrontAtTheBottom() {
        val top = front.turnedTo(StandardView.TOP.direction)
        assertEquals(CubeView(0, 0, 1), viewAt(top, Offset(size / 2, size / 2), size, size))
        val reach = size / 2 / sqrt(3f) * CUBE_FILL - 1f
        assertEquals(CubeView(0, -1, 1), viewAt(top, Offset(size / 2, size / 2 + reach), size, size), "the front edge is at the bottom")
    }
}
