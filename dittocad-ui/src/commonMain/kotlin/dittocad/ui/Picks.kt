package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Vec3
import dittocad.model.document.FeatureId
import dittocad.model.evaluation.baseOf
import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey
import dittocad.viewport.Ray
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
import dittocad.viewport.VertexKey
import dittocad.viewport.Work
import kotlinx.coroutines.yield
import kotlin.math.tan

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
class Pickables(scene: Scene, previous: Pickables? = null) {
    /** An edge as it is drawn, through [points], and the [faces] it bounds. */
    class Drawn(val key: EdgeKey, val points: List<Vec3>, val faces: List<FaceKey>)

    /**
     * One body's edges and vertices, kept for the next scene while the body is drawn as it was: found by [find] when
     * first asked for, ahead of the pointer by [warm] off the window's thread, so a step of a drag that changes a body
     * finds none of them on it.
     */
    private class BodyPicks(val body: SceneBody, find: () -> Pair<List<Drawn>, Map<VertexKey, List<FaceKey>>>) {
        // All it finds hangs off this one lazy: each of a large file's bodies made eight of its own as each new result
        // was drawn, for bodies the pointer never came near (the RC buggy's, 2026-11-19).
        private val found by lazy { Found(find()) }
        val edges: List<Drawn> get() = found.edges
        val vertices: Map<VertexKey, List<FaceKey>> get() = found.vertices
        val byEdge: Map<EdgeKey, Drawn> get() = found.byEdge
        val corners: List<Map.Entry<VertexKey, List<FaceKey>>> get() = found.corners
        val cornerTree: SightTree get() = found.cornerTree
        val pieceTree: SightTree get() = found.pieceTree

        /**
         * A box holding its edges as drawn, and so its corners: lowest x, y, z, then highest; null without edges. The
         * mesh's own box where it has one, found once a mesh and moved with it, so the tree of bodies asks nothing of
         * a body's edges: a large file's first hover found every body's edges and corners on the window's thread to
         * bound them (the RC buggy's 70 MB, 2026-11-20).
         */
        val box: DoubleArray? by lazy {
            if (body.mesh.edges.none { it.points.isNotEmpty() }) {
                null
            } else {
                body.mesh.box?.let { doubleArrayOf(it.min.x, it.min.y, it.min.z, it.max.x, it.max.y, it.max.z) } ?: found.box
            }
        }

        /** The index in [edges] of the edge piece [piece] is of. */
        fun edgeOf(piece: Int): Int = found.pieceEdges[piece]

        /** The index in its edge's points of the point piece [piece] starts at. */
        fun startOf(piece: Int): Int = piece - found.firstPieces[edgeOf(piece)]

        private class Found(edgesAndVertices: Pair<List<Drawn>, Map<VertexKey, List<FaceKey>>>) {
            val edges = edgesAndVertices.first
            val vertices = edgesAndVertices.second
            val byEdge: Map<EdgeKey, Drawn> by lazy { edges.associateBy { it.key } }

            // Its corners and the pieces of its edges in trees that hold for every view, made when the pointer first asks.
            val corners: List<Map.Entry<VertexKey, List<FaceKey>>> by lazy { vertices.entries.toList() }
            val cornerTree by lazy { SightTree.ofPoints(corners.map { it.key.vertex.position }) }
            val pieceEdges by lazy { edges.flatMapIndexed { index, drawn -> List(drawn.points.size - 1) { index } }.toIntArray() }
            val pieceTree by lazy { SightTree.ofPieces(edges.flatMap { it.points.zipWithNext() }) }

            val firstPieces by lazy {
                val first = IntArray(edges.size)
                var at = 0
                edges.forEachIndexed { index, drawn ->
                    first[index] = at
                    at += maxOf(0, drawn.points.size - 1)
                }
                first
            }

            val box: DoubleArray? by lazy { boxOf(edges) }
        }
    }

    /** The edges, faces and vertices indexed, and the vertices, pieces of edges and candidates weighed for a pick. */
    val work = Work()

