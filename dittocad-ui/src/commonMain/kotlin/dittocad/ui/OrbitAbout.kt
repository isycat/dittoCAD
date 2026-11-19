package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Vec3

/** When the size handles of a selected volume or element show: always, only near the pointer, or never; the move handle always does. */
enum class HandleShow { ALWAYS, NEAR, OFF }

/** What the view turns about: the middle of what is selected, the view's own centre, or what is under the pointer. */
enum class OrbitAbout { SELECTION, CENTRE, CURSOR }

/**
 * The point the view turns about. Never a point the user did not point at or look at (reports 390 to 392); each choice
 * falls back to the next where it has nothing to turn about (owner, 2026-11-19):
 *
 * - the selection ([OrbitAbout.SELECTION]) is the middle of what is selected; with nothing selected, as the pointer;
 * - the pointer ([OrbitAbout.CURSOR]) at [at] is where its ray first meets a volume the view shows, any of them, as
 *   [aim] has them; over none, as the view's centre;
 * - the view's centre ([OrbitAbout.CENTRE]) is the camera's own target, the point it looks at and turns about already,
 *   whatever the model or the pointer.
 */
fun orbitPivot(session: Session, aim: Aim, about: OrbitAbout, at: Offset? = null): Vec3 {
    val picked = if (about == OrbitAbout.SELECTION) pickedBounds(session, session.view.selection)?.center else null
    val pointed = if (about == OrbitAbout.CENTRE) null else at
    return picked ?: pointed?.let { pointedAt(aim, it) } ?: aim.camera.target
}

/** Where the pointer at [at] first meets a volume [aim] shows; null over none. */
private fun pointedAt(aim: Aim, at: Offset): Vec3? {
    val ray = aim.camera.ray(at.x.toDouble(), at.y.toDouble(), aim.size.first, aim.size.second)
    return aim.picking.hitAt(ray)?.let { (_, distance) -> ray.origin + ray.direction * distance }
}
