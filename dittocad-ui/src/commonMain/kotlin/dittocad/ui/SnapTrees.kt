// It finds keys on solids where they stand ([InPart]).
// It finds keys on the meshes drawn, where they are drawn from where they stand.
@file:OptIn(MeshPlacing::class, InPart::class)

package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.topology.Body
import dittocad.viewport.InPart
import dittocad.viewport.MeshPlacing
import dittocad.viewport.Places
import dittocad.viewport.Projector
import dittocad.viewport.Scene
import dittocad.viewport.SceneBodies
import dittocad.viewport.SceneBody
import dittocad.viewport.Work
import dittocad.viewport.inPlaceOrder
import dittocad.viewport.seenAfter
import kotlin.math.max
import kotlin.math.min

/** A place a size is brought to or snaps to: the id of its body in the scene, where it is, and what it is. */
internal typealias SnapSpot = Triple<String, Vec3, Snapped>

/** A piece of an edge as drawn: the id of its body in the scene, and its ends. */
internal typealias SnapEdgePiece = Pair<String, Pair<Vec3, Vec3>>

/**
 * The places of [scene] a size is brought to or snaps to, the corners, the middles of straight edges and the centres of
 * round edges and flat faces, and the pieces of its edges as drawn, in trees of their boxes ([SightTree]) that hold for
 * every view: each body's own, made when first asked and kept by the next scene's while the body is drawn by the same
 * mesh, under a tree of the bodies' boxes made once for the scene. So turning the view makes nothing again, a look near
 * the pointer is a walk down the trees, and an edit makes the edited bodies' trees alone, the rest kept from [previous]
 * (the scene's trees, made again after each edit of the RC buggy's, 2026-11-26).
 */
class SnapTrees(val scene: Scene, previous: SnapTrees? = null) {
    /** The nodes the trees looked at. */
    val work = Work()

    /** The bodies whose places and pieces were found, each counted once: an edit counts those it changed. */
    val found = Work()

    // The latest snap trees before whose bodies were asked for, till this scene's are: let go then. Each holds at most
    // one so, whose own is let go, so no chain of them is kept however many scenes ask for none.
    private var before: SnapTrees? = previous?.let { if (it.ownMade.isInitialized()) it else it.before }

    /**
     * Bodies of the scene in a run, each one's places and pieces, and their boxes in a tree, made when first asked for:
     * each body's kept from [kept] while it is drawn by the same mesh, those made counted in [found]. Of no trees: a run
     * kept by the next scene's trees holds none of the scene it was made for. The bodies found once for many scenes are
     * [from] those; each is at its own place among them, or where [places] says.
     */
    private class Run(drawn: List<SceneBody>, val from: SceneBodies?, private val places: Places?, kept: SnapTrees?, found: Work) {
        /** Where the body at [at] is among those the run's are of. */
        fun placeOf(at: Int): Int = places?.get(at) ?: at

        // Each volume's snaps, found once in its own frame however many places draw it: by its source mesh and body.
        private val shared = HashMap<Pair<BodyMesh, Body>, BodySnaps>()

        val bodies: List<PlacedSnaps> = drawn.map { body ->
            val source = SourceOf(body)
            val snaps = shared.getOrPut(source.mesh to source.body) {
                kept?.snapsOf(source.mesh)?.takeIf { it.body === source.body } ?: BodySnaps(source.body, source.mesh, found)
            }
            PlacedSnaps(body.id, snaps, source.move)
        }

        // The bodies with any place or piece, in the run's order, and their boxes in a tree.
        val withAny: IntArray by lazy { bodies.indices.filter { bodies[it].box != null }.toIntArray() }
        val tree: SightTree by lazy {
            val lows = DoubleArray(withAny.size * AXES)
            val highs = DoubleArray(withAny.size * AXES)
            withAny.forEachIndexed { at, body ->
                val box = checkNotNull(bodies[body].box)
                box.copyInto(lows, at * AXES, 0, AXES)
                box.copyInto(highs, at * AXES, AXES, 2 * AXES)
            }
            SightTree(lows, highs)
        }

        // Each volume's by its source mesh, for the next scene's to keep.
        val byMesh: Map<BodyMesh, BodySnaps> by lazy { shared.values.associateBy { it.mesh } }

        /** Each volume's snaps once, however many places draw it. */
        val distinct: Collection<BodySnaps> get() = shared.values
    }

    /**
     * The scene's own bodies as they are found ([SceneLayers]): [base], found before an edit and kept at every step of it,
     * and [come], the few the step drew in place of some of those or after them.
     */
    private class Own(val base: Run, val come: Run?)

