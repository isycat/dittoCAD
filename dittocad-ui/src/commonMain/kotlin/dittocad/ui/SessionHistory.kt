package dittocad.ui

import toolkit.ui.model.DocumentHistory
import toolkit.ui.model.HistoryStep

/**
 * [session]'s history as the editor module host reads it, for its Undo and Redo, their buttons and the History panel:
 * the session's own steps, each a state of the document, undone and redone as the session undoes and redoes them, an
 * open tool taken back first.
 */
internal class SessionHistory(private val session: Session) : DocumentHistory {
    private class Worded(override val name: String) : HistoryStep

    override val canUndo: Boolean get() = session.canUndo
    override val canRedo: Boolean get() = session.canRedo
    override val history: List<HistoryStep> get() = session.stepsWorded.first.map(::Worded)
    override val future: List<HistoryStep> get() = session.stepsWorded.second.map(::Worded)
    override val savedAt: Int get() = session.savedDepth

    // Undo with a tool open takes the tool back, and says no more than that.
    override val undoLabel: String
        get() = listOfNotNull(
            Language.spoken.undo(),
            session.undoSteps.firstOrNull().takeUnless {
                session.undoLeavesTool
            },
        ).joinToString(" ")
    override val redoLabel: String get() = listOfNotNull(Language.spoken.redo(), session.redoSteps.firstOrNull()).joinToString(" ")

    override fun undo(): HistoryStep? = stepped { session.undo() }

    override fun redo(): HistoryStep? = stepped { session.redo() }

    override fun jumpTo(depth: Int) {
        val done = session.historyLength
        if (depth < done) {
            session.undo(done - depth)
        } else if (depth > done) {
            session.redo(depth - done)
        }
    }

    // What [move] undid or redid: the step it went past, or none where it only took a tool back.
    private fun stepped(move: () -> Unit): HistoryStep? {
        val words = session.stepsWorded
        val before = session.historyLength
        move()
        return when (session.historyLength) {
            before - 1 -> words.first.lastOrNull()?.let(::Worded)
            before + 1 -> words.second.firstOrNull()?.let(::Worded)
            else -> null
        }
    }
}
