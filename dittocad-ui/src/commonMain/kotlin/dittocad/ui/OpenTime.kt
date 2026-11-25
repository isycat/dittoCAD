package dittocad.ui

import kotlin.time.Duration
import kotlin.time.TimeSource

/**
 * How long opening [name] took, step by step: [read] from the request until the file was read into a document, [made]
 * evaluating its volumes, and [meshed] meshing [volumes] of them for the view; [total] from the request until the model
 * was handed to the window. What a cold start costs against a warm one is read from these.
 */
data class OpenTime(val name: String, val read: Duration, val made: Duration, val meshed: Duration, val volumes: Int, val total: Duration) {
    override fun toString() = "opened $name in ${total.ms()}: read ${read.ms()}, made ${made.ms()}, meshed $volumes volumes ${meshed.ms()}"

    private fun Duration.ms() = "$inWholeMilliseconds ms"
}

/**
 * A file being opened: [name], asked for at [asked] and read into a document after [read]; [done] is told how it went,
 * and [told] takes what the user is told of how its tab's document was read once it has opened.
 */
class OpenStart internal constructor(
    val name: String,
    val asked: TimeSource.Monotonic.ValueTimeMark,
    val read: Duration,
    val done: (OpenTime) -> Unit,
    val told: (Session, String) -> Unit = { _, _ -> },
)
