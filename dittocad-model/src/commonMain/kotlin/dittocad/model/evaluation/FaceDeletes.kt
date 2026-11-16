package dittocad.model.evaluation

import dittocad.kernel.construct.Heals
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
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
        body.faces.filter { face -> face.name in names || face.origins.any { it in names } }.map { it.name }.toSet()
    }.filterValues { it.isNotEmpty() }
    if (deleting.isEmpty()) {
        refuse(
            Problem(
                "the faces it deletes, ${definition.faces.joinToString { Names.ofFace(this, it.value) }}, are not there",
                remedy = "delete faces the part has, or restore the element that made them",
            ),
        )
    }
    return deleting.mapValues { (id, faces) ->
        when (val healed = Heals.deleteFaces(bodies.getValue(id), faces, tolerance)) {
            is Outcome.Done -> healed.value
            is Outcome.Failed -> {
                val whole = Heals.wholeOf(bodies.getValue(id), faces, tolerance).orEmpty()
                val with = "delete them with the ${(whole - faces).size} faces they go with"
                refuse(
                    Problem(
                        "${faces.joinToString { Names.ofFace(this, it.value) }} cannot be deleted: ${healed.failure.said}",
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
