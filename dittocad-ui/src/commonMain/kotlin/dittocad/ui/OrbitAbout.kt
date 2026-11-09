package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import kotlin.math.abs

/** When the handles of a selected volume or element show: always, only near the pointer, or never. */
enum class HandleShow { ALWAYS, NEAR, OFF }

/** What the view turns about: the middle of what is selected, what is at the view's centre, or what is under the pointer. */
enum class OrbitAbout { SELECTION, CENTRE, CURSOR }

/**
 * The point the view turns about, never an empty one: the middle of what is selected where [about] says so and
 * something is; otherwise where a ray meets the model as [aim] shows it, else the XY plane, else the point of the ray
 * nearest the model's middle. The ray is through the pointer at [at] where [about] says so, else through the view's
 * centre.
 */
fun orbitPivot(session: Session, aim: Aim, about: OrbitAbout, at: Offset? = null): Vec3 {
    val shown = session.view.shown
    val picked = highlightedFaces(session, session.view.selection).mapNotNull { key ->
        shown.bodies.firstOrNull { it.id == key.body }?.mesh?.faces?.firstOrNull { it.face == key.face }
    }.flatMap { it.positions }
    val selected = picked.takeIf { about == OrbitAbout.SELECTION && it.isNotEmpty() }?.map { Aabb(it, it) }?.reduce(Aabb::union)?.center
    val (width, height) = aim.size
    val through = at?.takeIf { about == OrbitAbout.CURSOR }?.let { it.x.toDouble() to it.y.toDouble() } ?: (width / 2.0 to height / 2.0)
    val ray = aim.camera.ray(through.first, through.second, width, height)
    val met = aim.picking.hitAt(ray)?.let { (_, distance) -> ray.origin + ray.direction * distance }
    // The first of the XY, XZ and YZ planes the view's centre meets.
    val plane = listOf(Vec3.Z, Vec3.Y, Vec3.X).mapNotNull { normal ->
        val across = ray.direction dot normal
        (-(ray.origin dot normal) / across).takeIf { abs(across) > GRAZING && it >= ray.from }
    }.minOrNull()?.let { ray.origin + ray.direction * it }
    val middle = shown.bodies.map { it.body.bounds }.reduceOrNull(Aabb::union)?.center ?: Vec3.ZERO
    return selected ?: met ?: plane ?: (ray.origin + ray.direction * ((middle - ray.origin) dot ray.direction))
}

// A ray this close to running along the XY plane does not meet it within reach.
private const val GRAZING = 1e-9
