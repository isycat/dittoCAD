package dittocad.ui

import androidx.compose.runtime.snapshotFlow

/**
 * [on], with the work nobody waits for ([runBehind], [runOpeningBehind]) kept while the window [awaits] the picture of
 * what is in front, and handed on in the order it was asked for once it has it ([goOn]): on a machine of few processors
 * it would take them from the evaluation, the meshing and the drawing the user is looking at the window for. Asked and
 * handed on, on the UI thread alone.
 */
internal class BehindPicture(private val on: Evaluations, private val awaits: () -> Boolean) : Evaluations by on {
    private val kept = ArrayDeque<() -> Unit>()

    /** Does [work] once the window has its picture: at once where it has. */
    fun oncePictured(work: () -> Unit) {
        kept += work
        goOn()
    }

    /** Hands on what was kept, as far as the window has its picture. */
    fun goOn() {
        while (!awaits()) (kept.removeFirstOrNull() ?: return)()
    }

    override fun <T : Any> runBehind(work: () -> T, done: (T) -> Unit) = oncePictured { on.runBehind(work, done) }

    override fun <T : Any> runOpeningBehind(work: () -> T, done: (T) -> Unit) = oncePictured { on.runOpeningBehind(work, done) }

    override fun ofOneDocument(): Evaluations {
        val whole = this
        return object : Evaluations by on.ofOneDocument() {
            override fun <T : Any> runBehind(work: () -> T, done: (T) -> Unit) = whole.runBehind(work, done)

            override fun <T : Any> runOpeningBehind(work: () -> T, done: (T) -> Unit) = whole.runOpeningBehind(work, done)

            override fun ofOneDocument(): Evaluations = whole.ofOneDocument()
        }
    }
}

/** Whether the model is shown on a surface of its own that can draw it: one that cannot never has a picture to wait for. */
private val Workspace.drawnOnSurface: Boolean get() = (modelDrawing as? ModelSurface)?.draws == true

/** Whether the part in front is meshed and its picture still to come, where a surface of its own draws it. */
internal val Workspace.drawsFirstPicture: Boolean
    get() = drawnOnSurface && front?.view?.let { !it.presented && it.shown.bodies.isNotEmpty() } == true

/** Whether the window has yet to show what was opened in front: its file being read, its model made, or drawn. */
internal val Workspace.awaitsPicture: Boolean
    get() = drawnOnSurface &&
        (shown is Tab.Reading || drawsFirstPicture || front?.let { it.loading != null && !it.view.presented } == true)

/** Does [work], which nobody waits for, once the window shows what is in front: at once where it does. */
fun Workspace.oncePictured(work: () -> Unit) = behindPicture.oncePictured(work)

/** Hands on the work kept till the window shows what is in front, each time it comes to. */
internal suspend fun Workspace.handOnOncePictured() = snapshotFlow { awaitsPicture }.collect { if (!it) behindPicture.goOn() }
