package dittocad.render

import de.fabmax.kool.math.Vec2i
import de.fabmax.kool.platform.headless.HeadlessFrame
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
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Frames drawn while the window's size changes under them. */
private const val FRAMES = 400

/** The longest the storm may take before the test fails rather than hangs. */
private const val DEADLINE_SECONDS = 120L

/** The window sizes the storm goes through, each one or two pixels from the last, as a window being maximised passes through. */
private val SIZES = listOf(
    Vec2i(301, 203), Vec2i(302, 203), Vec2i(302, 204), Vec2i(299, 201), Vec2i(320, 200), Vec2i(321, 199),
    Vec2i(1, 1), Vec2i(2, 3), Vec2i(383, 215), Vec2i(382, 215), Vec2i(380, 214), Vec2i(97, 311),
)

/**
 * A window whose size changes on another thread while frames are drawn draws every frame with every attachment the
 * size of the texture it draws into. Report 407: the orbit check died as its window grew to the screen's size, with
 * "Attachments have differing sizes: the depth attachment's texture view has extent (3822, 2151, 1) but is followed
 * by the color attachment at index 0's texture view which has (3819, 2150, 1)": the window's size was read again for
 * the depth attachment after the surface had been configured for an earlier read of it. wgpu ends the process on any
 * such refusal, so a regression ends this test's JVM.
 */
class ResizeStormTest {
    private val box = Solids.box(Vec3(60.0, 40.0, 20.0), "box").orThrow()
    private val scene = Scene(listOf(SceneBody("box", box, Tessellator(0.01).mesh(box).orThrow(), Rgb(205, 109, 138))))
    private val camera = Camera.framing(box.bounds)
    private val look = Look(List(scene.faces.size + 1) { null }, Rgb(14, 15, 18), 1.0)

    private fun frame(i: Int): ModelFrame {
        val size = SIZES[i % SIZES.size]
        val smoothing = Smoothing.entries[i / SIZES.size % Smoothing.entries.size]
        return ModelFrame(
            scene,
            emptyList(),
            look,
            Framing(camera.orbited(0.01 * i, 0.0), size.x, size.y),
            Backdrop(BACKGROUND, null),
            emptyList(),
            smoothing,
        )
    }

    @Test
    fun framesDrawnWhileTheWindowChangesSizeKeepTheirAttachmentsOneSize() {
        val view = OffscreenView()
        view.drawOnly(frame(0))
        val window = Offscreen.window.window
        val restored = window.framebufferSize
        val storming = AtomicBoolean(true)
        val resizes = AtomicInteger()
        // The window's own thread: its size changes between any two reads of it, in the middle of frames.
        val resizer = Thread({
            var i = 0
            while (storming.get()) {
                window.resizeNow(SIZES[i++ % SIZES.size])
                resizes.incrementAndGet()
                Thread.onSpinWait()
            }
        }, "resize storm").apply { isDaemon = true }
        val mismatches = AtomicInteger()
        val delivered = AtomicInteger()
        val seen: (HeadlessFrame) -> Unit = { f ->
            delivered.incrementAndGet()
            if (f.width <= 0 || f.height <= 0) mismatches.incrementAndGet()
        }
        val drawn = AtomicInteger()
        val drawing = Thread({
            Offscreen.window.onFrame(seen)
            try {
                repeat(FRAMES) {
                    view.place(if (it % 3 == 0) ModelPlace(it % 7, it % 5, 250 + it % 9, 180 + it % 4) else null)
                    view.drawAsSized(frame(it))
                    drawn.incrementAndGet()
                }
            } finally {
                Offscreen.window.removeFrameListener(seen)
            }
        }, "resize storm frames").apply { isDaemon = true }
        resizer.start()
        drawing.start()
        drawing.join(TimeUnit.SECONDS.toMillis(DEADLINE_SECONDS))
        storming.set(false)
        resizer.join()
        window.setSize(restored, 1f)
        view.drawOnly(frame(0))
        println("resize storm: $FRAMES frames drawn through ${resizes.get()} resizes, ${delivered.get()} delivered")
        assertEquals(FRAMES, drawn.get(), "every frame of the storm is drawn within $DEADLINE_SECONDS s")
        assertTrue(resizes.get() >= FRAMES, "the window changed size at least once a frame")
        assertEquals(0, mismatches.get(), "no frame was delivered without a size")
    }
}
