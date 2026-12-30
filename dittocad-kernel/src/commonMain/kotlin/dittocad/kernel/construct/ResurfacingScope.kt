package dittocad.kernel.construct

import dittocad.kernel.diagnostics.stillWanted
import dittocad.kernel.diagnostics.whileWanted
import dittocad.kernel.geometry.Surface
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Rank
import dittocad.kernel.topology.Ranked
import dittocad.kernel.topology.RunFaces
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.facesSince

/**
 * Vertex-to-incident-edges view backed by [body]'s carried [Body.facesAt] and [Body.inBodyOrder] lookups so single-vertex
 * queries run in O(deg(v)) without scanning every face of a [RunFaces] body to build [Body.edgesAtEnds].
 */
internal class LazyEdgesAt(private val body: Body) : AbstractMap<Vertex, List<Edge>>() {
    private val cache = LinkedHashMap<Vertex, List<Edge>>()

    override val entries: Set<Map.Entry<Vertex, List<Edge>>> get() = body.edgesAtEnds.entries

    override fun containsKey(key: Vertex): Boolean = key in body.facesAt

    override fun get(key: Vertex): List<Edge>? {
        cache[key]?.let { return it }
        val incident = body.facesAt[key] ?: return null
        val seen = LinkedHashSet<Edge>()
        val result = ArrayList<Edge>()
        incident.sortedWith(body.inBodyOrder).forEach { addIncident(it, key, seen, result) }
        cache[key] = result
        return result
    }

    private fun addIncident(face: Face, key: Vertex, seen: LinkedHashSet<Edge>, result: ArrayList<Edge>) {
        for (edge in face.edges) {
            if ((edge.startVertex === key || edge.endVertex === key) && seen.add(edge)) {
                if (edge.startVertex === key) result += edge
                if (edge.endVertex === key) result += edge
            }
        }
    }
}

/** A map returning [changed]`[key]` where present and [key] itself otherwise, with [entries] holding only [changed]. */
internal class IdentityDefaultMap<K>(private val changed: Map<K, K>) : AbstractMap<K, K>() {
    override val entries: Set<Map.Entry<K, K>> get() = changed.entries

    override fun containsKey(key: K): Boolean = true

    override fun get(key: K): K = changed[key] ?: key
}

/** A face-to-surface map for moves that leave every face on its own surface, avoiding a whole-body face walk. */
internal object UnchangedSurfaces : AbstractMap<Face, Surface>() {
    override val entries: Set<Map.Entry<Face, Surface>> get() = emptySet()

    override fun containsKey(key: Face): Boolean = true

    override fun get(key: Face): Surface = key.surface
}

/** Scoping helpers for single-shell [Unrounding] steps on [RunFaces] bodies so unrelated elements are never scanned. */
internal class UnroundingScope(
    private val local: Body,
    private val whole: Body,
    private val rejoined: Set<Edge>,
    private val anew: Set<Edge>,
    private val rejoinedAt: Set<Vertex>,
) {
    fun noAreaFaces(): Set<Face> {
        val found = LinkedHashSet<Face>()
        fun inspect(v: Vertex) = local.facesAt[v].orEmpty().forEach { face -> if (face.ofNoArea()) found += face }
        rejoinedAt.forEach(::inspect)
        anew.forEach { edge ->
            inspect(edge.startVertex)
            inspect(edge.endVertex)
        }
        return found
    }

    fun vertices(facesAt: Map<Vertex, List<Face>>): List<Vertex> {
        val present = rejoinedAt.filter { it in facesAt }
        if (present.size <= 1) return present
        val ranked = local.ranksHeld.value
        val keyOf = present.associateWith { vertex -> vertexOrderKey(local.facesAt.getValue(vertex), vertex, ranked) }
        return present.sortedWith(
            compareBy<Vertex> { keyOf.getValue(it).first }
                .thenBy { keyOf.getValue(it).second }
                .thenBy { keyOf.getValue(it).third },
        )
    }

    fun edges(changingEdges: List<Edge>, edgesAt: Map<Vertex, List<Edge>>, facesOf: Map<Edge, List<Face>>): List<Edge> {
        val seen = LinkedHashSet<Edge>()
        fun add(edge: Edge) {
            if (edge in facesOf) seen += edge
        }
        rejoined.forEach(::add)
        anew.forEach(::add)
        changingEdges.forEach(::add)
        rejoinedAt.forEach { v -> edgesAt[v].orEmpty().forEach(::add) }
        if (local !== whole) addNewEdgesSinceWhole(seen, facesOf)
        return seen.sortedWith(local.inEdgeOrder)
    }

    private fun addNewEdgesSinceWhole(seen: LinkedHashSet<Edge>, facesOf: Map<Edge, List<Face>>) {
        val givenEdges = whole.facesOf
        for (face in local.facesSince(whole)) {
            for (edge in face.edges) if (edge !in givenEdges && edge in facesOf) seen += edge
        }
    }
}

