package dittocad.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.isycat.compose.ditto.DarkColors
import com.isycat.compose.ditto.GridLook
import com.isycat.compose.ditto.gridLine
import com.isycat.compose.ditto.gridX
import com.isycat.compose.ditto.gridY
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.viewport.Camera
import dittocad.viewport.Framing
import dittocad.viewport.GridLines
import dittocad.viewport.GroundCircle
import dittocad.viewport.GroundField
import dittocad.viewport.Projection
import dittocad.viewport.lockedAbout
import dittocad.viewport.lookingAt
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The grid's spacing goes by [Camera.gridDistance] in perspective and parallel views, so turning, panning, looking at
 * another depth or locking face-on never changes it. Its rings are centred on the foot of the looked-at target on the
 * ground, so tilting never changes a ground spot's strength. A frame makes no lines unless the grid changed.
 */
class GridTest {
    private val size = 1200 to 800
    private val style = GridStyle(APART, 1f, Color.Gray, Color.Red, Color.Green)

    private val around = GroundField.of(GroundCircle(40.0, 20.0, 45.0))

    private fun gridOf(camera: Camera, grids: Grids = Grids(), field: GroundField? = around): GridLines =
        checkNotNull(grids.of(Framing(camera, size.first, size.second), style, field))

    private fun stepOf(camera: Camera): Double = gridOf(camera).let { (it.reach / LINES) }

    /**
     * Looked at from below the ground, a box standing on it low in the view, the line of sight through the middle meeting
     * the ground near the eye: the grid shows all the way to where the box stands, not only round where that line meets
     * the ground (a grid of small cells near the eye that stopped short of the box read as a second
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

    /**
     * Turning about a point well above ground from steep to nearly level or looking up keeps the grid spacing unchanged
     * in both perspective and orthographic views, and keeps it on panning and after drag end ([lookingAt]).
     */
    @Test
    fun turningAboutAPointAboveGroundKeepsSpacingInPerspectiveAndOrthographic() {
        for (projection in listOf(Projection.PERSPECTIVE, Projection.ORTHOGRAPHIC)) {
            val grids = Grids()
            val camera = Camera(Vec3(42.3, 23.6, 120.0), 300.0, yaw = 0.4, pitch = 1.2, projection = projection)
            val first = gridOf(camera, grids)
            val firstStep = stepOf(camera)
            for (pitch in listOf(1.1, 0.7, 0.3, 0.1, 0.02, 0.0, -0.3)) {
                val turned = camera.orbitedAbout(camera.target, 0.5, pitch - camera.pitch)
                val grid = gridOf(turned, grids)
                assertEquals(firstStep, grid.reach / LINES, "$projection at pitch $pitch")
                assertTrue(grid.lines === first.lines, "$projection at pitch $pitch makes no new lines")
            }
            assertEquals(1, grids.linesMade, "$projection: one list of lines across the tilt sweep")
            val panned = camera.panned(80.0, -40.0, size.second)
            assertEquals(firstStep, stepOf(panned), "$projection: panning keeps spacing")
            val near = camera.lookingAt(camera.eye + (camera.target - camera.eye) * 0.2)
            val far = camera.lookingAt(camera.eye + (camera.target - camera.eye) * 5.0)
            assertEquals(firstStep, stepOf(near), "$projection: looking nearer on drag end keeps spacing")
            assertEquals(firstStep, stepOf(far), "$projection: looking farther on drag end keeps spacing")
        }
    }

    /** Locking face-on about a pivot at another depth changes distance and projection without jumping the grid. */
    @Test
    fun lockingFaceOnKeepsGridSpacingUnchanged() {
        val degree = PI / 180
        val start = Camera(
            Vec3(40.0, 20.0, 120.0),
            300.0,
            yaw = 0.0,
            pitch = 0.0,
            projection = Projection.PERSPECTIVE_WITH_ORTHO_FACES,
            orthoWhenFaceOn = true,
            faceOnWithin = 5 * degree,
        )
        val pivot = Vec3(140.0, 20.0, 120.0)
        val near = start.orbitedAbout(pivot, 2 * degree, 2 * degree)
        assertTrue(!near.orthographic, "off the face, the view is in perspective")
        val locked = near.lockedAbout(pivot)
        assertTrue(locked.orthographic, "locked, the view is parallel")
        assertTrue(locked.distance < near.distance - 50.0, "locking changes distance to the pivot's depth")
        assertEquals(stepOf(near), stepOf(locked), "grid spacing stays unchanged under face lock")
    }

