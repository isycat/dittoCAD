package dittocad.ui

import androidx.compose.ui.graphics.Color
import dittocad.kernel.math.Vec3
import dittocad.viewport.Camera
import dittocad.viewport.Framing
import dittocad.viewport.GridLines
import dittocad.viewport.GroundCircle
import dittocad.viewport.GroundField
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The grid's spacing hangs only on how far the camera is from the ground along the line of sight through the middle of
 * the view: the same view has the same grid however it was come to, and turning about where that line meets the ground
 * keeps it. A frame makes no lines unless the grid changed.
 */
class GridTest {
    private val size = 1200 to 800
    private val style = GridStyle(APART, 1f, Color.Gray, Color.Red, Color.Green)

    private val around = GroundField.of(GroundCircle(40.0, 20.0, 45.0))

    private fun gridOf(camera: Camera, grids: Grids = Grids(), field: GroundField? = around): GridLines =
        grids.of(Framing(camera, size.first, size.second), style, field)

    private fun stepOf(camera: Camera): Double = gridOf(camera).let { (it.reach / LINES) }

    /**
     * Looked at from below the ground, a box standing on it low in the view, the line of sight through the middle meeting
     * the ground near the eye: the grid shows all the way to where the box stands, not only round where that line meets
     * the ground (owner, 2026-11-24: a grid of small cells near the eye that stopped short of the box read as a second
     * plane somewhere else, and the right one came back only once the view was turned further down).
     */
    @Test
    fun fromBelowTheGroundTheGridReachesWhereTheModelStands() {
        val footprint =
            listOf(Vec3(0.0, 0.0, 0.0), Vec3(80.0, 0.0, 0.0), Vec3(0.0, 40.0, 0.0), Vec3(80.0, 40.0, 0.0), Vec3(40.0, 20.0, 0.0))
        for (pitch in listOf(-0.3, -0.4, -0.5, -0.6)) {
            for (yaw in listOf(0.3, 1.0, 2.2)) {
                val camera = Camera(target = Vec3(40.0, 20.0, 60.0), distance = 250.0, yaw = yaw, pitch = pitch)
                assertTrue(camera.eye.z < 0, "the eye is below the ground: ${camera.eye}")
                val grid = gridOf(camera)
                footprint.filter { point -> camera.project(point, size.first, size.second)?.pixel?.let { inView(it.x, it.y) } == true }
                    .forEach { point ->
                        val shown = grid.shownAt(point)
                        assertTrue(shown >= SHOWN, "pitch $pitch, yaw $yaw: the grid shows $shown at $point, where the box stands")
                    }
            }
        }
    }

    private fun inView(x: Double, y: Double) = x in 0.0..size.first.toDouble() && y in 0.0..size.second.toDouble()

    /** Two cameras at one place looking one way, one turning about a point near it, one about a point far off. */
    @Test
    fun theSameViewHasTheSameGridHoweverItWasComeTo() {
        val near = Camera(Vec3(41.3, -28.7, 0.0), 150.0, yaw = 0.4, pitch = 0.5)
        val far = near.copy(target = near.eye + (near.target - near.eye) * 7.0, distance = near.distance * 7.0)
        assertTrue(near.eye.distanceTo(far.eye) < 1e-9, "one place: ${near.eye}, ${far.eye}")
        val (a, b) = gridOf(near) to gridOf(far)
        assertEquals(a.reach, b.reach, "one spacing")
        assertTrue(a.centre.distanceTo(b.centre) < 1e-9, "fading from one place: ${a.centre}, ${b.centre}")
        assertEquals(a.lines.size, b.lines.size, "as many lines")
        a.lines.zip(b.lines).forEach { (p, q) ->
            val same = p.from.distanceTo(q.from) < 1e-9 && p.to.distanceTo(q.to) < 1e-9 && p.argb == q.argb
            assertTrue(same, "one line: ${p.from}, ${q.from}")
        }
    }

    /** Turned round about where the middle of the view meets the ground, the spacing stays, and no lines are made again. */
    @Test
    fun orbitingAboutWhereTheViewMeetsTheGroundKeepsTheGridAndMakesNoLines() {
        val grids = Grids()
        val camera = Camera(Vec3(12.3, 33.6, 0.0), 300.0, yaw = 0.2, pitch = 0.6)
        val first = gridOf(camera, grids)
        repeat(FRAMES) { frame ->
            val turned = camera.orbitedAbout(camera.target, frame * 0.01, ((frame % 40) - 20) * 0.01)
            val grid = gridOf(turned, grids)
            assertEquals(first.reach, grid.reach, "the spacing turned ${frame * 0.01}")
            assertTrue(grid.lines === first.lines, "no new lines at frame $frame")
        }
        assertEquals(1, grids.linesMade, "one list of lines for $FRAMES frames turning")
    }

    @Test
    fun zoomingInMakesItFinerAndOutCoarser() {
        val camera = Camera(Vec3.ZERO, 200.0, yaw = 0.3, pitch = 0.6)
        val near = stepOf(camera.copy(distance = 20.0))
        val far = stepOf(camera.copy(distance = 2000.0))
        assertTrue(near < stepOf(camera) && stepOf(camera) < far, "$near, ${stepOf(camera)}, $far")
    }

    /** Not round the parts, it falls with the square of how far it is from right under the camera, to nothing at its reach. */
    @Test
    fun withNoFieldItFallsOffFromUnderTheCamera() {
        val grid = gridOf(Camera(Vec3(12.0, 5.0, 0.0), 300.0, yaw = 0.4, pitch = 0.7), field = null)
        val eye = Camera(Vec3(12.0, 5.0, 0.0), 300.0, yaw = 0.4, pitch = 0.7).eye
        assertEquals(Vec3(eye.x, eye.y, 0.0), grid.centre)
        fun at(share: Double) = grid.shownAt(grid.centre + Vec3.X * (grid.reach * share))
        assertEquals(1f, at(0.0))
        assertEquals(0.75f, at(0.5), 1e-4f)
        assertEquals(0f, at(1.0), 1e-4f)
        assertEquals(0f, at(3.0), "nothing beyond")
    }

    /** Round a part it ends where the part's field does, however far off it is seen from. */
    @Test
    fun roundAPartItEndsWithItsField() {
        for (distance in listOf(200.0, 2000.0)) {
            val grid = gridOf(Camera(Vec3(40.0, 20.0, 0.0), distance, yaw = 0.4, pitch = 0.7))
            assertTrue(grid.shownAt(Vec3(140.0, 20.0, 0.0)) > SHOWN, "seen from $distance")
            assertEquals(0f, grid.shownAt(Vec3(40.0 + 45.0 * 8.1, 20.0, 0.0)), "seen from $distance")
        }
    }

    /** Looking up, or level, the grid is still spaced by how far the line of sight is from the ground, and bounded. */
    @Test
    fun lookingLevelOrUpTheSpacingIsBounded() {
        val level = Camera(Vec3(0.0, 0.0, 10.0), 200.0, yaw = -PI / 2, pitch = 0.0)
        val up = level.copy(pitch = -0.3)
        assertTrue(stepOf(level).isFinite() && stepOf(up).isFinite(), "${stepOf(level)}, ${stepOf(up)}")
        assertTrue(stepOf(up) <= stepOf(level), "tilted further off level is nearer: ${stepOf(up)}, ${stepOf(level)}")
    }

    private companion object {
        const val APART = 28f
        const val LINES = 80
        const val FRAMES = 1000
    }
}

// How much of the grid at least shows where the model stands.
private const val SHOWN = 0.5f
