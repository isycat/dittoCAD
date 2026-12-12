package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.viewport.Camera
import dittocad.viewport.Ray
import dittocad.viewport.depthOf
import dittocad.viewport.lookingAt
import kotlin.math.abs

/** When the size handles of a selected volume or element show: always, only near the pointer, or never; the move handle always does. */
enum class HandleShow { ALWAYS, NEAR, OFF }

/** What the view turns about: the middle of what is selected, the view's own centre, or what is under the pointer. */
enum class OrbitAbout { SELECTION, CENTRE, CURSOR }

/**
 * The point the view turns about. Never a point the user did not point at or look at (reports 390 to 392); each choice
 * falls back to the next where it has nothing to turn about (owner, 2026-11-19). It is looked for once, as a turn starts,
 * and kept for the whole turn ([PartView.pivotsFound] counts the looks):
 *
 * - the selection ([OrbitAbout.SELECTION]) is the middle of what is selected; with nothing selected, as the pointer;
 * - the pointer ([OrbitAbout.CURSOR]) at [at] is where its ray first meets a volume the view shows, any of them, as
 *   [aim] has them; over none, whichever is drawn nearer the pointer of the model's nearest point ([Pickables.nearestDrawnTo]
 *   in [pickables], owner 2026-11-24) and the origin of what is opened, the world's, an assembly's or a part's, where
 *   it is in view (owner, 2026-11-26): the view turns about the world's vertical through it, as a turntable, never
 *   rolled; with neither, as the view's centre;
 * - the view's centre ([OrbitAbout.CENTRE]) is the camera's own target, the point it looks at and turns about already,
 *   whatever the model or the pointer.
 */
fun orbitPivot(session: Session, aim: Aim, pickables: Pickables, about: OrbitAbout, at: Offset? = null): Vec3 {
    session.view.pivotsFound++
    val picked = if (about == OrbitAbout.SELECTION) pickedBounds(session, session.view.selection)?.center else null
    val pointed = if (about == OrbitAbout.CENTRE) null else at
    return picked ?: pointed?.let { pointedAt(aim, it) ?: nearestOrOrigin(aim, pickables, it) } ?: aim.camera.target
}

/**
 * Of the model's point drawn nearest [at] and the origin of what is opened where it is in view, the one drawn nearer
 * [at]: the model's search goes only as far as the origin is drawn, so it never looks past it. Null with neither.
 */
private fun nearestOrOrigin(aim: Aim, pickables: Pickables, at: Offset): Vec3? {
    val origin = originInView(aim)?.let { (it - at).getDistance().toDouble() }
    return pickables.nearestDrawnTo(at, aim, nearerThan = origin ?: Double.POSITIVE_INFINITY) ?: origin?.let { Vec3.ZERO }
}

/**
 * Where [aim] draws the origin of what is opened, within its image: the origin of the frame the model is drawn in,
 * whatever that is; null out of view. One point put on the screen.
 */
private fun originInView(aim: Aim): Offset? = aim.camera.project(Vec3.ZERO, aim.size.first, aim.size.second)?.pixel
    ?.takeIf { it.x in 0.0..aim.size.first.toDouble() && it.y in 0.0..aim.size.second.toDouble() }
    ?.let { Offset(it.x.toFloat(), it.y.toFloat()) }

/** Where the pointer at [at] first meets a volume [aim] shows; null over none. */
private fun pointedAt(aim: Aim, at: Offset): Vec3? {
    val ray = aim.camera.ray(at.x.toDouble(), at.y.toDouble(), aim.size.first, aim.size.second)
    return aim.picking.hitAt(ray)?.let { (_, distance) -> ray.origin + ray.direction * distance }
}

/**
 * What the view shows under pixel [at]: where its ray first meets a volume, else where it meets the world's ground (the
 * plane the grid lies on), the model drawn from where [session]'s view stands; null over neither. The view's centre
 * falls back to it only with no volume shown ([viewCentre]); pans and zooms go by [viewPointAt].
 */
internal fun lookedAt(session: Session, aim: Aim, at: Offset): Vec3? {
    val ray = aim.camera.ray(at.x.toDouble(), at.y.toDouble(), aim.size.first, aim.size.second)
    aim.picking.hitAt(ray)?.let { (_, along) -> return ray.origin + ray.direction * along }
    return groundAlong(session.viewFrame(), ray)
}

/** Where [ray], in the frame the model is drawn in, carried into the world by [frame], meets the world's ground; null where it never does. */
internal fun groundAlong(frame: Transform, ray: Ray): Vec3? {
    val (origin, direction) = frame.point(ray.origin) to frame.direction(ray.direction)
    val along = direction.z.takeIf { abs(it) > GRAZING }?.let { -origin.z / it }?.takeIf { it >= ray.from } ?: return null
    return ray.origin + ray.direction * along
}

/**
 * The view's camera, as it is, looking at what is at the middle of the view ([Camera.lookingAt]): its target is what is
 * there, not a point a pan, a zoom or a turn left behind. Over nothing at all it is left as it is.
 */
internal fun Session.lookingAtMiddle(aim: Aim) {
    viewCentre(aim)?.let { view.camera = view.camera.lookingAt(it) }
}

/**
 * What the middle of the view looks at, which it turns about: a volume there; else the point along its line of sight
 * nearest the middle of the volumes shown; else, with none shown, the ground. Geometry always comes before the grid
 * (owner, 2026-11-25): with the model drawn, the far ground behind the middle never sets the view's centre.
 */
internal fun Session.viewCentre(aim: Aim): Vec3? {
    val middle = Offset(aim.size.first / 2f, aim.size.second / 2f)
    // One ray: past the volumes it missed, only the ground is left to meet, which asks the picking nothing.
    return pointedAt(aim, middle) ?: nearestShownAlong(aim, middle)
        ?: groundAlong(viewFrame(), aim.camera.ray(middle.x.toDouble(), middle.y.toDouble(), aim.size.first, aim.size.second))
}

/**
 * Where a pan grabs and a wheel zooms towards with the pointer at [at]: the volume under it; else its ray at the depth of
 * the view's centre ([viewCentre], or [centre] where it is known already), never the far ground under it while the model
 * is drawn; null with nothing at all.
 */
internal fun Session.viewPointAt(aim: Aim, at: Offset, centre: () -> Vec3? = { viewCentre(aim) }): Vec3? {
    pointedAt(aim, at)?.let { return it }
    val depth = centre()?.let(aim.camera::depthOf) ?: return null
    val ray = aim.camera.ray(at.x.toDouble(), at.y.toDouble(), aim.size.first, aim.size.second)
    val from = aim.camera.depthOf(ray.origin)
    val along = aim.camera.depthOf(ray.origin + ray.direction) - from
    return ray.origin + ray.direction * ((depth - from) / along)
}

/** The point on the ray through [at] nearest the middle of the volumes [aim] shows; null where none are shown. */
private fun nearestShownAlong(aim: Aim, at: Offset): Vec3? {
    val middle = aim.scene.box?.center ?: return null
    val ray = aim.camera.ray(at.x.toDouble(), at.y.toDouble(), aim.size.first, aim.size.second)
    val along = ((middle - ray.origin) dot ray.direction) / (ray.direction dot ray.direction)
    return ray.origin + ray.direction * along.coerceAtLeast(ray.from)
}

// How near level a line of sight may run and still meet the ground.
private const val GRAZING = 1e-9
