package dittocad.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Vec3
import dittocad.model.document.FeatureId
import dittocad.model.document.SnapLink
import dittocad.viewport.Camera
import dittocad.viewport.FaceKey
import dittocad.viewport.Picking
import dittocad.viewport.Ray
import dittocad.viewport.Scene
import dittocad.viewport.awayOf
import dittocad.viewport.sightTo
import kotlin.math.abs

/**
 * A size waiting for the model to be clicked, after a plain click on its handle: [handle] of [feature]'s, null for an
 * element's or a part's move handle. The next
 * click brings the size to what the pointer is on: a vertex within a few pixels of it, else an edge, else the point
 * on the face; while [planes] is held (Ctrl), the planes through the origin show and are what it reaches instead.
 * [toward] is where it would go from where the pointer is now, at [pointer]. After a click on the move handle's origin
 * point, its three arrows wait [together]: the origin goes to the point clicked, in all three axes at once.
 */
class Reaching(
    val feature: FeatureId?,
    val handle: Handle,
    val together: List<Handle> = listOf(handle),
    /** The link part to tie where the click picks instead of where it is tied, Link again (CON-04); null for none. */
    val again: SnapLink? = null,
) {
    var toward: Reach? by mutableStateOf(null)
    var pointer: Offset? by mutableStateOf(null)
    var planes: Boolean by mutableStateOf(false)
}

/**
 * What a target is on: a vertex, the middle of a straight edge, the centre of a round edge or a flat face, an edge, a
 * face, or one of the planes through the origin.
 */
enum class Snapped { VERTEX, MIDPOINT, CENTRE, EDGE, FACE, PLANE }

/**
 * Where a click would bring a size: the [point] on the model, where it is on the screen, the size that reaches it, and
 * what it is [on]; on a plane through the origin, which [plane]. A [free] one sets a position rather than a size.
 */
class Reach(
    val point: Vec3,
    val pixel: Offset,
    val length: Double,
    val on: Snapped,
    val plane: OriginPlane? = null,
    val free: Boolean = false,
) {
    /** Whether it can go there: a size is never zero or less; a position, such as an origin's, goes anywhere. */
    val reachable: Boolean get() = free || length > 0.0
}

/**
 * Aiming at [scene] as [camera] shows it in an image of [size]: what the pointer is on, by [picking], and how near a
 * vertex or an edge it must be, [snap] pixels, to aim at it rather than at the face beneath.
 */
class Aim(val scene: Scene, val picking: Picking, val camera: Camera, val size: Pair<Int, Int>, val snap: Float) {
    // Each body's corners and the pieces of its edges as drawn, by the body's id in the scene: the scene's, made once
    // for it however often the camera moves.
    // With them, the middles of straight edges and the centres of round edges and flat faces, aimed at as corners are.
    private val vertexOf by lazy {
        listOf(scene.corners to Snapped.VERTEX, scene.midpoints to Snapped.MIDPOINT, scene.centres to Snapped.CENTRE)
            .flatMap { (places, on) -> places.map { (body, at) -> Triple(body, at, on) } }
    }
    private val segmentOf by lazy { scene.segments }

    // Where this aim draws them, so the pointer asks after only those drawn near it: made once, when first asked.
    private val screen by lazy {
        ScreenIndex(this, vertexOf.map { it.second }, segmentOf.map { listOf(it.second.first, it.second.second) })
    }

    /** The points within [snap] pixels of [pixel] that are seen, each with what it is, the nearest first. */
    private fun pointsNear(pixel: Offset, keep: (String) -> Boolean = { true }) = screen.verticesNear(pixel, snap).map { vertexOf[it] }
        .filter { keep(it.first) }.mapNotNull { (_, at, on) -> near(at, pixel)?.let { Triple(at, on, it.second) } }
        .filter { visible(it.first) }.sortedBy { it.third }

    private fun segmentsNear(pixel: Offset) = screen.edgesNear(pixel, snap).map { segmentOf[it] }

    /** How far out from the origin the planes through it reach, as they are drawn. */
    val planesHalf: Double by lazy { originPlanesHalf(scene) }

