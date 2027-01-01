// It finds keys again on solids where they stand ([InPart]).
// It finds keys on the meshes drawn, where they are drawn from where they stand.
@file:OptIn(MeshPlacing::class, InPart::class, ExperimentalAtomicApi::class)

package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import dittocad.model.document.FeatureId
import dittocad.model.evaluation.baseOf
import dittocad.viewport.Apart
import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey
import dittocad.viewport.FaceNames
import dittocad.viewport.InPart
import dittocad.viewport.MeshPlacing
import dittocad.viewport.Places
import dittocad.viewport.Projector
import dittocad.viewport.Scene
import dittocad.viewport.SceneBodies
import dittocad.viewport.SceneBody
import dittocad.viewport.VertexKey
import dittocad.viewport.Work
import dittocad.viewport.current
import dittocad.viewport.inPlaceOrder
import dittocad.viewport.keyOf
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.yield
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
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
     * What is found of a body: its [edges] and [vertices], and where it is found again from those of the body drawn
     * before in its place, what [changed] and that body's trees, [pieces] and [corners], where they were made.
     */
    private class Finding(
        val edges: List<Drawn>,
        val vertices: Map<VertexKey, List<FaceKey>>,
        val changed: Changed? = null,
        val pieces: EdgePieces? = null,
        val corners: CornerPoints? = null,
    )

    /** How a [Solid] reports work done and records itself when loaded in its owning [Run]. */
    private class Track(val work: Work, val onLoad: (Solid) -> Unit, val onCarry: (Solid) -> Unit)

    /** Lock-free node for tracking only the solids currently holding an expanded [Solid.Found]. */
    private class LoadedNode(val solid: Solid, var next: LoadedNode?)

    /**
     * A solid's edges and vertices as one mesh draws them, shared by every body drawn of that solid and mesh wherever it
     * is placed: found when first asked for, ahead of the pointer by [warm] or on demand off the window's thread, and
     * unloadable at rest ([unload]) to re-expand cleanly on demand with identical results. Its keys are those of body
     * [id], the first drawn of it; each other body's are its own ([BodyPicks]). The RC buggy's 644 placed parts drew
     * 198 solids, and each part found its own edges, vertices and trees (2026-12-02).
     */
    private class Solid(val id: String, val of: Body, val mesh: BodyMesh, first: (() -> Finding)?, track: Track) {
        // Pending incremental finder (if built from a previous edit step), cleared once run or unloaded so earlier
        // findings are never pinned in memory.
        private val pending = AtomicReference(first)

        // All derived edges, vertices, lookup maps and trees hang off this one clearable holder.
        private val foundRef = AtomicReference<Found?>(null)
        private val listed = AtomicBoolean(false)
        private val queued = AtomicBoolean(false)
        private val tracker = AtomicReference(track)

        private fun recordIn(track: Track) {
            if (listed.compareAndSet(false, true)) track.onLoad(this)
        }

        fun trackIn(next: Track) {
            tracker.store(next)
            if (foundRef.load() != null) next.onCarry(this)
        }

        private fun found(): Found {
            foundRef.load()?.let { return it }
            val current = tracker.load()
            val find = pending.exchange(null)
            val made = Found(find?.invoke() ?: findSolid(of, mesh, id, current.work))
            return if (foundRef.compareAndSet(null, made)) {
                recordIn(current)
                made
            } else {
                foundRef.load() ?: made
            }
        }

        /** Drops cached edges, vertices, lookup maps and pick trees; returns whether anything was held. */
        fun unload(): Boolean {
            pending.store(null)
            queued.store(false)
            val had = foundRef.exchange(null) != null
            listed.store(false)
            return had
        }

        /** Claims a spot in the on-demand warm queue if not already built or queued. */
        fun tryQueue(): Boolean = !built && queued.compareAndSet(false, true)

        /** Expands edges, vertices and both trees off-window unless an unload ran since [expected] generation. */
        fun warmNow(expected: Int, current: AtomicInt) {
            queued.store(false)
            val made = loadIfCurrent(expected, current) ?: return
            if (current.load() == expected) made.corners
            if (current.load() == expected) made.pieces
        }

        private fun loadIfCurrent(expected: Int, current: AtomicInt): Found? {
            if (current.load() != expected) return null
            foundRef.load()?.let { return it }
            val track = tracker.load()
            val find = pending.exchange(null)
            val fresh = Found(find?.invoke() ?: findSolid(of, mesh, id, track.work))
            if (current.load() != expected) return null
            return if (foundRef.compareAndSet(null, fresh)) {
                recordIn(track)
                fresh
            } else {
                foundRef.load()
            }
        }

        /**
         * What has been found of it so far, for the body drawn after it in its place to start from: its edges and
         * vertices and the trees made of them; null where none has been asked for or it was unloaded.
         */
        fun foundSoFar(): Finding? = foundRef.load()?.soFar()

        /** Whether its [Found] is currently loaded in memory. */
        val loaded: Boolean get() = foundRef.load() != null

        /** Whether its edges, vertices and both their trees are made: what the pointer may ask of without making any. */
        val built: Boolean get() = foundRef.load()?.treesMade == true
        val edges: List<Drawn> get() = found().edges
        val vertices: Map<VertexKey, List<FaceKey>> get() = found().vertices
        val byEdge: Map<EdgeKey, Drawn> get() = found().byEdge
        val pieces: EdgePieces get() = found().pieces
        val corners: CornerPoints get() = found().corners
        val edgesByFaces: Map<Set<FaceName>, List<EdgeKey>> get() = found().edgesByFaces
        val verticesByFaces: Map<Set<FaceName>, List<VertexKey>> get() = found().verticesByFaces

        /** A box holding its edges where the solid stands: lowest x, y, z, then highest; null without edges. */
        val box: DoubleArray? get() = found().box

        private class Found(finding: Finding) {
            val edges = finding.edges
            val vertices = finding.vertices
            val byEdge: Map<EdgeKey, Drawn> by lazy { edges.associateBy { it.key } }
            val edgesByFaces by lazy { edges.map { it.key }.groupBy { it.faces } }
            val verticesByFaces by lazy { vertices.keys.groupBy { it.faces } }

            // The body's before, let go once both trees are made from them.
            private var before: Finding? = finding.takeIf { it.changed != null }

            // Its corners and the pieces of its edges in trees that hold for every view, made when the pointer first
            // asks: from the body's before where they were made, only what changed bounded anew.
            private val piecesMade: Lazy<EdgePieces> = lazy {
                val was = before
                (was?.pieces?.next(edges, checkNotNull(was.changed)) ?: EdgePieces.whole(edges)).also {
                    if (cornersMade.isInitialized()) before = null
                }
            }
            private val cornersMade: Lazy<CornerPoints> = lazy {
                val was = before
                (was?.corners?.next(vertices, checkNotNull(was.changed)) ?: CornerPoints.whole(vertices)).also {
                    if (piecesMade.isInitialized()) before = null
                }
            }
            val pieces by piecesMade
            val corners by cornersMade
            val treesMade: Boolean get() = piecesMade.isInitialized() && cornersMade.isInitialized()

            fun soFar() = Finding(
                edges,
                vertices,
                pieces = if (piecesMade.isInitialized()) pieces else null,
                corners = if (cornersMade.isInitialized()) corners else null,
            )

            val box: DoubleArray? by lazy { boxOf(edges) }
        }
    }

    /**
     * One body's edges and vertices, kept for the next scene while the body is drawn as it was: its [solid]'s, named as
     * this body's own. A key of the solid's is made this body's only as it is handed out, so a body placed again holds
     * nothing of its own but its box.
     */
    private class BodyPicks(val body: SceneBody, val solid: Solid) {
        // Whether the solid's keys are this body's already.
        private val own = solid.id == body.id

        val built: Boolean get() = solid.built
        val pieces: EdgePieces get() = solid.pieces
        val corners: CornerPoints get() = solid.corners

        /** The solid's [key] as this body's. */
        fun here(key: EdgeKey): EdgeKey = if (own) key else EdgeKey(body.id, key.edge, key.faces)

        fun here(key: VertexKey): VertexKey = if (own) key else VertexKey(body.id, key.vertex, key.faces)

        fun here(faces: List<FaceKey>): List<FaceKey> = if (own) faces else faces.map { faceKeys.getValue(it.face) }

        // The key of each of its faces as this body's, made once the first is asked for: every edge and vertex on a face
        // shares its one key, as the solid's own do.
        private val faceKeys: Map<Face, FaceKey> by lazy {
            HashMap<Face, FaceKey>().apply {
                solid.edges.forEach { drawn -> drawn.faces.forEach { getOrPut(it.face) { FaceKey(body.id, it.face) } } }
                solid.vertices.values.forEach { faces -> faces.forEach { getOrPut(it.face) { FaceKey(body.id, it.face) } } }
            }
        }

        fun here(drawn: Drawn): Drawn = if (own) drawn else Drawn(here(drawn.key), drawn.points, here(drawn.faces))

        /** Its edges as drawn, each named as this body's as it is read. */
        val edges: List<Drawn> get() = if (own) solid.edges else ReadAs(solid.edges, ::here)

        /** Its vertices with the faces that meet at each. */
        val vertices: Map<VertexKey, List<FaceKey>> get() =
            if (own) solid.vertices else solid.vertices.entries.associate { (key, faces) -> here(key) to here(faces) }

        /** [key], one of this body's, as drawn; null where it is not. */
        fun drawn(key: EdgeKey): Drawn? = solid.byEdge[if (own) key else EdgeKey(solid.id, key.edge, key.faces)]?.let(::here)

        fun edgesBounding(faces: Set<FaceName>): List<EdgeKey> = solid.edgesByFaces[faces].orEmpty().map(::here)

        fun verticesAmong(faces: Set<FaceName>): List<VertexKey> = solid.verticesByFaces[faces].orEmpty().map(::here)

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
                body.box?.let { doubleArrayOf(it.minX, it.minY, it.minZ, it.maxX, it.maxY, it.maxZ) }
                    ?: solid.box?.let { standing -> body.placement?.let { placedBox(standing, body) } ?: standing }
            }
        }
    }

    /** The edges, faces and vertices indexed, and the vertices, pieces of edges and candidates weighed for a pick. */
    val work = Work()

    /** How many solids' edges and vertices this has set out to find: one for each solid drawn anew, however often placed. */
    internal var solidsFound = 0
        private set

    /** How many loaded solid entries [unloadIdle] has inspected: counted, never timed. */
    internal var unloadVisited = 0L
        private set

    // Solids hovered while unloaded, warmed one at a time off the window's thread.
    private val needed = Channel<Solid>(Channel.UNLIMITED)
    private val generation = AtomicInt(0)

    /**
     * A run of the scene's bodies' edges and vertices, each body's taken from [previous] where the body is drawn there as
     * here, and the bodies with edges in a tree of their boxes: a pick asks after the bodies near the pointer, not every
     * one. The bodies found once for many scenes are [from] those, kept whole by the next scene that draws them; each is
     * at its own place among them, or where [places] says.
     */
    private inner class Run(
        bodies: List<SceneBody>,
        val from: SceneBodies?,
        private val places: Places?,
        previous: Pickables?,
        beside: List<Run>,
    ) {
        // Each solid drawn in it by the mesh drawn of it, found once however many bodies place it.
        val solids = HashMap<BodyMesh, Solid>()

        // Only the solids currently holding an expanded [Solid.Found], so unloading never walks unloaded parts.
        private val loadedHead = AtomicReference<LoadedNode?>(null)
        private val loadedSolids = AtomicInt(0)
        val track = Track(work, ::recordLoaded, ::recordCarried)

        // Those taken over already loaded from the scene before, in one list: a node each cost every edit and every
        // rest 24 bytes for each volume it left as it was.
        private var carried: ArrayList<Solid>? = null
        private val bodiesDrawn = bodies.size

        private fun pushLoaded(node: LoadedNode) {
            while (true) {
                val was = loadedHead.load()
                node.next = was
                if (loadedHead.compareAndSet(was, node)) return
            }
        }

        private fun recordLoaded(solid: Solid) {
            pushLoaded(LoadedNode(solid, null))
            loadedSolids.fetchAndAdd(1)
        }

        private fun recordCarried(solid: Solid) {
            (carried ?: ArrayList<Solid>(bodiesDrawn).also { carried = it }).add(solid)
            loadedSolids.fetchAndAdd(1)
        }

        val loadedCount: Int get() = loadedSolids.load()

        /** Unloads loaded solids not matched by [keep], returning `(visited, dropped)`. */
        fun unload(keep: (BodyMesh) -> Boolean): Pair<Int, Int> {
            var at: LoadedNode? = loadedHead.exchange(null)
            val taken = carried
            if (at == null && taken == null) return 0 to 0
            var visited = 0
            var dropped = 0
            var kept = 0

            // Whether [solid] stays loaded, unloading it where it is not kept.
            fun stays(solid: Solid): Boolean {
                visited++
                if (!solid.loaded) return false
                if (keep(solid.mesh)) {
                    kept++
                    return true
                }
                if (solid.unload()) dropped++
                return false
            }
            while (at != null) {
                // Read before the node is listed again, which links it anew.
                val next = at.next
                if (stays(at.solid)) pushLoaded(at)
                at = next
            }
            taken?.let { keepCarried(it, ::stays) }
            val removed = visited - kept
            if (removed > 0) loadedSolids.fetchAndAdd(-removed)
            if (dropped > 0) {
                warmed = false
                edgesCache = null
                edgesBeforeCache = null
            }
            return visited to dropped
        }

        /** Keeps of [taken], in place, those that [stays]. */
        private fun keepCarried(taken: ArrayList<Solid>, stays: (Solid) -> Boolean) {
            var held = 0
            for (index in taken.indices) {
                val solid = taken[index]
                if (stays(solid)) taken[held++] = solid
            }
            while (taken.size > held) taken.removeAt(taken.lastIndex)
            if (held == 0) carried = null
        }

        /** Where the body at [at] is among those the run's are of. */
        fun placeOf(at: Int): Int = places?.get(at) ?: at

        val byBody: List<BodyPicks> = bodies.map { body ->
            previous?.keptFor(body)?.also { kept ->
                if (body.mesh !in solids) {
                    solids[body.mesh] = kept.solid
                    if (beside.none { body.mesh in it.solids }) kept.solid.trackIn(track)
                }
            } ?: picksOf(body, this, beside, previous)
        }
        val kept: Map<String, BodyPicks> = byBody.associateBy { it.body.id }
        val drawn: IntArray by lazy { byBody.indices.filter { byBody[it].box != null }.toIntArray() }
        val tree by lazy {
            val lows = DoubleArray(drawn.size * AXES)
            val highs = DoubleArray(drawn.size * AXES)
            drawn.forEachIndexed { entry, at ->
                val box = checkNotNull(byBody[at].box)
                box.copyInto(lows, entry * AXES, 0, AXES)
                box.copyInto(highs, entry * AXES, AXES, 2 * AXES)
            }
            SightTree(lows, highs)
        }

        @Volatile
        private var edgesCache: List<Drawn>? = null

        @Volatile
        private var edgesBeforeCache: IntArray? = null

        val edges: List<Drawn> get() = edgesCache ?: byBody.flatMap { it.edges }.also { edgesCache = it }

        // Where each body's edges start among [edges], and past the last.
        val edgesBefore: IntArray
            get() = edgesBeforeCache ?: byBody.runningFold(0) { at, body -> at + body.edges.size }.toIntArray().also {
                edgesBeforeCache = it
            }

        // Whether every body's edges and trees have been found ahead of the pointer.
        @Volatile
        var warmed = false
    }

    // The scene's own bodies as they are found ([SceneLayers]): [base], found before an edit and kept at every step of it,
    // and [come], the few the step drew in place of some of those, at the places [gone], or after them; then those the
    // scene draws after its own. A step finds the edges and vertices of the bodies it drew anew again and asks nothing of
    // the others', of its part or of any other (558 parts, every body's looked up and put in a map at each result,
    // 2026-11-24).
    private val tail: Run? = scene.after.takeIf { it.bodies.isNotEmpty() }?.let { after ->
        previous?.tail?.takeIf { it.from === after } ?: Run(after.bodies, after, null, previous, emptyList())
    }
    private val layers = scene.found.layers
    private val base: Run =
        previous?.base?.takeIf { it.from === layers.base } ?: Run(layers.base.bodies, layers.base, null, previous, listOfNotNull(tail))
    private val come: Run? = layers.come.takeIf {
        it.isNotEmpty()
    }?.let { Run(it, null, layers.comeAt, previous, listOfNotNull(tail, base)) }
    private val gone: Places = layers.gone
    private val runs: List<Run> = listOfNotNull(base, come, tail)

    /** How many bodies this has looked up the edges and vertices of: an edit step's are those it drew anew. */
    internal val bodiesAsked: Int = runs.filter { it !== previous?.base && it !== previous?.tail }.sumOf { it.byBody.size }

    // The places in [tail] of the bodies the scene does not draw ([Scene.aside]): kept with the rest, passed by.
    private val aside: IntRange = if (tail == null) IntRange.EMPTY else scene.aside

    // Whether the body at [at] of [run] is drawn.
    private fun shown(run: Run, at: Int): Boolean = when {
        run === tail -> at !in aside
        run === base -> at !in gone
        else -> true
    }

    // The items of [tail], one a body or the run of each body's, but those of the bodies [aside].
    private fun <T> tailDrawn(items: List<T>, before: (Int) -> Int): List<T> = if (aside.isEmpty()) {
        items
    } else {
        before(aside.first).let { first -> Apart(items, first, before(aside.last + 1) - first) }
    }

    // The scene's own bodies' in the scene's order.
    private val ownByBody: List<BodyPicks> by lazy {
        val new = come ?: return@lazy base.byBody
        val all = ArrayList(base.byBody)
        new.byBody.forEachIndexed { at, body -> new.placeOf(at).let { if (it < all.size) all[it] = body else all += body } }
        all
    }

    // How the bodies after the scene's own are carried from where they stand to where its own are drawn
    // ([Scene.afterSeen]): their edges and corners are found where they stand, kept however the view's frame moves.
    private val afterSeen: Transform? = scene.afterSeen

    // [point], of [body] of [run], where it is drawn: through its placement ([SceneBody.placement]).
    private fun drawnAt(run: Run, body: BodyPicks, point: Vec3): Vec3 =
        body.body.placed(point).let { if (run === tail) afterSeen?.point(it) ?: it else it }

    // How [aim] puts on its image the bodies of [run] where they stand.
    private fun screenOf(run: Run, aim: Aim): Projector = if (run === tail) aim.afterScreen else aim.screen

    // How [aim] puts on its image [body] of [run]'s own edges and corners, which stand where its volume does: [screen],
    // [run]'s, carried back through the body's placement, no point of it moved.
    private fun screenOf(body: BodyPicks, screen: Projector): Projector = body.body.placement?.let(screen::movedBy) ?: screen

    // Each body's by its id, the last drawn of an id.
    private fun keptOf(id: String): BodyPicks? = tail?.kept?.get(id) ?: come?.kept?.get(id) ?: base.kept[id]

    // [body]'s as found here, where it is drawn here as there.
    private fun keptFor(body: SceneBody): BodyPicks? = keptOf(body.id)?.takeIf {
        it.body.mesh === body.mesh && it.body.body === body.body && it.body.placement == body.placement
    }

    // Every body's, the scene's own then the rest's, read through, never copied into one list.
    private val byBody: List<BodyPicks> by lazy { tail?.let { Joined(ownByBody, tailDrawn(it.byBody) { at -> at }) } ?: ownByBody }

    /**
     * Hands [each] the bodies whose boxes [aim] draws within [within] pixels of [pixel], in the scene's order; with [builtOnly], only
     * those whose edges and trees are made already, so the pointer makes none of them on the window's thread.
     */
    private inline fun nearBodies(aim: Aim, pixel: Offset, within: Float, builtOnly: Boolean, each: (Run, BodyPicks) -> Unit) {
        val corner = FloatArray(2)
        val near = { run: Run ->
            val bodies = Gathered()
            work.add(run.tree.near(screenOf(run, aim), pixel, within, bodies, bodies.stackFor(run.tree)))
            bodies.sorted()
        }
        val ask = { run: Run, at: Int ->
            val screen = screenOf(run, aim)
            run.byBody[at].takeIf { body ->
                shown(run, at) && body.box?.let { bodyNearPixel(screen, pixel, within, it, corner) } == true
            }?.let { body ->
                if (!builtOnly || body.built) {
                    body
                } else {
                    requestWarm(body.solid)
                    null
                }
            }
        }
        val new = come
        inPlaceOrder(near(base), {
            base.drawn[it]
        }, new?.let(near) ?: NOTHING, { checkNotNull(new).run { placeOf(drawn[it]) } }) { ofBase, at ->
            val run = if (ofBase) base else checkNotNull(new)
            ask(run, run.drawn[at])?.let { each(run, it) }
        }
        tail?.let { run -> for (at in near(run)) ask(run, run.drawn[at])?.let { each(run, it) } }
    }

    /** The edges drawn of the body [body], in the order drawn: looked up, never found among every body's. */
    fun edgesOf(body: String): List<Drawn> = keptOf(body)?.edges.orEmpty()

    @Volatile
    private var edgesCache: List<Drawn>? = null

    @Volatile
    private var verticesCache: Map<VertexKey, List<FaceKey>>? = null

    /** Every edge as drawn, the scene's own bodies' then the rest's, read through, never copied into one list. */
    val edges: List<Drawn>
        get() = edgesCache ?: run {
            val own = if (come == null) base.edges else ownByBody.flatMap { it.edges }
            tail?.let { Joined(own, tailDrawn(it.edges) { at -> it.edgesBefore[at] }) } ?: own
        }.also { edgesCache = it }

    /** Every vertex, with the faces that meet at it. */
    val vertices: Map<VertexKey, List<FaceKey>>
        get() = verticesCache ?: byBody.fold(LinkedHashMap<VertexKey, List<FaceKey>>()) { all, body ->
            all.apply { putAll(body.vertices) }
        }.also { verticesCache = it }

    // A body drawn anew where one of its id was drawn before starts from what was found of that one: an edit changes
    // a few of a body's faces, and the rest's edges and vertices are named as they were (a chamfer on a plate of 247
    // faces named every edge and vertex of it again at each step, 2026-11-24).
    // A body placing a solid drawn already, here or in the scene before, shares what is found of it: only a solid drawn
    // anew is found.
    private fun picksOf(body: SceneBody, own: Run, beside: List<Run>, previous: Pickables?): BodyPicks {
        val here = solidOf(body, listOf(own) + beside)?.also { own.solids[body.mesh] = it }
        val solid = here ?: previous?.let { solidOf(body, it.runs) }?.also { reused ->
            own.solids[body.mesh] = reused
            reused.trackIn(own.track)
        } ?: newSolid(body, previous?.keptOf(body.id), own.track).also { own.solids[body.mesh] = it }
        return BodyPicks(body, solid)
    }

    // The solid [body] draws, found already in [runs].
    private fun solidOf(body: SceneBody, runs: List<Run>): Solid? =
        runs.firstNotNullOfOrNull { run -> run.solids[body.mesh]?.takeIf { it.of === body.body } }

    private fun newSolid(body: SceneBody, before: BodyPicks?, track: Track): Solid {
        val earlier = before?.solid?.let { solid -> solid.foundSoFar()?.let { solid to it } }
        val id = earlier?.first?.id ?: body.id
        solidsFound++
        val first = earlier?.let { (was, found) -> { foundAgain(body, was, found, id) } }
        return Solid(id, body.body, body.mesh, first, track)
    }

    private fun foundAgain(body: SceneBody, was: Solid, found: Finding, id: String): Finding {
        val faces = body.body.faces
        val now = HashSet(faces)
        val before = HashSet(was.of.faces)
        val facesGone = was.of.faces.filterNotTo(HashSet()) { it in now }
        val come = facesOfEdges(faces.filterNot { it in before }, work)
        val earlier = found.edges.associateByTo(HashMap()) { it.key.edge }
        // The keys of the faces kept, shared by the edges named anew as by those kept.
        val faceKeys = found.edges.flatMap { it.faces }.filterNot { it.face in facesGone }.associateByTo(HashMap()) { it.face }
        val gone = ArrayList<Drawn>()
        val drawnAnew = ArrayList<Drawn>()
        // The vertices at an edge named anew or no longer drawn, whose faces are found again.
        val anew = HashMap<Vertex, LinkedHashSet<FaceKey>>()
        work.add(body.mesh.edges.size)
        val edges = body.mesh.edges.map { line ->
            val drawn = earlier.remove(line.edge)
            // Bounding the same faces as it did, an edge keeps its name; drawn through the same points, it is as it was.
            val same = drawn?.takeIf { line.edge !in come && it.faces.none { face -> face.face in facesGone } }
            if (same != null && same.points === line.points) {
                same
            } else {
                drawn?.let(gone::add)
                val made = same?.let { Drawn(it.key, line.points, it.faces) } ?: run {
                    val kept = drawn?.faces.orEmpty().map { it.face }.filterNot { it in facesGone }
                    anew.getOrPut(line.edge.startVertex) { LinkedHashSet() }
                    anew.getOrPut(line.edge.endVertex) { LinkedHashSet() }
                    drawnOf(id, line.edge, line.points, (kept + come[line.edge].orEmpty()).sortedBy { faces.indexOf(it) }, faceKeys)
                }
                made.also(drawnAnew::add)
            }
        }
        gone += earlier.values
        earlier.values.forEach { drawn ->
            anew.getOrPut(drawn.key.edge.startVertex) { LinkedHashSet() }
            anew.getOrPut(drawn.key.edge.endVertex) { LinkedHashSet() }
        }
        val named = found.vertices.entries.associateByTo(HashMap()) { it.key.vertex }
        work.add(edges.size)
        for (drawn in edges) {
            gather(anew, named, drawn.key.edge.startVertex, drawn.faces)
            gather(anew, named, drawn.key.edge.endVertex, drawn.faces)
        }
        val keys = anew.mapValues { (at, faces) ->
            VertexKey(id, at, FaceNames.held(faces.mapTo(HashSet()) { it.name })) to faces.toList()
        }
        val vertices = LinkedHashMap<VertexKey, List<FaceKey>>()
        for (drawn in edges) {
            name(vertices, keys, named, drawn.key.edge.startVertex)
            name(vertices, keys, named, drawn.key.edge.endVertex)
        }
        return Finding(edges, vertices, Changed(gone, drawnAnew, keys.values.map { it.first }), found.pieces, found.corners)
    }

    // The faces [faces] adds at [at], where [at] is named anew or was not named before.
    private fun gather(
        anew: HashMap<Vertex, LinkedHashSet<FaceKey>>,
        named: Map<Vertex, Map.Entry<VertexKey, List<FaceKey>>>,
        at: Vertex,
        faces: List<FaceKey>,
    ) {
        (anew[at] ?: if (at !in named) LinkedHashSet<FaceKey>().also { anew[at] = it } else null)?.addAll(faces)
    }

    // [at] named as it is anew, else as it was.
    private fun name(
        vertices: LinkedHashMap<VertexKey, List<FaceKey>>,
        keys: Map<Vertex, Pair<VertexKey, List<FaceKey>>>,
        named: Map<Vertex, Map.Entry<VertexKey, List<FaceKey>>>,
        at: Vertex,
    ) {
        val anew = keys[at]
        if (anew != null) vertices[anew.first] = anew.second else checkNotNull(named[at]).let { vertices[it.key] = it.value }
    }

    // Edges and vertices of a body by the names of their faces, as an edit finds them again.
    internal fun edgesOf(body: String, faces: Set<FaceName>): List<EdgeKey> = keptOf(body)?.edgesBounding(faces).orEmpty()
    internal fun verticesOf(body: String, faces: Set<FaceName>): List<VertexKey> = keptOf(body)?.verticesAmong(faces).orEmpty()

    /** [key] as it is drawn, or null where it is not in the scene. */
    fun drawn(key: EdgeKey): Drawn? = keptOf(key.body)?.drawn(key)

    /** How many solids currently hold expanded pick details in memory. */
    internal val loadedSolids: Int get() = runs.sumOf { it.loadedCount }

    /** Whether [mesh] belongs to the open part's own runs (`base` or `come`). */
    private fun inOpen(mesh: BodyMesh): Boolean = mesh in base.solids || come?.solids?.containsKey(mesh) == true

    private fun requestWarm(solid: Solid) {
        if (solid.tryQueue()) needed.trySend(solid)
    }

    /**
     * Unloads cached edge lists, vertex maps and pick trees for idle solids, returning how many solids were unloaded.
     * With `keepOpen = true`, solids of the open part stay loaded while other parts' solids are unloaded. Body-level
     * trees stay intact, and unloaded solids re-expand on demand with identical pick results. Scales with loaded solids.
     */
    internal val unloadIdle: (Boolean) -> Int = ::doUnloadIdle

    private fun doUnloadIdle(keepOpen: Boolean): Int {
        generation.fetchAndAdd(1)
        while (needed.tryReceive().isSuccess) Unit
        val keep: (BodyMesh) -> Boolean = if (keepOpen) ::inOpen else { _ -> false }
        var unloaded = 0
        for (run in runs) {
            val (visited, dropped) = run.unload(keep)
            unloadVisited += visited
            unloaded += dropped
        }
        if (unloaded > 0) {
            edgesCache = null
            verticesCache = null
        }
        return unloaded
    }

    /**
     * Makes body trees and pick details ahead of the pointer, a body at a time, letting other work run between. With
     * [openOnly], builds every run's body-level bounding tree and warms only the open part's solids when [inPart] is
     * true, leaving other parts' heavy details unloaded until the pointer approaches them; when [runOff] is given, runs
     * initial warming through it and then serves on-demand hover requests off the window's thread.
     */
    suspend fun warm(openOnly: Boolean = false, inPart: Boolean = true, runOff: (suspend (suspend () -> Unit) -> Unit)? = null) {
        val initial: suspend () -> Unit = {
            val toWarm = when {
                !openOnly -> runs
                inPart -> listOfNotNull(base, come)
                else -> emptyList()
            }
            for (run in toWarm.filterNot { it.warmed }) warmRun(run)
            if (openOnly) {
                for (run in runs) {
                    run.tree
                    yield()
                }
            }
        }
        if (runOff == null) {
            initial()
            return
        }
        runOff(initial)
        for (solid in needed) {
            val gen = generation.load()
            runOff {
                if (generation.load() == gen && !solid.built) solid.warmNow(gen, generation)
            }
        }
    }

    private suspend fun warmRun(run: Run) {
        run.byBody.forEach { body ->
            body.solid.edges
            yield()
            body.corners
            body.pieces
            yield()
        }
        run.tree
        run.warmed = true
    }

    /** The faces [edge] bounds. */
    fun facesOf(edge: EdgeKey): List<FaceKey> = drawn(edge)?.faces.orEmpty()

    /**
     * What is at [pixel] for [aim]: the vertex nearest it within [vertexReach] pixels, else the edge nearest it within
     * [edgeReach], else the face under it; only what is seen and on a face [reach] lets the pointer reach.
     */
    fun pickAt(
        pixel: Offset,
        aim: Aim,
        reach: (FaceKey) -> Boolean,
        vertexReach: Float,
        edgeReach: Float,
        builtOnly: Boolean = false,
    ): Pick? = seenVertices(pixel, aim, reach, vertexReach, builtOnly = builtOnly).firstOrNull()?.let(Pick::OnVertex)
        ?: seenEdges(pixel, aim, reach, edgeReach, builtOnly = builtOnly).firstOrNull()?.let(Pick::OnEdge)
        ?: aim.picking.faceAt(aim.rayAt(pixel), warmOnly = builtOnly)?.takeIf(reach)?.let(Pick::OnFace)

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
        builtOnly: Boolean = false,
    ): Sequence<VertexKey> {
        val within = vertexReach
        val found = Gathered()
        val near = ArrayList<Triple<VertexKey, List<FaceKey>, Pair<Run, BodyPicks>>>()
        nearBodies(aim, pixel, within, builtOnly) { bodies, body ->
            val screen = screenOf(body, screenOf(bodies, aim))
            for (run in body.corners.runs) {
                found.clear()
                work.add(run.tree.near(screen, pixel, within, found, found.stackFor(run.tree)))
                // A vertex of the trees made before, there while the body still has it.
                found.sortedEach { at ->
                    val key = run.keys[at]
                    body.solid.vertices[key]?.let { near += Triple(body.here(key), body.here(it), bodies to body) }
                }
            }
        }
        return near.also { work.add(it.size) }
            .filter { (_, faces) -> faces.any(reach) }
            .mapNotNull { (key, _, run) ->
                val at = drawnAt(run.first, run.second, key.vertex.position)
                aim.pixelsFrom(at, pixel)?.takeIf { it <= vertexReach }?.let { Triple(key, at, it) }
            }
            .sortedBy { it.third }
            .asSequence()
            .filter { hidden || aim.visible(it.second) }
            .map { aim.scene.current(it.first) ?: it.first }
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
        builtOnly: Boolean = false,
    ): Sequence<EdgeKey> {
        val ray = aim.rayAt(pixel)
        val within = edgeReach
        val found = Gathered()
        val seen = ArrayList<Triple<EdgeKey, Vec3, Float>>()
        nearBodies(aim, pixel, within, builtOnly) { bodies, body ->
            val pieces = body.pieces
            val screen = screenOf(body, screenOf(bodies, aim))
            for (run in pieces.runs) {
                found.clear()
                work.add(run.tree.near(screen, pixel, within, found, found.stackFor(run.tree)))
                // Only the pieces the tree finds near the ray are measured, an edge's pieces in a row: a curved edge is
                // drawn in many, and measuring each of them for every edge near the pointer made each pick slow.
                var edge: Drawn? = null
                var reached = false
                found.sortedEach { piece ->
                    val drawn = run.edgeOf(piece)
                    if (drawn !== edge) {
                        edge = drawn
                        reached = pieces.drawn(run, drawn) && body.here(drawn.faces).any(reach)
                    }
                    if (reached) {
                        work.add(1)
                        val start = run.startOf(piece)
                        val (from, to) = drawnAt(bodies, body, drawn.points[start]) to drawnAt(bodies, body, drawn.points[start + 1])
                        val point = closestToRay(from, to, ray.origin, ray.direction)
                        val pixels = point?.let { aim.pixelsFrom(it, pixel) }
                        if (point != null && pixels != null && pixels <= edgeReach) seen += Triple(body.here(drawn.key), point, pixels)
                    }
                }
            }
        }
        return seen.sortedBy { it.third }
            .asSequence()
            .filter { hidden || aim.visible(it.second, builtOnly) }
            .map { it.first }
            .distinct()
            .map { aim.scene.current(it) ?: it }
    }

    /**
     * The point of an edge drawn nearest [pixel] for [aim], seen or not, drawn nearer it than [nearerThan] pixels: the
     * bodies opened nearest first by the tree of their boxes, and in each the pieces of its edges nearest first by
     * theirs, each search ending once no box left may be drawn nearer than the nearest piece found. What it looks at is a
     * few nodes and pieces round that point, whatever the model's size; the bodies far from it are never opened. Null
     * with no edge drawn in front of the eye that near. Where the view turns about with the pointer over no volume:
     * every edge of the model put
     * on the screen first took the RC buggy half a second a press.
     */
    fun nearestDrawnTo(pixel: Offset, aim: Aim, nearerThan: Double = Double.POSITIVE_INFINITY): Vec3? {
        val ray = aim.rayAt(pixel)
        var nearest: Vec3? = null
        var pixels = nearerThan
        val within = { pixels }
        for (run in runs) {
            val screen = screenOf(run, aim)
            work.add(
                run.tree.nearest(screen, pixel, within) { entry ->
                    if (!shown(run, run.drawn[entry])) return@nearest
                    val body = run.byBody[run.drawn[entry]]
                    // A body not yet warmed is queued off-window and passed by: the pivot makes nothing on the window's thread.
                    if (!body.built) {
                        requestWarm(body.solid)
                        return@nearest
                    }
                    val pieces = body.pieces
                    val own = screenOf(body, screen)
                    for (piecesRun in pieces.runs) {
                        work.add(
                            piecesRun.tree.nearest(own, pixel, within) { piece ->
                                val drawn = piecesRun.edgeOf(piece)
                                if (!pieces.drawn(piecesRun, drawn)) return@nearest
                                work.add(1)
                                val start = piecesRun.startOf(piece)
                                val (from, to) = drawnAt(run, body, drawn.points[start]) to drawnAt(run, body, drawn.points[start + 1])
                                val point = closestToRay(from, to, ray.origin, ray.direction)
                                val off = point?.let { aim.pixelsFrom(it, pixel) }?.toDouble()
                                if (point != null && off != null && off < pixels) {
                                    nearest = point
                                    pixels = off
                                }
                            },
                        )
                    }
                },
            )
        }
        return nearest
    }

    private companion object {
        private fun findSolid(of: Body, mesh: BodyMesh, id: String, work: Work): Finding {
            // Each edge's faces, found once a body: by each face's own edges, not by every face asked per edge.
            val facesOf = facesOfEdges(of.faces, work)
            val keys = HashMap<Face, FaceKey>()
            work.add(mesh.edges.size)
            val edges = mesh.edges.map { line -> drawnOf(id, line.edge, line.points, facesOf[line.edge].orEmpty(), keys) }
            val vertices = edges.also { work.add(it.size) }.flatMap { drawn ->
                listOf(drawn.key.edge.startVertex, drawn.key.edge.endVertex).map { it to drawn.faces }
            }.groupBy({ it.first }, { it.second }).entries.associate { (at, faces) ->
                val all = faces.flatten().distinct()
                VertexKey(id, at, FaceNames.held(all.map { it.name }.toSet())) to all
            }
            return Finding(edges, vertices)
        }

        private fun facesOfEdges(faces: List<Face>, work: Work): Map<Edge, List<Face>> =
            faces.flatMap { face -> face.edges.map { it to face } }.also { work.add(it.size) }.groupBy({ it.first }, { it.second })

        // [keys] holds one key for each face of the body, shared by every edge that bounds it.
        private fun drawnOf(id: String, edge: Edge, points: List<Vec3>, faces: List<Face>, keys: HashMap<Face, FaceKey>): Drawn {
            val bounded = faces.map { face -> keys.getOrPut(face) { FaceKey(id, face) } }
            return Drawn(EdgeKey(id, edge, FaceNames.held(bounded.mapTo(HashSet()) { it.name })), points, bounded)
        }
    }
}

