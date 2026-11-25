package dittocad.desktop

import java.awt.AWTEvent
import java.awt.EventQueue
import java.awt.Toolkit
import java.util.ArrayDeque
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** The property that has the orbit check watch where every thread stands during its slow frames: `true`. */
internal const val STALL_WATCH = "dittocad.stallWatch"

/** How often the watch looks at the threads, and how long it keeps what it saw, in nanoseconds. */
private const val LOOK_NANOS = 2_000_000L
private const val KEPT_NANOS = 3_000_000_000L
private const val NANOS_IN_MILLI = 1_000_000L
private const val NANOS_IN_MICRO = 1_000L

/** How long closing the watch waits for what it has still to tell. */
private const val TELLING_SECONDS = 10L

/** How many of a stack's frames are told, from its top. */
private val FRAMES_TOLD = Integer.getInteger("dittocad.stallWatch.frames", 14)

/**
 * Where every thread stood, looked at every [LOOK_NANOS], and every event the window's thread dispatched with how long
 * it took, kept for the last [KEPT_NANOS]: what a frame that came late was waiting on, told by [tell] for its span. A
 * diagnostic for the orbit check alone, where -D[STALL_WATCH]=true asks for it: looking at every thread stops them all
 * for a moment, so it is never on in the app.
 */
internal class StallWatch : AutoCloseable {
    private class Look(val at: Long, val thread: String, val state: Thread.State, val stack: List<String>)

    private class Dispatched(val at: Long, val took: Long, val what: String)

    private val looks = ArrayDeque<Look>()
    private val events = ArrayDeque<Dispatched>()

    @Volatile private var watching = true

    private val queue = object : EventQueue() {
        override fun dispatchEvent(event: AWTEvent) {
            val start = System.nanoTime()
            try {
                super.dispatchEvent(event)
            } finally {
                val end = System.nanoTime()
                synchronized(events) {
                    val what = "${event.javaClass.simpleName} ${event.id} ${event.source?.javaClass?.simpleName}"
                    events.addLast(Dispatched(start, end - start, what))
                    while (events.isNotEmpty() && end - events.first().at > KEPT_NANOS) events.removeFirst()
                }
            }
        }
    }

    private val looker = Thread({
        while (watching) {
            val now = System.nanoTime()
            val seen = Thread.getAllStackTraces().filterKeys { it !== Thread.currentThread() }.map { (thread, stack) ->
                Look(now, thread.name, thread.state, stack.take(FRAMES_TOLD).map(StackTraceElement::toString))
            }
            synchronized(looks) {
                seen.forEach(looks::addLast)
                while (looks.isNotEmpty() && now - looks.first().at > KEPT_NANOS) looks.removeFirst()
            }
            Thread.sleep(LOOK_NANOS / NANOS_IN_MILLI)
        }
    }, "stall watch").apply { isDaemon = true }

    init {
        Toolkit.getDefaultToolkit().systemEventQueue.push(queue)
        looker.start()
    }

    /**
     * Prints, for the frame that ended at [to] after starting at [from] (nanoseconds), every thread whose stack moved or
     * that ran in the span, each stack it stood in with how many looks found it there, and every event the window's
     * thread dispatched in the span, with how long it took.
     */
    fun tell(name: String, from: Long, to: Long) = teller.execute { told(name, from, to) }

    // Told off the window's thread: writing what was seen took the window's thread most of a slow frame it was telling.
    private val teller = Executors.newSingleThreadExecutor { Thread(it, "stall watch telling").apply { isDaemon = true } }

    private fun told(name: String, from: Long, to: Long) {
        val inSpan = synchronized(looks) { looks.filter { it.at in from..to } }
        val dispatched = synchronized(events) { events.filter { it.at + it.took >= from && it.at <= to } }
        println("stall watch, $name: a frame of ${(to - from) / NANOS_IN_MILLI} ms, ${inSpan.map { it.at }.distinct().size} looks")
        inSpan.groupBy { it.thread }.forEach { (thread, seen) ->
            val runs = seen.groupingBy { "${it.state} ${it.stack.joinToString(" < ")}" }.eachCount()
            val idle = runs.size == 1 && seen.first().state != Thread.State.RUNNABLE
            if (!idle) {
                println("  thread $thread:")
                runs.entries.sortedByDescending { it.value }.forEach { (stack, count) -> println("    $count x $stack") }
            }
        }
        dispatched.forEach { println("  event at +${(it.at - from) / NANOS_IN_MILLI} ms took ${it.took / NANOS_IN_MICRO} us: ${it.what}") }
    }

    override fun close() {
        watching = false
        looker.join()
        teller.shutdown()
        teller.awaitTermination(TELLING_SECONDS, TimeUnit.SECONDS)
    }

    companion object {
        /** A watch where the JVM was asked for one, else null. */
        fun asked(): StallWatch? = if (System.getProperty(STALL_WATCH) == "true") StallWatch() else null
    }
}
