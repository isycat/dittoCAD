package dittocad.ui

import dittocad.kernel.math.Vec3
import dittocad.viewport.Camera
import dittocad.viewport.DepthOrder
import dittocad.viewport.Look
import dittocad.viewport.Painter
import dittocad.viewport.Projection
import dittocad.viewport.Rgb
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The sample part with its plate 40 thick, seen in parallel straight along an axis (owner report 108): the hole stops
 * 30 up inside the plate, and its rim there, behind the plate's sides, shows nowhere on them; the plate's top edge,
 * in view, is drawn its full width.
 */
class EdgesAlongAnAxisTest {
    private val session = Session(SampleModel.document().withParameter("thickness", "40 mm"), SampleModel.TITLE)
    private val painter = Painter(DepthOrder.of(session.scene))
    private val width = 800
    private val height = 600

    // Thick enough that a line's solid middle covers the pixel either side of it.
    private val look = Look(emptyList(), Rgb(0, 0, 0), LINE)

    // From the front, the back and the left the rim is behind the plate; each with the plate's top edge nearest the eye.
    private val sides = mapOf(
        Vec3(0.0, -1.0, 0.0) to Vec3(35.0, 0.0, 40.0),
        Vec3(0.0, 1.0, 0.0) to Vec3(35.0, 40.0, 40.0),
        Vec3(-1.0, 0.0, 0.0) to Vec3(0.0, 20.0, 40.0),
    )

    private fun views(direction: Vec3): List<Camera> = listOf(Projection.ORTHOGRAPHIC, Projection.PERSPECTIVE_WITH_ORTHO_FACES)
        .map { session.view.camera.copy(projection = it).turnedTo(direction) }

    @Test
    fun theHolesRimBehindThePlateShowsNowhereOnIt() {
        // The rim's half inside the plate, short of where it meets the plate's side.
        val rim = (1 until RIM_STEPS).map { step ->
            val turn = PI / 2 + PI * step / RIM_STEPS
            Vec3(70.0 + 8.0 * cos(turn), 20.0 + 8.0 * sin(turn), 30.0)
        }
        sides.keys.flatMap(::views).forEach { camera ->
            assertTrue(camera.orthographic)
            val shown = paint(camera)
            rim.flatMap { either(camera, it) }.forEach { (x, y) ->
                assertTrue(shown[y * width + x] != STROKE, "from ${camera.facing}: the hidden rim shows at ($x, $y), over the plate")
            }
        }
    }

    @Test
    fun thePlatesTopEdgeIsDrawnItsFullWidth() {
        sides.forEach { (direction, middle) ->
            views(direction).forEach { camera ->
                val shown = paint(camera)
                either(camera, middle).forEach { (x, y) ->
                    val drawn = shown[y * width + x] == STROKE
                    assertTrue(drawn, "from ${camera.facing}: the top edge is drawn at ($x, $y), on both sides of it")
                }
            }
        }
    }

    /** The pixels a line along the screen's x through [point] passes between: the one above it and the one below. */
    private fun either(camera: Camera, point: Vec3): List<Pair<Int, Int>> {
        val pixel = checkNotNull(camera.project(point, width, height)).pixel
        val row = floor(pixel.y - HALF).toInt()
        return listOf(floor(pixel.x).toInt() to row, floor(pixel.x).toInt() to row + 1)
    }

    /** The image as painted, in order and with no depth test: each pixel a face's id, or [STROKE] under a line's solid middle. */
    private fun paint(camera: Camera): IntArray {
        val painted = painter.paint(camera, width, height, look)
        val ids = IntArray(width * height)
        painted.faces.forEachIndexed { t, face ->
            val xs = DoubleArray(CORNERS) { painted.positions[(t * CORNERS + it) * 2].toDouble() }
            val ys = DoubleArray(CORNERS) { painted.positions[(t * CORNERS + it) * 2 + 1].toDouble() }
            val opaque = (0 until CORNERS).all { painted.colors[t * CORNERS + it] ushr ALPHA_SHIFT == OPAQUE }
            when {
                face != 0 -> fill(ids, xs, ys, face)
                opaque -> fill(ids, xs, ys, STROKE)
            }
        }
        return ids
    }

    private fun fill(ids: IntArray, xs: DoubleArray, ys: DoubleArray, id: Int) {
        val area = (xs[1] - xs[0]) * (ys[2] - ys[0]) - (ys[1] - ys[0]) * (xs[2] - xs[0])
        if (area == 0.0) return
        val columns = max(0, xs.min().toInt())..min(width - 1, xs.max().toInt() + 1)
        val rows = max(0, ys.min().toInt())..min(height - 1, ys.max().toInt() + 1)
        rows.forEach { y -> columns.filter { x -> inside(xs, ys, area, x + HALF, y + HALF) }.forEach { x -> ids[y * width + x] = id } }
    }

    private fun inside(xs: DoubleArray, ys: DoubleArray, area: Double, px: Double, py: Double): Boolean = (0 until CORNERS).all { k ->
        val next = (k + 1) % CORNERS
        ((xs[next] - xs[k]) * (py - ys[k]) - (ys[next] - ys[k]) * (px - xs[k])) * area >= 0.0
    }

    private companion object {
        const val LINE = 3.0
        const val STROKE = -1
        const val RIM_STEPS = 12
        const val HALF = 0.5
        const val CORNERS = 3
        const val ALPHA_SHIFT = 24
        const val OPAQUE = 0xFF
    }
}
