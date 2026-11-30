package dittocad.ui

import com.sun.management.HotSpotDiagnosticMXBean
import java.lang.management.ManagementFactory
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Whether an asked-for collection runs beside the app (the exe's `-XX:+ExplicitGCInvokesConcurrent`): without it, one
 * stops every thread for a whole collection, and none is asked for.
 */
private val besideTheApp = "-XX:+ExplicitGCInvokesConcurrent" in ManagementFactory.getRuntimeMXBean().inputArguments

/** The least room past what the heap held after its last collection worth handing back. */
private const val LEAST_ROOM = 256L shl 20

/** The least time between two collections asked for, so a run of short rests asks for one. */
private const val LEAST_GAP_NANOS = 5_000_000_000L

@Volatile private var lastAsked = Long.MIN_VALUE / 2

// Whether a collection is asked for and not yet begun: asks meanwhile come to that one.
private val pending = AtomicBoolean(false)

// The thread that asks for the collection and waits for it: never the caller's, which is the window's own.
private val asker = Executors.newSingleThreadExecutor { work -> Thread(work, "dittoCAD heap rest").apply { isDaemon = true } }

/**
 * [ask] run on a thread of its own, the caller never waiting on it: a collection asked for, even one beside the app,
 * holds the thread that asks till its cycle ends, and the window's thread asked as each collision search ended, 370 to
 * 780 ms each time, every 5 s while searches ran (the RC buggy on the PC, 2026-11-26). Asks while one is waiting to
 * begin come to that one.
 */
internal fun handOff(ask: () -> Unit) {
    if (!pending.compareAndSet(false, true)) return
    asker.execute {
        pending.set(false)
        ask()
    }
}

/**
 * A collection beside the app, asked for on a thread of its own ([handOff]), which ends by making the heap fit what it holds, where the heap has room past that of
 * more than half of it and [LEAST_ROOM]: G1 makes the heap smaller only at the end of such a collection, and one comes
 * by itself only after seconds with none at all, which a window that keeps drawing never has.
 */
internal actual fun handBackAtRest() {
    if (!besideTheApp) return
    val now = System.nanoTime()
    if (now - lastAsked < LEAST_GAP_NANOS) return
    lastAsked = now
    val rest = ++rests
    handOff {
        val memory = ManagementFactory.getMemoryMXBean()
        var before: Long? = null
        // Looked at again each time the collector may have taken more, while no other rest has begun since.
        while (rest == rests) {
            val held = ManagementFactory.getMemoryPoolMXBeans().sumOf { pool -> pool.collectionUsage?.used ?: 0L }
            when (restStep(memory.heapMemoryUsage.committed, held, before)) {
                // The platform's own way to ask for one: with the option above it starts a concurrent cycle, never a stop.
                RestStep.COLLECT -> return@handOff fittedClose { memory.gc() }
                RestStep.DONE -> return@handOff
                RestStep.WAIT -> Thread.sleep(lookAgainMillis)
            }
            before = held
        }
    }
}

/**
 * How long a rest waits before it looks at the heap again: long enough for a collection to have come, the periodic one
 * at rest (`G1PeriodicGCInterval`) twice over, or the least gap between asks where there is none.
 */
private val lookAgainMillis: Long = 2 * maxOf(
    LEAST_GAP_NANOS / NANOS_IN_MILLI,
    runCatching {
        ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean::class.java).getVMOption("G1PeriodicGCInterval").value.toLong()
    }.getOrDefault(0L),
)

/** How many rests have begun: one that began after another ends the other's waiting. */
@Volatile private var rests = 0

private const val NANOS_IN_MILLI = 1_000_000L

/** What a rest does next, the heap looked at once more. */
internal enum class RestStep { COLLECT, WAIT, DONE }

/**
 * What a rest does with a heap of [committed] bytes holding [held] after its last collection, [heldBefore] when it
 * looked last: hands back what is worth it ([worthHandingBack]); else waits while what it holds still falls, as the
 * collector goes on taking what a finished piece of work left, and is done once it no longer does.
 */
internal fun restStep(committed: Long, held: Long, heldBefore: Long?): RestStep = when {
    worthHandingBack(committed, held) -> RestStep.COLLECT
    heldBefore == null || held < heldBefore -> RestStep.WAIT
    else -> RestStep.DONE
}

/**
 * [collect] run with the heap made to fit what it holds as closely as it is ever let shrink to while working: the
 * least room it keeps free (`MinHeapFreeRatio`) taken as the most too (`MaxHeapFreeRatio`), the working most given back
 * after. While working the heap keeps the working most free, so that it is not grown again at once; at rest that room
 * holds nothing, and on the RC buggy it was 640 MB of 1.72 GB (the PC, 2026-11-26).
 */
private fun fittedClose(collect: () -> Unit) {
    val options = ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean::class.java)
    val working = runCatching { options.getVMOption(MOST_FREE).value }.getOrNull()
    val least = runCatching { options.getVMOption(LEAST_FREE).value }.getOrNull()
    val fitted = working != null && least != null && runCatching { options.setVMOption(MOST_FREE, least) }.isSuccess
    try {
        collect()
    } finally {
        if (fitted) options.setVMOption(MOST_FREE, working)
    }
}

private const val MOST_FREE = "MaxHeapFreeRatio"
private const val LEAST_FREE = "MinHeapFreeRatio"

/** Whether a heap of [committed] bytes holding [held] has room worth handing back: more than half of it and [LEAST_ROOM]. */
internal fun worthHandingBack(committed: Long, held: Long): Boolean = committed - held > maxOf(LEAST_ROOM, held / 2)
