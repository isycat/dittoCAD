package dittocad.model.evaluation

import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.Material
import dittocad.model.document.Part

/**
 * What a part's evaluated bodies look like: the colours files [given] them, and the materials they are [shown] as, the
 * user's over the file's. What a file gave stays underneath, so a choice taken back shows the file's again.
 */
internal class Colouring(val shown: Map<BodyId, BodyMaterials>, val given: Map<BodyId, BodyColours>) {
    companion object {
        /** What [bodies] of [part] look like, where files gave [colours] to them and to bodies since gone. */
        fun of(part: Part, bodies: Map<BodyId, Volume>, colours: Map<BodyId, BodyColours>): Colouring {
            val given = colours.filterKeys { it in bodies }
            val repainted = repainted(part, bodies)
            if (given.isEmpty() && repainted.isEmpty()) return Colouring(emptyMap(), given)
            val shown = bodies.keys.mapNotNull { id ->
                val file = given[id]
                val chosen = repainted[id]
                val faces = file?.faces.orEmpty().mapValues { Material(it.value) } + chosen?.faces.orEmpty()
                BodyMaterials(chosen?.body ?: file?.body?.let(::Material), faces).takeIf { it.isNotEmpty() }?.let { id to it }
            }.toMap()
            return Colouring(shown, given)
        }

        /**
         * The materials [part]'s features chose for [bodies], the user's alone: a feature's material for the volumes it
         * made, and a face's material for the face of that name, or answering to it, wherever it is.
         */
        private fun repainted(part: Part, bodies: Map<BodyId, Volume>): Map<BodyId, BodyMaterials> {
            val chosen = part.features.filter { it.material != null || it.faceMaterials.isNotEmpty() }
            if (chosen.isEmpty()) return emptyMap()
            val byFeature = chosen.mapNotNull { feature -> feature.material?.let { feature.id to it } }.toMap()
            val byFace = chosen.flatMap { it.faceMaterials.entries }.associate { (face, material) -> FaceName(face) to material }
            // Face names are the same where a solid stands and where it is placed.
            return bodies.mapNotNull { (id, volume) ->
                val faces = if (byFace.isEmpty()) {
                    emptyMap()
                } else {
                    // By its name, else by a name it answers to, as a face made of two halves does to the second's.
                    volume.solid.faces.mapNotNull { face ->
                        (byFace[face.name] ?: face.origins.firstNotNullOfOrNull { byFace[it] })?.let { face.name to it }
                    }.toMap()
                }
                BodyMaterials(byFeature[id.creator], faces).takeIf { it.isNotEmpty() }?.let { id to it }
            }.toMap()
        }
    }
}
