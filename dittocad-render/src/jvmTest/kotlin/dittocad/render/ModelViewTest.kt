package dittocad.render

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.viewport.Backdrop
import dittocad.viewport.Camera
import dittocad.viewport.Framing
import dittocad.viewport.HiddenLayer
import dittocad.viewport.Look
import dittocad.viewport.Mark
import dittocad.viewport.ModelFrame
import dittocad.viewport.Rasterizer
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
import dittocad.viewport.Sheet
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.BlendMode
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Surface
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The colour behind the model, as the app's theme has it. */
internal val BACKGROUND = Rgb(30, 32, 36)

/** Pixels of an image as premultiplied ARGB, rows from the top. */
internal class Pixels(val width: Int, val height: Int, val argb: IntArray) {
    operator fun get(x: Int, y: Int) = argb[y * width + x]
}

internal fun Image.pixels(): Pixels {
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

internal fun writeImage(name: String, pixels: Pixels, over: Int = 0xff1e2024.toInt()) {
    val reports = File("build/reports/render").apply { mkdirs() }
    val image = BufferedImage(pixels.width, pixels.height, BufferedImage.TYPE_INT_RGB)
    for (y in 0 until pixels.height) for (x in 0 until pixels.width) image.setRGB(x, y, onto(pixels[x, y], over))
    ImageIO.write(image, "png", File(reports, "$name.png"))
}

/** How far from another face a pixel is to count as inside its own. */
private const val INSIDE = 3

/** A premultiplied pixel drawn over an opaque one. */
private fun onto(pixel: Int, under: Int): Int {
    val alpha = pixel ushr 24
    return (0..2).fold(0) { rgb, c ->
        val shift = 8 * c
        rgb or (((pixel shr shift and 0xff) + (under shr shift and 0xff) * (255 - alpha) / 255).coerceAtMost(255) shl shift)
    }
}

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

    private fun drawn(name: String, look: Look): Pixels = ReadbackImage().pictureOf(
        ModelFrame(scene, emptyList(), look, Framing(camera, width, height), Backdrop(BACKGROUND, null), emptyList()),
    ).pixels().also { writeImage(name, it) }

    private val reference = Rasterizer().render(scene, camera, width, height)

    /**
     * The pixels well inside one face, or inside the background, as the reference rasterizer has them: [INSIDE] pixels
     * from any other, past where an edge's line and its soft edges reach.
     */
    private fun inside(): List<Pair<Int, Int>> = (INSIDE until height - INSIDE).flatMap { y ->
        (INSIDE until width - INSIDE).map { x ->
            x to
                y
        }
    }
        .filter { (x, y) ->
            (-INSIDE..INSIDE).all { dy ->
                (-INSIDE..INSIDE).all { dx ->
                    reference.idAt(x + dx, y + dy) ==
                        reference.idAt(x, y)
                }
            }
        }

    private val background = 0xff000000.toInt() or (BACKGROUND.red shl 16) or (BACKGROUND.green shl 8) or BACKGROUND.blue

    /** The GPU covers the pixels the reference rasterizer's depth buffer covers, and leaves the background where it does. */
    @Test
    fun theGpuCoversWhatTheReferenceRasterizerCovers() {
        val gpu = drawn("model-plain", Look(List(scene.faces.size + 1) { null }, edges, 1.5))
        val compared = inside()
        val covered = compared.count { (x, y) -> reference.idAt(x, y) != 0 }
        assertTrue(covered > 14_000, "the model covers too little: $covered pixels")
        val differing = compared.count { (x, y) -> (reference.idAt(x, y) != 0) != (gpu[x, y] != background) }
        assertTrue(
            differing * 1000 < compared.size,
            "$differing of ${compared.size} pixels are covered where the reference is not, or not where it is",
        )
    }

    /**
     * A face marked, as hovering marks it, is drawn in another colour and no other opaque face is; a body seen through
     * is drawn in another colour too, what is behind it showing.
     */
    @Test
    fun aMarkChangesItsFaceAloneAndASeenThroughBodyShowsWhatIsBehind() {
        val byFace = inside().filter { (x, y) -> reference.idAt(x, y) != 0 }.groupBy { (x, y) -> reference.idAt(x, y) }
        // The plate's face seen most is the one marked.
        val lit = byFace.filterKeys { scene.faces[it - 1].body == "plate" }.maxBy { it.value.size }.key
        val marks = List(scene.faces.size + 1) { id ->
            when {
                id == lit -> Mark(Rgb(80, 140, 230), 0.4)
                id > 0 && scene.faces[id - 1].body == "block" -> Mark(Rgb(80, 140, 230), 0.0, 0.35)
                else -> null
            }
        }
        val plain = drawn("model-plain", Look(List(scene.faces.size + 1) { null }, edges, 1.5))
        val marked = drawn("model-marked", Look(marks, edges, 1.5))
        fun changed(pixels: List<Pair<Int, Int>>) = pixels.count { (x, y) -> plain[x, y] != marked[x, y] }
        byFace.forEach { (id, pixels) ->
            val key = scene.faces[id - 1]
            when {
                id == lit -> assertEquals(pixels.size, changed(pixels), "every pixel of the marked face changes")
                key.body == "block" -> assertEquals(pixels.size, changed(pixels), "every pixel of the body seen through changes")
                else -> assertEquals(0, changed(pixels), "no pixel of ${key.face.name}, unmarked, changes")
            }
        }
        assertTrue(byFace.keys.any { scene.faces[it - 1].body == "block" }, "the block is seen")
    }

    /**
     * Regression case 357: a construction plane is a crisp, flat, see-through fill. Drawn alone, square to the eye and
     * slanted, every pixel it covers shows its one colour over the background and every other pixel the background:
     * no outline, no feather, no gradient.
     */
    @Test
    fun aSheetIsAFlatFillWithSharpEdgesAndNoOutline() {
        val sheet = Sheet.square(Vec3.ZERO, Vec3.X, Vec3.Y, 20.0)
        val colour = 0x52FF8000
        val look = Look(listOf(null), Rgb(255, 255, 255), 2.0, listOf(colour))
        val bounds = dittocad.kernel.math.Aabb(Vec3(-20.0, -20.0, -1.0), Vec3(20.0, 20.0, 1.0))
        val views = listOf(Camera.framing(bounds, yaw = 0.0, pitch = Math.PI / 2 - 0.01), Camera.framing(bounds, yaw = 0.5, pitch = 0.7))
        views.forEachIndexed { index, view ->
            val drawn = ReadbackImage().pictureOf(
                ModelFrame(Scene(emptyList()), listOf(sheet), look, Framing(view, width, height), Backdrop(BACKGROUND, null), emptyList()),
            ).pixels().also { writeImage("sheet-$index", it) }
            val colours = drawn.argb.toList().groupingBy { it }.eachCount()
            assertEquals(
                2,
                colours.size,
                "view $index: the background and the sheet's one colour over it, nothing between: ${colours.keys.map(Int::toUInt)}",
            )
            assertTrue(background in colours.keys, "view $index: the background shows round the sheet")
            val covered = colours.filterKeys { it != background }.values.single()
            assertTrue(covered > 2000, "view $index: the sheet covers $covered pixels")
        }
    }

    /**
     * A selected face hidden behind the model is drawn striped where it is hidden; a selected face in full view is not
     * drawn over at all; a body selected whole is striped only where something else hides it, never over itself.
     */
    @Test
    fun hiddenFacesAreStripedOnlyWhereHidden() {
        val plain = Look(List(scene.faces.size + 1) { null }, edges, 1.5)
        fun drawn(vararg layers: HiddenLayer, shown: Scene = scene) = ReadbackImage().pictureOf(
            ModelFrame(shown, emptyList(), plain, Framing(camera, width, height), Backdrop(BACKGROUND, null), layers.toList()),
        ).pixels()
        fun layer(faces: List<dittocad.viewport.FaceKey>) = HiddenLayer(faces, 0xff4c8dff.toInt(), 0.08f, 0.3f, 7f, 2f)
        val bare = drawn()
        fun changed(p: Pixels) = (0 until width).sumOf { x -> (0 until height).count { y -> p[x, y] != bare[x, y] } }
        val bottom = scene.faces.first { it.body == "plate" && plate.faces.minBy { f -> f.bounds.maxZ }.name == it.face.name }
        val top = scene.faces.first { it.body == "plate" && plate.faces.maxBy { f -> f.bounds.minZ }.name == it.face.name }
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

    /**
     * A placed part's hidden faces are striped where the part is drawn, as its own faces are, never where its solid
     * stands: report 180 had a selected part's stripes float over another part, where the part's solid stood.
     */
    @Test
    fun aPlacedBodysHiddenFacesAreStripedWhereItIsDrawn() {
        val plain = Look(List(scene.faces.size + 1) { null }, edges, 1.5)
        val away = Vec3(250.0, -120.0, 40.0)
        val mesh = Tessellator(0.02).mesh(plate).orThrow()
        val standing = Scene(listOf(SceneBody("plate", plate, mesh, Rgb(150, 160, 175))))
        val placed = Scene(listOf(SceneBody("plate", plate, mesh, Rgb(150, 160, 175), placement = Transform.translation(away))))
        fun drawn(shown: Scene, seen: Camera, layers: List<HiddenLayer>) = ReadbackImage().pictureOf(
            ModelFrame(shown, emptyList(), plain, Framing(seen, width, height), Backdrop(BACKGROUND, null), layers),
        ).pixels()
        val bottom = standing.faces.first { plate.faces.minBy { f -> f.bounds.maxZ }.name == it.face.name }
        fun layer() = listOf(HiddenLayer(listOf(bottom), 0xff4c8dff.toInt(), 0.08f, 0.3f, 7f, 2f))
        // The same view of each: the camera carried as the part is.
        val there = camera.copy(target = camera.target + away)
        val expected = drawn(standing, camera, layer())
        val got = drawn(placed, there, layer())
        writeImage("hidden-placed", got)
        val bare = drawn(placed, there, emptyList())
        fun changed(p: Pixels) = (0 until width).sumOf { x -> (0 until height).count { y -> p[x, y] != bare[x, y] } }
        assertTrue(changed(got) > 5_000, "the placed plate's bottom is striped where the plate is drawn: ${changed(got)} pixels")
        val differing = (0 until width).sumOf { x -> (0 until height).count { y -> got[x, y] != expected[x, y] } }
        assertTrue(differing * 100 < changed(got), "$differing pixels differ from the plate drawn where it stands")
    }
}
