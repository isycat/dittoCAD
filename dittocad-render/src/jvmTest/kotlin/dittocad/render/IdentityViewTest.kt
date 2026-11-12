package dittocad.render

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.viewport.Camera
import dittocad.viewport.Projector
import dittocad.viewport.Rasterizer
import dittocad.viewport.RenderedFrame
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class IdentityViewTest {
    private val plate: Body = Booleans.subtract(
        Solids.box(Vec3(60.0, 40.0, 20.0), "plate").orThrow(),
        Solids.cylinder(6.0, 40.0, "drill", Frame(Vec3(30.0, 20.0, -10.0), Vec3.X, Vec3.Y)).orThrow(),
    ).orThrow()

    private val scene = Scene(listOf(SceneBody("plate", plate, Tessellator(0.02).mesh(plate).orThrow(), Rgb(150, 160, 175))))

    private fun RenderedFrame.isEdge(x: Int, y: Int) =
        x in 0 until width && y in 0 until height && colors[y * width + x] and 0xffffff == EDGE

    private fun RenderedFrame.edgeWithin(x: Int, y: Int, reach: Int) =
        (-reach..reach).any { dy -> (-reach..reach).any { dx -> isEdge(x + dx, y + dy) } }

    private fun Captured.edgeWithin(x: Int, y: Int, reach: Int) = (-reach..reach).any { dy ->
        (-reach..reach).any { dx -> (x + dx) in 0 until width && (y + dy) in 0 until height && rgbAt(x + dx, y + dy) == EDGE }
    }

    private fun RenderedFrame.changesFaceNear(x: Int, y: Int) =
        (-1..1).flatMap { dy -> (-1..1).map { dx -> idAt(x + dx, y + dy) } }.toSet().size > 1

    /**
     * The GPU's identity view and the reference rasterizer show the same face at every pixel, except within one pixel
     * of a place where the face changes: the two decide pixels on a triangle's boundary by different rules.
     */
    @Test
    fun theGpuShowsTheFaceTheReferenceRasterizerShows() {
        val width = 320
        val height = 240
        val camera = Camera.framing(plate.bounds)
        val reference = Rasterizer().render(scene, camera, width, height)
        val gpu = Headless.capture(width, height) { GpuScene(scene).apply { look(camera) }.identities }
        assertEquals(width to height, gpu.width to gpu.height)
        writePictures("plate-identities", gpu, reference) { x, y -> reference.changesFaceNear(x, y) }
        val disagreeing = (0 until height).flatMap { y -> (0 until width).map { x -> x to y } }
            .filter { (x, y) -> gpu.idAt(x, y) != reference.idAt(x, y) && !reference.changesFaceNear(x, y) }
        val covered = reference.ids.count { it != 0 }
        assertTrue(covered > 2000, "the plate covers too little of the image: $covered pixels")
        assertEquals(emptyList(), disagreeing.take(20), "${disagreeing.size} pixels show another face than the reference")
    }

    /**
     * The GPU's shaded view gives every pixel the reference rasterizer's colour, to one level in each 8-bit channel,
     * except where the reference draws an edge, which the shaded view leaves to the edge pass, and beside a face boundary.
     */
    @Test
    fun theGpuShadesAsTheReferenceRasterizerShades() {
        val width = 320
        val height = 240
        val camera = Camera.framing(plate.bounds)
        val reference = Rasterizer().render(scene, camera, width, height)
        val gpu = Headless.capture(width, height) { GpuScene(scene).apply { look(camera) }.shaded }
        fun close(a: Int, b: Int) = (0..2).all { kotlin.math.abs((a shr 8 * it and 0xff) - (b shr 8 * it and 0xff)) <= 1 }
        fun excused(x: Int, y: Int) = reference.changesFaceNear(x, y) || reference.edgeWithin(x, y, EDGE_REACH)
        writeColours("plate-shaded", gpu, reference, ::excused)
        val disagreeing = (0 until height).flatMap { y -> (0 until width).map { x -> x to y } }.filter { (x, y) ->
            val expected = reference.colors[y * width + x] and 0xffffff
            !excused(x, y) && !close(gpu.rgbAt(x, y), expected)
        }
        assertEquals(
            emptyList(),
            disagreeing.take(20).map { (x, y) ->
                "($x, $y) gpu ${gpu.rgbAt(x, y).toString(16)} reference ${(reference.colors[y * width + x] and 0xffffff).toString(16)}"
            },
            "${disagreeing.size} pixels differ",
        )
    }

    /**
     * The GPU draws an edge on every pixel the reference rasterizer draws one on, to within a pixel, and nowhere farther
     * than its own width from one: the reference steps a one-pixel line, the GPU draws it wider.
     */
    @Test
    fun theGpuDrawsTheEdgesTheReferenceRasterizerDraws() {
        val width = 320
        val height = 240
        val camera = Camera.framing(plate.bounds)
        val reference = Rasterizer().render(scene, camera, width, height)
        val gpu = Headless.capture(width, height) { GpuScene(scene).apply { look(camera) }.shaded }
        val pixels = (0 until height).flatMap { y -> (0 until width).map { x -> x to y } }
        val missing = pixels.filter { (x, y) -> reference.isEdge(x, y) && !gpu.edgeWithin(x, y, 1) }
        val onEdges = visibleEdgePoints(reference, camera)
        val stray = pixels.filter { (x, y) ->
            gpu.rgbAt(x, y) == EDGE && !reference.edgeWithin(x, y, EDGE_REACH) &&
                onEdges.none { (ex, ey) -> abs(ex - x) <= EDGE_REACH && abs(ey - y) <= EDGE_REACH }
        }
        val drawn = pixels.count { (x, y) -> reference.isEdge(x, y) }
        assertTrue(drawn > 300, "the reference draws too few edge pixels: $drawn")
        assertEquals(emptyList(), missing.take(20), "${missing.size} of $drawn reference edge pixels have no GPU edge within a pixel")
        assertEquals(emptyList(), stray.take(20), "${stray.size} GPU edge pixels lie farther than $EDGE_REACH pixels from a reference edge")
    }

    /**
     * The pixels the scene's edges pass through where nothing nearer covers them, judged as the reference judges but
     * against the nearest of a pixel's neighbours: the reference's own one-pixel line drops pixels where rounding puts
     * it on the neighbouring, nearer face, and those gaps are not places an edge is hidden.
     */
    private fun visibleEdgePoints(frame: RenderedFrame, camera: Camera): Set<Pair<Int, Int>> {
        val projector = Projector(camera, frame.width, frame.height)
        fun farthestNear(x: Int, y: Int) =
            (-EDGE_REACH..EDGE_REACH).flatMap { dy -> (-EDGE_REACH..EDGE_REACH).map { dx -> x + dx to y + dy } }
                .filter { (px, py) -> px in 0 until frame.width && py in 0 until frame.height }
                .maxOf { (px, py) -> frame.depth[py * frame.width + px] }
        return scene.bodies.flatMap { it.mesh.edges }.flatMap { edge ->
            edge.points.mapNotNull(projector::project).zipWithNext().flatMap { (a, b) ->
                val steps = max(1, ceil(4 * max(abs(b.pixel.x - a.pixel.x), abs(b.pixel.y - a.pixel.y))).toInt())
                (0..steps).mapNotNull { step ->
                    val t = step.toDouble() / steps
                    val x = (a.pixel.x + (b.pixel.x - a.pixel.x) * t).toInt()
                    val y = (a.pixel.y + (b.pixel.y - a.pixel.y) * t).toInt()
                    val depth = 1.0 / ((1 - t) / a.depth + t / b.depth)
                    (x to y).takeIf {
                        x in 0 until frame.width && y in 0 until frame.height &&
                            depth <= farthestNear(x, y) * (1 + REFERENCE_EDGE_BIAS)
                    }
                }
            }
        }.toSet()
    }

    private companion object {
        const val REFERENCE_EDGE_BIAS = 2e-3
        const val EDGE = 0x0c0c0e
        const val EDGE_REACH = 2
    }
}
