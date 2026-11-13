package dittocad.ui

import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.EdgeReference
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey

/** What a blend is made on: [edges] between two faces each, [faces], every edge round each, and [bodies], every edge of each. */
data class Blended(val edges: List<EdgeKey>, val faces: List<FaceKey> = emptyList(), val bodies: List<BodyId> = emptyList()) {
    fun isNotEmpty() = edges.isNotEmpty() || faces.isNotEmpty() || bodies.isNotEmpty()
}

/**
 * Adds a blend of [shape] on what is [picked], each edge named by the two faces it lies between, each face by its name
 * and each volume as itself, and selects it for its size to be set; an edge that does not lie between two faces is left
 * out. It follows the edges they run on into smoothly.
 */
fun Session.blend(picked: Blended, shape: BlendShape) {
    val named = picked.edges.mapNotNull(::edgeReferenceOf).distinct()
    val faces = picked.faces.map { FaceReference(it.face.name.value) }.distinct()
    if (named.isEmpty() && faces.isEmpty() && picked.bodies.isEmpty()) return
    add(shape.word.replaceFirstChar(Char::uppercase), BlendFeature(named, BLEND_SIZE, shape, faces, picked.bodies.distinct(), chain = true))
}

/** The edge [key] named by the two faces it lies between, in name order; null for one that does not lie between two. */
internal fun edgeReferenceOf(key: EdgeKey): EdgeReference? = key.faces.map {
    FaceReference(it.value)
}.sortedBy { it.value }.takeIf { it.size == 2 }?.let { (first, second) -> EdgeReference(first, second) }

/** The size a new blend starts at: a radius, or a distance along each face. */
private const val BLEND_SIZE = "2 mm"
