package dittocad.render

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.viewport.Backdrop
import dittocad.viewport.Camera
import dittocad.viewport.DepthOrder
import dittocad.viewport.Framing
import dittocad.viewport.HiddenLayer
import dittocad.viewport.Look
import dittocad.viewport.Mark
import dittocad.viewport.ModelFrame
import dittocad.viewport.Painter
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.BlendMode
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Surface
import org.jetbrains.skia.VertexMode
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The colour behind the model, as the app's theme has it. */
internal val BACKGROUND = Rgb(30, 32, 36)

/** Pixels of an image as premultiplied ARGB, rows from the top. */
private class Pixels(val width: Int, val height: Int, val argb: IntArray) {
    operator fun get(x: Int, y: Int) = argb[y * width + x]
}

private fun Image.pixels(): Pixels {
    val surface = Surface.makeRaster(ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.PREMUL))
    surface.canvas.drawImage(this, 0f, 0f, Paint().apply { blendMode = BlendMode.SRC })
    val bytes = checkNotNull(Bitmap.makeFromImage(surface.makeImageSnapshot()).readPixels()) { "the surface's pixels could not be read" }
    val argb = IntArray(width * height) { i ->
        val b = bytes[4 * i].toInt() and 0xff
        val g = bytes[4 * i + 1].toInt() and 0xff
        val r = bytes[4 * i + 2].toInt() and 0xff
        val a = bytes[4 * i + 3].toInt() and 0xff
        (a shl 24) or (r shl 16) or (g shl 8) or b
    }
    return Pixels(width, height, argb)
}

/** The painter's frame as the viewport draws it today: its triangles, in order, through Skia. */
internal fun painted(scene: Scene, camera: Camera, look: Look, width: Int, height: Int): Image {
    val frame = Painter(DepthOrder.of(scene)).paint(camera, width, height, look)
    val surface = Surface.makeRaster(ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.PREMUL))
    surface.canvas.clear(BACKGROUND.argb())
    surface.canvas.drawVertices(VertexMode.TRIANGLES, frame.positions, frame.colors, null, null, BlendMode.DST, Paint())
    return surface.makeImageSnapshot()
}

private fun writeImage(name: String, pixels: Pixels, over: Int = 0xff1e2024.toInt()) {
    val reports = File("build/reports/render").apply { mkdirs() }
    val image = BufferedImage(pixels.width, pixels.height, BufferedImage.TYPE_INT_RGB)
    for (y in 0 until pixels.height) for (x in 0 until pixels.width) image.setRGB(x, y, onto(pixels[x, y], over))
    ImageIO.write(image, "png", File(reports, "$name.png"))
}

/** A premultiplied pixel drawn over an opaque one. */
private fun onto(pixel: Int, under: Int): Int {
    val alpha = pixel ushr 24
    return (0..2).fold(0) { rgb, c ->
        val shift = 8 * c
        rgb or (((pixel shr shift and 0xff) + (under shr shift and 0xff) * (255 - alpha) / 255).coerceAtMost(255) shl shift)
    }
}

/** How far apart, in 8-bit levels, the GPU's and the painter's colours of a pixel may be: where a line's side fades over a pixel. */
private const val LINE_FADE_LEVELS = 10

