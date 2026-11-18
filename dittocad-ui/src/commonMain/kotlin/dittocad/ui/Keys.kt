package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key

/**
 * The name the keymap gives [key]: a letter or digit as itself, a number pad's digit as `Num 1`, F1 to F12,
 * punctuation as its character, and the named keys; null for any other key, a modifier on its own among them.
 */
fun keyName(key: Key): String? = NAMES[key]

/**
 * Runs the command [keys] are bound to where the scopes on now are, if one is and it is available; returns whether one
 * ran. A key for the selection that cannot act on what is picked says so at the heads-up place, and what to pick, never
 * nothing (report 649).
 */
fun Workspace.runKeys(keys: String): Boolean {
    val scopes = keyScopes()
    if (keymap.commandFor(keys, scopes)?.let(::runCommand) == true) return true
    // The command the keys would run with something it acts on picked.
    val meant = keymap.commandFor(keys, scopes + KeyScope.entries.filter { it.ofPicks })
        ?.let { id -> commands.firstOrNull { it.id == id } }?.takeIf { it.forSelection }
    val session = front?.takeIf { it.view.sketch.feature == null }
    if (meant == null || session == null) return false
    // Where it can open and wait for its picks it does (report 641); else it says why it cannot.
    if (!runCommand(meant.id)) session.view.announce(cannotRun(meant, describe(session, session.view.selection)))
    return true
}

/** Why [command] cannot run on [picked], what is picked in words, or on nothing: and what it takes, where it says. */
fun cannotRun(command: Command, picked: String?): String {
    val on =
        picked?.let { "${command.title} does not apply to ${it.replaceFirstChar(Char::lowercase)}" }
            ?: "Nothing is picked for ${command.title}"
    return command.needs?.let { "$on: pick $it" } ?: on
}

/** A key press as the keymap writes it: modifiers, then the key's name, as `Ctrl+Space`; null for a key with no name. */
fun keysOf(event: KeyEvent): String? = keyName(event.key)?.let { name ->
    buildString {
        if (event.isCtrlPressed) append("Ctrl+")
        if (event.isShiftPressed) append("Shift+")
        if (event.isAltPressed) append("Alt+")
        append(name)
    }
}

/**
 * Keys a platform delivers no key event for, as Compose for the web delivers none for Alt and a letter or digit, which it
 * takes for typing though off a Mac they type nothing: the page hands them [deliver]ed here, written as the keymap writes
 * keys (`Shift+Alt+J`), and the newest taker that wants them has them. The keymap takes them all; a script editor with
 * the keyboard takes its own first.
 */
object UndeliveredKeys {
    private val takers = mutableListOf<(String) -> Boolean>()

    /** Hands keys to [taker] until the returned function is called; it says whether it took them. */
    fun take(taker: (String) -> Boolean): () -> Unit {
        takers += taker
        return { takers -= taker }
    }

    /** Whether a taker took [keys]. */
    fun deliver(keys: String): Boolean = takers.asReversed().any { it(keys) }
}

private val NAMES: Map<Key, String> = buildMap {
    listOf(
        Key.A, Key.B, Key.C, Key.D, Key.E, Key.F, Key.G, Key.H, Key.I, Key.J, Key.K, Key.L, Key.M,
        Key.N, Key.O, Key.P, Key.Q, Key.R, Key.S, Key.T, Key.U, Key.V, Key.W, Key.X, Key.Y, Key.Z,
    ).forEachIndexed { index, key -> put(key, ('A' + index).toString()) }
    listOf(Key.Zero, Key.One, Key.Two, Key.Three, Key.Four, Key.Five, Key.Six, Key.Seven, Key.Eight, Key.Nine)
        .forEachIndexed { index, key -> put(key, index.toString()) }
    listOf(
        Key.NumPad0, Key.NumPad1, Key.NumPad2, Key.NumPad3, Key.NumPad4, Key.NumPad5, Key.NumPad6, Key.NumPad7, Key.NumPad8,
        Key.NumPad9,
    ).forEachIndexed { index, key -> put(key, "Num $index") }
    listOf(Key.F1, Key.F2, Key.F3, Key.F4, Key.F5, Key.F6, Key.F7, Key.F8, Key.F9, Key.F10, Key.F11, Key.F12)
        .forEachIndexed { index, key -> put(key, "F${index + 1}") }
    put(Key.Spacebar, "Space")
    put(Key.Escape, "Escape")
    put(Key.Enter, "Enter")
    put(Key.Tab, "Tab")
    put(Key.Backspace, "Backspace")
    put(Key.Delete, "Delete")
    put(Key.Insert, "Insert")
    put(Key.MoveHome, "Home")
    put(Key.MoveEnd, "End")
    put(Key.PageUp, "Page Up")
    put(Key.PageDown, "Page Down")
    put(Key.DirectionUp, "Up")
    put(Key.DirectionDown, "Down")
    put(Key.DirectionLeft, "Left")
    put(Key.DirectionRight, "Right")
    put(Key.Comma, ",")
    put(Key.Period, ".")
    put(Key.Slash, "/")
    put(Key.Minus, "-")
    put(Key.Equals, "=")
    put(Key.Semicolon, ";")
    put(Key.LeftBracket, "[")
    put(Key.RightBracket, "]")
}