    /**
     * Where clicking at [pixel] would bring [handle]'s size: the vertex nearest the pointer within [snap] pixels, else
     * the nearest point of an edge within them, else the point on the face under the pointer; never anything hidden
     * behind that face; null over nothing, and for a ring. With [planes], a plane through the origin instead: one seen
     * nearly edge-on where the pointer is within [snap] pixels of its line, else the nearest one the pointer is over.
     */
    fun reachAt(handle: Handle, pixel: Offset, planes: Boolean = false): Reach? {
        // A ring is brought to no place: it waits for a line to turn about.
        if (handle.ring) return null
        if (planes) return planeReachAt(handle, pixel)
        val (point, on) = placeAt(pixel) ?: return null
        return Reach(point, onScreen(point) ?: pixel, handle.lengthReaching(point), on, free = handle.free)
    }

    /**
     * The place on the model a click at [pixel] picks: the vertex, the middle of a straight edge or the centre of a
     * round edge or a flat face nearest the pointer within [snap] pixels, else the nearest point of an edge within
     * them, else the point on the face under the pointer; never anything hidden behind that face; null over nothing.
     */
    fun placeAt(pixel: Offset): Pair<Vec3, Snapped>? {
        val ray = camera.ray(pixel.x.toDouble(), pixel.y.toDouble(), size.first, size.second)
        return pointsNear(pixel).firstOrNull()?.let { (at, on) -> at to on }
            ?: edgeNear(pixel, ray)?.let { it to Snapped.EDGE }
            ?: picking.hitAt(ray)?.let { (_, distance) -> ray.origin + ray.direction * distance to Snapped.FACE }
    }

    /** The nearest point within [snap] pixels of [pixel] of an edge of the bodies [keep] takes, where it is seen. */
    private fun edgeNear(pixel: Offset, ray: Ray, keep: (String) -> Boolean = { true }): Vec3? = segmentsNear(pixel)
        .filter { keep(it.first) }.mapNotNull { (_, ends) -> closestToRay(ends.first, ends.second, ray.origin, ray.direction) }
        .mapNotNull { near(it, pixel) }.filter { visible(it.first) }.minByOrNull { it.second }?.first

    /**
     * The corner, the middle of a straight edge or the centre of a round edge or a flat face within [snap] pixels of
     * [pixel], else the nearest point of an edge within them, of the bodies [keep] takes by their ids in the scene,
     * where it is seen; null where none is that near.
     */
    fun snapAt(pixel: Offset, keep: (String) -> Boolean): Pair<Vec3, Snapped>? {
        val ray = camera.ray(pixel.x.toDouble(), pixel.y.toDouble(), size.first, size.second)
        return pointsNear(pixel, keep).firstOrNull()?.let { (at, on) -> at to on } ?: edgeNear(pixel, ray, keep)?.let { it to Snapped.EDGE }
    }

    private fun planeReachAt(handle: Handle, pixel: Offset): Reach? {
        val ray = camera.ray(pixel.x.toDouble(), pixel.y.toDouble(), size.first, size.second)
        // A plane seen nearly edge-on is a line on the screen: its point there is the one at the pointer, at any depth.
        val sight = ray.origin + ray.direction * ((camera.target - ray.origin) dot ray.direction)
        val line = OriginPlane.entries.filter { abs(it.normal dot camera.facing) < GRAZING }.mapNotNull { plane ->
            val point = sight - plane.normal * (sight dot plane.normal)
            near(point, pixel)?.takeIf { plane.holds(point, planesHalf) }?.let { Triple(plane, point, it.second.toDouble()) }
        }.minByOrNull { it.third }
        val over = OriginPlane.entries.mapNotNull { plane ->
            val along = ray.direction dot plane.normal
            if (abs(along) < PARALLEL) return@mapNotNull null
            val distance = -(ray.origin dot plane.normal) / along
            val point = ray.origin + ray.direction * distance
            Triple(plane, point, distance).takeIf { distance >= ray.from && plane.holds(point, planesHalf) }
        }.minByOrNull { it.third }
        val (plane, point) = (line ?: over)?.let { it.first to it.second } ?: return null
        return Reach(point, onScreen(point) ?: pixel, handle.lengthReaching(point), Snapped.PLANE, plane, handle.free)
    }

