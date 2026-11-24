package dittocad.ui

import dittocad.kernel.Tasks

// The browser's engine runs on one thread until it runs in a Web Worker.
internal actual fun <T, R> inParallel(items: List<T>, each: (T) -> R): List<R> = items.map(each)

internal actual val SEVERAL_PROCESSORS: Boolean = false

internal actual val PROCESSORS: Int = 1

internal actual class Started<R> actual constructor(aside: Boolean) {
    private val done = ArrayDeque<Pair<Int, R>>()

    actual fun start(worker: Int, work: () -> R) {
        done.addLast(worker to work())
    }

    actual fun next(): Pair<Int, R> = done.removeFirst()
}

internal actual fun alongside(worker: Int, width: Int): Tasks = Tasks.ONE_BY_ONE
