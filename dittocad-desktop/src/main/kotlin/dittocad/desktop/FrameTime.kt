package dittocad.desktop

import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Delay
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.InternalCoroutinesApi
import java.awt.EventQueue
import java.util.PriorityQueue
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.resume

/** Nanoseconds in a millisecond. */
private const val NANOS_IN_MILLI = 1_000_000L

/**
 * The time a check's window runs on: its frames' time, never the clock's. The window's coroutines run where they are
 * resumed, as they do with nothing to dispatch them; a delay among them, and a time limit such as a double click's or a
 * long press's, ends when the frames' time passes it ([passTo]), however long the machine took to make those frames.
 * A check then waits for what happens, never for a time: a slow machine makes the same frames, only later.
 */
@OptIn(InternalCoroutinesApi::class)
internal class FrameTime :
    CoroutineDispatcher(),
    Delay {
    private class Due(val at: Long, val wait: Long, val order: Long, val run: () -> Unit)

    /** The delays waiting, soonest first, in the order asked where two end at once. Guarded by this. */
    private val due = PriorityQueue<Due>(compareBy<Due>({ it.at }, { it.order }))

    /** How many delays have been asked for. Guarded by this. */
    private var asked = 0L

    /** The frames' time now, in nanoseconds. Guarded by this. */
    private var now = 0L

    /** How many delays have ended since this was made: something the window was waiting on came. */
    @Volatile
    var ended = 0L
        private set

    /** The time the last delay waiting now ends at, in nanoseconds; null where none waits that ever ends. */
    val lastDue: Long? get() = synchronized(this) { due.filter { it.at < Long.MAX_VALUE }.maxOfOrNull { it.at } }

    /**
     * How long each delay waiting now was asked to wait, shortest first: where the same waits are asked again as soon as
     * they end, as a caret's blink asks, time passing brings nothing new.
     */
    val waits: List<Long> get() = synchronized(this) { due.map { it.wait }.sorted() }

    override fun isDispatchNeeded(context: CoroutineContext) = false

    // Asked only to yield: what yields goes on after what the window's thread already has to do.
    override fun dispatch(context: CoroutineContext, block: Runnable) = EventQueue.invokeLater(block)

    override fun scheduleResumeAfterDelay(timeMillis: Long, continuation: CancellableContinuation<Unit>) {
        val waiting = after(timeMillis) { continuation.resume(Unit) }
        continuation.invokeOnCancellation { drop(waiting) }
    }

    override fun invokeOnTimeout(timeMillis: Long, block: Runnable, context: CoroutineContext): DisposableHandle {
        val waiting = after(timeMillis, block::run)
        return DisposableHandle { drop(waiting) }
    }

    /** Passes the frames' time to [time], in nanoseconds: each delay ending by then ends, soonest first, here. */
    fun passTo(time: Long) {
        while (true) {
            val next = synchronized(this) {
                due.peek()?.takeIf { it.at <= time }?.also {
                    due.poll()
                    now = maxOf(now, it.at)
                }
            } ?: break
            ended++
            next.run()
        }
        synchronized(this) { now = maxOf(now, time) }
    }

    private fun after(timeMillis: Long, run: () -> Unit): Due = synchronized(this) {
        val wait = if (timeMillis > Long.MAX_VALUE / NANOS_IN_MILLI) Long.MAX_VALUE else timeMillis.coerceAtLeast(0L) * NANOS_IN_MILLI
        Due(if (wait > Long.MAX_VALUE - now) Long.MAX_VALUE else now + wait, wait, asked++, run).also(due::add)
    }

    private fun drop(waiting: Due) {
        synchronized(this) { due.remove(waiting) }
    }
}
