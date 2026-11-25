package dittocad.ui

/**
 * What waits for a document opened to be taken in: what edits the document as part of opening it, as a file's fillets
 * found ([blendsAsFeatures]), never supersedes the opening's own evaluation, which frames the view and ends the loading
 * (Support Wabeco, 2026-11-25: fillets found first left the view unframed and the file "Making volumes").
 */
internal class AfterOpening {
    // What waits; null once the opening is taken in.
    private var waiting: MutableList<() -> Unit>? = mutableListOf()

    /** Does [action] once the document opened is taken in, at once if it is. */
    operator fun invoke(action: () -> Unit) {
        waiting?.add(action) ?: action()
    }

    /** The opening is taken in: what waited is done, in the order it was asked. */
    fun opened() {
        waiting?.also { waiting = null }?.forEach { it() }
    }
}
