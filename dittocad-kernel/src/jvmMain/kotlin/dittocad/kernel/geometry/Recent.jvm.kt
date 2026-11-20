package dittocad.kernel.geometry

// A document's features are built on several threads at once: each keeps its own.
internal actual fun <T : Any> perThread(make: () -> T): Own<T> = ThreadLocal.withInitial(make).let { local -> Own { local.get() } }
