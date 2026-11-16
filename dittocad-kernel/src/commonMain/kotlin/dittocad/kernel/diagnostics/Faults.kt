package dittocad.kernel.diagnostics

import dittocad.kernel.topology.FaceName
import dittocad.numbers.Message

/**
 * What [work] gives; a fault of the kernel's own on the way, an exception that is no failure it raised, is a failure
 * that says [said] of [faces] and keeps where it stopped ([Failure.trace]): whoever asked is told, and is not stopped.
 */
internal inline fun <T> refusingFaults(faces: List<FaceName>, said: String, work: () -> T): T = try {
    work()
} catch (fault: IllegalStateException) {
    faulted(faces, said, fault)
} catch (fault: IllegalArgumentException) {
    faulted(faces, said, fault)
} catch (fault: NoSuchElementException) {
    faulted(faces, said, fault)
} catch (fault: ArithmeticException) {
    faulted(faces, said, fault)
} catch (fault: UnsupportedOperationException) {
    faulted(faces, said, fault)
} catch (fault: StackRunOut) {
    // A stack run out ends this work only, never what asked for it.
    faulted(faces, said, fault)
}

internal fun faulted(faces: List<FaceName>, said: String, fault: Throwable): Nothing = throw FailureException(faultOf(faces, said, fault))

/** The failure a fault of the kernel's own is: what was being done, [said] of [faces], the fault, and where it stopped. */
internal fun faultOf(faces: List<FaceName>, said: String, fault: Throwable): Failure = Failure(
    FailureKind.INVALID_RESULT,
    Message.of("$said: ${fault::class.simpleName}, ${fault.message}"),
    faces = faces,
    trace = fault.stackTraceToString().lineSequence().take(TRACE_LINES).joinToString("\n"),
)

/** What any work of the kernel says where its stack ran out. */
internal const val KERNEL_STOPPED = "the kernel stopped"

/** As many lines of where a fault stopped as a failure keeps. */
private const val TRACE_LINES = 16
