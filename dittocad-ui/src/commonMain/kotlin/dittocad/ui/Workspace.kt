package dittocad.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dittocad.model.document.Document

/**
 * The parts open in the window, a title bar tab each, and the one in front, which commands act on. Closing the last
 * part leaves a new empty one, so there is always a part to show.
 */
class Workspace(first: Session) {
    var sessions: List<Session> by mutableStateOf(listOf(first))
        private set
    var front: Session by mutableStateOf(first)
        private set
    var paletteOpen: Boolean by mutableStateOf(false)

    val keymap = Keymap()
    val commands: List<Command> = Commands.STANDARD

    /** Runs the command [keys] are bound to, if one is and it is available; returns whether one ran. */
    fun runKeys(keys: String): Boolean = keymap.commandFor(keys)?.let(::runCommand) ?: false

    /** Runs command [id] if it is available; returns whether it ran. */
    fun runCommand(id: String): Boolean {
        val command = commands.firstOrNull { it.id == id }?.takeIf { it.available(this) } ?: return false
        command.run(this)
        return true
    }

    fun available(id: String): Boolean = commands.firstOrNull { it.id == id }?.available?.invoke(this) ?: false

    /** Opens a new empty part in a tab of its own, in front. */
    fun newPart() {
        val taken = sessions.map(Session::title).toSet()
        val title = generateSequence(1) { it + 1 }.map { if (it == 1) UNTITLED else "$UNTITLED $it" }.first { it !in taken }
        val part = Session(Document(), title)
        sessions = sessions + part
        front = part
    }

    /** Closes [session]'s tab; the tab after it comes to front, or the one before when it was last. */
    fun close(session: Session) {
        val index = sessions.indexOf(session)
        if (index < 0) return
        val rest = sessions - session
        if (rest.isEmpty()) {
            sessions = emptyList()
            newPart()
            return
        }
        sessions = rest
        if (front === session) front = rest[index.coerceAtMost(rest.lastIndex)]
    }

    fun show(session: Session) {
        if (session in sessions) front = session
    }

    /** Moves the tab at [from] to [to], as dragging it along the title bar does. */
    fun move(from: Int, to: Int) {
        sessions = sessions.toMutableList().apply { add(to, removeAt(from)) }
    }

    private companion object {
        const val UNTITLED = "Untitled part"
    }
}
