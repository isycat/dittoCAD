package dittocad.code

/** A range of characters in a source text, end exclusive. */
data class Span(val start: Int, val end: Int) {
    init {
        require(start in 0..end) { "a span runs forwards, not from $start to $end" }
    }

    infix fun to(other: Span) = Span(start, other.end)

    fun of(text: String): String = text.substring(start, end)
}

/** A problem in a source text, located in it. */
data class Diagnostic(val message: String, val span: Span)

/** Source read or run, or the diagnostics that stopped it. */
sealed interface Checked<out T> {
    data class Accepted<T>(val value: T) : Checked<T>

    data class Rejected(val diagnostics: List<Diagnostic>) : Checked<Nothing> {
        init {
            require(diagnostics.isNotEmpty()) { "a rejection names at least one diagnostic" }
        }
    }

    fun valueOrNull(): T? = (this as? Accepted)?.value
}

/** Carries a diagnostic from deep in reading a source text to the entry point that reports it. */
class SourceException(val diagnostic: Diagnostic) : RuntimeException(diagnostic.message)

fun sourceError(message: String, span: Span): Nothing = throw SourceException(Diagnostic(message, span))

/** Runs [block], turning the diagnostic of a [SourceException] into a rejection. */
inline fun <T> checked(block: () -> T): Checked<T> = try {
    Checked.Accepted(block())
} catch (failure: SourceException) {
    Checked.Rejected(listOf(failure.diagnostic))
}
