package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runComposeUiTest
import dittocad.kernel.math.Vec3
import dittocad.viewport.Camera
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The view cube's faces, edges and corners, found under the pointer as a user points at them, and its turn arrows. */
@OptIn(ExperimentalTestApi::class)
class ViewCubeTest {
    private val size = 104f
    private val front = Camera(Vec3.ZERO, 100.0, 0.0, 0.0).turnedTo(StandardView.FRONT.direction)
    private val top = front.turnedTo(StandardView.TOP.direction)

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
        assertEquals(CubeView(0, 0, 1), viewAt(top, Offset(size / 2, size / 2), size, size))
        val reach = size / 2 / sqrt(3f) * CUBE_FILL - 1f
        assertEquals(CubeView(0, -1, 1), viewAt(top, Offset(size / 2, size / 2 + reach), size, size), "the front edge is at the bottom")
    }

    @Test
    fun aClickOnTheViewAlreadyShownTurnsToTheOppositeOne() {
        assertEquals(CubeView(0, 1, 0), lookFrom(front, CubeView(0, -1, 0)), "front again is the back")
        assertEquals(CubeView(0, 0, 1), lookFrom(front, CubeView(0, 0, 1)), "another face is that face")
        assertEquals(CubeView(0, 0, -1), lookFrom(top, CubeView(0, 0, 1)), "top again is the bottom")
        val corner = front.turnedTo(CubeView(1, -1, 1).direction)
        assertEquals(CubeView(-1, 1, -1), lookFrom(corner, CubeView(1, -1, 1)), "a corner again is the corner opposite")
        assertEquals(CubeView(0, -1, 0), lookFrom(front.orbited(0.01, 0.0), CubeView(0, -1, 0)), "turned off it, it is that view again")
    }

    @Test
    fun theTopAndBottomKeepTheTurnToTheNearestQuarter() {
        // Looking from above the right, a little towards the back: the right side comes to the bottom of the screen.
        val seen = Camera(Vec3.ZERO, 100.0, yaw = 0.3, pitch = 0.6)
        val above = seen.turnedTo(Vec3.Z)
        assertEquals(0.0, above.yaw)
        assertEquals(1.0, above.up dot Vec3(-1.0, 0.0, 0.0), 1e-12, "+X at the bottom, so -X is up")
        assertTrue((seen.up dot above.up) > 0, "the screen's up turns the least way")
        assertEquals(PI / 2, seen.copy(yaw = 2.0).turnedTo(Vec3.Z).yaw, "the nearest quarter to 2 radians")
        assertEquals(0.0, Camera(Vec3.ZERO, 100.0, yaw = 0.3, pitch = -0.6).turnedTo(-Vec3.Z).yaw, "from below as from above")
        assertEquals(-PI / 2, front.turnedTo(Vec3.Z).yaw, "from the front, the front stays at the bottom")
    }

    @Test
    fun theArrowsAreFoundOnlyWhileShown() {
        fun arc(degrees: Double) = arcPoint(size, size, degrees)
        assertEquals(CubeSpin.ANTICLOCKWISE, spinAt(arc(66.0), size, size, shown = true))
        assertEquals(CubeSpin.CLOCKWISE, spinAt(arc(24.0), size, size, shown = true))
        assertNull(spinAt(arc(66.0), size, size, shown = false), "hidden, they are not there to click")
        assertNull(spinAt(arc(150.0), size, size, shown = true), "only by the top right")
        assertNull(spinAt(Offset(size / 2, size / 2), size, size, shown = true), "the cube itself is not an arrow")
    }

    @Test
    fun eachArrowTurnsTheViewTheWayItPointsAQuarterTurn() {
        // How far round the screen, anticlockwise, the X axis is drawn: the view turning anticlockwise turns what it
        // shows clockwise on the screen, as turning a camera does (owner report 159).
        fun xAngle(camera: Camera) = camera.onScreen(Vec3.X).let { atan2(it.y, it.x) }
        val bottom = front.turnedTo(-Vec3.Z)
        for (camera in listOf(top, bottom)) {
            CubeSpin.entries.forEach { spin ->
                val turned = camera.spun(spin.quarters(camera))
                val by = (xAngle(turned) - xAngle(camera) + 3 * PI) % (2 * PI) - PI
                assertEquals(-spin.onScreen * PI / 2, by, 1e-9, "$spin from ${if (camera == top) "above" else "below"}")
            }
        }
    }

    @Test
    fun theArrowsShowWhileThePointerIsOverTheCubeAndTurnTheView() = runComposeUiTest {
        val asked = mutableListOf<Int>()
        val turned = mutableListOf<CubeView>()
        setContent { ViewCube(top, { turned += it }, { asked += it }) }
        val cube = onNodeWithTag(VIEW_CUBE)
        cube.performMouseInput {
            val at = arcPoint(width.toFloat(), height.toFloat(), degrees = 60.0)
            moveTo(center)
            moveTo(at)
            click(at)
        }
        assertEquals(listOf(CubeSpin.ANTICLOCKWISE.quarters(top)), asked)
        cube.performMouseInput { click(center) }
        assertEquals(listOf(CubeView(0, 0, -1)), turned, "the top again turns to the bottom")
    }
}

/** The point of the turn arrows' arc [degrees] round from the right, on a cube drawn [width] by [height]. */
private fun arcPoint(width: Float, height: Float, degrees: Double): Offset {
    val radians = degrees * PI / 180
    val radius = minOf(width, height) / 2 * 0.78f
    return Offset(width / 2 + radius * cos(radians).toFloat(), height / 2 - radius * sin(radians).toFloat())
}