    // Each body's, taken from [previous] where the body is drawn there as here: a change to one body, as a move,
    // finds only that body's edges and vertices again, however many there are.
    private val byBody: List<BodyPicks> = scene.bodies.map { body ->
        previous?.kept?.get(body.id)?.takeIf { it.body.mesh === body.mesh && it.body.body === body.body } ?: picksOf(body)
    }
    private val kept: Map<String, BodyPicks> = byBody.associateBy { it.body.id }

    // The bodies with edges, in a tree of their boxes: a pick asks after the bodies near the pointer, not every one.
    private val drawn: IntArray by lazy { byBody.indices.filter { byBody[it].box != null }.toIntArray() }
    private val bodyTree by lazy {
        val lows = DoubleArray(drawn.size * AXES)
        val highs = DoubleArray(drawn.size * AXES)
        drawn.forEachIndexed { entry, at ->
            val box = checkNotNull(byBody[at].box)
            box.copyInto(lows, entry * AXES, 0, AXES)
            box.copyInto(highs, entry * AXES, AXES, 2 * AXES)
        }
        SightTree(lows, highs)
    }

    /** Hands [each] the bodies whose boxes [ray] passes within [within] of, in the scene's order. */
    private inline fun nearBodies(ray: Ray, within: SightTree.Reach, each: (BodyPicks) -> Unit) {
        val bodies = Gathered()
        work.add(bodyTree.near(ray, within, bodies, bodies.stackFor(bodyTree)))
        bodies.sortedEach { each(byBody[drawn[it]]) }
    }

    val edges: List<Drawn> by lazy { byBody.flatMap { it.edges } }

    /** Every vertex, with the faces that meet at it. */
    val vertices: Map<VertexKey, List<FaceKey>> by lazy {
        byBody.fold(LinkedHashMap()) { all, body -> all.apply { putAll(body.vertices) } }
    }

    private fun picksOf(body: SceneBody) = BodyPicks(body) { found(body) }

    private fun found(body: SceneBody): Pair<List<Drawn>, Map<VertexKey, List<FaceKey>>> {
        // Each edge's faces, found once a body: by each face's own edges, not by every face asked per edge.
        val facesOf = body.body.faces.flatMap { face -> face.edges.map { it to face } }.also { work.add(it.size) }
            .groupBy({ it.first }, { it.second })
        work.add(body.mesh.edges.size)
        val edges = body.mesh.edges.map { line ->
            val faces = facesOf[line.edge].orEmpty().map { FaceKey(body.id, it) }
            Drawn(EdgeKey(body.id, line.edge, faces.map { it.face.name }.toSet()), line.points, faces)
        }
        val vertices = edges.also { work.add(it.size) }.flatMap { drawn ->
            listOf(drawn.key.edge.startVertex, drawn.key.edge.endVertex).map { it to drawn.faces }
        }.groupBy({ it.first }, { it.second }).entries.associate { (at, faces) ->
            val all = faces.flatten().distinct()
            VertexKey(body.id, at, all.map { it.face.name }.toSet()) to all
        }
        return edges to vertices
    }

    // Edges and vertices by their body and the names of their faces: how an edit finds them again.
    internal val edgesByFaces by lazy { edges.also { work.add(it.size) }.map { it.key }.groupBy { it.body to it.faces } }
    internal val verticesByFaces by lazy { vertices.keys.also { work.add(it.size) }.groupBy { it.body to it.faces } }

    /** [key] as it is drawn, or null where it is not in the scene. */
    fun drawn(key: EdgeKey): Drawn? = kept[key.body]?.byEdge?.get(key)

    /**
     * Makes every body's corner and edge trees ahead of the pointer, a body at a time, letting other work run between:
     * the first hover after a change finds them made.
     */
    suspend fun warm() {
        byBody.forEach { body ->
            body.edges
            yield()
            body.cornerTree
            body.pieceTree
            yield()
        }
        bodyTree
    }

    /** The faces [edge] bounds. */
    fun facesOf(edge: EdgeKey): List<FaceKey> = drawn(edge)?.faces.orEmpty()

