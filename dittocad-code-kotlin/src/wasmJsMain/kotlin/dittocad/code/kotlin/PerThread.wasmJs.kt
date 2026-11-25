package dittocad.code.kotlin

// The browser runs scripts on its one thread.
internal actual class PerThread<T : Any> actual constructor(make: () -> T) {
    private val one by lazy(make)

    actual fun get(): T = one
}
