package dittocad.ui

import kotlin.time.Duration
import kotlin.time.TimeSource

/**
 * How long opening [name] took, step by step: [read] from the request until the file was read into a document, [made]
 * evaluating its volumes, and [meshed] meshing [volumes] of them for the view; [total] from the request until the model
 * was handed to the window, of which the evaluation [waited] for the engine and its result took [handed] from the engine
 * to the window. What a cold start costs against a warm one is read from these.
 */
data class OpenTime(
    val name: String,
    val read: Duration,
    val made: Duration,
    val meshed: Duration,
    val volumes: Int,
    val total: Duration,
    val waited: Duration = Duration.ZERO,
    val handed: Duration = Duration.ZERO,
) {
    override fun toString() = "opened $name in ${total.ms()}: read ${read.ms()}, waited for the engine ${waited.ms()}, " +
        "made ${made.ms()}, meshed $volumes volumes ${meshed.ms()}, handed to the window ${handed.ms()}"

    private fun Duration.ms() = "$inWholeMilliseconds ms"
}

/**
 * A file being opened: [name], asked for at [asked] and read into a document after [read]; [done] is told how it went.
 */
class OpenStart internal constructor(
    val name: String,
    val asked: TimeSource.Monotonic.ValueTimeMark,
    val read: Duration,
    val done: (OpenTime) -> Unit,
)
