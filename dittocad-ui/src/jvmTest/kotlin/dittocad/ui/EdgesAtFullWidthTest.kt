package dittocad.ui

import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Vec3
import dittocad.viewport.Camera
import dittocad.viewport.DepthOrder
import dittocad.viewport.Look
import dittocad.viewport.Painter
import dittocad.viewport.Picking
import dittocad.viewport.Projection
import dittocad.viewport.Rgb
import kotlin.math.max
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Every edge where two faces meet is drawn over both, at its full width, from every side it is seen (owner reports 95
 * and 158): the line's solid middle covers each seen point of every straight edge of the sample, in perspective and in
 * parallel, from each corner and along each axis, even where one of its faces is turned away from the eye.
 */
class EdgesAtFullWidthTest {
    private val session = Session(SampleModel.document(), SampleModel.TITLE)
    private val painter = Painter(DepthOrder.of(session.scene))
    private val picking = Picking(session.scene)

    // Thick enough that a line's solid middle covers the pixel a point of it is in.
    private val look = Look(emptyList(), Rgb(0, 0, 0), LINE)

    private val views: List<Camera> = buildList {
        val base = session.view.camera
        val corners = listOf(-1.0, 1.0).flatMap { x -> listOf(-1.0, 1.0).flatMap { y -> listOf(-1.0, 1.0).map { z -> Vec3(x, y, z) } } }
        corners.forEach { corner ->
            listOf(Projection.PERSPECTIVE, Projection.ORTHOGRAPHIC).forEach {
                add(base.copy(projection = it).turnedTo(corner.normalized()))
            }
        }
        listOf(Vec3.X, -Vec3.X, Vec3.Y, -Vec3.Y, Vec3.Z, -Vec3.Z).forEach { add(base.turnedTo(it)) }
    }

    @Test
    fun everySeenPointOfEveryStraightEdgeIsUnderItsLine() {
        val missed = views.flatMap { camera ->
            val aim = Aim(session.scene, picking, camera, WIDTH to HEIGHT, SNAP)
            val shown = paint(camera)
            session.scene.bodies.flatMap { body -> body.body.edges.filter { it.curve is Line } }.flatMap { edge ->
                val (a, b) = edge.startVertex.position to edge.endVertex.position
                (1 until STEPS).map { a + (b - a) * (it.toDouble() / STEPS) }.filter(aim::visible).mapNotNull { point ->
                    val pixel = checkNotNull(camera.project(point, WIDTH, HEIGHT)).pixel
                    val (x, y) = pixel.x.toInt() to pixel.y.toInt()
                    val inside = x in 0 until WIDTH && y in 0 until HEIGHT
                    "$point from ${camera.facing}".takeIf { inside && shown[y * WIDTH + x] != STROKE }
                }
            }
        }
        assertEquals(emptyList(), missed, "points of edges seen but covered by a face")
    }

    /** The image as painted, in order and with no depth test: each pixel a face's id, or [STROKE] under a line's solid middle. */
    private fun paint(camera: Camera): IntArray {
        val painted = painter.paint(camera, WIDTH, HEIGHT, look)
        val ids = IntArray(WIDTH * HEIGHT)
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
        val columns = max(0, xs.min().toInt())..min(WIDTH - 1, xs.max().toInt() + 1)
        val rows = max(0, ys.min().toInt())..min(HEIGHT - 1, ys.max().toInt() + 1)
        rows.forEach { y -> columns.filter { x -> inside(xs, ys, area, x + HALF, y + HALF) }.forEach { x -> ids[y * WIDTH + x] = id } }
    }

    private fun inside(xs: DoubleArray, ys: DoubleArray, area: Double, px: Double, py: Double): Boolean = (0 until CORNERS).all { k ->
        val next = (k + 1) % CORNERS
        ((xs[next] - xs[k]) * (py - ys[k]) - (ys[next] - ys[k]) * (px - xs[k])) * area >= 0.0
    }

    private companion object {
        const val WIDTH = 800
        const val HEIGHT = 600
        const val SNAP = 10f
        const val LINE = 3.0
        const val STEPS = 10
        const val STROKE = -1
        const val HALF = 0.5
        const val CORNERS = 3
        const val ALPHA_SHIFT = 24
        const val OPAQUE = 0xFF
    }
}