    /**
     * The point of the model drawn nearest [pixel] on the screen, however far: the nearest point of an edge drawn there,
     * seen or not, looked up in the index of where edges are drawn a ring of cells wider at a time, so it is a few
     * lookups whatever the model's size; null where no edge is drawn at all. For a pointer over no volume, the model's
     * outline is drawn by its edges, so this is where the model is nearest it.
     */
    fun nearestDrawnTo(pixel: Offset): Vec3? {
        val ray = camera.ray(pixel.x.toDouble(), pixel.y.toDouble(), size.first, size.second)
        val furthest = FURTHEST * maxOf(size.first, size.second)
        var reach = snap.coerceAtLeast(1f)
        while (true) {
            val nearest = screen.edgesNear(pixel, reach).map { segmentOf[it].second }
                .mapNotNull { (a, b) -> closestToRay(a, b, ray.origin, ray.direction) }
                .mapNotNull { point -> onScreen(point)?.let { point to (it - pixel).getDistance() } }
                .filter { it.second <= reach }.minByOrNull { it.second }
            if (nearest != null) return nearest.first
            if (reach >= furthest) return null
            reach *= 2
        }
    }

    /** The face drawn where [point] is on the screen, in front of it or behind it; null where only the background is. */
    fun drawnAt(point: Vec3): FaceKey? = picking.faceAt(camera.sightTo(point))

    /** Whether [point] is seen: nothing lies between it and the viewer, but within a hair of the point itself. */
    fun visible(point: Vec3): Boolean {
        val sight = camera.sightTo(point)
        val away = camera.awayOf(point)
        return !picking.meetsBefore(sight, away - maxOf(away * SEEN, Session.CHORD_TOLERANCE))
    }

    private fun onScreen(point: Vec3) = camera.project(point, size.first, size.second)?.pixel?.let {
        Offset(it.x.toFloat(), it.y.toFloat())
    }

    /** [point] with how far from [pixel] it is on the screen, where that is within [snap]. */
    private fun near(point: Vec3, pixel: Offset): Pair<Vec3, Float>? =
        onScreen(point)?.let { (it - pixel).getDistance() }?.takeIf { it <= snap }?.let { point to it }

    private companion object {
        // How far from the pointer, as a share of the view's longer side, the model's nearest point is looked for.
        const val FURTHEST = 2f

        // How much nearer than a point, as a share of its distance, something may be and the point still be seen.
        const val SEEN = 1e-4
        const val PARALLEL = 1e-12

        // A plane this near edge-on to the view, as the cosine of its normal to it, is aimed at by its line.
        const val GRAZING = 0.05
    }
}

/**
 * The step that brings [reaching]'s size to [reach], written to the micrometre: as far as the place picked is; with
 * its arrows together, each coordinate of the origin to the place picked's.
 */
fun stepReaching(reaching: Reaching, reach: Reach): List<Change>? = reach.takeIf { it.reachable }?.let {
    reaching.together.flatMap { handle -> handle.drag(handle.lengthReaching(it.point)) { length -> Units.shown.length(length) }.orEmpty() }
        .takeIf { changes -> changes.isNotEmpty() }
}

/**
 * Brings [waiting]'s size to [reach], as one edit, and stops waiting; then offers to link it there. One it cannot
 * reach waits on. One waiting to be linked again ([Reaching.again]) is tied there instead.
 */
fun Session.bringTo(waiting: Reaching, reach: Reach) {
    // Linked again, the link part is tied where the click picks, and the link brings what it holds there.
    waiting.again?.let { again ->
        view.reaching = null
        tiedAgain(again, SnapTarget(reach.point, reach.on, reach.plane))
        return
    }
    stepReaching(waiting, reach)?.let {
        dragTo(waiting.feature, it)
        view.reaching = null
        offerLink(waiting.feature, waiting.together, SnapTarget(reach.point, reach.on, reach.plane))
    }
}

/**
 * A tap on [arrows], [feature]'s: they wait for a click on the model to bring them there, and one arrow's size opens
 * for typing, whatever kind of handle it is; the origin's three coordinates together have no one size.
 */
fun Session.tapped(feature: FeatureId?, arrows: List<Handle>) {
    view.reaching = Reaching(feature, arrows.first(), arrows)
    view.editingSize = arrows.singleOrNull()?.let(::tapKeyOf)
}

/**
 * Sets, as one change, what one step of a drag on a handle sets: [feature]'s numbers, or the parameters that give them,
 * or an element's or a part's origin, which a handle of no feature, [feature] null, sets.
 */
fun Session.dragTo(feature: FeatureId?, changes: List<Change>) = changeDocument(dragged(document, feature, changes))

/** The label of the size [handle] sets. */
internal fun sizeLabelOf(handle: Handle): String = when (handle.name) {
    HandleName.START -> SizeField.DISTANCE.label
    HandleName.WIDTH_START -> SizeField.WIDTH.label
    HandleName.HEIGHT_START -> SizeField.HEIGHT.label
    else -> handle.name
}
