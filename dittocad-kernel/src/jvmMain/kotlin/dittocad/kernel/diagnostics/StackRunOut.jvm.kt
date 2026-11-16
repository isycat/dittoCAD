package dittocad.kernel.diagnostics

// The JVM raises a stack run out as an error a caller can catch.
internal actual typealias StackRunOut = StackOverflowError