    /**
     * What is at [pixel] for [aim]: the vertex nearest it within [vertexReach] pixels, else the edge nearest it within
     * [edgeReach], else the face under it; only what is seen and on a face [reach] lets the pointer reach.
     */
    fun pickAt(pixel: Offset, aim: Aim, reach: (FaceKey) -> Boolean, vertexReach: Float, edgeReach: Float): Pick? =
        seenVertices(pixel, aim, reach, vertexReach).firstOrNull()?.let(Pick::OnVertex)
            ?: seenEdges(pixel, aim, reach, edgeReach).firstOrNull()?.let(Pick::OnEdge)
            ?: aim.picking.faceAt(aim.rayAt(pixel))?.takeIf(reach)?.let(Pick::OnFace)

    /**
     * The vertices seen within [vertexReach] pixels of [pixel], on a face [reach] lets the pointer reach, nearest first;
     * with [hidden], those behind the model too.
     */
    fun verticesNear(pixel: Offset, aim: Aim, reach: (FaceKey) -> Boolean, vertexReach: Float, hidden: Boolean = false): List<VertexKey> =
        seenVertices(pixel, aim, reach, vertexReach, hidden).toList()

    /**
     * [verticesNear] as they are asked for: whether each is hidden, a ray cast through the scene, is found only once
     * those nearer the pointer have been, so a pick of the nearest asks it of as few as can be.
     */
    private fun seenVertices(
        pixel: Offset,
        aim: Aim,
        reach: (FaceKey) -> Boolean,
        vertexReach: Float,
        hidden: Boolean = false,
    ): Sequence<VertexKey> {
        val ray = aim.rayAt(pixel)
        val within = aim.widthAt(vertexReach)
        val found = Gathered()
        val near = ArrayList<Map.Entry<VertexKey, List<FaceKey>>>()
        nearBodies(ray, within) { body ->
            found.clear()
            work.add(body.cornerTree.near(ray, within, found, found.stackFor(body.cornerTree)))
            found.sortedEach { near += body.corners[it] }
        }
        return near.also { work.add(it.size) }
            .filter { (_, faces) -> faces.any(reach) }
            .mapNotNull { (key, _) -> aim.pixelsFrom(key.vertex.position, pixel)?.takeIf { it <= vertexReach }?.let { key to it } }
            .sortedBy { it.second }
            .asSequence()
            .filter { hidden || aim.visible(it.first.vertex.position) }
            .map { it.first }
    }

    /**
     * The edges seen within [edgeReach] pixels of [pixel], bounding a face [reach] lets the pointer reach, nearest first;
     * with [hidden], those behind the model too.
     */
    fun edgesNear(pixel: Offset, aim: Aim, reach: (FaceKey) -> Boolean, edgeReach: Float, hidden: Boolean = false): List<EdgeKey> =
        seenEdges(pixel, aim, reach, edgeReach, hidden).toList()

    /**
     * [edgesNear] as they are asked for, each where its nearest seen point is: the points within reach in order of how
     * near they are drawn, each asked whether it is hidden only once every nearer one has been.
     */
    private fun seenEdges(
        pixel: Offset,
        aim: Aim,
        reach: (FaceKey) -> Boolean,
        edgeReach: Float,
        hidden: Boolean = false,
    ): Sequence<EdgeKey> {
        val ray = aim.rayAt(pixel)
        val within = aim.widthAt(edgeReach)
        val found = Gathered()
        val seen = ArrayList<Triple<EdgeKey, Vec3, Float>>()
        nearBodies(ray, within) { body ->
            found.clear()
            work.add(body.pieceTree.near(ray, within, found, found.stackFor(body.pieceTree)))
            // Only the pieces the tree finds near the ray are measured, an edge's pieces in a row: a curved edge is
            // drawn in many, and measuring each of them for every edge near the pointer made each pick slow.
            var edge = -1
            var reached = false
            found.sortedEach { piece ->
                val index = body.edgeOf(piece)
                val drawn = body.edges[index]
                if (index != edge) {
                    edge = index
                    reached = drawn.faces.any(reach)
                }
                if (reached) {
                    work.add(1)
                    val start = body.startOf(piece)
                    val point = closestToRay(drawn.points[start], drawn.points[start + 1], ray.origin, ray.direction)
                    val pixels = point?.let { aim.pixelsFrom(it, pixel) }
                    if (point != null && pixels != null && pixels <= edgeReach) seen += Triple(drawn.key, point, pixels)
                }
            }
        }
        return seen.sortedBy { it.third }
            .asSequence()
            .filter { hidden || aim.visible(it.second) }
            .map { it.first }
            .distinct()
    }
}

