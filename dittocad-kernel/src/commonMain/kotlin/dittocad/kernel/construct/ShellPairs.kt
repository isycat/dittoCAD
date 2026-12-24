package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge

internal fun checkedShell(source: Body, result: Outcome<Body>): Outcome<Body> {
    val body = result.orNull() ?: return result
    if (body === source) return result
    val edge = body.unpairedEdge() ?: return result
    val uses = body.usesOf.getValue(edge)
    val why = when (uses.size) {
        1 -> "the wall leaves an edge open"
        2 -> "two sides of the wall use an edge in the same direction"
        else -> "more than two sides of the wall share an edge"
    }
    return outcomeOf { fail(FailureKind.INVALID_RESULT, why, listOf(edge.midpoint), uses.map { it.first.name }) }
}

internal fun Body.unpairedEdge(visit: (Edge) -> Unit = {}): Edge? {
    if (answers.paired) return null
    val uses = usesOf
    val change = descent?.takeIf { it.from.paired && it.added != null }
    // Include a face carried from a second operand even if its own geometry is unchanged.
    val edges = if (change == null) {
        uses.keys
    } else {
        (change.gone + change.added.orEmpty()).flatMapTo(LinkedHashSet()) { it.edges }.filter { it in uses }
    }
    val bad = edges.firstOrNull { edge ->
        visit(edge)
        val pair = uses.getValue(edge)
        pair.size != 2 || pair.first().second.forward == pair.last().second.forward
    }
    if (bad == null) answers.paired = true
    return bad
}
