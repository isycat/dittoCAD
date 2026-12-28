package dittocad.kernel.check

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.facesSince

/**
 * This body, made of [before], refused where it has more open edges than [before] had: edges not used once each way.
 * Every edit's last step, whichever way made it: a body that does not close is no result, however near it comes.
 */
internal fun Body.closedUp(before: Body): Body {
    if (this === before || answers.paired) return this
    // An edge between faces both bodies hold is used alike in both.
    val changed = (facesSince(before) + before.facesSince(this)).flatMapTo(LinkedHashSet()) { it.edges }
    val near = openAmong(changed)
    if (near.isEmpty() || near.size <= before.openAmong(changed).size) return this
    val open = openAmong(facesOf.keys)
    fail(
        FailureKind.INVALID_RESULT,
        "the faces round them do not close the gap they leave",
        at = open.map { it.midpoint },
        faces = open.flatMap { edge -> facesOn(edge).map { it.name } }.distinct(),
    )
}

/** This edit of [before], refused where what it made does not close as [before] did. */
internal fun Outcome<Body>.closedUp(before: Body): Outcome<Body> = if (this is Outcome.Done) outcomeOf { value.closedUp(before) } else this

private fun Body.openAmong(edges: Set<Edge>): List<Edge> {
    val faces = edges.flatMapTo(LinkedHashSet(), ::facesOn)
    val uses = faces.flatMap { face -> face.loops.flatMap { it.coedges } }
        .also { CheckWork.boundaryReads += it.size }
        .filter { it.edge in edges }
        .groupBy { it.edge }
    return uses.filterValues { it.size != 2 || it[0].forward == it[1].forward }.keys.toList()
}
