package dittocad.render

import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.viewport.Backdrop
import dittocad.viewport.Camera
import dittocad.viewport.Framing
import dittocad.viewport.Look
import dittocad.viewport.Mark
import dittocad.viewport.ModelFrame
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
import dittocad.viewport.Smoothing
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val WIDTH = 640
private const val HEIGHT = 400

/** Bodies with curved faces: cylinders and balls, finely tessellated, so most lines are outline candidates. */
private const val BODIES = 24
private const val RADIUS = 18.0
private const val CHORD = 0.02

/** Views the model is turned through. */
private const val TURNS = 8

/** The most of a model's lines a frame may draw: the edges, and the outlines that may be silhouettes from the eye. */
private const val MOST_DRAWN = 0.25

/** Corners of the strip each line is drawn as: the vertex shader's runs for a line. */
private const val RUNS_A_LINE = 4

/**
 * The lines a frame draws, culled on the GPU before they are drawn: every edge, and only the outlines that may be a
 * silhouette from the eye, of bodies the batch draws, listed in the order they are held. The picture is the one drawing
 * every line and leaving the vertex shader to discard those that do not show makes, pixel for pixel, turned, seen
 * through and in every smoothing;
 * and the vertex shader runs for a fraction of the lines: the RC buggy assembly's 1.06 million lines ran it 4.2 million
 * times a frame.
 */
class LineCullTest {
    private val bodies = (0 until BODIES).map { index ->
        val at = Frame(Vec3((index % 6) * 3 * RADIUS, (index / 6) * 3 * RADIUS, 0.0), Vec3.X, Vec3.Y)
        val solid = if (index % 2 == 0) {
            Solids.cylinder(RADIUS, 2 * RADIUS, "cylinder $index", at).orThrow()
        } else {
            Solids.revolve(
                Profile(
                    ProfileLoop.Path(
                        Vec2(0.0, -RADIUS),
                        listOf(Segment.ArcTo(Vec2(0.0, RADIUS), Vec2(0.0, 0.0), true), Segment.LineTo(Vec2(0.0, -RADIUS))),
                    ),
                ),
                at,
                Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
                2 * PI,
                "ball $index",
            ).orThrow()
        }
        SceneBody("body $index", solid, Tessellator(CHORD).mesh(solid).orThrow(), Rgb(205, 209, 238))
    }
    private val scene = Scene(bodies)
    private val camera = Camera.framing(bodies.map { it.body.bounds }.reduce { a, b -> a.union(b) })
    private val plain = Look(List(scene.faces.size + 1) { null }, Rgb(14, 15, 18), 1.0)

    /** The model with the faces of one body in four seen through: those bodies are drawn alone, the rest culled. */
    private val through = Look(
        List(scene.faces.size + 1) { id -> if (id > 0 && id % 4 == 0) Mark(Rgb(80, 140, 230), 0.2, 0.5) else null },
        Rgb(14, 15, 18),
        1.0,
    )

    private fun frame(turn: Int, look: Look = plain, smoothing: Smoothing = Smoothing.OFF) = ModelFrame(
        scene,
        emptyList(),
        look,
        Framing(camera.orbited(0.4 * turn, 0.15 * turn), WIDTH, HEIGHT),
        Backdrop(BACKGROUND, null),
        emptyList(),
        smoothing,
    )

    private fun pixels(view: OffscreenView, frame: ModelFrame): ByteArray {
        val bitmap = Bitmap().apply { check(allocPixels(ImageInfo(WIDTH, HEIGHT, ColorType.BGRA_8888, ColorAlphaType.OPAQUE))) }
        view.draw(frame, checkNotNull(bitmap.peekPixels()).addr, bitmap.rowBytes)
        return checkNotNull(bitmap.readPixels())
    }

    @Test
    fun culledLinesDrawTheSamePictureAsEveryLine() {
        val culled = OffscreenView(cullLines = true)
        val every = OffscreenView(cullLines = false)
        val frames = (0 until TURNS).map { frame(it) } +
            listOf(frame(1, through), frame(2, through)) +
            Smoothing.entries.map { frame(3, through, it) }
        frames.forEachIndexed { index, frame ->
            val (a, b) = pixels(culled, frame) to pixels(every, frame)
            val differ = (a.indices step 4).count { a[it] != b[it] || a[it + 1] != b[it + 1] || a[it + 2] != b[it + 2] }
            assertEquals(0, differ, "frame $index: $differ pixels differ from drawing every line")
        }
    }

    @Test
    fun aFrameDrawsAFractionOfItsLines() {
        val view = OffscreenView()
        view.drawOnly(frame(0))
        val held = view.linesHeld
        val drawn = (0 until TURNS).map { turn ->
            view.drawOnly(frame(turn))
            view.linesDrawn
        }
        val most = drawn.max()
        println("$BODIES curved bodies hold $held lines; a frame draws ${drawn.min()} to $most, ${RUNS_A_LINE * most} vertex runs")
        assertTrue(held > 50_000, "the model holds only $held lines")
        assertTrue(most > 0, "no frame drew a line")
        assertTrue(most <= held * MOST_DRAWN, "a frame drew $most of $held lines, over ${(MOST_DRAWN * 100).toInt()}%")
    }
}
