package dittocad.kernel.diagnostics

/** The error a platform raises where work runs out of stack: one the platform lets a caller catch, where it does. */
internal expect class StackRunOut : Throwable
