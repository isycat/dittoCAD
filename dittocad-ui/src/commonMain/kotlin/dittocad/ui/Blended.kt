// It walks the edges of solids where they stand, answering keys ([InPart]).
@file:OptIn(InPart::class)

package dittocad.ui

import dittocad.kernel.topology.EdgeChains
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.EdgeChain
import dittocad.model.document.EdgeReference
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.evaluation.edgeReferenceOn
import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey
import dittocad.viewport.InPart

/** What a blend is made on: [edges] between two faces each, [faces], every edge round each, and [bodies], every edge of each. */
data class Blended(val edges: List<EdgeKey>, val faces: List<FaceKey> = emptyList(), val bodies: List<BodyId> = emptyList()) {
    fun isNotEmpty() = edges.isNotEmpty() || faces.isNotEmpty() || bodies.isNotEmpty()
}

/**
 * Adds a blend of [shape] on what is [picked], each edge named by the two faces it lies between, each face by its name
 * and each volume as itself, and selects it for its size to be set; an edge that does not lie between two faces is left
 * out. Edges that make a whole chain of linked edges, as a double click picks a loop, are kept as that chain
 * ([chainsIn]), so the blend takes the chain as the features before it leave it, wherever it is put (report 642).
 */
fun Session.blend(picked: Blended, shape: BlendShape) {
    val keyed = picked.edges.filter { edgeReferenceOf(it) != null }.distinct()
    val chains = chainsIn(keyed)
    val chained = chains.flatMap { it.second }.toSet()
    val named = keyed.filter { it !in chained }.mapNotNull { pickedEdgeReference(it) }.distinct()
    val faces = picked.faces.map { FaceReference(it.name.value) }.distinct()
    if (keyed.isEmpty() && faces.isEmpty() && picked.bodies.isEmpty()) return
    val blend = BlendFeature(named, BLEND_SIZE, shape, faces, picked.bodies.distinct(), chains = chains.map { it.first })
    add(shape.word.replaceFirstChar(Char::uppercase), blend)
}

/**
 * The whole chains of linked edges among [edges] ([EdgeChains.chainOf]), each with the edges of it: a chain found from
 * one of them, round one of the faces that edge bounds, all of whose edges are among them. Each is named by its edges,
 * the one it was found from first, and the face it keeps to; an edge is in one chain at most, and a chain of one edge
 * is none.
 */
internal fun Session.chainsIn(edges: List<EdgeKey>): List<Pair<EdgeChain, List<EdgeKey>>> =
    edges.groupBy { it.body }.flatMap { (id, keys) ->
        val faces = view.shown.body(id)?.body?.faces ?: return@flatMap emptyList()
        val byEdge = keys.associateBy { it.edge }
        val taken = mutableSetOf<EdgeKey>()
        keys.mapNotNull { key ->
            if (key in taken) return@mapNotNull null
            faces.filter { key.edge in it.edges }.firstNotNullOfOrNull { face ->
                EdgeChains.chainOf(faces, key.edge, face).takeIf { chain ->
                    chain.size > 1 &&
                        chain.all { byEdge[it]?.let { it !in taken } == true }
                }
                    ?.let { chain -> face to listOf(key) + (chain - key.edge).map(byEdge::getValue) }
            }?.let { (face, chain) ->
                taken += chain
                EdgeChain(chain.mapNotNull(::edgeReferenceOf), FaceReference(face.name.value)) to chain
            }
        }
    }

/**
 * The edge [key] picked on a solid shown, as a blend names it ([edgeReferenceOn]): by the two faces it lies between and,
 * where they meet along more than one edge, where it is; by its faces alone where its solid is not shown.
 */
internal fun Session.pickedEdgeReference(key: EdgeKey): EdgeReference? =
    view.shown.body(key.body)?.body?.let { edgeReferenceOn(it, key.edge) } ?: edgeReferenceOf(key)

/** The edge [key] named by the two faces it lies between, in name order; null for one that does not lie between two. */
internal fun edgeReferenceOf(key: EdgeKey): EdgeReference? = key.faces.map {
    FaceReference(it.value)
}.sortedBy { it.value }.takeIf { it.size == 2 }?.let { (first, second) -> EdgeReference(first, second) }

/** The size a new blend starts at: a radius, or a distance along each face. */
internal const val BLEND_SIZE = "2 mm"
