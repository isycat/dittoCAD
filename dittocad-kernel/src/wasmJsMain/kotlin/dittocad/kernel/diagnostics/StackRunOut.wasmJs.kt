package dittocad.kernel.diagnostics

/** Wasm traps where the stack runs out, which no caller can catch: nothing raises this there. */
internal actual class StackRunOut : Throwable()