private fun vertexOrderKey(faces: List<Face>, vertex: Vertex, ranked: Ranked): Triple<Rank, Int, Int> {
    val firstFace = faces.minBy(ranked::rankOf)
    val edges = firstFace.edges
    var firstEdge = edges.size
    var endKind = 2
    for (i in edges.indices) {
        val edge = edges[i]
        if (edge.startVertex === vertex) {
            firstEdge = i
            endKind = 0
            break
        } else if (edge.endVertex === vertex) {
            firstEdge = i
            endKind = 1
            break
        }
    }
    return Triple(ranked.rankOf(firstFace), firstEdge, endKind)
}

/** Stray distances of only the [changed] edges, avoiding a whole-body [Body.strayBy] scan. */
internal fun looseCarriedFor(body: Body, changed: List<Edge>, edges: Map<Edge, Edge>): Map<Edge, Double> {
    val carried = LinkedHashMap<Edge, Double>()
    for (edge in changed) {
        val moved = edges.getValue(edge)
        if (moved === edge) continue
        val by = maxOf(edge.endGap, body.facesOn(edge).maxOfOrNull { it.strays[edge] ?: 0.0 } ?: 0.0)
        if (by > 0.0) carried[moved] = by
    }
    return carried
}

/** Edges whose ends are both in [lost], ordered in [body]'s edge order when ranks are available. */
internal fun lostCandidateEdges(body: Body, lost: Map<Vertex, *>, edgesAt: Map<Vertex, List<Edge>>): List<Edge> {
    if (lost.isEmpty()) return emptyList()
    val candidates = LinkedHashSet<Edge>()
    for (vertex in lost.keys) {
        for (edge in edgesAt.getValue(vertex)) {
            if (edge.startVertex in lost && edge.endVertex in lost) candidates += edge
        }
    }
    return if (body.ranksHeld.isInitialized()) candidates.sortedWith(body.inEdgeOrder) else candidates.toList()
}

/** Ensures 1-hop neighbours of moved vertices are present in [placed] so [SplitPoints] visits any adjacent split run. */
internal fun withSplitNeighbours(placed: MutableMap<Vertex, Vertex>, edgesAt: Map<Vertex, List<Edge>>): Map<Vertex, Vertex> {
    val moved = placed.entries.mapNotNull { (v, at) -> v.takeIf { at !== v } }
    for (v in moved) {
        for (edge in edgesAt[v].orEmpty()) {
            val other = if (edge.startVertex === v) edge.endVertex else edge.startVertex
            if (other !in placed) placed[other] = other
        }
    }
    return IdentityDefaultMap(placed)
}

/** Vertex-to-edges view for [local]: lazy on [RunFaces] bodies so unchanged vertices are never indexed. */
internal fun edgesAtOf(local: Body): Map<Vertex, List<Edge>> = if (local.faces is RunFaces) LazyEdgesAt(local) else local.edgesAtEnds

internal fun unroundingScope(local: Body, given: Began, rejoined: Set<Edge>, anew: Set<Edge>, rejoinedAt: Set<Vertex>): UnroundingScope? =
    if (local.faces is RunFaces) UnroundingScope(local, given.whole, rejoined, anew, rejoinedAt) else null

/** Places [source] edges via [moveEdge], wrapping in an identity-default map when [scoped] and balancing arcs if needed. */
internal fun placeResurfacedEdges(
    source: List<Edge>,
    scoped: Boolean,
    going: () -> Boolean,
    moveEdge: (Edge) -> Edge,
    balance: (MutableMap<Edge, Edge>, Map<Edge, Edge>) -> Unit,
): Pair<Map<Edge, Edge>, List<Edge>> {
    val changed = ArrayList<Edge>()
    val placed = source.also { MoveWork.edgesRead += it.size }.associateWithTo(LinkedHashMap()) { edge ->
        stillWanted()
        whileWanted(going)
        moveEdge(edge).also { if (it !== edge) changed.add(edge) }
    }
    val mapped: Map<Edge, Edge> = if (scoped) IdentityDefaultMap(placed) else placed
    balance(placed, mapped)
    return mapped to changed
}
