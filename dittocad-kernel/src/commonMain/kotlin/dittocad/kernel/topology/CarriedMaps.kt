package dittocad.kernel.topology

internal fun buildEdgesAt(edges: List<Edge>): Map<Vertex, List<Edge>> = LinkedHashMap<Vertex, MutableList<Edge>>().also { at ->
    for (edge in edges) {
        at.getOrPut(edge.startVertex) { ArrayList() } += edge
        if (edge.endVertex !== edge.startVertex) at.getOrPut(edge.endVertex) { ArrayList() } += edge
    }
}

internal class MapEntry<K, V>(override val key: K, override val value: V) : Map.Entry<K, V>

internal class VertexEdgesMap(private val by: Map<Vertex, List<Face>>, private val twice: Boolean) : AbstractMap<Vertex, List<Edge>>() {
    override val size: Int get() = by.size

    override fun containsKey(key: Vertex): Boolean = key in by

    override fun get(key: Vertex): List<Edge>? = by[key]?.let { faces -> edgesAtVertex(faces, key, twice) }

    override val keys: Set<Vertex> get() = by.keys

    override val entries: Set<Map.Entry<Vertex, List<Edge>>> by lazy {
        val out = LinkedHashSet<Map.Entry<Vertex, List<Edge>>>(by.size)
        for ((vertex, faces) in by) {
            out += MapEntry(vertex, edgesAtVertex(faces, vertex, twice))
        }
        out
    }
}

internal fun edgesAtVertex(faces: List<Face>, vertex: Vertex, twiceClosed: Boolean = false): List<Edge> {
    if (faces.isEmpty()) return emptyList()
    val found = ArrayList<Edge>()
    val seen = LinkedHashSet<Edge>()
    for (face in faces) collectVertexEdges(face, vertex, twiceClosed, seen, found)
    return found
}

private fun collectVertexEdges(face: Face, vertex: Vertex, twiceClosed: Boolean, seen: MutableSet<Edge>, found: MutableList<Edge>) {
    for (edge in face.edges) {
        if ((edge.startVertex === vertex || edge.endVertex === vertex) && seen.add(edge)) {
            found += edge
            if (twiceClosed && edge.isClosed) found += edge
        }
    }
}

internal class EdgeUsesMap(private val facesOf: Map<Edge, List<Face>>) : AbstractMap<Edge, List<Pair<Face, Coedge>>>() {
    override val size: Int get() = facesOf.size

    override fun containsKey(key: Edge): Boolean = key in facesOf

    override fun get(key: Edge): List<Pair<Face, Coedge>>? = facesOf[key]?.let { faces -> usesOfEdge(faces, key) }

    override val keys: Set<Edge> get() = facesOf.keys

    override val entries: Set<Map.Entry<Edge, List<Pair<Face, Coedge>>>> by lazy {
        val out = LinkedHashSet<Map.Entry<Edge, List<Pair<Face, Coedge>>>>(facesOf.size)
        for ((edge, faces) in facesOf) {
            out += MapEntry(edge, usesOfEdge(faces, edge))
        }
        out
    }
}

private fun usesOfEdge(faces: List<Face>, edge: Edge): List<Pair<Face, Coedge>> {
    val out = ArrayList<Pair<Face, Coedge>>(faces.size)
    for (face in faces) collectEdgeUses(face, edge, out)
    return out
}

private fun collectEdgeUses(face: Face, edge: Edge, out: MutableList<Pair<Face, Coedge>>) {
    for (loop in face.loops) {
        for (coedge in loop.coedges) {
            if (coedge.edge === edge) out += face to coedge
        }
    }
}
