package dittocad.kernel.geometry

// A document's surfaces are evaluated on several threads at once: each works in an array of its own.
private val scratch = ThreadLocal<DoubleArray>()

internal actual fun evaluationScratch(size: Int): DoubleArray =
    scratch.get()?.takeIf { it.size >= size } ?: DoubleArray(size).also(scratch::set)
