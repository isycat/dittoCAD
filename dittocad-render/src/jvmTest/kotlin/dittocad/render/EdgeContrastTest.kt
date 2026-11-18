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
import dittocad.viewport.Smoothing
import org.jetbrains.skia.Bitmap
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Report 617. An edge contrasts with the faces it lies on, whatever their colour, by a WCAG ratio of at least [LEAST] as
 * drawn, wherever it crosses the pixels; the rule's colours themselves contrast 3:1 or more with every grey
 * ([theEdgeColourContrastsWithEveryGreyByThreeToOneOrMore]).
 */
class EdgeContrastTest {
    private val width = 400
    private val height = 300
    private val edges = Rgb(14, 15, 18)

    /**
     * The least, along the top edge nearest the eye of a box of [colour] seen by [camera] with [smoothing], of the
     * contrast between the face beside the edge and the pixel across the edge most unlike it: at [ALONG] places along the
     * edge, so a sloping line is measured wherever it crosses the pixels, between their middles as well as on them.
     */
    private fun leastContrastOn(colour: Rgb, camera: Camera, smoothing: Smoothing): Double {
        val box = Solids.box(Vec3(10.0, 10.0, 10.0), "box").orThrow()
        val scene = Scene(listOf(SceneBody("box", box, Tessellator(0.02).mesh(box).orThrow(), colour)))
        val frame = ModelFrame(
            scene,
            emptyList(),
            Look(List(scene.faces.size + 1) { null }, edges, 1.0),
            Framing(camera, width, height),
            Backdrop(Rgb(70, 74, 82), null),
            emptyList(),
            smoothing,
        )
        val bytes = checkNotNull(Bitmap.makeFromImage(ReadbackImage().imageOf(frame)).readPixels())
        fun pixel(x: Int, y: Int): Triple<Int, Int, Int> = (4 * (y * width + x)).let {
            Triple(bytes[it + 2].toInt() and 0xff, bytes[it + 1].toInt() and 0xff, bytes[it].toInt() and 0xff)
        }
        // The top face's middle, as the camera places it: flat-lit, one colour all over.
        val face = checkNotNull(camera.project(Vec3(5.0, 5.0, 10.0), width, height)).pixel
        val beside = luminance(pixel(face.x.roundToInt(), face.y.roundToInt()))
        return (1 until ALONG).minOf { step ->
            val edge = checkNotNull(camera.project(Vec3(10.0 * step / ALONG, 0.0, 10.0), width, height)).pixel
            (-ACROSS..ACROSS).maxOf { dy ->
                val onEdge = luminance(pixel(edge.x.roundToInt(), edge.y.roundToInt() + dy))
                (max(onEdge, beside) + 0.05) / (min(onEdge, beside) + 0.05)
            }
        }
    }

    /** A pixel's relative luminance, as WCAG works it from sRGB. */
    private fun luminance(rgb: Triple<Int, Int, Int>): Double {
        fun linear(channel: Int) = (channel / 255.0).let { if (it <= 0.03928) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
        return 0.2126 * linear(rgb.first) + 0.7152 * linear(rgb.second) + 0.0722 * linear(rgb.third)
    }

    /**
     * Report 617, as drawn: on black, dark, mid-grey and white parts, with every smoothing, seen from the corner and
     * from nearly in front (the edge sloping by a few pixels across the picture, the hardest for a thin line), and moved
     * by fractions of a pixel, the pixel across an edge most unlike the face beside it contrasts with it by 3:1 or more
     * wherever along the edge it is measured.
     */
    @Test
    fun anEdgeContrastsByThreeToOneWhereverItCrossesThePixels() {
        val box = Solids.box(Vec3(10.0, 10.0, 10.0), "box").orThrow()
        val cameras = listOf(Camera.framing(box.bounds), Camera.framing(box.bounds, yaw = -PI / 2 + 0.02, pitch = 0.3))
            .flatMap { camera -> listOf(0.0, 0.25, 0.5).map { camera.panned(0.0, it, height) } }
        val worst = listOf(Rgb(12, 12, 12), Rgb(100, 100, 100), Rgb(128, 128, 128), Rgb(240, 240, 240)).flatMap { colour ->
            Smoothing.entries.flatMap { smoothing ->
                cameras.mapIndexed { index, camera -> Triple(colour, "$smoothing view $index", leastContrastOn(colour, camera, smoothing)) }
            }
        }
        worst.sortedBy { it.third }.take(SHOWN).forEach { (colour, where, contrast) -> println("$colour $where: $contrast") }
        val least = worst.minBy { it.third }
        assertTrue(least.third >= LEAST, "on ${least.first}, ${least.second}, an edge's contrast is ${least.third}")
    }

    /**
     * The rule the edge shader draws by, swept over every grey a face can be: the edge colour it picks, dark or light,
     * contrasts with the face by a WCAG ratio of at least [RULE_LEAST], in steps of 1/255 from black to white.
     */
    @Test
    fun theEdgeColourContrastsWithEveryGreyByThreeToOneOrMore() {
        val darkLuminance = luminance(Triple(edges.red, edges.green, edges.blue))
        val light = luminance((LIGHT_EDGE * 255).roundToInt().let { Triple(it, it, it) })
        val worst = (0..255).minOf { grey ->
            val surface = luminance(Triple(grey, grey, grey))

            // As the shader chooses it, luminance worked as sRGB squared: dark where that contrasts enough, else whichever more.
            fun squared(channel: Double) = channel * channel
            fun ratio(x: Double, y: Double) = (max(x, y) + 0.05) / (min(x, y) + 0.05)
            val face = squared(grey / 255.0)
            val dark = squared(edges.red / 255.0) * 0.2126 + squared(edges.green / 255.0) * 0.7152 + squared(edges.blue / 255.0) * 0.0722
            val (againstDark, againstLight) = ratio(dark, face) to ratio(squared(LIGHT_EDGE.toDouble()), face)
            val drawn = if (againstDark < EDGE_CONTRAST && againstLight > againstDark) light else darkLuminance
            (max(drawn, surface) + 0.05) / (min(drawn, surface) + 0.05)
        }
        assertTrue(worst >= RULE_LEAST, "the least contrast is $worst")
    }

    private companion object {
        const val LEAST = 3.0

        // How many places along the edge it is measured at, and how many of the least contrasts found are printed.
        const val ALONG = 40
        const val SHOWN = 8

        // The least contrast the rule gives an edge's colour with any face's, as WCAG asks of graphics.
        const val RULE_LEAST = 3.0

        // How many pixels either side of where the edge is placed its middle is looked for.
        const val ACROSS = 3
    }
}
