package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
import dittocad.viewport.Work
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
    private var before: SnapTrees? = previous?.let { if (it.bodiesMade.isInitialized()) it else it.before }

    // Each body's, made when first asked for, as an aim made for every camera is made with none asked.
    private val bodiesMade = lazy {
        val kept = before?.byMesh
        before = null
        scene.bodies.map { body ->
            kept?.get(body.mesh)?.takeIf { it.body.body === body.body && it.body.id == body.id } ?: BodySnaps(body, found)
        }
    }
    private val bodies: List<BodySnaps> by bodiesMade

    // Each body's by the mesh it is drawn by, for the next scene's to keep.
    private val byMesh: Map<BodyMesh, BodySnaps> by lazy { bodies.associateBy { it.body.mesh } }

    // The bodies with any place or piece, in the scene's order, and their boxes in a tree.
    private val withAny: IntArray by lazy { bodies.indices.filter { bodies[it].box != null }.toIntArray() }
    private val bodyTree: SightTree by lazy {
        val lows = DoubleArray(withAny.size * AXES)
        val highs = DoubleArray(withAny.size * AXES)
        withAny.forEachIndexed { at, body ->
            val box = checkNotNull(bodies[body].box)
            box.copyInto(lows, at * AXES, 0, AXES)
            box.copyInto(highs, at * AXES, AXES, 2 * AXES)
        }
        SightTree(lows, highs)
    }

    /**
     * Makes each body's places, pieces and their trees ahead of the pointer, off the window's thread, body by body while
     * [going] says to: the first look near the pointer at a body finds them made, where it made them on the window's
     * thread mid-hover, 76 to 109 ms for a body of the RC buggy (PC, 2026-11-26). A body kept from the trees before was
     * made then, and costs nothing. A look made while a body is being made waits for it, and makes nothing twice.
     */
    fun warm(going: () -> Boolean) {
        for (body in bodies) {
            if (!going()) return
            body.box
            body.placeTree
            body.segmentTree
        }
        if (going() && bodies.isNotEmpty()) bodyTree
    }

    /** The places [aim] draws within [reach] pixels of [pixel], and perhaps some further: corners first, then middles, then centres. */
    internal fun placesNear(aim: Aim, pixel: Offset, reach: Float): List<SnapSpot> {
        val hits = ArrayList<Long>()
        val ranks = ArrayList<SnapSpot>()
        nearBodies(aim, pixel, reach) { order, body ->
            near(body.placeTree, aim, pixel, reach) { at ->
                val (point, on) = body.places[at]
                hits += (on.ordinal.toLong() shl KIND_SHIFT) or (order.toLong() shl ORDER_SHIFT) or ranks.size.toLong()
                ranks += SnapSpot(body.body.id, point, on)
            }
        }
        // In the order the scene's places always came in, of a kind together, so of two drawn as near the first wins.
        return hits.sorted().map { ranks[(it and INDEX_MASK).toInt()] }
    }

    /** The pieces [aim] draws within [reach] pixels of [pixel], and perhaps some further, in the scene's order. */
    internal fun segmentsNear(aim: Aim, pixel: Offset, reach: Float): List<SnapEdgePiece> {
        val pieces = ArrayList<SnapEdgePiece>()
        nearBodies(aim, pixel, reach) { _, body ->
            near(body.segmentTree, aim, pixel, reach) { at -> pieces += SnapEdgePiece(body.body.id, body.segments[at]) }
        }
        return pieces
    }

    // Each body whose box [aim] draws within [reach] of [pixel], in the scene's order, with its place in it.
    private inline fun nearBodies(aim: Aim, pixel: Offset, reach: Float, each: (Int, BodySnaps) -> Unit) {
        if (bodies.isEmpty()) return
        for (at in near(bodyTree, aim, pixel, reach)) {
            val order = withAny[at]
            each(order, bodies[order])
        }
    }

    private inline fun near(tree: SightTree, aim: Aim, pixel: Offset, reach: Float, each: (Int) -> Unit) {
        for (at in near(tree, aim, pixel, reach)) each(at)
    }

    private fun near(tree: SightTree, aim: Aim, pixel: Offset, reach: Float): IntArray {
        val found = Gathered()
        work.add(tree.near(aim.screen, pixel, reach, found, found.stackFor(tree)))
        return found.sorted()
    }

    /** One body's places and pieces, and their trees, found when first asked; counted in [found]. */
    private class BodySnaps(val body: SceneBody, private val found: Work) {
        /** Its corners, then the middles of its straight edges, then the centres of its round edges and flat faces, each once. */
        val places: List<Pair<Vec3, Snapped>> by lazy {
            found.add()
            val corners = body.body.vertices.map { it.position }.distinct()
            val straight = body.body.edges.filter { it.curve is Line }
            val middles = straight.map { (it.startVertex.position + it.endVertex.position) / 2.0 }.distinct()
            val round = body.body.edges.mapNotNull { (it.curve as? Circle)?.frame?.origin }
            val flat = body.mesh.faces.filter { it.face.surface is Plane }.mapNotNull { it.centroid }
            val centres = (round + flat).distinct()
            corners.map { it to Snapped.VERTEX } + middles.map { it to Snapped.MIDPOINT } + centres.map { it to Snapped.CENTRE }
        }

        /** The pieces of its edges as drawn. */
        val segments: List<Pair<Vec3, Vec3>> by lazy { body.mesh.edges.flatMap { it.points.zipWithNext() } }

        val placeTree by lazy { SightTree.ofPoints(places.map { it.first }) }
        val segmentTree by lazy { SightTree.ofPieces(segments.map { (a, b) -> listOf(a, b) }) }

        /** A box holding its places and pieces, lowest x, y, z then highest; null with none. */
        val box: DoubleArray? by lazy {
            val points = places.map { it.first } + segments.flatMap { (a, b) -> listOf(a, b) }
            if (points.isEmpty()) return@lazy null
            val box = DoubleArray(2 * AXES) { if (it < AXES) Double.POSITIVE_INFINITY else Double.NEGATIVE_INFINITY }
            for (point in points) {
                box[0] = min(box[0], point.x)
                box[1] = min(box[1], point.y)
                box[2] = min(box[2], point.z)
                box[3] = max(box[3], point.x)
                box[4] = max(box[4], point.y)
                box[5] = max(box[5], point.z)
            }
            box
        }
    }

    private companion object {
        const val AXES = 3
        const val KIND_SHIFT = 56
        const val ORDER_SHIFT = 28
        const val INDEX_MASK = (1L shl ORDER_SHIFT) - 1
    }
}

/** The ray from the eye through [pixel]. */
internal fun Aim.rayAt(pixel: Offset) = camera.ray(pixel.x.toDouble(), pixel.y.toDouble(), size.first, size.second)
