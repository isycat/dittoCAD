package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type

/**
 * The name the keymap gives [key]: a letter or digit as itself, a number pad's digit as `Num 1`, F1 to F12,
 * punctuation as its character, and the named keys; null for any other key, a modifier on its own among them.
 */
fun keyName(key: Key): String? = NAMES[key]

/** The name of [key] as a key held alone: a modifier by its name, `Ctrl`, `Shift` or `Alt`, any other as [keyName] names it. */
fun heldName(key: Key): String? = when (key) {
    Key.CtrlLeft, Key.CtrlRight -> CTRL
    Key.ShiftLeft, Key.ShiftRight -> SHIFT
    Key.AltLeft, Key.AltRight -> ALT
    else -> keyName(key)
}

/** Whether [key] is a modifier, which a held command's keys may be alone. */
fun isModifier(key: Key): Boolean = heldName(key).let { it == CTRL || it == SHIFT || it == ALT }

/**
 * Takes [event] where its key is held for a command held ([Keymap.HELD]): the command is on while the key is down, where
 * its keys act, and off as it is let go, wherever. A modifier held so still modifies the keys pressed with it, so the
 * event goes on; any other key is the held command's alone. Returns whether the event was taken.
 */
fun Workspace.holdKey(event: KeyEvent): Boolean {
    val name = heldName(event.key) ?: return false
    val view = front?.view ?: return false
    val down = event.type == KeyEventType.KeyDown
    val ownKeys = Keymap.HELD.filter { keymap.keysFor(it) == name }
    if (ownKeys.isEmpty()) return false
    // Down, it holds only where its keys act and nothing else was held with it; up, it lets go wherever.
    val holds = down && (isModifier(event.key) || keysOf(event) == name) &&
        ownKeys.any { command -> keymap.scopesOf(command).any { it.isOn(this) } && available(command) }
    if (Commands.PEEK in ownKeys) view.peeking = holds
    return !isModifier(event.key) && (holds || !down)
}

private val CTRL: String get() = Language.spoken.ctrl()
private val SHIFT: String get() = Language.spoken.shift()
private val ALT: String get() = Language.spoken.alt()

/**
 * Runs the command [keys] are bound to where the scopes on now are, if one is and it is available; returns whether one
 * ran. A key for the selection that cannot act on what is picked says so at the heads-up place, and what to pick, never
 * nothing (report 649).
 */
fun Workspace.runKeys(keys: String): Boolean {
    // A dialog or the file picker open takes the keys: the keymap runs nothing behind it.
    if (popups.modal) return popups.keys(keys)
    val scopes = keyScopes()
    if (keymap.commandFor(keys, scopes)?.let(::runCommand) == true) return true
    // The command the keys would run with something it acts on picked.
    val meant = keymap.commandFor(keys, scopes + KeyScope.entries.filter { it.ofPicks })
        ?.let { id -> commandsById[id] }?.takeIf { it.forSelection }
    val session = front?.takeIf { it.view.sketch.feature == null }
    if (meant == null || session == null) return false
    // Where it can open and wait for its picks it does (report 641); else it says why it cannot.
    if (!runCommand(meant.id)) session.view.announce(cannotRun(meant, describe(session, session.view.selection)))
    return true
}

/** Why [command] cannot run on [picked], what is picked in words, or on nothing: and what it takes, where it says. */
fun cannotRun(command: Command, picked: String?): String {
    val on =
        picked?.let { Language.spoken.doesNotApplyTo(command.title, it.replaceFirstChar(Char::lowercase)) }
            ?: Language.spoken.nothingIsPickedFor(command.title)
    return command.needs?.let { Language.spoken.pick(on, it) } ?: on
}

/** A key press as the keymap writes it: modifiers, then the key's name, as `Ctrl+Space`; null for a key with no name. */
fun keysOf(event: KeyEvent): String? = keyName(event.key)?.let { name ->
    buildString {
        if (event.isCtrlPressed) append("Ctrl+")
        if (event.isShiftPressed) append("Shift+")
        if (event.isAltPressed) append("Alt+")
        if (event.isMetaPressed) append("Cmd+")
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

private val NAMES: Map<Key, String> get() = buildMap {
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
    put(Key.Spacebar, Language.spoken.space())
    put(Key.Escape, Language.spoken.escape())
    put(Key.Enter, Language.spoken.enter())
    // The number pad's Enter is Enter, as every field takes it.
    put(Key.NumPadEnter, Language.spoken.enter())
    put(Key.Tab, Language.spoken.tab())
    put(Key.Backspace, Language.spoken.backspace())
    put(Key.Delete, Language.spoken.delete())
    put(Key.Insert, Language.spoken.insert())
    put(Key.MoveHome, Language.spoken.home())
    put(Key.MoveEnd, Language.spoken.end())
    put(Key.PageUp, Language.spoken.pageUp())
    put(Key.PageDown, Language.spoken.pageDown())
    put(Key.DirectionUp, "Up")
    put(Key.DirectionDown, Language.spoken.down())
    put(Key.DirectionLeft, Language.spoken.left())
    put(Key.DirectionRight, Language.spoken.right())
    put(Key.Comma, ",")
    put(Key.Period, ".")
    put(Key.Slash, "/")
    put(Key.Minus, "-")
    put(Key.Equals, "=")
    put(Key.Semicolon, ";")
    put(Key.LeftBracket, "[")
    put(Key.RightBracket, "]")
}

/**
 * [keys], their key [name], taken by the first that takes them: the held tool's key repeating, which does nothing (a
 * hold is one input, owner 2026-11-20), an open hold menu, a question, the open tool's way, a tool's key, the keymap.
 */
internal fun Workspace.keysTaken(keys: String, name: String?): Boolean = name?.let(heldKeys::repeats) == true ||
    holdMenus.keys(this, keys) || answerQuestion(keys) || front?.wayKey(keys) == true || pressTool(keys, name) || runKeys(keys)

/** A tool's [keys] pressed, by its key [name], taken by [Workspace.heldKeys] where they are a tool's; returns whether they were. */
private fun Workspace.pressTool(keys: String, name: String?): Boolean {
    name ?: return false
    return keymap.commandFor(keys, keyScopes())?.let { heldKeys.down(this, name, it) } == true
}
