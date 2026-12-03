package dittocad.desktop

import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.InternalComposeTracingApi
import com.sun.management.GarbageCollectionNotificationInfo
import org.jetbrains.skia.Canvas
import org.jetbrains.skiko.SkiaLayer
import org.jetbrains.skiko.SkikoRenderDelegate
import java.awt.AWTEvent
import java.awt.EventQueue
import java.awt.Toolkit
import java.lang.management.ManagementFactory
import java.util.ArrayDeque
import javax.management.NotificationEmitter
import javax.management.openmbean.CompositeData

private const val KEPT_NANOS = 5_000_000_000L

/** An event the window's thread took at least this long over is named in a slow frame's anatomy. */
private const val EVENT_NAMED_NANOS = 2_000_000L

/** An onRender composing longer than this names the composables it spent the time in, so many of them. */
private const val COMPOSABLES_TOLD_NANOS = 4_000_000L
private const val COMPOSABLES_TOLD = 8

/** An event running longer than this has the window thread's stack looked at once, so many frames of it told. */
private const val LOOK_AFTER_NANOS = 9_000_000L
private const val STACK_TOLD = 28
private const val ASKERS_TOLD = 6
private val NEW_LINE = System.lineSeparator()

/** How deep composables are followed one by one. */
private const val MOST_DEPTH = 512

/**
 * What the window's thread did in each slow window frame, for the orbit check alone: how long Compose drew the interface
 * in (its onRender: the frame's callbacks, composing, laying out and recording), how much of that was composing, which
 * other events it dispatched and how long each took, the window thread's own CPU time, and the collector's pauses in the
 * span. What is left of the frame is waiting: for the GPU's thread, a lock, or the next refresh. Nothing is sampled, so
 * nothing else stops for it.
 */
@OptIn(InternalComposeTracingApi::class)
internal class FrameAnatomy(layer: SkiaLayer) : AutoCloseable {
    private class Span(val from: Long, val to: Long, val composing: Long = 0, val what: String = "", val composables: String = "")

    private val renders = ArrayDeque<Span>()
    private val events = ArrayDeque<Span>()
    private val pauses = ArrayDeque<Span>()
    private val asks = ArrayDeque<Span>()
    private val window = Thread.currentThread()

    // The window thread's composing in the onRender under way: the time spent in outermost composables.
    private var depth = 0
    private var composingFrom = 0L
    private var composing = 0L

    // Each composable's own time in the onRender under way, and its time with what it holds, outermost call counted.
    private val starts = LongArray(MOST_DEPTH)
    private val held = LongArray(MOST_DEPTH)
    private val names = arrayOfNulls<String>(MOST_DEPTH)
    private val own = HashMap<String, Long>()
    private val whole = HashMap<String, Long>()

    private val tracer = object : CompositionTracer {
        override fun isTraceInProgress() = Thread.currentThread() === window

        override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) {
            val now = System.nanoTime()
            if (depth == 0) composingFrom = now
            if (depth < MOST_DEPTH) {
                starts[depth] = now
                held[depth] = 0
                names[depth] = info
            }
            depth++
        }

