package dittocad.kernel.diagnostics

import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import dittocad.numbers.Message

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
 * A failed operation: [said] says what failed and why, [at] where in model space, and [faces] which faces took part.
 * [fix] says what change would let the operation succeed, where that is known. Both keep their sizes as sizes, for a
 * reader to write in its own units. [trace] is where in the kernel it stopped, for a failure that is a fault of the
 * kernel's own: what a report of the fault is made from, and nothing a reader is shown as the reason. [short] is how
 * far short of fitting a size fell, where the kernel measured it: a length that goes to nothing as the size comes down
 * to the largest that fits, as a ball's contact falls short of the face it must reach. A search for that size steps by
 * it rather than halving.
 */
data class Failure(
    val kind: FailureKind,
    val said: Message,
    val at: List<Vec3> = emptyList(),
    val faces: List<FaceName> = emptyList(),
    val fix: Message? = null,
    val trace: String? = null,
    val short: Double? = null,
) {
    constructor(
        kind: FailureKind,
        message: String,
        at: List<Vec3> = emptyList(),
        faces: List<FaceName> = emptyList(),
        remedy: String? = null,
    ) :
        this(kind, Message.of(message), at, faces, remedy?.let(Message::of))

    /** What failed and why, its sizes in millimetres. */
    val message: String get() = said.toString()

    /** What would let the operation succeed, its sizes in millimetres. */
    val remedy: String? get() = fix?.toString()
}

/** Carries a [Failure] out of the algorithm's depths to the operation's public entry point. */
internal class FailureException(val failure: Failure) : RuntimeException(failure.message)

internal fun fail(
    kind: FailureKind,
    message: String,
    at: List<Vec3> = emptyList(),
    faces: List<FaceName> = emptyList(),
    remedy: String? = null,
): Nothing = fail(kind, Message.of(message), at, faces, remedy?.let(Message::of))

/** Fails with a message that has sizes in it, written in the reader's units. */
internal fun fail(
    kind: FailureKind,
    said: Message,
    at: List<Vec3> = emptyList(),
    faces: List<FaceName> = emptyList(),
    fix: Message? = null,
): Nothing = throw FailureException(Failure(kind, said, at, faces, fix))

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

/** Carries out of the algorithm's depths that whoever asked for the work wants it no more: no failure, and never an outcome. */
open class DroppedException(message: String = "the work is wanted no more") : RuntimeException(message)

/** Stops the work where [going] says it is wanted no more. */
internal fun whileWanted(going: () -> Boolean) {
    if (!going()) throw DroppedException()
}

/** What [block] gives, or null where it was dropped on the way; dropped by whoever asked around it, it stays dropped. */
internal inline fun <T : Any> unlessDropped(block: () -> T): T? = try {
    block()
} catch (dropped: DroppedException) {
    if (!wantedStill()) throw dropped
    null
}

/** What [block] gives, or null where it could not be had: a try only, though work dropped on the way stays dropped. */
internal inline fun <T : Any> tried(block: () -> T?): T? = runCatching(block).onFailure { if (it is DroppedException) throw it }.getOrNull()

/** What [block] gives, or the failure it raised; a stack run out on the way is one too. */
internal inline fun <T> outcomeOf(block: () -> T): Outcome<T> = try {
    Outcome.Done(block())
} catch (failure: FailureException) {
    Outcome.Failed(failure.failure)
} catch (fault: StackRunOut) {
    Outcome.Failed(faultOf(emptyList(), KERNEL_STOPPED, fault))
}

/** The value, or the failure raised again, where outcomes found apart are gathered into one. */
internal fun <T> Outcome<T>.orFail(): T = when (this) {
    is Outcome.Done -> value
    is Outcome.Failed -> throw FailureException(failure)
}

/**
 * Runs [block]; a failure it raises that names no face is said to be about [face], at [at] if it gives no place. The
 * place is found only then: finding it can cost more than the work it explains.
 */
internal inline fun <T> about(face: FaceName, at: () -> Vec3, block: () -> T): T = about(listOf(face), at, block)

/** Runs [block]; a failure it raises that names no face is said to be about [faces], at [at] if it gives no place. */
internal inline fun <T> about(faces: List<FaceName>, at: () -> Vec3, block: () -> T): T = try {
    block()
} catch (failure: FailureException) {
    val named = failure.failure.takeIf { it.faces.isEmpty() }?.let { it.copy(faces = faces, at = it.at.ifEmpty { listOf(at()) }) }
    throw named?.let(::FailureException) ?: failure
}

/**
 * [what] went wrong followed by its [cause], as `what: cause`; [what] alone where the cause says nothing it does not,
 * every word of it already in [what], so no failure says its reason twice (regression case 694).
 */
fun withCause(what: String, cause: String): String = if (wordsOf(cause).all(wordsOf(what)::contains)) what else "$what: $cause"

private fun wordsOf(text: String): Set<String> = text.lowercase().split(Regex("[^\\p{L}\\p{N}]+"))
    .filterTo(LinkedHashSet()) { it.isNotEmpty() }
