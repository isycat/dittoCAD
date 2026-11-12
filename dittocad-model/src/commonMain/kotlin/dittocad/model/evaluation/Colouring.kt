package dittocad.model.evaluation

import dittocad.exchange.step.Colour
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.Part

/**
 * The colours of a part's evaluated bodies: those files [given] them, those the user [repainted], and those they are
 * [shown] in, the user's over the file's. What a file gave stays underneath, so a choice taken back shows the file's again.
 */
internal class Colouring(
    val shown: Map<BodyId, BodyColours>,
    val given: Map<BodyId, BodyColours>,
    val repainted: Map<BodyId, BodyColours>,
) {
    companion object {
        /** The colours of [bodies] of [part], where files gave [colours] to them and to bodies since gone. */
        fun of(part: Part, bodies: Map<BodyId, Body>, colours: Map<BodyId, BodyColours>): Colouring {
            val given = colours.filterKeys { it in bodies }
            val repainted = repainted(part, bodies)
            if (repainted.isEmpty()) return Colouring(given, given, repainted)
            val shown = bodies.keys.mapNotNull { id ->
                val file = given[id]
                val chosen = repainted[id]
                BodyColours(chosen?.body ?: file?.body, file?.faces.orEmpty() + chosen?.faces.orEmpty())
                    .takeIf { it.isNotEmpty() }?.let { id to it }
            }.toMap()
            return Colouring(shown, given, repainted)
        }

        /**
         * The colours [part]'s features chose for [bodies], the user's alone: a feature's colour for the volumes it made,
         * and a face's colour for the face of that name wherever it is.
         */
        private fun repainted(part: Part, bodies: Map<BodyId, Body>): Map<BodyId, BodyColours> {
            val chosen = part.features.filter { it.colour != null || it.faceColours.isNotEmpty() }
            if (chosen.isEmpty()) return emptyMap()
            val byFeature = chosen.mapNotNull { feature -> feature.colour?.let(Colour::of)?.let { feature.id to it } }.toMap()
            val byFace = chosen.flatMap { it.faceColours.entries }
                .mapNotNull { (face, hex) -> Colour.of(hex)?.let { FaceName(face) to it } }
                .toMap()
            return bodies.mapNotNull { (id, body) ->
                val faces = if (byFace.isEmpty()) {
                    emptyMap()
                } else {
                    body.faces.mapNotNull { face -> byFace[face.name]?.let { face.name to it } }.toMap()
                }
                BodyColours(byFeature[id.creator], faces).takeIf { it.isNotEmpty() }?.let { id to it }
            }.toMap()
        }
    }
}
