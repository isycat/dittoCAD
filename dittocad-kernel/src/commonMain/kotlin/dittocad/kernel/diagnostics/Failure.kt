package dittocad.kernel.diagnostics

import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName

/** Why an operation could not finish. Each kind is a cause the kernel established, not a guess. */
enum class FailureKind {
    /** The operation needs a surface pair or curve the kernel has no intersection for yet. */
    UNSUPPORTED_GEOMETRY,

    /** A face's boundary does not close once split. */
    OPEN_BOUNDARY,

    /** The result would share an edge between more than two faces in a way that cannot be separated. */
    NON_MANIFOLD_RESULT,

    /** Sample points could not be classified without touching another boundary. */
    UNCLASSIFIABLE_REGION,

    /** The result failed the structural checks. */
    INVALID_RESULT,

    /** The input to the operation cannot produce a solid, as a zero thickness or a radius too large for the edge. */
    INVALID_INPUT,

    /** An algorithm needed more steps than its input can call for, so the kernel stopped it rather than let it run on. */
    LIMIT_EXCEEDED,
}

/**
 * A failed operation: [message] says what failed and why, [at] where in model space, and [faces] which faces took part.
 * [remedy] says what change would let the operation succeed, where that is known.
 */
data class Failure(
    val kind: FailureKind,
    val message: String,
    val at: List<Vec3> = emptyList(),
    val faces: List<FaceName> = emptyList(),
    val remedy: String? = null,
)

/** Carries a [Failure] out of the algorithm's depths to the operation's public entry point. */
internal class FailureException(val failure: Failure) : RuntimeException(failure.message)

internal fun fail(
    kind: FailureKind,
    message: String,
    at: List<Vec3> = emptyList(),
    faces: List<FaceName> = emptyList(),
    remedy: String? = null,
): Nothing = throw FailureException(Failure(kind, message, at, faces, remedy))

/** A value or the reason there is none. */
sealed interface Outcome<out T> {
    data class Done<T>(val value: T) : Outcome<T>

    data class Failed(val failure: Failure) : Outcome<Nothing>

    fun orNull(): T? = (this as? Done)?.value

    /** The value; a failure here is a bug in the caller's expectations. */
    fun orThrow(): T = when (this) {
        is Done -> value
        is Failed -> error("${failure.kind}: ${failure.message}")
    }
}

internal inline fun <T> outcomeOf(block: () -> T): Outcome<T> = try {
    Outcome.Done(block())
} catch (failure: FailureException) {
    Outcome.Failed(failure.failure)
}

/**
 * Runs [block]; a failure it raises that names no face is said to be about [face], at [at] if it gives no place. The
 * place is found only then: finding it can cost more than the work it explains.
 */
internal inline fun <T> about(face: FaceName, at: () -> Vec3, block: () -> T): T = try {
    block()
} catch (failure: FailureException) {
    val named = failure.failure.takeIf { it.faces.isEmpty() }?.let { it.copy(faces = listOf(face), at = it.at.ifEmpty { listOf(at()) }) }
    throw named?.let(::FailureException) ?: failure
}
