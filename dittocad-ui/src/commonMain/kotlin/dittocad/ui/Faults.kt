package dittocad.ui

/**
 * What the app does with any fault nothing else caught, on the window's thread or any other (regression case 593: a raw
 * "Error" dialog reading "Index 1 out of bounds for length 1" after an ordinary drag): it never reaches the user as a
 * bare exception. Its whole trace goes to the error log; what was under way in the tab in front, a drag or an open tool,
 * is taken back, so the document stays as it was before it; and the tab says what failed and where, in its notice.
 */
fun Workspace.caught(fault: Throwable) {
    fault.printStackTrace()
    val session = front
    session?.let {
        // A tool open is cancelled whole; else a drag under way is dropped, as an undo during it does.
        if (it.openTool() != null) {
            it.cancelTool()
        } else if (it.gesturing) {
            it.undo()
        }
    }
    notices.notify(shown, Notice(faultWords(fault), failed = true))
}

/** A fault in a line: what it was and where in dittoCAD it happened, with what was under way taken back. */
fun faultWords(fault: Throwable): String {
    // Read from the trace as text, which every platform writes: the first of dittoCAD's own frames, "(Failures.kt:241)".
    val where = fault.stackTraceToString().lineSequence().map(String::trim).firstOrNull { it.startsWith("at dittocad.") }
        ?.substringAfterLast('(', "")?.substringBefore(')')?.takeIf { it.isNotEmpty() }?.let { " in $it" }.orEmpty()
    val what = fault.message?.let { "${fault::class.simpleName}: $it" } ?: fault::class.simpleName
    return Language.spoken.somethingFailedWhatWasUnderWay(where, what.toString())
}