    // The scene's own bodies, made when first asked for, as an aim made for every camera is made with none asked.
    private val ownMade: Lazy<Own> = lazy {
        val layers = scene.found.layers
        val kept = before?.takeIf { it.ownMade.isInitialized() }?.ownMade?.value?.base?.takeIf { it.from === layers.base }
        Own(
            kept ?: Run(layers.base.bodies, layers.base, null, before, found),
            layers.come.takeIf { it.isNotEmpty() }?.let { Run(it, null, layers.comeAt, before, found) },
        )
    }

    // The bodies drawn after the scene's own, where they stand ([Scene.afterSeen]): those of the trees before while they
    // draw the same, however the view's frame moves, so a part opened or left makes none of the others' trees again.
    private val afterMade: Lazy<Run> = lazy {
        val kept = before?.takeIf { it.scene.after === scene.after && it.afterMade.isInitialized() }?.afterMade?.value
        kept ?: Run(scene.after.bodies, scene.after, null, before, found)
    }

    // Each run, the trees before let go once all are made from them: asked after each is made, as a lazy is not
    // made yet while it is being made, so one asked from within the run made last never let them go, and every scene's
    // trees held the trees before, and every step's scene of a drag with them.
    private val own: Own get() = ownMade.value.also { letGo() }
    private val after: Run get() = afterMade.value.also { letGo() }

    private fun letGo() {
        if (before != null && ownMade.isInitialized() && afterMade.isInitialized()) before = null
    }

    private val runs: List<Run> by lazy { listOfNotNull(own.base, own.come, after) }

    // A body's snaps kept here for [mesh], in any run.
    private fun snapsOf(mesh: BodyMesh): BodySnaps? =
        ownMade.takeIf { it.isInitialized() }?.value?.let { it.come?.byMesh?.get(mesh) ?: it.base.byMesh[mesh] }
            ?: afterMade.takeIf { it.isInitialized() }?.value?.byMesh?.get(mesh)

    // Whether [run] holds the bodies drawn after the scene's own.
    private fun isAfter(run: Run) = run === after

    // How [aim] puts [run]'s bodies on its image, where they stand.
    private fun screenOf(run: Run, aim: Aim): Projector = if (isAfter(run)) aim.afterScreen else aim.screen

    /**
     * Makes each body's places, pieces and their trees ahead of the pointer, off the window's thread, body by body while
     * [going] says to: the first look near the pointer at a body finds them made, where it made them on the window's
     * thread mid-hover, 76 to 109 ms for a body of the RC buggy (PC, 2026-11-26). A body kept from the trees before was
     * made then, and costs nothing. A look made while a body is being made waits for it, and makes nothing twice.
     */
    fun warm(going: () -> Boolean) {
        for (run in runs) {
            for (body in run.distinct) {
                if (!going()) return
                body.box
                body.placeTree
                body.segmentTree
            }
            if (going() && run.bodies.isNotEmpty()) run.tree
        }
    }

    /** The places [aim] draws within [reach] pixels of [pixel], and perhaps some further: corners first, then middles, then centres. */
    internal fun placesNear(aim: Aim, pixel: Offset, reach: Float): List<SnapSpot> {
        val hits = ArrayList<Long>()
        val ranks = ArrayList<SnapSpot>()
        nearBodies(aim, pixel, reach) { order, run, body ->
            val places = body.snaps.places
            near(body.snaps.placeTree, body.screen(screenOf(run, aim)), pixel, reach) { at ->
                val on = places.kind(at)
                hits += (on.ordinal.toLong() shl KIND_SHIFT) or (order.toLong() shl ORDER_SHIFT) or ranks.size.toLong()
                ranks += SnapSpot(body.id, drawnAt(run, body.at(places.point(at))), on)
            }
        }
        // In the order the scene's places always came in, of a kind together, so of two drawn as near the first wins.
        return hits.sorted().map { ranks[(it and INDEX_MASK).toInt()] }
    }

    /** The pieces [aim] draws within [reach] pixels of [pixel], and perhaps some further, in the scene's order. */
    internal fun segmentsNear(aim: Aim, pixel: Offset, reach: Float): List<SnapEdgePiece> {
        val pieces = ArrayList<SnapEdgePiece>()
        nearBodies(aim, pixel, reach) { _, run, body ->
            near(body.snaps.segmentTree, body.screen(screenOf(run, aim)), pixel, reach) { at ->
                val segments = body.snaps.segments
                pieces += SnapEdgePiece(body.id, drawnAt(run, body.at(segments.from(at))) to drawnAt(run, body.at(segments.to(at))))
            }
        }
        return pieces
    }

