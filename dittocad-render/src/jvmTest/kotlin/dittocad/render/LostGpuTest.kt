package dittocad.render

import de.fabmax.kool.math.Vec2i
import de.fabmax.kool.platform.WindowSubsystem
import de.fabmax.kool.platform.headless.HeadlessFrameLoop
import de.fabmax.kool.platform.headless.HeadlessWindowSubsystem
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
import java.awt.Rectangle
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

private const val WIDTH = 320
private const val HEIGHT = 200
private const val PIXEL_BYTES = 4

/** Far longer than a frame takes on a busy machine: past it the view hangs. */
private const val HUNG_MINUTES = 2L

/**
 * A GPU lost while a model is shown, as when its driver stops, never ends the process: the model is drawn again on
 * another by itself, the same picture, and the view follows as before. While there is none to be had it says so, and the
 * model comes back once there is. In a JVM of its own, whose one context is the view's.
 */
@Alone
class LostGpuTest {
    private val box = Solids.box(Vec3(60.0, 40.0, 20.0), "box").orThrow()
    private val scene = Scene(listOf(SceneBody("box", box, Tessellator(0.01).mesh(box).orThrow(), Rgb(205, 109, 138))))
    private val camera = Camera.framing(box.bounds)
    private val look = Look(List(scene.faces.size + 1) { null }, Rgb(14, 15, 18), 1.0)

    private fun frame(turn: Int): ModelFrame {
        val framing = Framing(camera.orbited(0.2 * turn, 0.0), WIDTH, HEIGHT)
        return ModelFrame(scene, emptyList(), look, framing, Backdrop(BACKGROUND, null), emptyList())
    }

    /** Pictures read back into memory, on a GPU that can be refused to it. */
    private class Read : FrameTarget {
        @Volatile var refused = false

        /** The picture drawn last. */
        @Volatile var picture: ByteArray? = null
        private var window = made()

        private fun made() = HeadlessWindowSubsystem(Vec2i(WIDTH, HEIGHT), frameLoop = HeadlessFrameLoop.Manual).apply {
            onFrame { drawn ->
                val pixels = drawn.pixels.duplicate()
                picture = ByteArray(WIDTH * HEIGHT * PIXEL_BYTES).also { into ->
                    repeat(HEIGHT) { row ->
                        pixels.position(row * drawn.rowStride).get(into, row * WIDTH * PIXEL_BYTES, WIDTH * PIXEL_BYTES)
                    }
                }
            }
        }

        override val subsystem: WindowSubsystem get() = if (refused) error("no GPU, as the test asks") else window

        override fun renew() {
            window = made()
        }

        override suspend fun renderFrame(drawn: DrawnFrame?) = window.renderFrame()

        override fun showing() = true

        override val displayable: Boolean get() = true

        override fun pixels() = Rectangle(0, 0, WIDTH, HEIGHT)

        override fun watch(going: () -> Unit, shown: () -> Unit) = Unit

        override fun describe() = "read back"
    }

    @Test
    fun aModelIsDrawnAgainOnAnotherGpuOnceTheOneItWasDrawnOnIsLost() {
        val target = Read()
        val view = SurfaceView(target)
        val presented = LinkedBlockingQueue<ByteArray>()
        val lacked = LinkedBlockingQueue<List<Lacking?>>()
        view.presented = { presented += checkNotNull(target.picture) }
        view.lacks = { lacked += listOf(it) }

        // The first frames stand in, empty, while the scene's meshes are made ready: the first that draws it is waited for.
        val drawn = CountDownLatch(1)
        view.show(frame(0)) { drawn.countDown() }
        if (!drawn.await(HUNG_MINUTES, TimeUnit.MINUTES)) hung("the first picture of the model")
        val first = checkNotNull(target.picture)
        presented.clear()
        view.show(frame(1))
        val turned = presented.next("the turned model")
        assertFalse(first.contentEquals(turned), "the picture follows the view")
        assertEquals(listOf<Lacking?>(null), lacked.poll())

        // Lost with nothing being drawn: the next frame finds out, and is drawn on another GPU.
        view.loseGpu()
        view.show(frame(0))
        assertContentEquals(first, presented.next("the model on another GPU"), "the model is drawn as before it was lost")
        assertEquals(1, view.losses)
        assertEquals(listOf<Lacking?>(null), lacked.poll(), "nothing is said to be missing where another GPU is had at once")

        // Lost again with none to be had: said, and nothing drawn, until there is one.
        target.refused = true
        view.loseGpu()
        view.show(frame(1))
        assertEquals(listOf<Lacking?>(Lacking.STOPPED), lacked.next("word that no GPU is to be had"))
        assertTrue(presented.isEmpty(), "nothing is presented without a GPU")
        target.refused = false
        assertContentEquals(turned, presented.next("the model on a GPU again"), "the model comes back by itself, as shown by then")
        assertEquals(2, view.losses)
        view.show(frame(0))
        assertContentEquals(first, presented.next("the model turned back"), "and follows the view as before")
    }

    private fun <T : Any> LinkedBlockingQueue<T>.next(what: String): T = poll(HUNG_MINUTES, TimeUnit.MINUTES) ?: hung(what)

    /** Fails with what every thread is doing, which tells where the view hangs. */
    private fun hung(what: String): Nothing = fail(
        Thread.getAllStackTraces().entries.joinToString("\n\n", "waited $HUNG_MINUTES minutes for $what\n") { (thread, stack) ->
            stack.joinToString("\n", "${thread.name} (${thread.state})\n") { "    at $it" }
        },
    )
}
