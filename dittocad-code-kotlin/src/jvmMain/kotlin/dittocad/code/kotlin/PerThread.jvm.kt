package dittocad.code.kotlin

internal actual class PerThread<T : Any> actual constructor(make: () -> T) {
    private val local = ThreadLocal.withInitial(make)

    actual fun get(): T = local.get()
}