    /** Rings are centred on the foot of the looked-at point, so tilting never changes a ground spot's line strength. */
    @Test
    fun tiltingTheCameraKeepsTheGridStrengthAtAGroundSpot() {
        val camera = Camera(Vec3(40.0, 20.0, 120.0), 250.0, yaw = 0.3, pitch = 1.2)
        val first = gridOf(camera)
        assertEquals(Vec3(40.0, 20.0, 0.0), first.centre, "centred on the foot of the target")
        val spots = listOf(
            Vec3(40.0, 20.0, 0.0),
            Vec3(80.0, 20.0, 0.0),
            Vec3(120.0, 50.0, 0.0),
            Vec3(170.0, 20.0, 0.0),
            Vec3(-10.0, 20.0, 0.0),
        )
        spots.forEach { spot -> assertTrue(first.shownAt(spot) > 0f, "grid visible at $spot") }
        for (pitch in listOf(1.2, 0.8, 0.4, 0.1, 0.02, 0.0, -0.3)) {
            for (dYaw in listOf(0.0, 0.7, 2.1)) {
                val turned = camera.orbitedAbout(camera.target, dYaw, pitch - camera.pitch)
                val grid = gridOf(turned)
                assertTrue(first.centre.distanceTo(grid.centre) < 1e-9, "pitch $pitch, dYaw $dYaw: ${grid.centre}")
                spots.forEach { spot ->
                    assertEquals(first.shownAt(spot), grid.shownAt(spot), 1e-6f, "shownAt $spot at pitch $pitch")
                    val fades = { of: GridLines -> (0..2).map { level -> of.fadeAt(spot, level) } }
                    fades(first).zip(fades(grid)) { was, now -> assertEquals(was, now, 1e-6f, "fadeAt $spot") }
                }
            }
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
        val (cx, cy) = size.first / 2.0 to size.second / 2.0
        for (projection in listOf(Projection.PERSPECTIVE, Projection.ORTHOGRAPHIC)) {
            val camera = Camera(Vec3(40.0, 20.0, 50.0), 200.0, yaw = 0.3, pitch = 0.6, projection = projection)
            val near = stepOf(camera.zoomed(0.1, cx, cy, size.first, size.second))
            val far = stepOf(camera.zoomed(10.0, cx, cy, size.first, size.second))
            assertTrue(near < stepOf(camera) && stepOf(camera) < far, "$projection: $near, ${stepOf(camera)}, $far")
        }
        val base = Camera(Vec3(40.0, 20.0, 50.0), 200.0, yaw = 0.3, pitch = 0.6, projection = Projection.PERSPECTIVE)
        val settled = base.lookingAt(base.eye + (base.target - base.eye) * 4.0)
        val closer = settled.zoomed(0.2, cx, cy, size.first, size.second)
        val wider = settled.zoomed(5.0, cx, cy, size.first, size.second)
        assertTrue(stepOf(closer) < stepOf(settled) && stepOf(settled) < stepOf(wider), "zoom after lookingAt")
        val small = Camera.framing(Aabb(Vec3.ZERO, Vec3(20.0, 20.0, 20.0)))
        val large = Camera.framing(Aabb(Vec3.ZERO, Vec3(2000.0, 2000.0, 2000.0)))
        assertTrue(stepOf(small) < stepOf(large), "framing sets spacing to the framed size")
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
            assertEquals(0f, grid.shownAt(Vec3(40.0 + 45.0 * 4.1, 20.0, 0.0)), "seen from $distance")
        }
    }

    /** Default opacity uses [GridLook]'s strengths with pastel grid axes and grid line colour. */
    @Test
    fun defaultOpacityUsesGridLookStrengthsAndPastelAxes() {
        val pastel = GridStyle(APART, 1f, DarkColors.gridLine, DarkColors.gridX, DarkColors.gridY)
        assertEquals(GridLook.OPACITY, pastel.opacity)
        val camera = Camera(Vec3(0.0, 0.0, 0.0), 250.0, yaw = 0.4, pitch = 0.7)
        val grid = checkNotNull(Grids().of(Framing(camera, size.first, size.second), pastel, around))
        val expected = setOf(
            DarkColors.gridLine.copy(alpha = GridLook.strong(GridLook.OPACITY)).toArgb(),
            DarkColors.gridLine.copy(alpha = GridLook.thin(GridLook.OPACITY)).toArgb(),
            DarkColors.gridX.copy(alpha = GridLook.axis(GridLook.OPACITY)).toArgb(),
            DarkColors.gridY.copy(alpha = GridLook.axis(GridLook.OPACITY)).toArgb(),
        )
        assertEquals(expected, grid.lines.map { it.argb }.toSet())
    }

    /** At zero opacity, nothing is returned and zero line lists are built. */
    @Test
    fun zeroOpacityReturnsNullAndBuildsNoLines() {
        val grids = Grids()
        val camera = Camera(Vec3(0.0, 0.0, 0.0), 250.0, yaw = 0.4, pitch = 0.7)
        val framing = Framing(camera, size.first, size.second)
        assertNull(grids.of(framing, style.copy(opacity = 0f), around))
        assertNull(grids.of(framing, style.copy(opacity = -0.5f), around))
        assertEquals(0, grids.linesMade, "zero opacity makes no grid lines")
    }

    /** At full opacity, every line (strong, thin and axis) is solid. */
    @Test
    fun fullOpacityDrawsEveryLineSolid() {
        val pastel = GridStyle(APART, 1f, DarkColors.gridLine, DarkColors.gridX, DarkColors.gridY, opacity = 1f)
        val camera = Camera(Vec3(0.0, 0.0, 0.0), 250.0, yaw = 0.4, pitch = 0.7)
        val grid = checkNotNull(Grids().of(Framing(camera, size.first, size.second), pastel, around))
        val expected = setOf(DarkColors.gridLine.toArgb(), DarkColors.gridX.toArgb(), DarkColors.gridY.toArgb())
        assertEquals(expected, grid.lines.map { it.argb }.toSet())
        assertTrue(grid.lines.all { (it.argb ushr 24) == 0xFF }, "every line has alpha 1")
    }

    private companion object {
        const val APART = 28f
        const val LINES = 80
        const val FRAMES = 1000
    }
}

// How much of the grid at least shows where the model stands.
private const val SHOWN = 0.5f
