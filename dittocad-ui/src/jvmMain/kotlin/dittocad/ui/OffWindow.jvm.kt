package dittocad.ui

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlin.coroutines.CoroutineContext

internal actual val offWindow: CoroutineDispatcher = OffWindow.counted(Dispatchers.Default)

internal actual val offWindowFiles: CoroutineDispatcher = OffWindow.counted(Dispatchers.IO)

/**
 * The work the window has handed off its thread and not yet handed back: the engine's evaluations from when they are
 * asked until their results are handed to the window's thread, and what its coroutines run off its thread; and apart,
 * the work behind them ([begin] with behind), as the collision search, which the window shows when it comes and never
 * waits for. A check or a test waits for none of the first to be left ([awaitQuiet]), then for the window's thread to
 * run what was handed back: the window has then nothing more to do until it is given something. One that reads what
 * the work behind finds waits for it apart ([awaitEnding], [awaitAll]). Nothing is timed.
 */
object OffWindow {
    private val lock = Object()

    /** The pieces begun and not yet ended, the window's and those behind it. Guarded by [lock]. */
    private var running = 0
    private var runningBehind = 0

    /** How many pieces have ended since this was loaded, of either kind. Guarded by [lock]. */
    private var ended = 0L

    /** A piece of work begins off the window's thread, [behind] it where so; [end] is called once for it, however it ends. */
    internal fun begin(behind: Boolean = false) {
        synchronized(lock) { if (behind) runningBehind++ else running++ }
    }

    /** A piece of work begun ([begin]) has ended, its result handed back to the window's thread where it has one. */
    internal fun end(behind: Boolean = false) {
        synchronized(lock) {
            if (behind) runningBehind-- else running--
            ended++
            lock.notifyAll()
        }
    }

    /** Whether none of the work the window waits for is off its thread now: work behind it may be. */
    val quiet: Boolean get() = synchronized(lock) { running == 0 }

    /** Whether no work at all is off the window's thread now, behind it neither. */
    val idle: Boolean get() = synchronized(lock) { running == 0 && runningBehind == 0 }

    /**
     * How many pieces of work have ended, ever: a check that looked at the window before reading [quiet] reads this
     * first, and where it moved since, a piece ended in between and its result may wait on the window's thread still.
     */
    val endings: Long get() = synchronized(lock) { ended }

    /** Waits until none of the work the window waits for is off its thread: what was handed back is then its to run. */
    fun awaitQuiet() {
        synchronized(lock) {
            while (running > 0) lock.wait()
        }
    }

    /**
     * Waits until a piece of work of either kind has ended since [seen] ([endings]), or none is left to end; whether one
     * ended. Read as one with what is left: a piece ending just before is an ending, never nothing left.
     */
    fun awaitEnding(seen: Long): Boolean = synchronized(lock) {
        while (ended == seen && running + runningBehind > 0) lock.wait()
        ended != seen
    }

    /** Waits until no work at all is off the window's thread, the work behind it ended too. */
    fun awaitAll() {
        synchronized(lock) {
            while (running + runningBehind > 0) lock.wait()
        }
    }

    /** [dispatcher], each piece it runs counted from when it is handed to it until it has run. */
    fun counted(dispatcher: CoroutineDispatcher): CoroutineDispatcher = object : CoroutineDispatcher() {
        override fun isDispatchNeeded(context: CoroutineContext) = dispatcher.isDispatchNeeded(context)

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            begin()
            dispatcher.dispatch(
                context,
                Runnable {
                    try {
                        block.run()
                    } finally {
                        end()
                    }
                },
            )
        }

        override fun toString() = "counted $dispatcher"
    }
}
