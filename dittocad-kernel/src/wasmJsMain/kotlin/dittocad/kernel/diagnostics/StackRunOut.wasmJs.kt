package dittocad.kernel.diagnostics

/** Wasm traps where the stack runs out, which no caller can catch: nothing raises this there. */
internal actual class StackRunOut : Throwable()

internal actual fun nameOf(fault: Throwable): String = fault::class.simpleName.orEmpty()

internal actual fun traceOf(fault: Throwable, lines: Int): String = fault.stackTraceToString().lineSequence().take(lines).joinToString("\n")
