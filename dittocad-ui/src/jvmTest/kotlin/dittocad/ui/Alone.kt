package dittocad.ui

import org.junit.jupiter.api.Tag

/**
 * A test that counts the bytes its thread allocates. The build runs each such class after the rest, in a JVM of its own,
 * so what the tests before it made the JIT compile does not change its count (the root build's `apart`).
 */
@kotlin.annotation.Target(AnnotationTarget.CLASS)
@Tag("alone")
annotation class Alone
