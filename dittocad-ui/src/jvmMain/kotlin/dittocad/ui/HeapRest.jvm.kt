package dittocad.ui

import java.lang.management.ManagementFactory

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

/**
 * A collection beside the app, which ends by making the heap fit what it holds, where the heap has room past that of
 * more than half of it and [LEAST_ROOM]: G1 makes the heap smaller only at the end of such a collection, and one comes
 * by itself only after seconds with none at all, which a window that keeps drawing never has.
 */
internal actual fun handBackAtRest() {
    if (!besideTheApp) return
    val now = System.nanoTime()
    if (now - lastAsked < LEAST_GAP_NANOS) return
    val memory = ManagementFactory.getMemoryMXBean()
    val held = ManagementFactory.getMemoryPoolMXBeans().sumOf { pool -> pool.collectionUsage?.used ?: 0L }
    if (!worthHandingBack(memory.heapMemoryUsage.committed, held)) return
    lastAsked = now
    // The platform's own way to ask for one: with the option above it starts a concurrent cycle, never a stop.
    memory.gc()
}

/** Whether a heap of [committed] bytes holding [held] has room worth handing back: more than half of it and [LEAST_ROOM]. */
internal fun worthHandingBack(committed: Long, held: Long): Boolean = committed - held > maxOf(LEAST_ROOM, held / 2)
