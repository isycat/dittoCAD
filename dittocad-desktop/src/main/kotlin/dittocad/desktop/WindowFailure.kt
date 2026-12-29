package dittocad.desktop

/**
 * What hears of a failure: of one that ends the window [ending], on its thread while it is still up, which must be done
 * within the host's ten seconds, then [failed] once it went; and [uncaught] of one on any other thread.
 */
internal class WindowFailure(val ending: (Throwable) -> Unit, val failed: (Throwable) -> Unit, val uncaught: (Throwable) -> Unit)
