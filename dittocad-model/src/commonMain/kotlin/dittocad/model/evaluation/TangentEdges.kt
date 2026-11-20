package dittocad.model.evaluation

import dittocad.kernel.blend.Blends
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.model.document.BlendFeature
import dittocad.model.document.BodyId
import dittocad.model.document.EdgeReference
import dittocad.model.document.FaceReference
import dittocad.model.document.Feature
import dittocad.model.document.Part

/**
 * The edges a blend's own run on into smoothly, through corners where they carry on tangent, as "Select tangent edges"
 * picks them, found on the volumes the features before it leave.
 */
object TangentEdges {
    /** The edges, each named by its two faces, that [blend], made as [feature] of [part], does not name and its own run on into. */
    fun of(part: Part, evaluation: Evaluation, feature: Feature, blend: BlendFeature): List<EdgeReference> =
        before(part, evaluation, feature).flatMap { (id, body) ->
            val picked = blendedEdges(blend, id, body)
            if (picked.isEmpty()) return@flatMap emptyList()
            (Blends.tangentEdges(body, picked) - picked.toSet()).mapNotNull { edge -> referenceOf(body, edge) }
        }.distinct() - blend.edgesNamed.toSet()

    /** Each volume as the features made before [feature] left it, by its id. */
    private fun before(part: Part, evaluation: Evaluation, feature: Feature): Map<BodyId, Body> {
        val own = evaluation.order.indexOf(feature.id)
        // One not made, as one suppressed, stands after the features listed before it.
        val listed = part.features.indexOf(feature)
        val earlier = if (own >= 0) {
            evaluation.order.subList(0, own)
        } else {
            evaluation.order.filter { step -> part.features.indexOfFirst { it.id == step } in 0 until listed }
        }
        val seen = LinkedHashMap<BodyId, Body>()
        earlier.forEach { step -> evaluation.featureBodies[step].orEmpty().forEach { (id, body) -> seen[id] = body } }
        return seen
    }

    // An edge named by the two faces it lies between, in order of their names, as a pick of it names it.
    private fun referenceOf(body: Body, edge: Edge): EdgeReference? = body.faces.filter { edge in it.edges }.map { it.name.value }
        .sorted().takeIf { it.size == 2 }?.let { (first, second) -> EdgeReference(FaceReference(first), FaceReference(second)) }
}