/**
 * How wide [pixels] are in the model at a distance along a ray from the eye: wider the further in a perspective view,
 * the same everywhere in a parallel one. Generous, as the distance along a ray is at least the depth.
 */
private fun Aim.widthAt(pixels: Float): SightTree.Reach {
    val perPixel = 2.0 * tan(camera.fieldOfView / 2) / size.second
    return if (camera.orthographic) {
        val width = pixels * perPixel * camera.distance
        SightTree.Reach { width }
    } else {
        SightTree.Reach { distance -> pixels * perPixel * distance }
    }
}

/** The ray from the eye through [pixel]. */
private fun Aim.rayAt(pixel: Offset) = camera.ray(pixel.x.toDouble(), pixel.y.toDouble(), size.first, size.second)

/** How many pixels [point] is drawn from [pixel], or null where it is not drawn. */
private fun Aim.pixelsFrom(point: Vec3, pixel: Offset): Float? =
    camera.project(point, size.first, size.second)?.pixel?.let { (Offset(it.x.toFloat(), it.y.toFloat()) - pixel).getDistance() }

/**
 * Picks what [pick] is on, or with [adding] adds it to what is picked, faces, edges and vertices together, or takes it
 * out; while the document is looked at whole, a face picks the part it is on, an edge or a vertex itself. Null picks
 * nothing, or with [adding] leaves the selection be.
 */
fun PartView.select(pick: Pick?, adding: Boolean = false) {
    // Beside a volume picked, what is clicked with Ctrl is kept with it: the edge or the line to repeat it along, say.
    // Beside a sketch or its regions picked, so too: a face to sweep with them, the edge to turn them about or run them
    // along (owner, 2026-11-20).
    if (adding && pick != null) (besideVolume(pick) ?: besideProfiles(pick))?.let { return select(it) }
    val now = selection.picks
    val datums = session.pickedDatums()
    when (pick) {
        null -> select(null as FaceKey?, adding)
        // A face as faces are picked, the whole part while the document is looked at whole; an edge or a vertex as itself
        // wherever it is, to measure or place by from outside its part (report 592).
        is Pick.OnFace -> select(pick.key, adding)
        is Pick.OnEdge -> {
            // With "Select tangent edges" on in a tool that picks edges, the edges it runs on into smoothly come with it.
            val run = session.edgesClicked(pick.key)
            val edges = when {
                !adding -> run
                pick.key in now.edges -> now.edges - run.toSet()
                else -> (now.edges + run).distinct()
            }
            select(
                pick.key.takeIf { adding }?.let(::besidePart)
                    ?: if (adding) picked(now.faces, edges, now.vertices, datums) else Selection.Edges(edges),
            )
        }
        is Pick.OnVertex -> select(
            if (adding) {
                picked(now.faces, now.edges, now.vertices.toggled(pick.key), datums)
            } else {
                Selection.Vertices(listOf(pick.key))
            },
        )
        // Construction geometry is picked as the feature it is, or added to faces, edges and vertices picked with it.
        is Pick.OnDatum -> select(
            if (adding &&
                inPart
            ) {
                picked(now.faces, now.edges, now.vertices, datums.toggled(pick.feature))
            } else {
                Selection.Feature(pick.feature)
            },
        )
    }
}

// What is picked with [pick], an edge, a vertex or construction geometry, clicked with Ctrl beside the volume picked:
// kept with it, or let go where it was there; null where no volume is picked within a part.
private fun PartView.besideVolume(pick: Pick): Selection? {
    if (pick is Pick.OnFace || !inPart || session.volumeHeld(selection) == null) return null
    return session.besideVolume(selection) { held ->
        when (pick) {
            is Pick.OnEdge -> picked(held.faces, held.edges.toggled(pick.key), held.vertices, held.datums)
            is Pick.OnVertex -> picked(held.faces, held.edges, held.vertices.toggled(pick.key), held.datums)
            is Pick.OnDatum -> picked(held.faces, held.edges, held.vertices, held.datums.toggled(pick.feature))
            is Pick.OnFace -> held
        }
    }
}

