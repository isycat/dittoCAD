package dittocad.kernel.construct

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.abs

/**
 * A face of four edges that runs between two faces as a strip does, however a file wrote it: a fillet on a cylinder, a
 * torus or a patch. Its loop runs along [near], across [first], back along [far] and across [last]; each end lies on
 * one plane, as the arc a fillet's section is does, and its sides are its rails.
 */
internal class Strip(val face: Face, val near: Coedge, val first: Coedge, val far: Coedge, val last: Coedge) {
    val rails: List<Coedge> get() = listOf(near, far)

    val ends: List<Coedge> get() = listOf(first, last)

    companion object {
        /**
         * [face] as a strip, or null where it is none: of its four edges the two across from each other that each lie
         * on a plane are its ends. Where both pairs do, the ends are the pair of arcs of one radius, a fillet's
         * sections; null where that does not tell them apart.
         */
        fun of(face: Face, tolerance: Tolerance): Strip? {
            val uses = face.loops.singleOrNull()?.coedges?.takeIf { it.size == SIDES } ?: return null
            val use = { at: Int -> uses[at % SIDES] }
            val flat = uses.map { flatOf(it.edge, tolerance) != null }
            val turns = listOf(0, 1).filter { flat[it + 1] && flat[(it + ACROSS + 1) % SIDES] }
            val from = turns.singleOrNull() ?: turns.singleOrNull { sections(use(it + 1).edge, use(it + ACROSS + 1).edge, tolerance) }
            return from?.let { Strip(face, use(it), use(it + 1), use(it + ACROSS), use(it + ACROSS + 1)) }
        }

        /** Whether [a] and [b] are arcs of one radius, as the sections either end of a fillet are. */
        private fun sections(a: Edge, b: Edge, tolerance: Tolerance): Boolean {
            val radii = listOf(a, b).map { (it.curve as? Circle)?.radius ?: return false }
            return abs(radii.first() - radii.last()) <= tolerance.linear
        }

        private const val SIDES = 4
        private const val ACROSS = 2
    }
}

/** The plane [edge] lies on, where its curve lies on one alone: a circle's, an ellipse's, a B-spline's whose points all do. */
internal fun flatOf(edge: Edge, tolerance: Tolerance): Plane? = when (val curve = edge.curve) {
    is Circle -> Plane(curve.frame)
    is Ellipse -> Plane(curve.frame)
    is BSplineCurve -> flatThrough(curve.points, tolerance)
    else -> null
}

/** The plane through [points], where they all lie on one and not on one line. */
private fun flatThrough(points: List<Vec3>, tolerance: Tolerance): Plane? {
    val origin = points.first()
    val along = points.map { it - origin }.maxBy { it.length }
    val normal = points.map { along cross (it - origin) }.maxBy { it.length }
    if (normal.length <= tolerance.linear * along.length) return null
    val (x, z) = along.normalized() to normal.normalized()
    return Plane(Frame(origin, x, z cross x)).takeIf { plane -> points.all { abs(plane.signedDistance(it)) <= tolerance.linear } }
}
