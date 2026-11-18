package dittocad.ui

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.transformed
import dittocad.render.ReadbackImage
import dittocad.viewport.Backdrop
import dittocad.viewport.Camera
import dittocad.viewport.FaceKey
import dittocad.viewport.Framing
import dittocad.viewport.Look
import dittocad.viewport.ModelFrame
import dittocad.viewport.Projection
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
import org.jetbrains.skia.Bitmap
import java.io.File
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertTrue

private const val WIDTH = 600
private const val HEIGHT = 300

/** The viewport's edge colour and width. */
private val EDGE_RGB = Rgb(14, 15, 18)
private const val EDGE_PIXELS = 1.5

/** The default body colour, which a highlight must stand out from. */
private val BODY = Rgb(0x7A, 0xA2, 0xD2)

/**
 * How far apart, as distances in RGB, a plain, a hovered and a picked face, and their edges, are at least. An edge is
 * drawn on the pixels shown and covers its nearest pixel whole (report 617), with nothing of the background beside it
 * mixed in: a picked and a hovered edge differ by their marks alone, as a picked and a hovered face do.
 */
private const val HOVERED_FROM_PLAIN = 35.0
private const val PICKED_FROM_HOVERED = 20.0
private const val HOVERED_EDGE_FROM_PLAIN = 90.0
private const val PICKED_EDGE_FROM_HOVERED = 20.0
private const val EDGE_FROM_ITS_FACE = 60.0

/** How near the background a pixel is to count as background, and how far inside a face its edge's pixels are looked for. */
private const val NEAR = 6.0
private const val EDGE_REACH = 4

/** Colours are said in hexadecimal. */
private const val HEX = 16

/**
 * A hovered and a picked face stand out from a plain one, and their edges more than their faces (owner's visual pass,
 * 2026-11-16: hover and selection read faint over the default body colour, their edges almost as dark as any other).
 * Three boxes seen from above, plain, hovered and picked, drawn by the GPU with the viewport's own marks.
 */
class HighlightContrastTest {
    private fun box(index: Int): SceneBody {
        val solid = Solids.box(Vec3(40.0, 40.0, 10.0), "box $index").orThrow()
            .transformed(Transform.translation(Vec3(index * 60.0, 0.0, 0.0)))
        return SceneBody("box $index", solid, Tessellator(0.01).mesh(solid).orThrow(), BODY)
    }

    private fun distance(a: Int, b: Int): Double {
        val (dr, dg, db) = Triple(
            (a shr 16 and 0xff) - (b shr 16 and 0xff),
            (a shr 8 and 0xff) - (b shr 8 and 0xff),
            (a and 0xff) - (b and 0xff),
        )
        return sqrt((dr * dr + dg * dg + db * db).toDouble())
    }

    @Test
    fun hoveredAndPickedFacesAndTheirEdgesStandOut() {
        assumeGpu()
        val bodies = (0 until 3).map(::box)
        val scene = Scene(bodies)
        val faces = { body: SceneBody -> body.body.faces.map { FaceKey(body.id, it) } }
        val highlights = Highlights(picked = faces(bodies[2]), pointed = faces(bodies[1]), failed = emptySet(), whole = false)
        val marks = marksOf(scene, highlights, { true }, DittoColorScheme, { false })
        val camera = Camera.framing(bodies.map { it.body.bounds }.reduce { a, b -> a.union(b) }, projection = Projection.ORTHOGRAPHIC)
            .turnedTo(Vec3.Z, Vec3.X)
        val background = Rgb(0x11, 0x11, 0x18)
        val frame = ModelFrame(
            scene,
            emptyList(),
            Look(marks, EDGE_RGB, EDGE_PIXELS),
            Framing(camera, WIDTH, HEIGHT),
            Backdrop(background, null),
            emptyList(),
        )
        val bytes = checkNotNull(Bitmap.makeFromImage(ReadbackImage().imageOf(frame)).readPixels())
        val rgb = IntArray(WIDTH * HEIGHT) { i ->
            (bytes[4 * i + 2].toInt() and 0xff shl 16) or (bytes[4 * i + 1].toInt() and 0xff shl 8) or (bytes[4 * i].toInt() and 0xff)
        }
        val picture = java.awt.image.BufferedImage(WIDTH, HEIGHT, java.awt.image.BufferedImage.TYPE_INT_RGB)
        picture.setRGB(0, 0, WIDTH, HEIGHT, rgb, 0, WIDTH)
        javax.imageio.ImageIO.write(picture, "png", File("build/reports/render").apply { mkdirs() }.resolve("highlight-contrast.png"))
        val behind = (background.red shl 16) or (background.green shl 8) or background.blue

        // Each box's top: the pixel at its middle, and along the row through it the pixel of its right edge.
        val (fills, edges) = bodies.map { body ->
            val bounds = body.body.bounds
            val middle = checkNotNull(camera.project((bounds.min + bounds.max) * 0.5, WIDTH, HEIGHT)).pixel
            val (x, y) = middle.x.toInt() to middle.y.toInt()
            val fill = rgb[y * WIDTH + x]
            val outside = (x until WIDTH).first { distance(rgb[y * WIDTH + it], behind) < NEAR }
            val edge = (outside - EDGE_REACH until outside).map { rgb[y * WIDTH + it] }.maxBy { distance(it, fill) }
            fill to edge
        }.unzip()
        val (plain, hovered, picked) = fills
        val (plainEdge, hoveredEdge, pickedEdge) = edges
        val hoveredBy = distance(hovered, plain)
        assertTrue(hoveredBy >= HOVERED_FROM_PLAIN, "a hovered face is ${"%.0f".format(hoveredBy)} from a plain one")
        val pickedBy = distance(picked, hovered)
        assertTrue(pickedBy >= PICKED_FROM_HOVERED, "a picked face is ${"%.0f".format(pickedBy)} from a hovered one")
        val hoveredEdgeBy = distance(hoveredEdge, plainEdge)
        assertTrue(hoveredEdgeBy >= HOVERED_EDGE_FROM_PLAIN, "a hovered face's edge is ${"%.0f".format(hoveredEdgeBy)} from a plain one's")
        assertTrue(hoveredEdgeBy > hoveredBy, "a hovered face's edge stands out more than its fill: $hoveredEdgeBy, $hoveredBy")
        val pickedEdgeBy = distance(pickedEdge, hoveredEdge)
        val colours = listOf(pickedEdge, hoveredEdge, plainEdge).joinToString { it.toString(HEX) }
        val said = "a picked face's edge is ${"%.0f".format(pickedEdgeBy)} from a hovered one's: $colours"
        assertTrue(pickedEdgeBy >= PICKED_EDGE_FROM_HOVERED, said)
        // A lit face's outline shows over the face itself: its edge is not drawn in the face's own colour.
        for ((edge, fill) in listOf(hoveredEdge to hovered, pickedEdge to picked)) {
            val by = distance(edge, fill)
            assertTrue(by >= EDGE_FROM_ITS_FACE, "a lit face's edge is ${"%.0f".format(by)} from the face")
        }
    }
}
