package dittocad.viewport

import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.EdgePolyline
import dittocad.kernel.mesh.FaceMesh
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * A rendered image with, per pixel, the face it shows (0 for none) and that face's depth: the model's, under the faded
 * layer ([faded]) where any face is in it.
 */
class RenderedFrame(
    val width: Int,
    val height: Int,
    val colors: IntArray,
    val ids: IntArray,
    val depth: DoubleArray,
    val faded: FadedPixels? = null,
) {
    fun idAt(x: Int, y: Int): Int = if (x in 0 until width && y in 0 until height) ids[y * width + x] else 0
}

/**
 * The faded layer's nearest surface where it lies in front of the model, per pixel: its colour, clear where the layer
 * shows nothing, and the id of its face there (0 for an edge off any face of it).
 */
class FadedPixels(val colors: IntArray, val ids: IntArray) {
    /** Whether the layer shows at pixel [index]. */
    fun showsAt(index: Int): Boolean = colors[index] ushr ALPHA_SHIFT != 0
}

/**
 * The viewport's reference renderer, on the CPU: shaded faces, visible edges and an identity buffer for picking. It
 * runs everywhere the model does, headless included, and is what a GPU renderer's output is compared with. Faces whose
 * [marks] put them in the faded layer ([MarkLayer.FADED]) are drawn apart from the model, its nearest surface alone,
 * with the edges of the bodies all of whose faces are in it.
 */
class Rasterizer(private val background: Rgb = BACKGROUND, private val edgeColor: Rgb = EDGES) {
    fun render(scene: Scene, camera: Camera, width: Int, height: Int, marks: List<Mark?> = emptyList()): RenderedFrame {
        val model = Target(width, height, background.argb())
        // Made only for a scene with a face in the faded layer.
        val layer by lazy { Target(width, height, CLEAR) }
        val inLayer by lazy { Pass(layer, camera) }
        // The bodies after the scene's own, where they stand, drawn where the scene carries them ([Scene.afterSeen]).
        val afterInLayer by lazy { Pass(layer, camera, scene.afterSeen) }
        val fadedBodies = ArrayList<Pair<SceneBody, Boolean>>()
        val inModel = Pass(model, camera)
        val afterInModel = Pass(model, camera, scene.afterSeen)
        var anyFaded = false
        scene.bodies.forEachIndexed { at, body ->
            val after = scene.isAfter(at)
            val modelPass = if (after) afterInModel else inModel
            var anyModel = false
            for (face in body.mesh.faces) {
                val id = scene.idOf(FaceKey(body.id, face.face))
                val faded = marks.getOrNull(id)?.layer == MarkLayer.FADED
                anyModel = anyModel || !faded
                anyFaded = anyFaded || faded
                val pass = when {
                    !faded -> modelPass
                    after -> afterInLayer
                    else -> inLayer
                }
                pass.face(face, body.colorOf(face.face), id)
            }
            if (anyModel) body.mesh.edges.forEach { modelPass.edge(it, model) } else fadedBodies += body to after
        }
        if (!anyFaded) return RenderedFrame(width, height, model.colors, model.ids, model.depth)
        // The layer shows where its nearest surface is in front of the model's; its edges where both leave them seen.
        for (index in layer.colors.indices) {
            if (layer.depth[index] >= model.depth[index]) {
                layer.colors[index] = CLEAR
                layer.ids[index] = 0
            }
        }
        fadedBodies.forEach { (body, after) ->
            val pass = if (after) afterInLayer else inLayer
            body.mesh.edges.forEach { pass.edge(it, layer, model) }
        }
        return RenderedFrame(width, height, model.colors, model.ids, model.depth, FadedPixels(layer.colors, layer.ids))
    }

    /** What a pass draws into: per pixel, a colour, a face id, a depth, and how fast that depth changes across and down. */
    private class Target(val width: Int, val height: Int, fill: Int) {
        val colors = IntArray(width * height) { fill }
        val ids = IntArray(width * height)
        val depth = DoubleArray(width * height) { Double.MAX_VALUE }

        // How fast each pixel's depth changes across and down the image there, by the triangle that set it.
        val slopeX = DoubleArray(width * height)
        val slopeY = DoubleArray(width * height)

        /** The depth the face drawn at pixel ([x], [y]) has at ([px], [py]) within it, from its slopes there. */
        fun depthNear(index: Int, x: Int, y: Int, px: Double, py: Double): Double =
            depth[index] + slopeX[index] * abs(px - x - HALF) + slopeY[index] * abs(py - y - HALF)
    }

