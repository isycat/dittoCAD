package dittocad.ui

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import kotlin.math.abs

/** What the view turns about: the middle of what is selected, or what is at the view's centre. */
enum class OrbitAbout { SELECTION, CENTRE }

/**
 * The point the view turns about, never an empty one: the middle of what is selected where [about] says so and
 * something is; otherwise where the ray through the view's centre meets the model as [aim] shows it, else the XY plane,
 * else the point of that ray nearest the model's middle.
 */
fun orbitPivot(session: Session, aim: Aim, about: OrbitAbout): Vec3 {
    val shown = session.view.shown
    val picked = highlightedFaces(session, session.view.selection).mapNotNull { key ->
        shown.bodies.firstOrNull { it.id == key.body }?.mesh?.faces?.firstOrNull { it.face == key.face }
    }.flatMap { it.positions }
    val selected = picked.takeIf { about == OrbitAbout.SELECTION && it.isNotEmpty() }?.map { Aabb(it, it) }?.reduce(Aabb::union)?.center
    val (width, height) = aim.size
    val ray = aim.camera.ray(width / 2.0, height / 2.0, width, height)
    val met = aim.picking.hitAt(ray)?.let { (_, distance) -> ray.origin + ray.direction * distance }
    val across = ray.direction.z
    val plane = (-ray.origin.z / across).takeIf { abs(across) > GRAZING && it >= ray.from }?.let { ray.origin + ray.direction * it }
    val middle = shown.bodies.map { it.body.bounds }.reduceOrNull(Aabb::union)?.center ?: Vec3.ZERO
    return selected ?: met ?: plane ?: (ray.origin + ray.direction * ((middle - ray.origin) dot ray.direction))
}

// A ray this close to running along the XY plane does not meet it within reach.
private const val GRAZING = 1e-9