// No entry of a tree.
private val NOTHING = IntArray(0)

/** [items], each made by [made] as it is read, never copied. */
private class ReadAs<T, R>(private val items: List<T>, private val made: (T) -> R) : AbstractList<R>() {
    override val size: Int get() = items.size

    override fun get(index: Int): R = made(items[index])
}

/** [head]'s items, then [tail]'s, read through, never copied. */
private class Joined<T>(private val head: List<T>, private val tail: List<T>) : AbstractList<T>() {
    override val size: Int get() = head.size + tail.size

    override fun get(index: Int): T = if (index < head.size) head[index] else tail[index - head.size]
}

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
    // along.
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
        // Construction geometry is picked as the feature it is, or added to faces, edges and vertices picked with it. An
        // image clicked while the document is looked at whole picks its part, as a face does.
        is Pick.OnDatum -> select(
            if (adding &&
                inPart
            ) {
                picked(now.faces, now.edges, now.vertices, datums.toggled(pick.feature))
            } else {
                session.ownDatum(pick.feature).takeIf { !inPart }?.let { Selection.Part(it.first) } ?: Selection.Feature(pick.feature)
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
        // Each where this scene draws it: a part placed elsewhere since answers where it is drawn now.
        picks.edges.mapNotNull { pickables.again(it)?.let { key -> scene.current(key) ?: key } },
        picks.vertices.mapNotNull { pickables.again(it)?.let { key -> scene.current(key) ?: key } },
        picks.datums,
    )
}

