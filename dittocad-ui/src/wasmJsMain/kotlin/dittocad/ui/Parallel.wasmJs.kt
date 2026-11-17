package dittocad.ui

// The browser's engine runs on one thread until it runs in a Web Worker.
internal actual fun <T, R> inParallel(items: List<T>, each: (T) -> R): List<R> = items.map(each)

internal actual val SEVERAL_PROCESSORS: Boolean = false