    /** A projected triangle being filled, with its signed screen area, colour and face id. */
    private class Triangle(val corners: List<Projected>, val area: Double, val argb: Int, val id: Int)

    /** One frame being drawn from one camera. */
    private inner class Pass(private val frame: Target, private val camera: Camera, private val seen: Transform? = null) {
        private val light = (camera.eye - camera.target).normalized()

        private val orthographic = camera.orthographic

        private fun project(p: Vec3) = camera.project(seen?.point(p) ?: p, frame.width, frame.height)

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
                val normal = corners.map { face.normals[it] }.reduce(Vec3::plus).normalized().let { seen?.direction(it) ?: it }
                fill(points, color.argb(AMBIENT + DIFFUSE * abs(normal dot light)), id)
            }
        }

        /** Draws [edge] where it is in front of what every one of [hiding] holds there. */
        fun edge(edge: EdgePolyline, vararg hiding: Target) {
            edge.points.map(::project).zipWithNext().forEach { (a, b) -> if (a != null && b != null) line(a, b, hiding) }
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
                frame.slopeX[index] = abs(depthRate(triangle, depth, b.pixel.y - c.pixel.y, c.pixel.y - a.pixel.y))
                frame.slopeY[index] = abs(depthRate(triangle, depth, c.pixel.x - b.pixel.x, a.pixel.x - c.pixel.x))
            }
        }

        /**
         * The edge from [a] to [b], walked in half pixels so it passes through every pixel it crosses. A pixel's depth is
         * its face's at the pixel's centre, but the edge crosses the pixel elsewhere: where a face slopes away from the
         * eye, as one seen beside its silhouette does, its depth at the edge differs from that at the centre by its slope
         * times the way between them. So the edge is compared with the face's depth where the edge crosses, worked out
         * from the slope of the triangle that set the pixel (report 361: a one-pixel silhouette had gaps wherever the centre fell on the
         * nearer face beside it).
         */
        private fun line(a: Projected, b: Projected, hiding: Array<out Target>) {
            val steps = max(1, ceil(LINE_STEPS * max(abs(b.pixel.x - a.pixel.x), abs(b.pixel.y - a.pixel.y))).toInt())
            for (step in 0..steps) {
                val t = step.toDouble() / steps
                val px = a.pixel.x + (b.pixel.x - a.pixel.x) * t
                val py = a.pixel.y + (b.pixel.y - a.pixel.y) * t
                val (x, y) = floor(px).toInt() to floor(py).toInt()
                if (x !in 0 until frame.width || y !in 0 until frame.height) continue
                val index = y * frame.width + x
                val depth = between(listOf(a.depth, b.depth), listOf(1 - t, t))
                val seen = hiding.all { target ->
                    val there = target.depthNear(index, x, y, px, py)
                    depth <= there + abs(there) * EDGE_BIAS
                }
                if (seen) frame.colors[index] = edgeColor.argb()
            }
        }

        /**
         * How fast [triangle]'s depth, [depth] where it is worked out, changes per pixel one way across the image: the
         * corners' weights change by [rateA] and [rateB] over its area per pixel that way. In perspective it is depth's
         * reciprocal that runs evenly across the image, so depth changes as its square times that.
         */
        private fun depthRate(triangle: Triangle, depth: Double, rateA: Double, rateB: Double): Double {
            val (a, b, c) = triangle.corners
            val (wa, wb) = rateA / triangle.area to rateB / triangle.area
            return if (orthographic) {
                a.depth * wa + b.depth * wb - c.depth * (wa + wb)
            } else {
                -depth * depth * (wa / a.depth + wb / b.depth - (wa + wb) / c.depth)
            }
        }
    }

    private fun signedArea(a: Vec2, b: Vec2, p: Vec2): Double = (b.x - a.x) * (p.y - a.y) - (b.y - a.y) * (p.x - a.x)

    private companion object {
        const val TRIANGLE = 3
        const val AMBIENT = 0.35
        const val DIFFUSE = 0.65
        const val EDGE_BIAS = 2e-3

        // Samples per pixel along an edge: two, so a line through a pixel's corner still visits both pixels it crosses.
        const val LINE_STEPS = 2.0
        val BACKGROUND = Rgb(30, 32, 36)
        val EDGES = Rgb(12, 12, 14)
    }
}

private const val HALF = 0.5
private const val ALPHA_SHIFT = 24

/** A pixel of the faded layer where it shows nothing. */
private const val CLEAR = 0