/** [scene]'s faces by their names and by the names they were made from, each grouped once however many are found. */
private class FacesByName(private val scene: Scene) {
    private val work = scene.work
    private val byName by lazy { scene.faces.also { work.add(it.size) }.groupBy { it.name } }
    private val byBase by lazy { scene.faces.also { work.add(it.size) }.groupBy { baseOf(it.name) } }

    /**
     * [key] found again after an edit: the face of its name on its body; else of its name on the body another volume
     * joined it into; else, where a cut split it, the piece of what made it nearest where it was. Null where none of
     * it is left.
     */
    fun again(key: FaceKey): FaceKey? {
        // Where it was, asked only where its name is not on its body still: a face of a placed solid reads none of it moved.
        val middle by lazy { key.face.bounds.center }
        fun nearest(faces: List<FaceKey>?) = faces?.also { work.add(it.size) }?.minByOrNull { it.face.bounds.center.distanceTo(middle) }
        // On its own body first, looked up there alone: an edit of one of thousands of bodies groups no other's faces.
        scene.body(key.body)?.mesh?.faces?.also { work.add(it.size) }?.firstOrNull { it.face.name == key.name }
            ?.let { return scene.keyOf(key.body, it.face) }
        val same = byName[key.name]?.also { work.add(it.size) }
        return nearest(same) ?: nearest(byBase[baseOf(key.name)])
    }
}

