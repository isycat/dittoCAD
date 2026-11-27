package dittocad.viewport

/** A reference to [value] that keeps it from nothing: [get] gives null once nothing else holds it. */
expect class Weak<T : Any>(value: T) {
    fun get(): T?
}
