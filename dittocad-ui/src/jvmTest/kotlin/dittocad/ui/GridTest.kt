package dittocad.ui

import androidx.compose.ui.graphics.Color
import dittocad.kernel.math.Vec3
import dittocad.viewport.Camera
import dittocad.viewport.Framing
import dittocad.viewport.GridLines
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

    private fun gridOf(camera: Camera, grids: Grids = Grids()): GridLines = grids.of(Framing(camera, size.first, size.second), style)

    private fun stepOf(camera: Camera): Double = gridOf(camera).let { (it.reach / LINES) }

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
