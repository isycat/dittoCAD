package dittocad.ui

import androidx.compose.foundation.clickable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.isycat.compose.ditto.Ditto
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlin.time.Duration.Companion.milliseconds

/** Takes back the edit still being worked out, or the tool that made it, as undo does; its working out stops. */
fun Session.stopWorking() {
    if (canStop) undo()
}

/**
 * Cancels the edit [session] is still working out, beside the words that say it is: only once that has taken a while, so
 * a quick edit never flashes it.
 */
@Composable
internal fun StopWorking(session: Session) {
    var slow by remember(session) { mutableStateOf(false) }
    LaunchedEffect(session) {
        snapshotFlow { session.canStop }.collectLatest { working ->
            slow = false
            if (working) {
                delay(SLOW)
                slow = true
            }
        }
    }
    if (!slow || !session.canStop) return
    Text(
        Language.spoken.cancel(),
        style = Ditto.type.caption,
        color = Ditto.colors.primary,
        maxLines = 1,
        modifier = Modifier.testTag(STOP_WORKING).pointerTarget().clickable { session.stopWorking() },
    )
}

/** Marks the status line's Cancel, there while an edit takes long to work out. */
const val STOP_WORKING = "stop-working"

// How long an edit is worked out before it can be cancelled beside the words that say so.
private val SLOW = 700.milliseconds
