package dittocad.kernel.check

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge

/**
 * This body, made of [before], refused where it has more open edges than [before] had: edges not used once each way.
 * Every edit's last step, whichever way made it: a body that does not close is no result, however near it comes.
 */
internal fun Body.closedUp(before: Body): Body {
    if (this === before) return this
    val open = openEdges()
    if (open.isEmpty() || open.size <= before.openEdges().size) return this
    fail(
        FailureKind.INVALID_RESULT,
        "the faces round them do not close the gap they leave",
        at = open.map { it.midpoint },
        faces = open.flatMap { edge -> facesOn(edge).map { it.name } }.distinct(),
    )
}

/** This edit of [before], refused where what it made does not close as [before] did. */
internal fun Outcome<Body>.closedUp(before: Body): Outcome<Body> = if (this is Outcome.Done) outcomeOf { value.closedUp(before) } else this

private fun Body.openEdges(): List<Edge> = usesOf.filterValues { uses ->
    uses.size != 2 || uses[0].second.forward == uses[1].second.forward
}.keys.toList()
