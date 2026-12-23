package dittocad.kernel.blend

import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.tan

/**
 * Fillets on both edges of a step, the convex one and the concave one along either side of the face between them, too
 * large to lie side by side on that face: the two rounds run into each other instead, each still touching the face
 * beyond its own edge, and touch each other along a line on the face between, which they leave nothing of. In section
 * the round of the convex edge, the line they share and the round of the concave edge are an S.
 *
 * Both rounds touch, where they meet, the one plane or cone through that line that leans from the face between towards
 * both faces beyond. With the step's face leant so ([tilted]), each round is the ordinary fillet of its edge, and their
 * contacts on the leant face are that one line. The section is solved once, so the step is one whose section is the
 * same all along it: straight parallel edges between planes, or circles about one axis between faces turned about it.
 */
internal class RoundsAcrossSteps(private val body: Body, private val tolerance: Tolerance) {
    /** [body] with each such step's face leant, and the radius of each edge of it that takes the place of one asked. */
    class Tilted(val body: Body, val radii: Map<Edge, Double>)

    /** The step between [outer] and [inner] across [between], with its [convex] and [concave] edges, and the [lean] of its face. */
    private class Step(val convex: Edge, val concave: Edge, val outer: FaceName, val between: FaceName, val inner: FaceName, val lean: Lean)

    /** How far a step's leant face runs back from its edges. */
    private class Lean(
        /** Back along the face between from the convex edge, and from the concave one. */
        val fromConvex: Double,
        val fromConcave: Double,
        /** Back along the face beyond the convex edge, and the one beyond the concave edge. */
        val alongOuter: Double,
        val alongInner: Double,
    )

    /**
     * The body to fillet in place of [body] where rounds of [radii] pass each other on a step's face, made with cuts
     * called [name]; null where none do, or where a step's face cannot lean so.
     */
    fun tilted(radii: Map<Edge, Double>, name: String): Tilted? {
        val steps = steps(radii)
        // A face between two steps leans for one of them only.
        val faces = steps.flatMap { listOf(it.outer, it.between, it.inner) }
        if (steps.isEmpty() || faces.distinct().size != faces.size) return null
        val leant = steps.fold(body) { on, step -> lean(on, step, name) ?: return null }
        val now = radii.flatMap { (edge, radius) ->
            body.facesOn(edge).map(Face::name).let { (a, b) -> Blends.edgesBetween(leant, a, b) }.map { it to radius }
        }.toMap()
        return Tilted(leant, now)
    }

    /** The convex and the concave edge of each step where rounds of [radii] pass each other on its face. */
    fun passing(radii: Map<Edge, Double>): List<Pair<Edge, Edge>> = steps(radii).map { it.convex to it.concave }

    // Only a face with an edge asked for along either side of it can be a step's.
    private fun steps(radii: Map<Edge, Double>): List<Step> = radii.keys.flatMap { edge -> body.facesOn(edge).map { it to edge } }
        .groupBy({ it.first }, { it.second })
        .mapNotNull { (face, along) ->
            along.takeIf { it.size == 2 }?.let { (a, b) -> step(face, a, b, radii) ?: step(face, b, a, radii) }
        }

    /** The step whose convex edge is [convex] and concave edge [concave], either side of [between]; null where they are no such step. */
    private fun step(between: Face, convex: Edge, concave: Edge, radii: Map<Edge, Double>): Step? {
        val outer = body.facesOn(convex).singleOrNull { it !== between } ?: return null
        val inner = body.facesOn(concave).singleOrNull { it !== between } ?: return null
        val shaped = isConvex(convex, between, outer) && !isConvex(concave, between, inner) &&
            sameAllAlong(convex, concave, listOf(outer, between, inner))
        if (!shaped) return null
        val from = convex.midpoint
        val to = concave.curve.let { it.point(it.parameter(from)) }
        // The angle inside the solid at the convex edge, and outside it at the concave one.
        val solid = PI - angle(outer.normalAt(from), between.normalAt(from))
        val open = PI - angle(inner.normalAt(to), between.normalAt(to))
        return lean(from.distanceTo(to), solid, open, radii.getValue(convex), radii.getValue(concave))
            ?.let { Step(convex, concave, outer.name, between.name, inner.name, it) }
    }

