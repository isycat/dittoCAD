package dittocad.model.evaluation

import dittocad.kernel.blend.Blends
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.FaceName
import dittocad.model.document.EdgeReference
import dittocad.model.document.FaceReference

/**
 * The edges of [body], in its own coordinates, that [reference] names: every edge between its two faces, or, where it
 * says [EdgeReference.near], the one of them nearest that point. Two equally near cannot be told apart, and that is
 * refused rather than either taken.
 */
internal fun edgesNamedBy(body: Body, reference: EdgeReference, tolerance: Tolerance = Tolerance.DEFAULT): List<Edge> {
    val between = Blends.edgesBetween(body, FaceName(reference.first.value), FaceName(reference.second.value))
    val near = reference.near ?: return between
    if (between.size < 2) return between
    val at = Vec3(near[0], near[1], near[2])
    val (nearest, next) = between.map { it to it.distanceTo(at) }.sortedBy { it.second }
    if (next.second - nearest.second <= tolerance.linear) {
        throw FeatureFailure(
            Problem(
                "two edges between ${reference.first.value} and ${reference.second.value} lie equally near where the edge was picked",
                remedy = "pick the edge again",
            ),
        )
    }
    return listOf(nearest.first)
}

internal fun nearestOf(edges: List<Edge>, reference: EdgeReference): List<Edge> = nearestOf(edges, reference) { it }

/** Of [edges] between [reference]'s two faces, all of them or the one nearest its point in the solid's coordinates. */
fun <T> nearestOf(edges: List<T>, reference: EdgeReference, edgeOf: (T) -> Edge): List<T> {
    val near = reference.near ?: return edges
    if (edges.size < 2) return edges
    val at = Vec3(near[0], near[1], near[2])
    return listOf(edges.minBy { edgeOf(it).distanceTo(at) })
}

/**
 * [edge] of [body] named by the two faces it lies between, in order of their names, as a pick of it names it; where
 * those faces meet along more than one edge, with its middle, in [body]'s own coordinates, saying which. Null for an
 * edge that does not lie between two faces.
 */
fun edgeReferenceOn(body: Body, edge: Edge): EdgeReference? {
    val (first, second) = body.facesOn(edge).map { it.name.value }.sorted().takeIf { it.size == 2 } ?: return null
    val several = Blends.edgesBetween(body, FaceName(first), FaceName(second)).size > 1
    val near = edge.midpoint.takeIf { several }?.let { listOf(it.x, it.y, it.z) }
    return EdgeReference(FaceReference(first), FaceReference(second), near)
}
