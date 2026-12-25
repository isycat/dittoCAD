package dittocad.ui

import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlin.time.Duration.Companion.milliseconds

/**
 * The mark before the status line's words: an arc going round while [session]'s part is evaluated, else a dot, green, or
 * in the error colour where a problem stands. Which it is and how far round are read as it is drawn, so an edit's every
 * step, evaluated and done, draws it again and composes none of it; as wide either way, so the words beside it stay put.
 */
@Composable
internal fun StatusMark(session: Session) {
    val (busy, failed) = MaterialTheme.colorScheme.let { it.primary to it.error }
    var turned by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(session) {
        snapshotFlow { session.evaluating }.collectLatest { evaluating ->
            while (evaluating) withInfiniteAnimationFrameNanos { turned = it % TURN_NANOS * FULL_TURN / TURN_NANOS }
        }
    }
    Spacer(
        Modifier.size(MARK).testTag(STATUS_MARK).drawBehind {
            if (session.evaluating) {
                val stroke = ARC_STROKE.toPx()
                drawArc(
                    busy,
                    startAngle = turned,
                    sweepAngle = ARC,
                    useCenter = false,
                    topLeft = Offset(stroke / 2, stroke / 2),
                    size = Size(size.width - stroke, size.height - stroke),
                    style = Stroke(stroke, cap = StrokeCap.Round),
                )
            } else {
                drawCircle(if (session.failedProblems().isEmpty()) Included else failed, radius = DOT.toPx() / 2)
            }
        },
    )
}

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
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.primary,
        maxLines = 1,
        modifier = Modifier.padding(start = 8.dp).testTag(STOP_WORKING).pointerTarget().clickable { session.stopWorking() },
    )
}

/** Marks the status line's Cancel, there while an edit takes long to work out. */
const val STOP_WORKING = "stop-working"

// How long an edit is worked out before it can be cancelled beside the words that say so.
private val SLOW = 700.milliseconds

/** Marks the status line's dot, or the arc in its place while the part is evaluated. */
const val STATUS_MARK = "status-mark"

private val MARK = 10.dp
private val DOT = 8.dp
private val ARC_STROKE = 1.5.dp

// Three quarters of a ring, once round in a little over a second.
private const val ARC = 270f
private const val FULL_TURN = 360f
private const val TURN_NANOS = 1_200_000_000L
