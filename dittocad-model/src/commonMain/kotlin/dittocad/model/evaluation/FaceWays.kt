package dittocad.model.evaluation

import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.FaceMoveFeature

/** Where a face move took its face: out of the solid, an extension; into it, a cut; or out on one side and in on the other. */
enum class FaceWay(val word: String) {
    OUT("extension"),
    IN("cut"),
    BOTH("cut and extension"),
}

internal object FaceWays {
    /**
     * Where [definition] took its flat face, from [before] to [after]: out where every corner of it now stands on or
     * outside the plane it lay in, in where every one stands on or inside, both where some stand each side, as a face
     * turned about a line across it. A face that is not flat, or did not move, goes the way its distance is written.
     */
    fun of(definition: FaceMoveFeature, before: Map<BodyId, Body>, after: Map<BodyId, Body>, tolerance: Tolerance): FaceWay {
        val written = if (definition.cuts) FaceWay.IN else FaceWay.OUT
        val names = definition.faces.map { FaceName(it.value) }
        val sides = after.flatMap { (id, body) ->
            val was = before[id] ?: return@flatMap emptyList()
            names.flatMap { name -> sidesOf(was.faceNamed(name), body.faceNamed(name), tolerance) }
        }
        val out = sides.any { it > 0 }
        val inward = sides.any { it < 0 }
        return when {
            out && inward -> FaceWay.BOTH
            out -> FaceWay.OUT
            inward -> FaceWay.IN
            else -> written
        }
    }

    private fun Body.faceNamed(name: FaceName): Face? = faces.firstOrNull { it.name == name }

    /** Which side of the plane [was] lay in each corner of [now] stands: 1 outside, -1 inside, 0 on it. */
    private fun sidesOf(was: Face?, now: Face?, tolerance: Tolerance): List<Int> {
        val plane = was?.surface as? Plane ?: return emptyList()
        now ?: return emptyList()
        val at = plane.frame.origin
        val out = was.normalAt(at).normalized()
        return now.edges.flatMap { listOf(it.startVertex.position, it.endVertex.position) }.map { corner ->
            val away = (corner - at) dot out
            when {
                away > tolerance.linear -> 1
                away < -tolerance.linear -> -1
                else -> 0
            }
        }
    }
}