/** This list with [item] taken out where it is in it, else added at its end. */
private fun <T> List<T>.toggled(item: T): List<T> = if (item in this) this - item else this + item

/**
 * [edge] found again after an edit made its body anew: the body's edge now that bounds faces of the same names, of
 * those the one whose middle is nearest the old one's; null where none is left.
 */
fun Pickables.again(edge: EdgeKey): EdgeKey? = edgesOf(edge.body, edge.faces).also { work.add(it.size) }
    .minByOrNull { it.edge.midpoint.distanceTo(edge.edge.midpoint) }

/** [vertex] found again after an edit: where faces of the same names meet, the place nearest the old one; null where none is. */
fun Pickables.again(vertex: VertexKey): VertexKey? = verticesOf(vertex.body, vertex.faces).also { work.add(it.size) }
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
internal class Gathered : SightTree.Found {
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

    /** The items, in order. */
    fun sorted(): IntArray = items.copyOf(size).apply { sort() }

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

/** [own], a box of [body]'s edges where its volume stands, lowest x, y, z then highest, about where it is drawn. */
private fun placedBox(own: DoubleArray, body: SceneBody): DoubleArray =
    body.placed(Aabb(Vec3(own[0], own[1], own[2]), Vec3(own[AXES], own[AXES + 1], own[AXES + 2]))).let {
        doubleArrayOf(it.minX, it.minY, it.minZ, it.maxX, it.maxY, it.maxZ)
    }

/** Whether [box]'s projected screen bounds lie within [within] pixels of [pixel] (or reach behind the eye). */
private fun bodyNearPixel(screen: Projector, pixel: Offset, within: Float, box: DoubleArray, corner: FloatArray): Boolean {
    var left = Float.POSITIVE_INFINITY
    var top = Float.POSITIVE_INFINITY
    var right = Float.NEGATIVE_INFINITY
    var bottom = Float.NEGATIVE_INFINITY
    for (which in 0 until (1 shl AXES)) {
        val x = if (which and 1 == 0) box[0] else box[AXES]
        val y = if (which and 2 == 0) box[1] else box[AXES + 1]
        val z = if (which and (1 shl 2) == 0) box[2] else box[AXES + 2]
        if (!screen.projectInto(x, y, z, corner, 0)) return true
        left = minOf(left, corner[0])
        right = maxOf(right, corner[0])
        top = minOf(top, corner[1])
        bottom = maxOf(bottom, corner[1])
    }
    val across = maxOf(maxOf(left - pixel.x, pixel.x - right), 0f)
    val down = maxOf(maxOf(top - pixel.y, pixel.y - bottom), 0f)
    return across * across + down * down <= within * within
}
