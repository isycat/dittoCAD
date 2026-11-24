package dittocad.kernel.geometry

// Wasm runs one thread to an instance of the kernel: its one array is that thread's.
private var scratch = DoubleArray(0)

internal actual fun evaluationScratch(size: Int): DoubleArray =
    scratch.takeIf { it.size >= size } ?: DoubleArray(size).also { scratch = it }

// The one thread.
private object OnlyThread

internal actual fun evaluatingThread(): Any = OnlyThread
