package dittocad.kernel.diagnostics

import dittocad.kernel.math.Vec3
import dittocad.numbers.Message

/** Fails as a size too large, [short] of fitting by that length ([Failure.short]). */
internal fun failShort(message: String, short: Double, at: List<Vec3> = emptyList()): Nothing = throw FailureException(
    Failure(FailureKind.INVALID_INPUT, Message.of(message), at, fix = Message.of("use a smaller radius"), short = short),
)