        override fun traceEventEnd() {
            if (depth == 0) return
            depth--
            val now = System.nanoTime()
            if (depth < MOST_DEPTH) {
                val took = now - starts[depth]
                val name = names[depth]!!.substringBefore(" (")
                own.merge(name, took - held[depth], Long::plus)
                if ((0 until depth).none { names[it]!!.substringBefore(" (") == name }) whole.merge(name, took, Long::plus)
                if (depth > 0) held[depth - 1] += took
            }
            if (depth == 0) composing += now - composingFrom
        }
    }

    private val drawing = layer.renderDelegate
    private val layer = layer

    // When the event under way began, and where the window's thread stood once it had run long: one thread looked at,
    // the window's alone, so no other stops.
    @Volatile private var dispatching = 0L

    @Volatile private var stood: String? = null

    @Volatile private var looking = true

    private val looker = Thread({
        var looked = 0L
        while (looking) {
            val began = dispatching
            if (began != 0L && began != looked && System.nanoTime() - began > LOOK_AFTER_NANOS) {
                looked = began
                val stack = window.stackTrace.map { "${it.className.substringAfterLast('.')}.${it.methodName}" }
                    .filterNot { it.startsWith("EventQueue") || it.startsWith("EventDispatchThread") || it.startsWith("FrameAnatomy") }
                if (dispatching == began) stood = stack.take(STACK_TOLD).joinToString(" < ")
            }
            Thread.sleep(1)
        }
    }, "frame anatomy").apply { isDaemon = true }

    private val queue = object : EventQueue() {
        override fun dispatchEvent(event: AWTEvent) {
            val start = System.nanoTime()
            stood = null
            dispatching = start
            try {
                super.dispatchEvent(event)
            } finally {
                dispatching = 0L
                val end = System.nanoTime()
                if (end - start >= EVENT_NAMED_NANOS) {
                    val at = stood?.let { " {$it}" }.orEmpty()
                    keep(events, Span(start, end, what = "${event.javaClass.simpleName} ${event.source?.javaClass?.simpleName}$at"))
                }
            }
        }
    }

    // Collector notifications say when a pause began and ended in milliseconds since the JVM started.
    private val jvmStarted = System.nanoTime() - ManagementFactory.getRuntimeMXBean().uptime * NANOS_PER_MILLI

    private val collected = javax.management.NotificationListener { notification, _ ->
        if (notification.type != GarbageCollectionNotificationInfo.GARBAGE_COLLECTION_NOTIFICATION) return@NotificationListener
        val info = GarbageCollectionNotificationInfo.from(notification.userData as CompositeData)
        // A concurrent cycle's notification spans the cycle, not a pause: only pauses stop the window's thread.
        if (info.gcName.contains("Concurrent") || info.gcName.contains("Cycles")) return@NotificationListener
        val from = jvmStarted + info.gcInfo.startTime * NANOS_PER_MILLI
        keep(pauses, Span(from, from + info.gcInfo.duration * NANOS_PER_MILLI, what = info.gcName))
    }

    private val collectors = ManagementFactory.getGarbageCollectorMXBeans().filterIsInstance<NotificationEmitter>()

    init {
        Composer.setTracer(tracer)
        layer.renderDelegate = object : SkikoRenderDelegate {
            override fun onRender(canvas: Canvas, width: Int, height: Int, nanoTime: Long) {
                val start = System.nanoTime()
                composing = 0
                own.clear()
                whole.clear()
                drawing?.onRender(canvas, width, height, nanoTime)
                val end = System.nanoTime()
                keep(renders, Span(start, end, composing, composables = if (composing > COMPOSABLES_TOLD_NANOS) composablesSaid() else ""))
            }
        }
        Toolkit.getDefaultToolkit().systemEventQueue.push(queue)
        collectors.forEach { it.addNotificationListener(collected, null, null) }
        looker.start()
    }

    // Who asks Swing to paint the window again, and how often: each asker's stack, counted.
    private val askers = java.util.concurrent.ConcurrentHashMap<String, Int>()

    private val asking = object : javax.swing.RepaintManager() {
        override fun addDirtyRegion(c: javax.swing.JComponent?, x: Int, y: Int, w: Int, h: Int) {
            val stack = Thread.currentThread().stackTrace.drop(2).take(STACK_TOLD)
                .joinToString(" < ") { "${it.className.substringAfterLast('.')}.${it.methodName}" }
            askers.merge("${c?.javaClass?.simpleName} ${w}x$h {$stack}", 1, Int::plus)
            val now = System.nanoTime()
            keep(
                asks,
                Span(
                    now,
                    now,
                    what =
                    "${c?.javaClass?.simpleName} ${w}x$h by " + stack.split(" < ").drop(2).take(3).joinToString(" < "),
                ),
            )
            super.addDirtyRegion(c, x, y, w, h)
        }
    }

    init {
        javax.swing.RepaintManager.setCurrentManager(asking)
    }

    /** Who asked Swing to paint, most often first. */
    fun askersSaid(): String = askers.entries.sortedByDescending { it.value }.take(ASKERS_TOLD)
        .joinToString(NEW_LINE) { "  ${it.value} ${it.key}" }

    private fun composablesSaid(): String {
        val millis = { nanos: Long -> "%.1f".format(nanos.toDouble() / NANOS_PER_MILLI) }
        val top = { from: Map<String, Long> -> from.entries.sortedByDescending { it.value }.take(COMPOSABLES_TOLD) }
        return " [own: " + top(own).joinToString { "${it.key} ${millis(it.value)}" } + "; with what they hold: " +
            top(whole).joinToString { "${it.key} ${millis(it.value)}" } + "]"
    }

    private fun keep(into: ArrayDeque<Span>, span: Span) = synchronized(into) {
        into.addLast(span)
        while (into.isNotEmpty() && span.to - into.first().to > KEPT_NANOS) into.removeFirst()
    }

    private fun within(from: Long, to: Long, spans: ArrayDeque<Span>) =
        synchronized(spans) { spans.filter { it.to > from && it.from < to } }

    private fun overlap(span: Span, from: Long, to: Long) = (minOf(span.to, to) - maxOf(span.from, from)).coerceAtLeast(0)

    /** The frame from [from] to [to] (nanoseconds), [cpu] nanoseconds of it the window thread's own, in words. */
    fun said(from: Long, to: Long, cpu: Long): String {
        val millis = { nanos: Long -> "%.1f".format(nanos.toDouble() / NANOS_PER_MILLI) }
        val drawn = within(from, to, renders)
        val drawnFor = drawn.sumOf { overlap(it, from, to) }
        // Composing is told whole for each onRender in the span: it is not known where in its onRender it fell.
        val composed = drawn.sumOf { it.composing }
        val longest = drawn.maxOfOrNull { it.to - it.from } ?: 0
        val others = within(from, to, events)
        val paused = within(from, to, pauses)
        val slowest = drawn.maxByOrNull { it.to - it.from }?.composables.orEmpty()
        return "${millis(to - from)} ms: the interface drawn ${drawn.size} times for ${millis(drawnFor)} ms of it, the longest " +
            "${millis(longest)} ms, ${millis(composed)} ms composing$slowest; ${millis(cpu)} ms on the window thread's CPU; " +
            "collector paused ${millis(paused.sumOf { overlap(it, from, to) })} ms" +
            paused.joinToString("") { " (${it.what} ${millis(it.to - it.from)} ms)" } +
            "; other events: " + (others.joinToString { "${it.what} ${millis(it.to - it.from)} ms" }.ifEmpty { "none" }) +
            "; Swing asked to paint: " +
            (synchronized(asks) { asks.filter { it.from in from..to } }.joinToString { it.what }.ifEmpty { "never" })
    }

    override fun close() {
        looking = false
        collectors.forEach { runCatching { it.removeNotificationListener(collected) } }
        layer.renderDelegate = drawing
        Composer.setTracer(null)
    }
}