    /**
     * How a step's face [width] wide leans for rounds of [round] and [fill] on its convex and concave edges, the angle
     * inside the solid [solid] at the one and outside it [open] at the other; null where the rounds lie side by side on
     * the face as it is, or no lean brings them together.
     */
    private fun lean(width: Double, solid: Double, open: Double, round: Double, fill: Double): Lean? {
        if (round / tan(solid / 2) + fill / tan(open / 2) <= width + tolerance.linear) return null
        // The contacts of the two rounds on a face leant by an angle meet where
        // width = round (1 + cos(solid + lean)) / sin solid + fill (1 + cos(open + lean)) / sin open.
        val constant = round / sin(solid) + fill / sin(open)
        val cosine = round / tan(solid) + fill / tan(open)
        val sine = round + fill
        val reach = (width - constant) / hypot(cosine, sine)
        val lean = reach.takeIf { it >= -1.0 && it <= 1.0 }?.let { acos(it) - atan2(sine, cosine) }
            ?.takeIf { it > tolerance.angular && it < PI - maxOf(solid, open) - tolerance.angular }
            ?: return null
        val fromConvex = round * (1 + cos(solid + lean)) / sin(solid)
        val fromConcave = width - fromConvex
        return Lean(
            fromConvex,
            fromConcave,
            alongOuter = fromConvex * sin(lean) / sin(solid + lean),
            alongInner = fromConcave * sin(lean) / sin(open + lean),
        )
    }

    /** [on] with [step]'s face leant: cut back from the convex edge and filled in from the concave one, to one face under its name. */
    private fun lean(on: Body, step: Step, name: String): Body? {
        val along = setOf(step.between)
        val lean = step.lean
        val convex = Blends.edgesBetween(on, step.outer, step.between)
        val cut = Blends.chamfer(on, convex, lean.fromConvex, name, tolerance, second = lean.alongOuter, along = along)
        val filled = (cut as? Outcome.Done)?.value?.let { made ->
            val concave = Blends.edgesBetween(made, step.between, step.inner)
            Blends.chamfer(made, concave, lean.fromConcave, name, tolerance, second = lean.alongInner, along = along)
        }
        val made = (filled as? Outcome.Done)?.value?.takeIf { it.facesCalled(step.between).isEmpty() }
        val leant = made?.faces?.singleOrNull { on.facesCalled(it.name).isEmpty() } ?: return null
        return Body(
            made.faces.map { if (it === leant) Face(it.surface, it.forward, it.loops, step.between, it.origins) else it },
            made.motion,
        )
    }

    private fun isConvex(edge: Edge, face: Face, other: Face): Boolean {
        val use = body.usesOf[edge].orEmpty().singleOrNull { it.first === face }?.second ?: return false
        val tangent = edge.curve.derivative((edge.start + edge.end) / 2)
        val outward = (if (use.forward) tangent else -tangent) cross face.normalAt(edge.midpoint)
        return (outward dot other.normalAt(edge.midpoint)) > tangent.length * tolerance.angular
    }

    /** Whether the section across [convex] and [concave] through [faces] is the same all along them, and made of straight lines. */
    private fun sameAllAlong(convex: Edge, concave: Edge, faces: List<Face>): Boolean {
        val (a, b) = convex.curve to concave.curve
        return when {
            a is Line && b is Line -> (a.direction cross b.direction).length <= tolerance.angular && faces.all { it.surface is Plane }
            a is Circle && b is Circle -> {
                val axis = a.frame.z
                (axis cross b.frame.z).length <= tolerance.angular && onAxis(b.frame.origin, a.frame.origin, axis) &&
                    faces.all { turnedAbout(it.surface, a.frame.origin, axis) }
            }
            else -> false
        }
    }

    private fun onAxis(p: Vec3, origin: Vec3, axis: Vec3): Boolean = ((p - origin) cross axis).length <= tolerance.linear

    /** Whether [surface] is turned about the axis through [origin] along [axis] with a straight line for its section. */
    private fun turnedAbout(surface: Surface, origin: Vec3, axis: Vec3): Boolean = when (surface) {
        is Plane -> (surface.frame.z cross axis).length <= tolerance.angular
        is Cylinder -> (surface.frame.z cross axis).length <= tolerance.angular && onAxis(surface.frame.origin, origin, axis)
        is Cone -> (surface.frame.z cross axis).length <= tolerance.angular && onAxis(surface.frame.origin, origin, axis)
        else -> false
    }

    private fun angle(a: Vec3, b: Vec3): Double = atan2((a cross b).length, a dot b)
}