// What is picked with [pick] clicked with Ctrl beside the profiles picked, kept with them; null where none is picked.
private fun PartView.besideProfiles(pick: Pick): Selection? = if (!inPart) {
    null
} else {
    session.besideProfiles(selection) { held ->
        when (pick) {
            is Pick.OnFace -> picked(held.faces.toggled(pick.key), held.edges, held.vertices, held.datums)
            is Pick.OnEdge -> picked(held.faces, held.edges.toggled(pick.key), held.vertices, held.datums)
            is Pick.OnVertex -> picked(held.faces, held.edges, held.vertices.toggled(pick.key), held.datums)
            is Pick.OnDatum -> picked(held.faces, held.edges, held.vertices, held.datums.toggled(pick.feature))
        }
    }
}

/**
 * Edge [key] of another part clicked with Ctrl beside a part picked whole by its face, the document looked at whole: the
 * face and the edge, the part and the way to repeat it along; null anywhere else.
 */
private fun PartView.besidePart(key: EdgeKey): Selection? {
    val part = (selection as? Selection.Part)?.id
    val face = wholeFace?.takeIf { !inPart && part != null && drawing.partOf(it.body) == part && drawing.partOf(key.body) != part }
    return face?.let { picked(listOf(it), listOf(key)) }
}

/**
 * [faces], [edges], [vertices] and construction geometry, [datums], picked: nothing where there are none, one kind alone
 * where only it is, one construction alone as its feature, else mixed.
 */
fun picked(
    faces: List<FaceKey> = emptyList(),
    edges: List<EdgeKey> = emptyList(),
    vertices: List<VertexKey> = emptyList(),
    datums: List<FeatureId> = emptyList(),
): Selection = when {
    datums.isNotEmpty() -> {
        val alone = faces.isEmpty() && edges.isEmpty() && vertices.isEmpty()
        if (alone && datums.size == 1) Selection.Feature(datums.single()) else Selection.Mixed(faces, edges, vertices, datums)
    }
    else -> when {
        edges.isEmpty() && vertices.isEmpty() -> if (faces.isEmpty()) Selection.Empty else Selection.Faces(faces)
        faces.isEmpty() && vertices.isEmpty() -> Selection.Edges(edges)
        faces.isEmpty() && edges.isEmpty() -> Selection.Vertices(vertices)
        else -> Selection.Mixed(faces, edges, vertices)
    }
}

/**
 * The construction geometry picked now, by the features that make it: one picked alone, or those picked with faces,
 * edges and vertices.
 */
