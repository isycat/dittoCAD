package dittocad.ui

import androidx.compose.ui.graphics.Color
import dittocad.kernel.math.Vec3
import dittocad.viewport.Scene
import kotlin.math.abs

/**
 * A plane through the model's origin, named by the two axes it holds, [across] and [up], with the [normal] square to
 * it, drawn in the colour of that axis, as the view cube draws it.
 */
enum class OriginPlane(val normal: Vec3, val across: Vec3, val up: Vec3, val colour: Color) {
    XY(Vec3.Z, Vec3.X, Vec3.Y, Z_AXIS),
    XZ(Vec3.Y, Vec3.X, Vec3.Z, Y_AXIS),
    YZ(Vec3.X, Vec3.Y, Vec3.Z, X_AXIS),
    ;

    /** Its corners, [half] out from the origin along each of its axes, round in order. */
    fun corners(half: Double): List<Vec3> = listOf(across + up, -across + up, -across - up, across - up).map { it * half }

    /** Whether [point], on the plane, lies within [half] of the origin along each of its axes. */
    fun holds(point: Vec3, half: Double): Boolean = abs(point dot across) <= half && abs(point dot up) <= half

    /** Its square out from the origin [size] along each of its axes, their way, round in order: the three apart, a corner. */
    fun square(size: Double): List<Vec3> = listOf(Vec3.ZERO, across * size, (across + up) * size, up * size)

    /** Whether [point], on the plane, lies in its [square] of [size]. */
    fun inSquare(point: Vec3, size: Double): Boolean = (point dot across) in 0.0..size && (point dot up) in 0.0..size
}

/** How far out from the origin the planes are drawn: past every body of [scene] by a margin, and never too small to see. */
fun originPlanesHalf(scene: Scene): Double = scene.bodies.map { it.body.bounds }.flatMap { listOf(it.min, it.max) }
    .maxOfOrNull { maxOf(abs(it.x), abs(it.y), abs(it.z)) }
    ?.let { it * PLANE_MARGIN }
    ?.coerceAtLeast(PLANE_LEAST) ?: PLANE_LEAST

// The planes reach this share past the farthest body, and at least this many millimetres.
private const val PLANE_MARGIN = 1.2
private const val PLANE_LEAST = 20.0
