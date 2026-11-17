package dittocad.ui

internal actual fun <T, R> inParallel(items: List<T>, each: (T) -> R): List<R> =
    if (items.size < 2) items.map(each) else items.parallelStream().map(each).toList()

internal actual val SEVERAL_PROCESSORS: Boolean = Runtime.getRuntime().availableProcessors() > 1
