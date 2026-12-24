package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.abs

internal class CylindricalSteps(private val thickness: Double, private val fit: Tolerance, private val body: Body) {
    private val triangle = 3

    fun joins(local: List<Face>, open: Set<FaceName>, nearby: (Edge) -> List<Edge>): List<Body>? {
        val walls = local.asSequence().filter { it.forward && it.surface is Cylinder && it.name !in open && it.edges.size == triangle }
        val steps = walls.mapNotNull { step(it, open) }.filter { it.reachedBy(nearby(it.foot)) }
        return steps.toList().map { it.fill() ?: return null }
    }

    private fun step(side: Face, open: Set<FaceName>): Step? {
        val foot = side.edges.singleOrNull { it.curve is Circle } ?: return null
        val top = side.edges.singleOrNull { it !== foot && it.curve !is Line } ?: return null
        val flat = kept(side, top, open)
        val slope = kept(side, foot, open)
        return if (flat?.surface is Plane && slope?.surface is Cone && slope.forward) {
            Step(side, foot, top, flat).takeIf { it.aligned(slope) }
        } else {
            null
        }
    }

    private fun kept(face: Face, edge: Edge, open: Set<FaceName>) = body.facesOn(edge).singleOrNull { it !== face && it.name !in open }

    private inner class Step(val side: Face, val foot: Edge, val top: Edge, val flat: Face) {
        private val arc = foot.curve as Circle
        private val normal = flat.normalAt(top.midpoint)
        private val axis = arc.frame.z
        private val cosine = -normal dot axis
        private val up = if (cosine > 0) axis else -axis
        private val origin = arc.frame.origin

        fun aligned(slope: Face): Boolean {
            val cone = slope.surface as Cone
            val base = slope.normalAt(foot.midpoint)
            val along = (top.midpoint - origin) dot up
            return arc.radius > thickness + fit.linear && abs(cosine) > fit.angular && along > fit.linear &&
                (axis cross cone.frame.z).length <= fit.angular && cone.frame.offAxis(origin) <= fit.linear &&
                (base dot up) < -fit.angular && (base dot normal) > fit.angular
        }

        // A strip lifted with the floor can pass too close to the top of the step.
        fun reachedBy(edges: List<Edge>) = edges.any { rim ->
            val at = rim.midpoint
            val h = (at - origin) dot up
            h > 0.0 && top.distanceTo(at) < thickness - fit.linear
        }

        fun fill(): Body? = outcomeOf {
            val r = arc.radius
            val rise = (side.bounds.size.length + 2.0 * thickness) / cosine
            val section = listOf(Vec2(r, 0.0), Vec2(r, rise), Vec2(r - thickness, rise), Vec2(r - thickness, 0.0))
            val radial = (foot.startVertex.position - origin).normalized()
            val frame = Frame(origin, radial, axis)
            val line = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
            val name = "join.${flat.name}.${side.name}"
            val piece = Solids.revolve(Profile.polygon(section), frame, line, foot.end - foot.start, name, fit).orFail()
            val on = top.midpoint - normal * thickness
            val plane = Frame.fromZ(on, normal)
            val span = piece.bounds.size.length + thickness
            val corner = on - (plane.x + plane.y) * span
            val size = Vec3(span * 2.0, span * 2.0, span)
            val clip = Solids.box(size, "$name.clip", plane.copy(origin = corner), fit).orFail()
            Booleans.intersect(piece, clip, fit).orFail()
        }.orNull()
    }
}