fun Session.pickedDatums(): List<FeatureId> = when (val picked = view.selection) {
    is Selection.Feature -> listOfNotNull(picked.id.takeIf { it in evaluation.datums })
    is Selection.Mixed -> picked.datums
    else -> emptyList()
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
internal fun foundAgain(picked: Selection, scene: Scene, now: () -> Pickables): Selection {
    val picks = picked.picks
    if (picks.faces.isEmpty() && picks.edges.isEmpty() && picks.vertices.isEmpty()) {
        return if (picked is Selection.Mixed) picked(datums = picks.datums) else picked
    }
    val pickables by lazy(now)
    val named = FacesByName(scene)
    return picked(
        picks.faces.mapNotNull { named.again(it) },
        picks.edges.mapNotNull { pickables.again(it) },
        picks.vertices.mapNotNull { pickables.again(it) },
        picks.datums,
    )
}

/** [scene]'s faces by their names and by the names they were made from, each grouped once however many are found. */
private class FacesByName(private val scene: Scene) {
    private val work = scene.work
    private val byName by lazy { scene.faces.also { work.add(it.size) }.groupBy { it.face.name } }
    private val byBase by lazy { scene.faces.also { work.add(it.size) }.groupBy { baseOf(it.face.name) } }

    /**
     * [key] found again after an edit: the face of its name on its body; else of its name on the body another volume
     * joined it into; else, where a cut split it, the piece of what made it nearest where it was. Null where none of
     * it is left.
     */
    fun again(key: FaceKey): FaceKey? {
        val middle = key.face.bounds.center
        fun nearest(faces: List<FaceKey>?) = faces?.also { work.add(it.size) }?.minByOrNull { it.face.bounds.center.distanceTo(middle) }
        // On its own body first, looked up there alone: an edit of one of thousands of bodies groups no other's faces.
        scene.body(key.body)?.mesh?.faces?.also { work.add(it.size) }?.firstOrNull { it.face.name == key.face.name }
            ?.let { return FaceKey(key.body, it.face) }
        val same = byName[key.face.name]?.also { work.add(it.size) }
        return nearest(same) ?: nearest(byBase[baseOf(key.face.name)])
    }
}

/** This list with [item] taken out where it is in it, else added at its end. */
private fun <T> List<T>.toggled(item: T): List<T> = if (item in this) this - item else this + item

/**
 * [edge] found again after an edit made its body anew: the body's edge now that bounds faces of the same names, of
 * those the one whose middle is nearest the old one's; null where none is left.
 */
fun Pickables.again(edge: EdgeKey): EdgeKey? = edgesByFaces[edge.body to edge.faces].orEmpty().also { work.add(it.size) }
    .minByOrNull { it.edge.midpoint.distanceTo(edge.edge.midpoint) }

/** [vertex] found again after an edit: where faces of the same names meet, the place nearest the old one; null where none is. */
fun Pickables.again(vertex: VertexKey): VertexKey? = verticesByFaces[vertex.body to vertex.faces].orEmpty().also { work.add(it.size) }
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

/**
 * The items a tree search finds, gathered in a growing array of plain numbers: a list of them boxed each, and one was
 * made for each body the pointer's ray was asked of, found anything or not, every frame it moved.
 */
private class Gathered : SightTree.Found {
    private var items = IntArray(INITIAL)
    private var size = 0
    private var stack = IntArray(INITIAL)

    /** A stack for searching [tree], kept from one search to the next. */
    fun stackFor(tree: SightTree): IntArray {
        if (stack.size < tree.stackDepth) stack = IntArray(tree.stackDepth)
        return stack
    }

    override fun item(index: Int) {
        if (size == items.size) items = items.copyOf(size * 2)
        items[size++] = index
    }

    fun clear() {
        size = 0
    }

    /** Each item made the edge [edgeOf] says it is a piece of, each edge kept once. */
    fun edgesOf(edgeOf: (Int) -> Int) {
        for (at in 0 until size) items[at] = edgeOf(items[at])
        items.sort(0, size)
        var kept = 0
        for (at in 0 until size) if (kept == 0 || items[kept - 1] != items[at]) items[kept++] = items[at]
        size = kept
    }

    /** Hands [each] the items in order. */
    inline fun sortedEach(each: (Int) -> Unit) {
        items.sort(0, size)
        for (at in 0 until size) each(items[at])
    }

    private companion object {
        const val INITIAL = 16
    }
}

/** Axes of space. */
private const val AXES = 3

/** The box about [edges] as drawn: lowest x, y, z, then highest; null where they have no points. */
private fun boxOf(edges: List<Pickables.Drawn>): DoubleArray? {
    if (edges.none { it.points.isNotEmpty() }) return null
    val box = DoubleArray(2 * AXES) { if (it < AXES) Double.POSITIVE_INFINITY else Double.NEGATIVE_INFINITY }
    for (drawn in edges) {
        for (point in drawn.points) {
            box[0] = minOf(box[0], point.x)
            box[1] = minOf(box[1], point.y)
            box[2] = minOf(box[2], point.z)
            box[AXES] = maxOf(box[AXES], point.x)
            box[AXES + 1] = maxOf(box[AXES + 1], point.y)
            box[AXES + 2] = maxOf(box[AXES + 2], point.z)
        }
    }
    return box
}
