package dittocad.render

/**
 * When a surface draws its warm-up ([warmUpFrames]): once, as soon as it is asked for and the surface shows, ahead of
 * the model's first frame, which then compiles and links nothing. Asked for after a model frame has been presented, it
 * is never drawn: its pipelines are compiled by then or compile when first used, and drawn then it held the frames'
 * thread while the first turn after opening waited (654 ms on the sample model, deploy orbit check 2026-11-30).
 * The frames' thread alone asks it.
 */
internal class WarmUpDue {
    private var asked = false
    private var modelPresented = false

    /** Whether the warm-up is behind the surface: drawn, or never to be. */
    var settled = false
        private set

    /** The warm-up is asked for. */
    fun ask() {
        asked = true
    }

    /** A model frame was presented: a warm-up not drawn by now is not drawn. */
    fun presented() {
        modelPresented = true
        if (asked) settled = true
    }

    /** Whether to draw the warm-up now, where the surface [showing]: true once, the caller drawing it then. */
    fun take(showing: Boolean): Boolean {
        if (!asked || settled || !showing) return false
        settled = true
        return !modelPresented
    }
}
