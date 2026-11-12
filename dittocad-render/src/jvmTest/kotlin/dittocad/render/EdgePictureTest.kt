package dittocad.render

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.viewport.Backdrop
import dittocad.viewport.Camera
import dittocad.viewport.Framing
import dittocad.viewport.Look
import dittocad.viewport.ModelFrame
import dittocad.viewport.Projection
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
import org.jetbrains.skia.Bitmap
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Edges at 1920 x 1080, as the owner saw them broken (owner's screenshots of 2026-11-12): a straight edge between two flat
 * faces seen at a shallow angle, the upright edge of a cut cylinder, and an edge along the screen's own axis. Along each,
 * at every pixel step, there is one line of the edges' colour across it, one pixel wide: never a gap, never a second
 * strand beside it, never a wider line.
 */
class EdgePictureTest {
    private val width = 1920
    private val height = 1080
    private val edges = Rgb(14, 15, 18)

    private fun drawn(body: Body, camera: Camera, name: String): IntArray {
        val scene = Scene(listOf(SceneBody("solid", body, Tessellator(0.02).mesh(body).orThrow(), Rgb(150, 160, 175))))
        val frame = ModelFrame(
            scene,
            emptyList(),
            Look(List(scene.faces.size + 1) { null }, edges, 1.0),
            Framing(camera, width, height),
            Backdrop(Rgb(70, 74, 82), null),
            emptyList(),
        )
        val image = ReadbackImage().imageOf(frame)
        val bytes = checkNotNull(Bitmap.makeFromImage(image).readPixels())
        val rgb = IntArray(width * height) { i ->
            (bytes[4 * i + 2].toInt() and 0xff shl 16) or (bytes[4 * i + 1].toInt() and 0xff shl 8) or (bytes[4 * i].toInt() and 0xff)
        }
        File("build/reports/render").apply { mkdirs() }.let { folder ->
            val picture = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
            picture.setRGB(0, 0, width, height, rgb, 0, width)
            ImageIO.write(picture, "png", File(folder, "$name.png"))
        }
        return rgb
    }

    private fun isEdge(rgb: Int) = listOf(16, 8, 0).all { abs((rgb shr it and 0xff) - (edges.argb() shr it and 0xff)) <= 6 }

    /**
     * Walks the projected line from [from] to [to], but its ends, a pixel at a time along the screen axis it runs
     * more along, and at each step counts the edge's pixels across it in that pixel's column (or row), within [reach]
     * pixel either side (another edge may run a few pixels away). A one-pixel line has one there. Returns the
     * steps with none (gaps) and with more than
     * that (a second strand, or a wider line).
     */
    private fun walk(rgb: IntArray, camera: Camera, from: Vec3, to: Vec3, reach: Int = 1): Pair<Int, Int> {
        val a = checkNotNull(camera.project(from, width, height)).pixel
        val b = checkNotNull(camera.project(to, width, height)).pixel
        val alongX = abs(b.x - a.x) >= abs(b.y - a.y)
        val (start, end) = if (alongX) a.x to b.x else a.y to b.y
        var gaps = 0
        var thick = 0
        var steps = 0
        var doubled = 0
        val ends = (abs(end - start) * ENDS).roundToInt()
        for (at in minOf(start, end).roundToInt() + ends until maxOf(start, end).roundToInt() - ends) {
            val t = (at - start) / (end - start)
            val other = if (alongX) a.y + (b.y - a.y) * t else a.x + (b.x - a.x) * t
            val across = (-reach..reach).count { k ->
                val (x, y) = if (alongX) at to other.roundToInt() + k else other.roundToInt() + k to at
                x in 0 until width && y in 0 until height && isEdge(rgb[y * width + x])
            }
            steps++
            if (across == 0) gaps++
            if (across == 2) doubled++
            if (across > 2) thick++
        }
        // Where a slanted line steps to the next row, the GPU may light both rows of one column: a few steps, never most.
        return gaps to if (doubled * DOUBLED_SHARE > steps) steps else thick
    }

    @Test
    fun aStraightEdgeSeenAtAShallowAngleIsOneUnbrokenLine() {
        val box = Solids.box(Vec3(200.0, 60.0, 40.0), "slab").orThrow()
        val camera = Camera(target = Vec3(100.0, 30.0, 20.0), distance = 260.0, yaw = 0.25, pitch = 0.12)
        val rgb = drawn(box, camera, "edge-shallow-straight")
        // The long top front edge, between the top and the front face, which the view sees at a shallow angle.
        val (gaps, thick) = walk(rgb, camera, Vec3(0.0, 0.0, 40.0), Vec3(200.0, 0.0, 40.0))
        assertTrue(gaps == 0, "the edge has $gaps steps with no line")
        assertTrue(thick == 0, "the edge has $thick steps with more than one line or a wider one")
    }

    @Test
    fun aCutCylindersRimIsOneUnbrokenLine() {
        val cylinder = Solids.cylinder(30.0, 60.0, "cylinder").orThrow()
        val cut = Booleans.subtract(
            cylinder,
            Solids.box(Vec3(40.0, 80.0, 40.0), "cut", Frame(Vec3(0.0, -40.0, 30.0), Vec3.X, Vec3.Y)).orThrow(),
        ).orThrow()
        val camera = Camera(target = Vec3(0.0, 0.0, 30.0), distance = 160.0, yaw = 0.6, pitch = 0.45)
        val rgb = drawn(cut, camera, "edge-cut-cylinder")
        // The straight vertical edge of the cut, where the cut's side meets its floor's plane... its upright edge at x = 0.
        val (gaps, thick) = walk(rgb, camera, Vec3(0.0, -30.0, 32.0), Vec3(0.0, -30.0, 58.0))
        assertTrue(gaps == 0, "the cut's upright edge has $gaps steps with no line")
        assertTrue(thick == 0, "the cut's upright edge has $thick steps with more than one line or a wider one")
    }

    /** Seen straight on, in a parallel view, a box's top edge runs along the screen's rows: one pixel high at every step. */
    @Test
    fun anEdgeAlongTheScreensAxisIsOnePixelWide() {
        val box = Solids.box(Vec3(200.0, 60.0, 40.0), "slab").orThrow()
        val camera = Camera.framing(box.bounds, projection = Projection.ORTHOGRAPHIC).turnedTo(-Vec3.Y)
        val rgb = drawn(box, camera, "edge-along-axis")
        // The front face's top edge, and its upright edge at the left.
        listOf(Vec3(0.0, 0.0, 40.0) to Vec3(200.0, 0.0, 40.0), Vec3(0.0, 0.0, 0.0) to Vec3(0.0, 0.0, 40.0)).forEach { (from, to) ->
            val (gaps, thick) = walk(rgb, camera, from, to)
            assertTrue(gaps == 0, "the edge from $from to $to has $gaps steps with no line")
            assertTrue(thick == 0, "the edge from $from to $to has $thick steps wider than one pixel")
        }
    }

    private companion object {
        /** The share of an edge left out at each end, where other edges meet it or, far off, run beside it. */
        const val ENDS = 0.15

        /** One step in this many, at most, may have two of the edge's pixels across it. */
        const val DOUBLED_SHARE = 10
    }
}
