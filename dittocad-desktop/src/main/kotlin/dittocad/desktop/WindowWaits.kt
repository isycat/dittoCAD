package dittocad.desktop

import dittocad.render.Happenings
import dittocad.ui.ModelSurface
import dittocad.ui.OffWindow
import org.jetbrains.skia.Canvas
import org.jetbrains.skiko.SkiaLayer
import org.jetbrains.skiko.SkikoRenderDelegate
import java.awt.AWTEvent
import java.awt.Toolkit
import java.awt.event.InvocationEvent
import java.util.concurrent.atomic.AtomicInteger

/**
 * How a check of a real window waits: for what it waits on to come, looked at again each time something happens (an
 * event run on the window's thread, a frame presented), never for a time. One that never comes is the hang guard's
 * to report ([HangGuard]), with what was waited on.
 */
internal object WindowWaits {
    /** The pace on the window's pointer events, and the frames its interface draws, once the window is shown. */
    private val watched = java.util.concurrent.atomic.AtomicReference<Pair<PointerPace, InterfaceFrames?>?>()

    /** Starts the hang guard over the run of [what], and puts the pace on the window's pointer events, as the exe does. */
    fun install(what: String): PointerPace {
        HangGuard.start(what)
        return PointerPace.install(::dispatched)
    }

    /** Each event the window's thread runs, other than a check's own looks ([onWindow]), counts as a happening. */
    private fun dispatched(event: AWTEvent) {
        if (event !is Look) Happenings.happened()
    }

    /** Watches [window], shown, its pointer events paced by [pace]: [still] and [shown] wait on its frames too. */
    fun watch(window: java.awt.Window, pace: PointerPace) {
        watched.set(pace to onWindow { findLayer(window)?.let(::InterfaceFrames) })
    }

    /** A check's own look at the window, run on its thread: never a happening, or each look would wake the next. */
    private class Look(action: Runnable, val done: Any) : InvocationEvent(Toolkit.getDefaultToolkit(), action, done, true)

    /** [action]'s result, run on the window's thread once what it was given before has run; its failure raised here. */
    fun <T> onWindow(action: () -> T): T {
        var result: Result<T>? = null
        val done = Object()
        val look = Look({ result = runCatching(action) }, done)
        synchronized(done) {
            Toolkit.getDefaultToolkit().systemEventQueue.postEvent(look)
            while (!look.isDispatched) done.wait()
        }
        return checkNotNull(result).getOrThrow()
    }

    /** Waits for [value], [what] and where things stand named to the hang guard while it waits. */
    fun <T : Any> waitFor(what: String, standing: () -> String = { "" }, value: () -> T?): T =
        HangGuard.waitingFor({ what + standing().takeIf { it.isNotEmpty() }?.let { ". $it" }.orEmpty() }) { awaitValue(value) }

    private tailrec fun <T : Any> awaitValue(value: () -> T?, seen: Long = Happenings.count): T =
        value() ?: awaitValue(value, Happenings.awaitAfter(seen))

    /**
     * Waits until nothing the window handed off its thread is left, its thread has run everything it was given, the
     * pace holds no pointer event back, and the interface has drawn a frame begun after all that: what was asked of
     * it is done and drawn, though the GPU's frame of the model may still be on its way ([shown]).
     */
    fun still(what: String = "the window to be still") {
        val (pace, frames) = watched.get() ?: (null to null)
        HangGuard.waitingFor({ what }) {
            while (true) {
                OffWindow.awaitQuiet()
                val busy = onWindow { Toolkit.getDefaultToolkit().systemEventQueue.peekEvent() != null || pace?.holding == true }
                if (!busy && OffWindow.quiet) break
                // A move the pace holds is handed on by the next frame, or by its timer: either is a happening.
                val seen = Happenings.count
                if (onWindow { pace?.holding == true }) Happenings.awaitAfter(seen) else onWindow { }
            }
        }
        frames?.drawn(what)
    }

    /**
     * Waits until the window is [still] and the GPU has presented every frame it was given on [surface]: what the
     * window shows then is what it was asked to show.
     */
    fun shown(surface: ModelSurface?, what: String = "the window shown") {
        still(what)
        surface?.let { waitFor("$what: the window's surface presenting what it was given") { Unit.takeIf { !surface.presenting } } }
    }
}

/**
 * Counts the frames Compose draws a window's interface in, from its [layer], so a picture waits for one drawn after what
 * it shows: the interface's own picture is the frame it drew last, which may be from before the step.
 */
internal class InterfaceFrames(private val layer: SkiaLayer) {
    private val count = AtomicInteger()

    init {
        val drawing = layer.renderDelegate
        layer.renderDelegate = object : SkikoRenderDelegate {
            override fun onRender(canvas: Canvas, width: Int, height: Int, nanoTime: Long) {
                drawing?.onRender(canvas, width, height, nanoTime)
                count.incrementAndGet()
                Happenings.happened()
            }
        }
    }

    /** Waits until the interface has drawn a frame begun after this call, asking it to draw. */
    fun drawn(what: String) {
        // A frame being drawn as this is called may have begun before: the one after it is waited for.
        val before = count.get()
        WindowWaits.waitFor("$what, the interface drawn") {
            Unit.takeIf { count.get() >= before + 2 } ?: run {
                WindowWaits.onWindow { layer.needRedraw() }
                null
            }
        }
    }
}
