package dittocad.ui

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
 * holds the thread that asks till its cycle ends, and the window's thread asked as each clash search ended, 370 to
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
    handOff {
        val memory = ManagementFactory.getMemoryMXBean()
        val held = ManagementFactory.getMemoryPoolMXBeans().sumOf { pool -> pool.collectionUsage?.used ?: 0L }
        // The platform's own way to ask for one: with the option above it starts a concurrent cycle, never a stop.
        if (worthHandingBack(memory.heapMemoryUsage.committed, held)) memory.gc()
    }
}

/** Whether a heap of [committed] bytes holding [held] has room worth handing back: more than half of it and [LEAST_ROOM]. */
internal fun worthHandingBack(committed: Long, held: Long): Boolean = committed - held > maxOf(LEAST_ROOM, held / 2)
