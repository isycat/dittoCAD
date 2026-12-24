package dittocad.model.evaluation

import dittocad.kernel.construct.Heals
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.endToEndRun
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.facesAnsweringAny
import dittocad.model.document.BodyId
import dittocad.model.document.FaceDeleteFeature
import dittocad.model.document.Part

/**
 * The bodies among [bodies] with the faces [definition] names taken out and the gap healed ([Heals.deleteFaces]), each
 * body on its own; a face not there, or a gap the faces round it cannot close, is [refuse]d, saying why, and what the
 * faces can be deleted with instead where they are part of a hole, a pocket or a boss that can go whole ([Heals.wholeOf]).
 */
internal fun Part.deletedFaces(
    definition: FaceDeleteFeature,
    bodies: Map<BodyId, Body>,
    tolerance: Tolerance,
    refuse: (Problem) -> Nothing,
): Map<BodyId, Body> {
    val names = definition.faces.map { FaceName(it.value) }.toSet()
    val deleting = bodies.filterKeys { definition.body == null || it == definition.body }.mapValues { (_, body) ->
        body.facesAnsweringAny(names).mapTo(LinkedHashSet()) { it.name }
    }.filterValues { it.isNotEmpty() }
    if (deleting.isEmpty()) {
        refuse(
            Problem(
                "the faces it deletes${FaceLetters.gone(this, definition.faces.map { it.value })} are not there",
                remedy = "delete faces the part has, or restore the element that made them",
            ),
        )
    }
    return deleting.mapValues { (id, picked) ->
        // A fillet goes with the pieces it is one fillet with end to end, and no further along its chain.
        val body = bodies.getValue(id)
        val run = picked.flatMapTo(LinkedHashSet()) { Rounds.endToEndRun(body, it, tolerance) + it }
        when (val healed = Heals.deleteFaces(body, picked, tolerance, alone = run)) {
            is Outcome.Done -> healed.value
            is Outcome.Failed -> {
                val whole = Heals.wholeOf(body, picked, tolerance).orEmpty()
                val with = "delete them with the ${(whole - picked).size} faces they go with"
                refuse(
                    Problem(
                        "${picked.joinToString { it.value }} cannot be deleted: ${healed.failure.said}",
                        at = healed.failure.at,
                        faces = healed.failure.faces,
                        remedy = if (whole.isEmpty()) NOTHING_TO_GO_WITH else with,
                    ).copy(instead = whole.sorted()),
                )
            }
        }
    }
}

private const val NOTHING_TO_GO_WITH = "delete the faces round them too, or edit the element that made them"
