package dittocad.ui

import dittocad.kernel.Tasks
import dittocad.kernel.geometry.forgetLately
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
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
    while (ownThreads.size <= k) ownThreads += behindThread("dittoCAD behind ${ownThreads.size + 1}")
    ownThreads[k]
}

// At the least priority, as the work behind everything else it runs beside: it never takes a core the window wants.
private fun behindThread(name: String): ExecutorService = Executors.newSingleThreadExecutor { run ->
    Thread(run, name).apply {
        isDaemon = true
        priority = Thread.MIN_PRIORITY
    }
}

// The threads [alongside] keeps, by worker and piece: made as first needed, idle between pieces of work.
private val alongsideThreads = HashMap<Pair<Int, Int>, ExecutorService>()

private fun alongsideThread(worker: Int, piece: Int): ExecutorService = synchronized(alongsideThreads) {
    alongsideThreads.getOrPut(worker to piece) { behindThread("dittoCAD behind ${worker + 1}.${piece + 1}") }
}

internal actual fun alongside(worker: Int, width: Int): Tasks = if (width < 2) Tasks.ONE_BY_ONE else Alongside(worker, width)

private class Alongside(private val worker: Int, override val width: Int) : Tasks {
    override val sideBySide: Boolean get() = true

    override fun <T> all(work: List<() -> T>): List<T> {
        // A piece's thread keeps nothing of it after: the next piece it is given is another pair's.
        val rest = work.drop(1).mapIndexed { k, piece -> alongsideThread(worker, k + 1).submit(Callable { forgotten(piece) }) }
        val first = runCatching { work.firstOrNull()?.let { listOf(it()) }.orEmpty() }
        // Every piece is waited for, the first's fault or not, so none is still at work on what the asker goes on with.
        val others = rest.map { runCatching { unwrapped { it.get() } } }
        return first.getOrThrow() + others.map { it.getOrThrow() }
    }

    private fun <T> forgotten(piece: () -> T): T = try {
        piece()
    } finally {
        forgetLately()
    }

    private inline fun <T> unwrapped(get: () -> T): T = try {
        get()
    } catch (failed: ExecutionException) {
        throw failed.cause ?: failed
    }
}

internal actual class Started<R> actual constructor(private val aside: Boolean) {
    // Each result as it comes, or the fault that stopped its work, with its worker.
    private val done = LinkedBlockingQueue<Pair<Int, Result<R>>>()

    actual fun start(worker: Int, work: () -> R) {
        if (!aside) {
            done.put(worker to runCatching(work))
            return
        }
        // The worker's thread keeps nothing of the work after: what it kept would be held as long as the thread lives.
        ownThread(worker).execute { done.put(worker to runCatching(work).also { forgetLately() }) }
    }

    actual fun next(): Pair<Int, R> = done.take().let { (worker, result) -> worker to result.getOrThrow() }
}
