package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import dittocad.model.document.FeatureId
import dittocad.model.evaluation.baseOf
import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey
import dittocad.viewport.Scene
import dittocad.viewport.VertexKey

/** What the pointer is on in the viewport: a vertex, an edge, a face, or construction geometry. */
sealed interface Pick {
    data class OnFace(val key: FaceKey) : Pick

    data class OnEdge(val key: EdgeKey) : Pick

    data class OnVertex(val key: VertexKey) : Pick

    /** A construction plane, line, ray or point, by the [feature] that places it. */
    data class OnDatum(val feature: FeatureId) : Pick
}

/**
 * The edges and vertices of [scene] that can be picked: each edge with the points it is drawn through and the faces it
 * bounds, and each vertex with the faces that meet at it.
 */
class Pickables(scene: Scene) {
    /** An edge as it is drawn, through [points], and the [faces] it bounds. */
    class Drawn(val key: EdgeKey, val points: List<Vec3>, val faces: List<FaceKey>)

    val edges: List<Drawn> = scene.bodies.flatMap { body ->
        body.mesh.edges.map { line ->
            val faces = body.body.faces.filter { face -> face.edges.any { it === line.edge } }.map { FaceKey(body.id, it) }
            Drawn(EdgeKey(body.id, line.edge, faces.map { it.face.name }.toSet()), line.points, faces)
        }
    }

    private val byEdge: Map<EdgeKey, Drawn> = edges.associateBy { it.key }

    /** Every vertex, with the faces that meet at it. */
    val vertices: Map<VertexKey, List<FaceKey>> = edges.flatMap { drawn ->
        listOf(drawn.key.edge.startVertex, drawn.key.edge.endVertex).map { (drawn.key.body to it) to drawn.faces }
    }.groupBy({ it.first }, { it.second }).entries.associate { (at, faces) ->
        val all = faces.flatten().distinct()
        VertexKey(at.first, at.second, all.map { it.face.name }.toSet()) to all
    }

    /** [key] as it is drawn, or null where it is not in the scene. */
    fun drawn(key: EdgeKey): Drawn? = byEdge[key]

    /** The faces [edge] bounds. */
    fun facesOf(edge: EdgeKey): List<FaceKey> = byEdge[edge]?.faces.orEmpty()

    /**
     * What is at [pixel] for [aim]: the vertex nearest it within [vertexReach] pixels, else the edge nearest it within
     * [edgeReach], else the face under it; only what is seen and on a face [reach] lets the pointer reach.
     */
    fun pickAt(pixel: Offset, aim: Aim, reach: (FaceKey) -> Boolean, vertexReach: Float, edgeReach: Float): Pick? {
        val ray = aim.camera.ray(pixel.x.toDouble(), pixel.y.toDouble(), aim.size.first, aim.size.second)
        fun near(point: Vec3) = aim.camera.project(point, aim.size.first, aim.size.second)?.pixel
            ?.let { (Offset(it.x.toFloat(), it.y.toFloat()) - pixel).getDistance() }
        val vertex = vertices.filter { (_, faces) -> faces.any(reach) }.keys
            .mapNotNull { key -> near(key.vertex.position)?.takeIf { it <= vertexReach }?.let { key to it } }
            .filter { aim.visible(it.first.vertex.position) }
            .minByOrNull { it.second }
        if (vertex != null) return Pick.OnVertex(vertex.first)
        val edge = edges.filter { it.faces.any(reach) }.mapNotNull { drawn ->
            drawn.points.zipWithNext().mapNotNull { (a, b) -> closestToRay(a, b, ray.origin, ray.direction) }
                .mapNotNull { point -> near(point)?.takeIf { it <= edgeReach }?.let { point to it } }
                .filter { aim.visible(it.first) }
                .minByOrNull { it.second }?.let { drawn.key to it.second }
        }.minByOrNull { it.second }
        if (edge != null) return Pick.OnEdge(edge.first)
        return aim.picking.faceAt(ray)?.takeIf(reach)?.let(Pick::OnFace)
    }
}

/**
 * Picks what [pick] is on, or with [adding] adds it to what is picked, faces, edges and vertices together, or takes it
 * out; while the document is looked at whole, the part it is on. Null picks nothing, or with [adding] leaves the
 * selection be.
 */
fun PartView.select(pick: Pick?, adding: Boolean = false) {
    val now = selection.picks
    when (pick) {
        null -> select(null as FaceKey?, adding)
        // A face as faces are picked, the whole part while the document is looked at whole.
        is Pick.OnFace -> select(pick.key, adding)
        is Pick.OnEdge -> select(
            whole(pick.key.body)
                ?: if (adding) picked(now.faces, now.edges.toggled(pick.key), now.vertices) else Selection.Edges(listOf(pick.key)),
        )
        is Pick.OnVertex -> select(
            whole(pick.key.body)
                ?: if (adding) picked(now.faces, now.edges, now.vertices.toggled(pick.key)) else Selection.Vertices(listOf(pick.key)),
        )
        // Construction geometry is picked as the feature it is.
        is Pick.OnDatum -> select(Selection.Feature(pick.feature))
    }
}

/** The part [body] is of, picked whole, while the document is looked at whole; null within a part. */
private fun PartView.whole(body: String): Selection? = if (inPart) null else Selection.Part(drawing.partOf(body))

