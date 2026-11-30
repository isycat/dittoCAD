package dittocad.kernel.geometry

import java.lang.ref.WeakReference

internal actual class Weak<T : Any> actual constructor(value: T) {
    private val reference = WeakReference(value)

    actual fun get(): T? = reference.get()
}
