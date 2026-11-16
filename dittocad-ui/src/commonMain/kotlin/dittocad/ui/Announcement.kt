package dittocad.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.delay

/** An action the app chose for the user, by [name], the [serial]th announced, so the same name twice pulses twice. */
data class Announcement(val name: String, val serial: Long)

/** Marks the name of an inferred action pulsed at the heads-up place. */
const val ANNOUNCED = "announced"

/**
 * Says at the heads-up place that the app chose action [name] for the user (docs/ux-standards.md §5): "Plane from 3
 * points". Named in the words of its menu row and its undo step; a newer one replaces it at once.
 */
fun PartView.announce(name: String) {
    announced = Announcement(name, (announced?.serial ?: 0L) + 1)
}

/** How long [name] shows at full strength: long enough to read at a glance, longer for a long name. */
fun readingMillis(name: String): Long = PULSE_MILLIS + PER_CHARACTER_MILLIS * (name.length - SHORT_NAME).coerceAtLeast(0)

/** [announcement] large at the heads-up place, held for [readingMillis] and faded out, then gone. */
@Composable
fun Pulse(view: PartView, announcement: Announcement, modifier: Modifier) {
    val strength = remember(announcement) { Animatable(1f) }
    LaunchedEffect(announcement) {
        delay(readingMillis(announcement.name))
        strength.animateTo(0f, tween(FADE_MILLIS))
        if (view.announced == announcement) view.announced = null
    }
    val colors = MaterialTheme.colorScheme
    Text(
        announcement.name,
        modifier.testTag(ANNOUNCED).alpha(strength.value),
        style = MaterialTheme.typography.headlineMedium.copy(shadow = halo(colors.background)),
        color = colors.primary,
    )
}

// How long a name of up to SHORT_NAME characters shows at full strength, how much longer each character past that
// adds, and how long it takes to fade.
private const val PULSE_MILLIS = 1_500L
private const val PER_CHARACTER_MILLIS = 40L
private const val SHORT_NAME = 20
private const val FADE_MILLIS = 300
