package dittocad.kernel.diagnostics

/** The error a platform raises where work runs out of stack: one the platform lets a caller catch, where it does. */
internal expect class StackRunOut : Throwable

/**
 * The name of [fault]'s class and where it stopped, [lines] frames of it, read without loading a class first: a fault
 * caught where the stack is nearly spent, as a stack run out deep in a search, would otherwise fail to load the class,
 * and every later fault that needs it would fail too.
 */
internal expect fun nameOf(fault: Throwable): String

internal expect fun traceOf(fault: Throwable, lines: Int): String
