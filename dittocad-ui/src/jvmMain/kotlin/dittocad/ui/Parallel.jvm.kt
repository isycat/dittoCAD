package dittocad.ui

import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue

internal actual fun <T, R> inParallel(items: List<T>, each: (T) -> R): List<R> =
    if (items.size < 2) items.map(each) else items.parallelStream().map(each).toList()

internal actual val SEVERAL_PROCESSORS: Boolean = Runtime.getRuntime().availableProcessors() > 1

internal actual val PROCESSORS: Int = Runtime.getRuntime().availableProcessors()

// The threads [Started] keeps, the k-th for the k-th worker: made as first needed, idle between pieces of work.
private val ownThreads = ArrayList<ExecutorService>()

private fun ownThread(k: Int): ExecutorService = synchronized(ownThreads) {
    while (ownThreads.size <= k) {
        val index = ownThreads.size + 1
        // At the least priority, as the work behind everything else it runs beside: it never takes a core the window wants.
        ownThreads += Executors.newSingleThreadExecutor { run ->
            Thread(run, "dittoCAD behind $index").apply {
                isDaemon = true
                priority = Thread.MIN_PRIORITY
            }
        }
    }
    ownThreads[k]
}

internal actual class Started<R> actual constructor(private val aside: Boolean) {
    // Each result as it comes, or the fault that stopped its work, with its worker.
    private val done = LinkedBlockingQueue<Pair<Int, Result<R>>>()

    actual fun start(worker: Int, work: () -> R) {
        if (!aside) {
            done.put(worker to runCatching(work))
            return
        }
        ownThread(worker).execute { done.put(worker to runCatching(work)) }
    }

    actual fun next(): Pair<Int, R> = done.take().let { (worker, result) -> worker to result.getOrThrow() }
}
