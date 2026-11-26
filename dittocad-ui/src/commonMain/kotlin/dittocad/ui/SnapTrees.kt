package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Vec3
import dittocad.viewport.Scene
import dittocad.viewport.Work
import kotlin.math.tan

/**
 * The places of [scene] a size is brought to or snaps to, the corners, the middles of straight edges and the centres of
 * round edges and flat faces, and the pieces of its edges as drawn, each in a tree of their boxes ([SightTree]) that
 * holds for every view: made once for the scene, when first asked, and kept however often the camera moves, so a look
 * near the pointer is a walk down a tree, not every edge of the model put on the screen again after each turn (the RC
 * buggy's first hover and pivot after a turn, 2026-11-26).
 */
class SnapTrees(val scene: Scene) {
    /** The nodes the trees looked at. */
    val work = Work()

    /** Each place, with the id of its body in the scene and what it is. */
    internal val places: List<Triple<String, Vec3, Snapped>> by lazy {
        listOf(scene.corners to Snapped.VERTEX, scene.midpoints to Snapped.MIDPOINT, scene.centres to Snapped.CENTRE)
            .flatMap { (places, on) -> places.map { (body, at) -> Triple(body, at, on) } }
    }

    /** Each piece of an edge as drawn, with the id of its body in the scene. */
    internal val segments: List<Pair<String, Pair<Vec3, Vec3>>> get() = scene.segments

    private val placeTree by lazy { SightTree.ofPoints(places.map { it.second }) }
    private val segmentTree by lazy { SightTree.ofPieces(segments.map { (_, ends) -> listOf(ends.first, ends.second) }) }

    /** The indices of the places [aim] draws within [reach] pixels of [pixel], and perhaps some further, in order. */
    internal fun placesNear(aim: Aim, pixel: Offset, reach: Float): IntArray = near(placeTree, aim, pixel, reach)

    /** The indices of the pieces [aim] draws within [reach] pixels of [pixel], and perhaps some further, in order. */
    internal fun segmentsNear(aim: Aim, pixel: Offset, reach: Float): IntArray = near(segmentTree, aim, pixel, reach)

    private fun near(tree: SightTree, aim: Aim, pixel: Offset, reach: Float): IntArray {
        val found = Gathered()
        work.add(tree.near(aim.rayAt(pixel), aim.widthAt(reach), found, found.stackFor(tree)))
        return found.sorted()
    }
}

/**
 * How wide [pixels] are in the model at a distance along a ray from the eye: wider the further in a perspective view,
 * the same everywhere in a parallel one. Generous, as the distance along a ray is at least the depth.
 */
internal fun Aim.widthAt(pixels: Float): SightTree.Reach {
    val perPixel = 2.0 * tan(camera.fieldOfView / 2) / size.second
    return if (camera.orthographic) {
        val width = pixels * perPixel * camera.distance
        SightTree.Reach { width }
    } else {
        SightTree.Reach { distance -> pixels * perPixel * distance }
    }
}

/** The ray from the eye through [pixel]. */
internal fun Aim.rayAt(pixel: Offset) = camera.ray(pixel.x.toDouble(), pixel.y.toDouble(), size.first, size.second)
