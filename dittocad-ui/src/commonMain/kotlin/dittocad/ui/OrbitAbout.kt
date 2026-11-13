package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import kotlin.math.abs

/** When the size handles of a selected volume or element show: always, only near the pointer, or never; the move handle always does. */
enum class HandleShow { ALWAYS, NEAR, OFF }

/** What the view turns about: the middle of what is selected, the view's own centre, or what is under the pointer. */
enum class OrbitAbout { SELECTION, CENTRE, CURSOR }

/**
 * The point the view turns about. Never a point the user did not point at or look at:
 *
 * - the view's centre ([OrbitAbout.CENTRE]) is the camera's own target, the point it looks at and turns about already,
 *   whatever the model or the pointer;
 * - the selection ([OrbitAbout.SELECTION]) is the middle of what is selected, and with nothing selected the view's
 *   centre;
 * - the pointer ([OrbitAbout.CURSOR]) at [at] is where its ray first meets a volume the view shows, any of them, as
 *   [aim] has them; over none, where it meets the ground the grid lies on, the XY plane, and no other plane; and over
 *   neither, as towards the sky, the point under the pointer as far off as the view's centre is.
 */
fun orbitPivot(session: Session, aim: Aim, about: OrbitAbout, at: Offset? = null): Vec3 {
    val camera = aim.camera
    val pointed = at?.takeIf { about == OrbitAbout.CURSOR }
    if (pointed == null) {
        val picked = if (about == OrbitAbout.SELECTION) pickedPoints(session, session.view.selection) else emptyList()
        return picked.takeIf { it.isNotEmpty() }?.map { Aabb(it, it) }?.reduce(Aabb::union)?.center ?: camera.target
    }
    val (width, height) = aim.size
    val ray = camera.ray(pointed.x.toDouble(), pointed.y.toDouble(), width, height)
    aim.picking.hitAt(ray)?.let { (_, distance) -> return ray.origin + ray.direction * distance }
    val down = ray.direction.z
    val ground = (-ray.origin.z / down).takeIf { abs(down) > GRAZING && it >= ray.from && it.isFinite() }
    // As far along the pointer's ray as the view's centre lies from the eye, along the way the view looks.
    val level = ((camera.target - ray.origin) dot camera.facing) / (ray.direction dot camera.facing)
    return ray.origin + ray.direction * (ground ?: level)
}

// A ray this close to running along the ground does not meet it within reach.
private const val GRAZING = 1e-9