class ModelViewTest {
    private val plate: Body = Booleans.subtract(
        Solids.box(Vec3(60.0, 40.0, 20.0), "plate").orThrow(),
        Solids.cylinder(6.0, 40.0, "drill", Frame(Vec3(30.0, 20.0, -10.0), Vec3.X, Vec3.Y)).orThrow(),
    ).orThrow()
    private val block: Body = Solids.box(Vec3(20.0, 20.0, 30.0), "block", Frame(Vec3(70.0, 0.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
    private val scene = Scene(
        listOf(
            SceneBody("plate", plate, Tessellator(0.02).mesh(plate).orThrow(), Rgb(150, 160, 175)),
            SceneBody("block", block, Tessellator(0.02).mesh(block).orThrow(), Rgb(190, 150, 110)),
        ),
    )
    private val camera = Camera.framing(plate.bounds.union(block.bounds))
    private val edges = Rgb(14, 15, 18)
    private val width = 480
    private val height = 320

    private fun differences(name: String, look: Look): Pair<Int, Int> {
        val gpu = ReadbackImage().imageOf(
            ModelFrame(scene, emptyList(), look, Framing(camera, width, height), Backdrop(BACKGROUND, null), emptyList()),
        ).pixels()
        val reference = painted(scene, camera, look, width, height).pixels()
        writeImage("$name-gpu", gpu)
        writeImage("$name-painter", reference)
        // Beside an edge or the model's outline the two draw the same line by different rules: within a pixel of
        // where either image changes sharply, a difference is not counted.
        fun sharp(p: Pixels, x: Int, y: Int) = (-1..1).any { dy ->
            (-1..1).any { dx ->
                val (u, v) = (x + dx).coerceIn(0, width - 1) to (y + dy).coerceIn(0, height - 1)
                channelsApart(p[u, v], p[x, y]) > 24
            }
        }
        var counted = 0
        var differing = 0
        val shown = IntArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                // A line's fading sides are measured differently by the two, by up to a few levels; a face's shading is not.
                val far = channelsApart(gpu[x, y], reference[x, y]) > LINE_FADE_LEVELS
                val excused = sharp(gpu, x, y) || sharp(reference, x, y)
                if (reference[x, y] ushr 24 != 0) counted++
                if (far && !excused) differing++
                shown[y * width + x] = when {
                    !far -> 0xff000000.toInt() or (onto(gpu[x, y], 0xff1e2024.toInt()) shr 2 and 0x3f3f3f)
                    excused -> 0xffffd000.toInt()
                    else -> 0xffff2020.toInt()
                }
            }
        }
        writeImage("$name-difference", Pixels(width, height, shown))
        return differing to counted
    }

    private fun channelsApart(a: Int, b: Int) = (0..3).maxOf { kotlin.math.abs((a shr 8 * it and 0xff) - (b shr 8 * it and 0xff)) }

    /** The GPU draws faces and edges as the painter does, away from the edges and outlines themselves, which both draw a line on. */
    @Test
    fun theGpuDrawsWhatThePainterDraws() {
        val (differing, counted) = differences("model-plain", Look(List(scene.faces.size + 1) { null }, edges, 1.5))
        assertTrue(counted > 20_000, "the model covers too little: $counted pixels")
        assertTrue(differing * 1000 < counted, "$differing of $counted pixels differ from the painter's")
    }

    /** A face marked, as hovering marks it, and a body seen through, are drawn as the painter draws them. */
    @Test
    fun marksAndSeeThroughAreDrawnAsThePainterDraws() {
        val marks = List(scene.faces.size + 1) { id ->
            when {
                id == 1 -> Mark(Rgb(80, 140, 230), 0.4)
                id > 0 && scene.faces[id - 1].body == "block" -> Mark(Rgb(80, 140, 230), 0.0, 0.35)
                else -> null
            }
        }
        val (differing, counted) = differences("model-marked", Look(marks, edges, 1.5))
        assertTrue(differing * 1000 < counted, "$differing of $counted pixels differ from the painter's")
    }

    /**
     * A selected face hidden behind the model is drawn striped where it is hidden; a selected face in full view is not
     * drawn over at all; a body selected whole is striped only where something else hides it, never over itself.
     */
    @Test
    fun hiddenFacesAreStripedOnlyWhereHidden() {
        val plain = Look(List(scene.faces.size + 1) { null }, edges, 1.5)
        fun drawn(vararg layers: HiddenLayer, shown: Scene = scene) = ReadbackImage().imageOf(
            ModelFrame(shown, emptyList(), plain, Framing(camera, width, height), Backdrop(BACKGROUND, null), layers.toList()),
        ).pixels()
        fun layer(faces: List<dittocad.viewport.FaceKey>) = HiddenLayer(faces, 0xff4c8dff.toInt(), 0.08f, 0.3f, 7f, 2f)
        val bare = drawn()
        fun changed(p: Pixels) = (0 until width).sumOf { x -> (0 until height).count { y -> p[x, y] != bare[x, y] } }
        val bottom = scene.faces.first { it.body == "plate" && plate.faces.minBy { f -> f.bounds.max.z }.name == it.face.name }
        val top = scene.faces.first { it.body == "plate" && plate.faces.maxBy { f -> f.bounds.min.z }.name == it.face.name }
        val underneath = drawn(layer(listOf(bottom)))
        writeImage("hidden-bottom", underneath)
        assertTrue(changed(underneath) > 5_000, "the bottom, hidden under the plate, is striped: ${changed(underneath)} pixels")
        assertEquals(0, changed(drawn(layer(listOf(top)))), "the top, in full view, is not drawn over")
        val alone = Scene(scene.bodies.filter { it.id == "plate" })
        val bareAlone = drawn(shown = alone)
        val whole = drawn(layer(alone.faces), shown = alone)
        writeImage("hidden-whole", whole)
        val striped = (0 until width).sumOf { x -> (0 until height).count { y -> whole[x, y] != bareAlone[x, y] } }
        assertEquals(0, striped, "the plate selected whole, drilled through, hides nothing of itself")
    }
}