    // [point] of a body of [run], where it is drawn.
    private fun drawnAt(run: Run, point: Vec3): Vec3 = if (isAfter(run)) scene.seenAfter(point) else point

    // Each body whose box [aim] draws within [reach] of [pixel], in the scene's order, with its place in it and its run.
    private inline fun nearBodies(aim: Aim, pixel: Offset, reach: Float, each: (Int, Run, PlacedSnaps) -> Unit) {
        val (base, come) = own.base to own.come
        val near = { run: Run -> if (run.bodies.isEmpty()) NOTHING else near(run.tree, screenOf(run, aim), pixel, reach) }
        // The bodies the step drew others in place of, kept with the rest, passed by.
        val gone = scene.found.layers.gone
        inPlaceOrder(near(base), {
            base.withAny[it]
        }, come?.let(near) ?: NOTHING, { checkNotNull(come).run { placeOf(withAny[it]) } }) { ofBase, at ->
            val run = if (ofBase) base else checkNotNull(come)
            val body = run.withAny[at]
            if (!ofBase || body !in gone) each(run.placeOf(body), run, run.bodies[body])
        }
        for (at in near(after)) {
            // The bodies the scene does not draw ([Scene.aside]), kept with the rest after its own, passed by.
            val body = after.withAny[at]
            if (body !in scene.aside) each(scene.own.size + body, after, after.bodies[body])
        }
    }

    private inline fun near(tree: SightTree, screen: Projector, pixel: Offset, reach: Float, each: (Int) -> Unit) {
        for (at in near(tree, screen, pixel, reach)) each(at)
    }

    private fun near(tree: SightTree, screen: Projector, pixel: Offset, reach: Float): IntArray {
        val found = Gathered()
        work.add(tree.near(screen, pixel, reach, found, found.stackFor(tree)))
        return found.sorted()
    }

    /**
     * Where a scene body's snaps are found: the volume and mesh it is a rigid move of, and that [move] then its placement
     * ([SceneBody.placement]); its own volume and mesh, under its placement, where they are no move of another, or its
     * body and mesh were not moved alike.
     */
    private class SourceOf(drawn: SceneBody) {
        private val bodyMotion = drawn.body.motion
        private val meshMotion = drawn.mesh.motion
        private val moved = bodyMotion != null && meshMotion != null && bodyMotion.transform == meshMotion.transform
        val body: Body = if (moved) checkNotNull(bodyMotion).source else drawn.body
        val mesh: BodyMesh = if (moved) checkNotNull(meshMotion).source else drawn.mesh
        val move: Transform? = run {
            val own = if (moved) checkNotNull(meshMotion).transform.takeUnless { it == Transform.IDENTITY } else null
            val placed = drawn.placement ?: return@run own
            own?.let(placed::after) ?: placed
        }
    }

    /**
     * A scene body [id] as its volume's [snaps] place it: those found in the volume's own frame, moved by [move] as they
     * are read and put on the screen, none copied for the place.
     */
    private class PlacedSnaps(val id: String, val snaps: BodySnaps, private val move: Transform?) {
        /** A box holding its places and pieces where it stands, lowest x, y, z then highest; null with none. */
        val box: DoubleArray? by lazy {
            val own = snaps.box ?: return@lazy null
            val placed = move?.placed(Aabb(Vec3(own[0], own[1], own[2]), Vec3(own[3], own[4], own[5]))) ?: return@lazy own
            doubleArrayOf(placed.minX, placed.minY, placed.minZ, placed.maxX, placed.maxY, placed.maxZ)
        }

        /** [point], of its volume's own frame, where it is drawn. */
        fun at(point: Vec3): Vec3 = move?.point(point) ?: point

        /** What puts its volume's own points on the screen as [screen] puts them where it is drawn. */
        fun screen(screen: Projector): Projector = move?.let(screen::movedBy) ?: screen
    }

    /** One volume's places and pieces in its own frame, and their trees, found when first asked; counted in [found]. */
    private class BodySnaps(val body: Body, val mesh: BodyMesh, private val found: Work) {
        /** Its corners, then the middles of its straight edges, then the centres of its round edges and flat faces, each once. */
        val places: SnapPlaces by lazy {
            found.add()
            val corners = body.vertices.map { it.position }.distinct()
            val straight = body.edges.filter { it.curve is Line }
            val middles = straight.map { (it.startVertex.position + it.endVertex.position) / 2.0 }.distinct()
            val round = body.edges.mapNotNull { (it.curve as? Circle)?.frame?.origin }
            val flat = mesh.faces.filter { it.face.surface is Plane }.mapNotNull { it.centroid }
            val centres = (round + flat).distinct()
            SnapPlaces.of(corners, middles, centres)
        }

