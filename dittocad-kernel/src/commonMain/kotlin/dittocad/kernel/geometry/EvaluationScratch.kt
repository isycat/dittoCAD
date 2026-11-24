package dittocad.kernel.geometry

/**
 * An array of [size] numbers or more for one evaluation of a curve or surface to work in, the calling thread's own:
 * what it holds lasts until that thread next asks, and is read before then. A fresh array for each evaluation was
 * half of what a picked face's range of moves left behind it, a gigabyte a second, for the collector to clear while
 * the app stood still.
 */
internal expect fun evaluationScratch(size: Int): DoubleArray

/**
 * The calling thread, as what it keeps is told apart by: a kept evaluation is rewritten in place only by the thread that
 * made it, and read only by that thread.
 */
internal expect fun evaluatingThread(): Any