/** [faces], [edges] and [vertices] picked: nothing where there are none, one kind alone where only it is, else mixed. */
fun picked(faces: List<FaceKey> = emptyList(), edges: List<EdgeKey> = emptyList(), vertices: List<VertexKey> = emptyList()): Selection =
    when {
        edges.isEmpty() && vertices.isEmpty() -> if (faces.isEmpty()) Selection.Empty else Selection.Faces(faces)
        faces.isEmpty() && vertices.isEmpty() -> Selection.Edges(edges)
        faces.isEmpty() && edges.isEmpty() -> Selection.Vertices(vertices)
        else -> Selection.Mixed(faces, edges, vertices)
    }

/** The faces, edges and vertices this selection picks; none of them where it picks nothing, a body, a feature or an element. */
val Selection.picks: Selection.Mixed get() = when (this) {
    is Selection.Faces -> Selection.Mixed(faces, emptyList(), emptyList())
    is Selection.Edges -> Selection.Mixed(emptyList(), edges, emptyList())
    is Selection.Vertices -> Selection.Mixed(emptyList(), emptyList(), vertices)
    is Selection.Mixed -> this
    else -> Selection.Mixed(emptyList(), emptyList(), emptyList())
}

/** Each pick, faces first, then edges, then vertices. */
fun Selection.Mixed.each(): List<Pick> = faces.map(Pick::OnFace) + edges.map(Pick::OnEdge) + vertices.map(Pick::OnVertex)

/** Picked [edges], or nothing where there are none. */
fun edgesOrEmpty(edges: List<EdgeKey>): Selection = picked(edges = edges)

/** Picked [vertices], or nothing where there are none. */
fun verticesOrEmpty(vertices: List<VertexKey>): Selection = picked(vertices = vertices)

/**
 * [picked] faces, edges and vertices found again in [scene], made anew by an edit: a face by its name, an edge or a
 * vertex among [now], the scene's pickables, as [again] finds it; those gone are let go. Any other selection is kept.
 */
internal fun foundAgain(picked: Selection, scene: Scene, renamed: (FaceName) -> FaceName? = { null }, now: () -> Pickables): Selection {
    val picks = picked.picks
    if (picks.faces.isEmpty() && picks.edges.isEmpty() && picks.vertices.isEmpty()) return picked
    val pickables by lazy(now)
    return picked(
        picks.faces.mapNotNull { faceAgain(it, scene, renamed) },
        picks.edges.mapNotNull { pickables.again(it) },
        picks.vertices.mapNotNull { pickables.again(it) },
    )
}

/**
 * [key] found again after an edit: the face of its name on its body, else of the name the edit gave it, as a pressed
 * or pulled face's end has; else of its name on the body another volume joined it into; else, where a cut split it, the
 * piece of what made it nearest where it was. Null where none of it is left.
 */
private fun faceAgain(key: FaceKey, scene: Scene, renamed: (FaceName) -> FaceName?): FaceKey? {
    val names = listOf(key.face.name) + listOfNotNull(renamed(key.face.name))
    val middle = key.face.bounds.center
    fun nearest(faces: List<FaceKey>) = faces.minByOrNull { it.face.bounds.center.distanceTo(middle) }
    return names.firstNotNullOfOrNull { name -> scene.faces.firstOrNull { it.body == key.body && it.face.name == name } }
        ?: names.firstNotNullOfOrNull { name -> nearest(scene.faces.filter { it.face.name == name }) }
        ?: nearest(scene.faces.filter { face -> names.any { baseOf(face.face.name) == baseOf(it) } })
}

/** This list with [item] taken out where it is in it, else added at its end. */
private fun <T> List<T>.toggled(item: T): List<T> = if (item in this) this - item else this + item

/**
 * [edge] found again after an edit made its body anew: the body's edge now that bounds faces of the same names, of
 * those the one whose middle is nearest the old one's; null where none is left.
 */
fun Pickables.again(edge: EdgeKey): EdgeKey? = edges.map { it.key }.filter { it.body == edge.body && it.faces == edge.faces }
    .minByOrNull { it.edge.midpoint.distanceTo(edge.edge.midpoint) }

/** [vertex] found again after an edit: where faces of the same names meet, the place nearest the old one; null where none is. */
fun Pickables.again(vertex: VertexKey): VertexKey? = vertices.keys.filter { it.body == vertex.body && it.faces == vertex.faces }
    .minByOrNull { it.vertex.position.distanceTo(vertex.vertex.position) }

/** The point of segment [a] to [b] nearest the line through [origin] along unit [direction]. */
internal fun closestToRay(a: Vec3, b: Vec3, origin: Vec3, direction: Vec3): Vec3? {
    val along = b - a
    val squared = along dot along
    if (squared == 0.0) return null
    val toOrigin = origin - a
    val dirAlong = direction dot along
    val dirTo = direction dot toOrigin
    val alongTo = along dot toOrigin
    val denominator = squared - dirAlong * dirAlong
    val t = if (denominator <= PARALLEL_SEGMENT * squared) 0.0 else ((alongTo - dirAlong * dirTo) / denominator).coerceIn(0.0, 1.0)
    return a + along * t
}

private const val PARALLEL_SEGMENT = 1e-12