        /** The pieces of its edges as drawn. */
        val segments: EdgeRuns by lazy { EdgeRuns(mesh.edges.map { it.points }) }

        val placeTree by lazy { SightTree(places.coords, places.coords) }
        val segmentTree by lazy { SightTree.ofPieces(mesh.edges.map { it.points }) }

        /** A box holding its places and pieces, lowest x, y, z then highest; null with none. */
        val box: DoubleArray? by lazy {
            if (places.size == 0 && segments.size == 0) return@lazy null
            val box = DoubleArray(2 * AXES) { if (it < AXES) Double.POSITIVE_INFINITY else Double.NEGATIVE_INFINITY }
            for (i in 0 until places.size) {
                val at = i * AXES
                widenBox(box, places.coords[at], places.coords[at + 1], places.coords[at + 2])
            }
            for (edge in mesh.edges) {
                if (edge.points.size < 2) continue
                for (point in edge.points) widenBox(box, point.x, point.y, point.z)
            }
            box
        }
    }

    private companion object {
        const val AXES = 3
        const val KIND_SHIFT = 56
        const val ORDER_SHIFT = 28
        const val INDEX_MASK = (1L shl ORDER_SHIFT) - 1
        val NOTHING = IntArray(0)

        private fun widenBox(box: DoubleArray, x: Double, y: Double, z: Double) {
            box[0] = min(box[0], x)
            box[1] = min(box[1], y)
            box[2] = min(box[2], z)
            box[AXES] = max(box[AXES], x)
            box[AXES + 1] = max(box[AXES + 1], y)
            box[AXES + 2] = max(box[AXES + 2], z)
        }
    }
}

/** Snap places packed as three coordinates and one kind byte each, never a [Pair] and [Vec3] object per place. */
internal class SnapPlaces private constructor(val coords: DoubleArray, private val kinds: ByteArray) {
    val size: Int get() = kinds.size

    fun point(at: Int): Vec3 = Vec3(coords[at * AXES], coords[at * AXES + 1], coords[at * AXES + 2])

    fun kind(at: Int): Snapped = Snapped.entries[kinds[at].toInt()]

    companion object {
        private const val AXES = 3

        fun of(corners: List<Vec3>, middles: List<Vec3>, centres: List<Vec3>): SnapPlaces {
            val total = corners.size + middles.size + centres.size
            val coords = DoubleArray(total * AXES)
            val kinds = ByteArray(total)
            var index = 0
            fun write(points: List<Vec3>, kind: Snapped) {
                val code = kind.ordinal.toByte()
                for (point in points) {
                    val at = index * AXES
                    coords[at] = point.x
                    coords[at + 1] = point.y
                    coords[at + 2] = point.z
                    kinds[index++] = code
                }
            }
            write(corners, Snapped.VERTEX)
            write(middles, Snapped.MIDPOINT)
            write(centres, Snapped.CENTRE)
            return SnapPlaces(coords, kinds)
        }
    }
}

/** The ray from the eye through [pixel]. */
internal fun Aim.rayAt(pixel: Offset) = camera.ray(pixel.x.toDouble(), pixel.y.toDouble(), size.first, size.second)

/**
 * The pieces of edges drawn through [runs] of points, each between two points one after the other of a run, in the runs'
 * order: read from the runs themselves, never kept as a pair of points each, which held more than the points did on a
 * large file (the RC buggy's 575 thousand pieces, 2026-12-01).
 */
internal class EdgeRuns(private val runs: List<List<Vec3>>) {
    // Where the pieces of each run start among all of them, and past the last.
    private val starts: IntArray = runs.runningFold(0) { at, run -> at + maxOf(run.size - 1, 0) }.toIntArray()

    val size: Int get() = starts.last()

    /** Where the piece at [index] starts. */
    fun from(index: Int): Vec3 = runOf(index).let { run -> runs[run][index - starts[run]] }

    /** Where the piece at [index] ends. */
    fun to(index: Int): Vec3 = runOf(index).let { run -> runs[run][index - starts[run] + 1] }

    // The run holding the piece at [index]: the last whose pieces start at or before it, of those with pieces.
    private fun runOf(index: Int): Int {
        // The common library's search: IntArray's own is the JVM's alone, and the web build has none.
        val found = starts.asList().binarySearch(index, 0, runs.size)
        if (found < 0) return -found - 2
        var run = found
        while (starts[run + 1] == index) run++
        return run
    }
}
