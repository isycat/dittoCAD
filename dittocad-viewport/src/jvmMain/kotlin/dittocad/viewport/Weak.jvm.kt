package dittocad.viewport

import java.lang.ref.WeakReference

actual class Weak<T : Any> actual constructor(value: T) {
    private val reference = WeakReference(value)

    actual fun get(): T? = reference.get()
}
