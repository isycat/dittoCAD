package dittocad.render

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.viewport.Backdrop
import dittocad.viewport.Camera
import dittocad.viewport.Framing
import dittocad.viewport.Look
import dittocad.viewport.ModelFrame
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
import org.jetbrains.skia.Bitmap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Owner report 617. An edge contrasts with the faces it lies on, whatever their
 * colour: on a black box, a mid-grey one and a white one, the pixel on the middle of a top edge and the top face's pixel
 * beside it differ by a WCAG contrast ratio of at least [LEAST], as drawn: a line one pixel wide with soft sides covers
 * its middle pixel short of whole, which mid-grey shows most; the rule's colours themselves contrast 3:1 or more with
 * every grey ([theEdgeColourContrastsWithEveryGreyByThreeToOneOrMore]).
 */
class EdgeContrastTest {
    private val width = 800
    private val height = 600
    private val edges = Rgb(14, 15, 18)

    private fun contrastOn(colour: Rgb): Double {
        val box = Solids.box(Vec3(10.0, 10.0, 10.0), "box").orThrow()
        val scene = Scene(listOf(SceneBody("box", box, Tessellator(0.02).mesh(box).orThrow(), colour)))
        val camera = Camera.framing(box.bounds)
        val frame = ModelFrame(
            scene,
            emptyList(),
            Look(List(scene.faces.size + 1) { null }, edges, 1.0),
            Framing(camera, width, height),
            Backdrop(Rgb(70, 74, 82), null),
            emptyList(),
        )
        val bytes = checkNotNull(Bitmap.makeFromImage(ReadbackImage().imageOf(frame)).readPixels())
        fun pixel(x: Int, y: Int): Triple<Int, Int, Int> = (4 * (y * width + x)).let {
            Triple(bytes[it + 2].toInt() and 0xff, bytes[it + 1].toInt() and 0xff, bytes[it].toInt() and 0xff)
        }
        // The middle of the top edge nearest the eye, and the top face's middle, as the camera places them.
        val edge = checkNotNull(camera.project(Vec3(5.0, 0.0, 10.0), width, height)).pixel
        val face = checkNotNull(camera.project(Vec3(5.0, 5.0, 10.0), width, height)).pixel
        val beside = luminance(pixel(face.x.roundToInt(), face.y.roundToInt()))
        // The line is one pixel wide with soft sides: its middle is the pixel across it most unlike the face.
        return (-ACROSS..ACROSS).maxOf { dy ->
            val onEdge = luminance(pixel(edge.x.roundToInt(), edge.y.roundToInt() + dy))
            (max(onEdge, beside) + 0.05) / (min(onEdge, beside) + 0.05)
        }
    }

    /** A pixel's relative luminance, as WCAG works it from sRGB. */
    private fun luminance(rgb: Triple<Int, Int, Int>): Double {
        fun linear(channel: Int) = (channel / 255.0).let { if (it <= 0.03928) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
        return 0.2126 * linear(rgb.first) + 0.7152 * linear(rgb.second) + 0.0722 * linear(rgb.third)
    }

    @Test
    fun anEdgeContrastsWithBlackMidGreyAndWhiteFaces() {
        listOf(Rgb(12, 12, 12), Rgb(128, 128, 128), Rgb(240, 240, 240)).forEach { colour ->
            val contrast = contrastOn(colour)
            println("edge contrast on $colour: $contrast")
            assertTrue(contrast >= LEAST, "on $colour the edge's contrast is $contrast")
        }
    }

    /**
     * The rule the edge shader draws by, swept over every grey a face can be: the edge colour it picks, dark or light,
     * contrasts with the face by a WCAG ratio of at least [RULE_LEAST], in steps of 1/255 from black to white.
     */
    @Test
    fun theEdgeColourContrastsWithEveryGreyByThreeToOneOrMore() {
        val dark = luminance(Triple(edges.red, edges.green, edges.blue))
        val light = luminance((LIGHT_EDGE * 255).roundToInt().let { Triple(it, it, it) })
        val worst = (0..255).minOf { grey ->
            val surface = luminance(Triple(grey, grey, grey))
            // As the shader works it: the face's sRGB squared, against the turn.
            val drawn = if ((grey / 255.0).let { it * it } < DARK_SURFACE) light else dark
            (max(drawn, surface) + 0.05) / (min(drawn, surface) + 0.05)
        }
        assertTrue(worst >= RULE_LEAST, "the least contrast is $worst")
    }

    private companion object {
        const val LEAST = 2.5

        // The least contrast the rule gives an edge's colour with any face's, as WCAG asks of graphics.
        const val RULE_LEAST = 3.0

        // How many pixels either side of where the edge is placed its middle is looked for.
        const val ACROSS = 3
    }
}
