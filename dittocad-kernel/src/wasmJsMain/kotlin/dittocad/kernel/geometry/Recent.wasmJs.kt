package dittocad.kernel.geometry

// Wasm runs one thread to an instance of the kernel: its one value is that thread's.
internal actual fun <T : Any> perThread(make: () -> T): Own<T> = lazy(make).let { value -> Own { value.value } }
