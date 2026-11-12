package dittocad.viewport

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import kotlin.math.abs
import kotlin.math.floor
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The reference rasterizer draws every edge wherever nothing hides it, unbroken (report 361: the drilled plate's
 * silhouette had gaps where a pixel's centre fell on the nearer face beside the edge, whose depth there is nearer than
 * the edge's). Each point along every edge that a ray from the eye reaches unhidden must be drawn in the edge colour,
 * from the views the renderer is compared from and from views that graze the faces.
 */
class RasterEdgesTest {
    private val plate: Body = Booleans.subtract(
        Solids.box(Vec3(60.0, 40.0, 20.0), "plate").orThrow(),
        Solids.cylinder(6.0, 40.0, "drill", Frame(Vec3(30.0, 20.0, -10.0), Vec3.X, Vec3.Y)).orThrow(),
    ).orThrow()
    private val scene = Scene(listOf(SceneBody("plate", plate, Tessellator(0.02).mesh(plate).orThrow(), Rgb(150, 160, 175))))
    private val picking = Picking(scene)
    private val edge = Rgb(12, 12, 14).argb()

    private val cameras = listOf(
        Camera.framing(plate.bounds),
        Camera.framing(plate.bounds, yaw = 2.2, pitch = -0.4),
        Camera.framing(plate.bounds, yaw = 0.3, pitch = 0.05),
        Camera.framing(plate.bounds, yaw = -1.2, pitch = 1.3),
    )

    @Test
    fun everyEdgePointSeenIsDrawn() {
        for (camera in cameras) {
            val frame = Rasterizer().render(scene, camera, WIDTH, HEIGHT)
            val missed = scene.bodies.single().mesh.edges.flatMap { line ->
                line.points.zipWithNext().flatMap { (a, b) -> (0..SAMPLES).map { a + (b - a) * (it.toDouble() / SAMPLES) } }
                    .zipWithNext().mapNotNull { (from, to) -> centred(camera, from, to) }
            }.filter { (point, pixel) -> seen(camera, point) && frame.colors[pixel.second * WIDTH + pixel.first] != edge }
                .map { (_, pixel) -> pixel }
            assertTrue(missed.isEmpty(), "edge points seen but not drawn from $camera: ${missed.take(MISSES_SHOWN)}")
        }
    }

    /**
     * Where the piece of an edge from [from] to [to] crosses the middle of a pixel, as a line is drawn through one pixel
     * of each column or row it crosses, and that pixel; null where it crosses no middle, or so near the pixel's side
     * that the pixel beside it is as much the line's, or off the image's border.
     */
    private fun centred(camera: Camera, from: Vec3, to: Vec3): Pair<Vec3, Pair<Int, Int>>? {
        val a = camera.project(from, WIDTH, HEIGHT)?.pixel
        val b = camera.project(to, WIDTH, HEIGHT)?.pixel
        if (a == null || b == null) return null
        val across = abs(b.x - a.x) >= abs(b.y - a.y)
        val (major, minor) = if (across) a.x to a.y else a.y to a.x
        val (majorTo, minorTo) = if (across) b.x to b.y else b.y to b.x
        val middle = floor(major - HALF) + 1 + HALF
        val share = if (majorTo == major) -1.0 else (middle - major) / (majorTo - major)
        val crossing = minor + (minorTo - minor) * share
        val (x, y) = if (across) floor(middle).toInt() to floor(crossing).toInt() else floor(crossing).toInt() to floor(middle).toInt()
        val clear = share in 0.0..1.0 && crossing - floor(crossing) in SIDE..1 - SIDE && x in 1 until WIDTH - 1 && y in 1 until HEIGHT - 1
        return if (clear) from + (to - from) * share to (x to y) else null
    }

    /** Whether nothing lies between the eye and [point], but within a hair of the point itself. */
    private fun seen(camera: Camera, point: Vec3): Boolean {
        val (sight, away) = camera.sightOf(point)
        val blocked = picking.hitAt(sight)?.second ?: return true
        return blocked >= away - HAIR
    }

    private companion object {
        const val WIDTH = 320
        const val HEIGHT = 240
        const val SAMPLES = 64
        const val HALF = 0.5
        const val SIDE = 0.2
        const val HAIR = 0.05
        const val MISSES_SHOWN = 12
    }
}
