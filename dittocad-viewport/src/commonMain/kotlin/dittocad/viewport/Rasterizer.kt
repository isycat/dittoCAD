package dittocad.viewport

import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.EdgePolyline
import dittocad.kernel.mesh.FaceMesh
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** A rendered image with, per pixel, the face it shows (0 for none) and that face's depth. */
class RenderedFrame(val width: Int, val height: Int, val colors: IntArray, val ids: IntArray, val depth: DoubleArray) {
    fun idAt(x: Int, y: Int): Int = if (x in 0 until width && y in 0 until height) ids[y * width + x] else 0
}

/**
 * The viewport's reference renderer, on the CPU: shaded faces, visible edges and an identity buffer for picking. It
 * runs everywhere the model does, headless included, and is what a GPU renderer's output is compared with.
 */
class Rasterizer(private val background: Rgb = BACKGROUND, private val edgeColor: Rgb = EDGES) {
    fun render(scene: Scene, camera: Camera, width: Int, height: Int): RenderedFrame {
        val pixels = width * height
        val frame =
            RenderedFrame(
                width,
                height,
                IntArray(pixels) {
                    background.argb()
                },
                IntArray(pixels),
                DoubleArray(pixels) { Double.MAX_VALUE },
            )
        val pass = Pass(frame, camera)
        for (body in scene.bodies) {
            for (face in body.mesh.faces) {
                pass.face(face, body.colorOf(face.face), scene.idOf(FaceKey(body.id, face.face)))
            }
            body.mesh.edges.forEach(pass::edge)
        }
        return frame
    }

    /** A projected triangle being filled, with its signed screen area, colour and face id. */
    private class Triangle(val corners: List<Projected>, val area: Double, val argb: Int, val id: Int)

    /** One frame being drawn from one camera. */
    private inner class Pass(private val frame: RenderedFrame, private val camera: Camera) {
        private val light = (camera.eye - camera.target).normalized()

        private val orthographic = camera.orthographic

        private fun project(p: Vec3) = camera.project(p, frame.width, frame.height)

        /**
         * The depth [weights] of the way between [depths] on the screen: in perspective depth's reciprocal runs evenly
         * across the screen, in a parallel view depth itself.
         */
        private fun between(depths: List<Double>, weights: List<Double>): Double = if (orthographic) {
            depths.zip(weights).sumOf { (depth, weight) -> depth * weight }
        } else {
            1.0 / depths.zip(weights).sumOf { (depth, weight) -> weight / depth }
        }

        fun face(face: FaceMesh, color: Rgb, id: Int) {
            val projected = face.positions.map(::project)
            for (t in face.triangles.indices step TRIANGLE) {
                val corners = (0 until TRIANGLE).map { face.triangles[t + it] }
                val points = corners.mapNotNull { projected[it] }
                if (points.size < TRIANGLE) continue
                val normal = corners.map { face.normals[it] }.reduce(Vec3::plus).normalized()
                fill(points, color.argb(AMBIENT + DIFFUSE * abs(normal dot light)), id)
            }
        }

        fun edge(edge: EdgePolyline) {
            edge.points.map(::project).zipWithNext().forEach { (a, b) -> if (a != null && b != null) line(a, b) }
        }

        private fun fill(points: List<Projected>, argb: Int, id: Int) {
            val (a, b, c) = points
            val area = signedArea(a.pixel, b.pixel, c.pixel)
            if (area == 0.0) return
            val minX = max(0, floor(minOf(a.pixel.x, b.pixel.x, c.pixel.x)).toInt())
            val maxX = min(frame.width - 1, ceil(maxOf(a.pixel.x, b.pixel.x, c.pixel.x)).toInt())
            val minY = max(0, floor(minOf(a.pixel.y, b.pixel.y, c.pixel.y)).toInt())
            val maxY = min(frame.height - 1, ceil(maxOf(a.pixel.y, b.pixel.y, c.pixel.y)).toInt())
            for (y in minY..maxY) {
                for (x in minX..maxX) shade(x, y, Triangle(points, area, argb, id))
            }
        }

        /** Writes pixel ([x], [y]) where it lies in the triangle and nearer than what the pixel shows. */
        private fun shade(x: Int, y: Int, triangle: Triangle) {
            val (a, b, c) = triangle.corners
            val area = triangle.area
            val p = Vec2(x + HALF, y + HALF)
            val wa = signedArea(b.pixel, c.pixel, p) / area
            val wb = signedArea(c.pixel, a.pixel, p) / area
            val wc = 1.0 - wa - wb
            if (wa < 0.0 || wb < 0.0 || wc < 0.0) return
            val depth = between(listOf(a.depth, b.depth, c.depth), listOf(wa, wb, wc))
            val index = y * frame.width + x
            if (depth < frame.depth[index]) {
                frame.depth[index] = depth
                frame.colors[index] = triangle.argb
                frame.ids[index] = triangle.id
            }
        }

        /** Each pixel along the edge shows it where nothing nearer than the edge covers the pixel. */
        private fun line(a: Projected, b: Projected) {
            val steps = max(1, ceil(max(abs(b.pixel.x - a.pixel.x), abs(b.pixel.y - a.pixel.y))).toInt())
            for (step in 0..steps) {
                val t = step.toDouble() / steps
                val x = (a.pixel.x + (b.pixel.x - a.pixel.x) * t).toInt()
                val y = (a.pixel.y + (b.pixel.y - a.pixel.y) * t).toInt()
                val inside = x in 0 until frame.width && y in 0 until frame.height
                val shown = if (inside) frame.depth[y * frame.width + x] else continue
                if (between(listOf(a.depth, b.depth), listOf(1 - t, t)) <= shown + abs(shown) * EDGE_BIAS) {
                    frame.colors[y * frame.width + x] = edgeColor.argb()
                }
            }
        }
    }

    private fun signedArea(a: Vec2, b: Vec2, p: Vec2): Double = (b.x - a.x) * (p.y - a.y) - (b.y - a.y) * (p.x - a.x)

    private companion object {
        const val TRIANGLE = 3
        const val HALF = 0.5
        const val AMBIENT = 0.35
        const val DIFFUSE = 0.65
        const val EDGE_BIAS = 2e-3
        val BACKGROUND = Rgb(30, 32, 36)
        val EDGES = Rgb(12, 12, 14)
    }
}
