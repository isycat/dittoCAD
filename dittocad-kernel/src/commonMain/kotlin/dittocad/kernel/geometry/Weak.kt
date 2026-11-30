package dittocad.kernel.geometry

/** A reference to [value] that keeps it from nothing: [get] gives null once nothing else holds it. */
internal expect class Weak<T : Any>(value: T) {
    fun get(): T?
}
