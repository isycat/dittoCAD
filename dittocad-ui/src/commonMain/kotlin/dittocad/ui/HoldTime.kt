package dittocad.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ViewConfiguration

/**
 * How long a key or a press is held to be a hold, as the user chose, kept in [preferences] (report 626): one setting
 * for every hold, a tool's key, a tool's button and a press on the model, all of which read the long-press time it sets
 * (docs/ux-standards.md §2).
 */
class HoldTime(private val preferences: Preferences) {
    /** The hold time chosen; shorter than the platform's at first. */
    var chosen: HoldTimes by mutableStateOf(HoldTimes.entries.firstOrNull { it.name.lowercase() == preferences[KEY] } ?: HoldTimes.SHORT)
        private set

    fun choose(time: HoldTimes) {
        chosen = time
        preferences[KEY] = time.name.lowercase()
    }

    private companion object {
        const val KEY = "input.hold-time"
    }
}

/** The hold times offered: from the shortest a step at a time, each a tenth of a second longer. */
enum class HoldTimes {
    SHORTEST,
    SHORT,
    MEDIUM,
    LONG,
    ;

    val millis: Long get() = SHORTEST_MILLIS + ordinal * STEP_MILLIS

    val label: String get() = "$millis ms"
}

private const val SHORTEST_MILLIS = 200L
private const val STEP_MILLIS = 100L

/** The platform's [ViewConfiguration] with the long-press time the user chose, [millis]. */
internal class HeldFor(platform: ViewConfiguration, private val millis: Long) : ViewConfiguration by platform {
    override val longPressTimeoutMillis: Long get() = millis
}
