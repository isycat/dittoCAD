package dittocad.kernel.blend

import dittocad.kernel.construct.smoothAlong
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.hasBorder
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesSince
import kotlin.math.abs

/** A fillet of [edge] that ends on the [grown] faces its sides run on into smoothly, run back over it, and runs on at its [onward] ends. */
internal class GrownBack private constructor(
    private val body: Body,
    private val edge: Edge,
    private val grown: List<Face>,
    private val onward: List<Vertex>,
) {
    /** How far the ball is followed past the edge's ends: over the body, or by a B-spline's last span, whose polynomials it follows. */
    val reach: Double = body.facesOn(edge).mapNotNull { it.surface as? BSplineSurface }
        .flatMap { spline -> onward.ifEmpty { ends(edge) }.map { spline.lastSpan(it) } }
        .minOrNull() ?: body.bounds.size.length

    private fun BSplineSurface.lastSpan(end: Vertex): Double {
        val (at, other) = parameters(end.position) to parameters(ends(edge).first { it !== end }.position)
        val alongU = abs(at.x - other.x) * (knotsV.last() - knotsV.first()) > abs(at.y - other.y) * (knotsU.last() - knotsU.first())
        val (from, knots) = if (alongU) at.x to knotsU.distinct() else at.y to knotsV.distinct()
        val (border, inside) = if (from - knots.first() < knots.last() - from) knots.take(2) else knots.takeLast(2).reversed()
        val on = { t: Double -> point(if (alongU) Vec2(t, at.y) else Vec2(at.x, t)) }
        return on(border).distanceTo(on(inside))
    }

    /** The body with the B-splines beside the edge run on by [reach] past their borders. */
    fun runOn(): Body {
        val run = body.facesOn(edge).filter { it.surface is BSplineSurface }.associateWith { face ->
            val spline = face.surface as BSplineSurface
            val at = ends(edge).map { spline.parameters(it.position) }
            val on = spline.ranOn(at.map { it.x }, at.map { it.y }, reach) ?: spline
            listOf(Face(on, face.forward, face.loops, face.name, face.origins))
        }
        return if (run.isEmpty()) body else carriedBody(body, run, emptyList())
    }

    /** [tool], which empties, less what of it lies behind the [grown] faces: what it cuts ends on them. Refused where all of it does. */
    fun ended(tool: Body, tolerance: Tolerance): Body = grown.fold(tool) { left, face ->
        val name = face.name.value
        val open = when (val surface = face.surface) {
            is Plane -> left.lessPast(surface, surface.frame.z * face.outward, name, tolerance)
            else -> WholeRound.clip(left, surface, keepInside = !face.forward, name, tolerance)
        }
        open.takeIf { it.faces.isNotEmpty() }
            ?: fail(FailureKind.UNSUPPORTED_GEOMETRY, "a blend does not reach the face at its end", listOf(edge.midpoint))
    }

    /** [made] with each of the [grown] faces, joined to what grew of it, under its own name again. */
    fun named(made: Body): Body {
        val names = grown.map { it.name }.filter { made.faceCalled(it) == null }.ifEmpty { return made }
        val renamed = made.facesSince(body).mapNotNull { face ->
            val name = names.firstOrNull { it in face.origins && face.name.value.startsWith("${it.value}.") } ?: return@mapNotNull null
            face to listOf(Face(face.surface, face.forward, face.loops, name, face.origins))
        }.toMap()
        return when {
            renamed.isEmpty() -> made
            made.motion == null -> carriedBody(made, renamed, emptyList())
            else -> Body(made.faces.map { renamed[it]?.single() ?: it }, made.motion)
        }
    }

    companion object {
        /** How the fillet of [edge] of [body] ends on faces grown back; null where neither end does. */
        fun of(body: Body, edge: Edge, tolerance: Tolerance): GrownBack? {
            if (body.facesOn(edge).any { it.surface.hasBorder && it.surface !is BSplineSurface }) return null
            val growing = ends(edge).associateWith { body.growingBackAt(it, edge, tolerance) }
            val grown = growing.values.filterNotNull().distinct().ifEmpty { return null }
            return GrownBack(body, edge, grown, growing.filterValues { it == null }.keys.toList())
        }

        private fun ends(edge: Edge): List<Vertex> = listOf(edge.startVertex, edge.endVertex)

        /** The one face at [end] besides those of [edge], where one of these runs on smoothly into it and it [isBehind] the edge. */
        private fun Body.growingBackAt(end: Vertex, edge: Edge, tolerance: Tolerance): Face? {
            val sides = facesOn(edge)
            val next = facesAt[end].orEmpty().singleOrNull { it !in sides } ?: return null
            val smooth = edgesEnding(end).filter { it !== edge }.any { seam ->
                val meeting = facesOn(seam)
                next in meeting && sides.any { it in meeting && smoothAlong(seam, it, next, tolerance) }
            }
            return next.takeIf { smooth && it.isBehind(edge, tolerance) }
        }

        /**
         * Whether this face, run on, has all of [edge] on its open side. A cylinder is not run on: the ball's round lies along
         * it so nearly that the two take seconds to part, and what is left of the cutter does not end on it.
         */
        private fun Face.isBehind(edge: Edge, tolerance: Tolerance): Boolean = (surface is Plane || surface is Cone) &&
            (ends(edge).map { it.position } + edge.midpoint).all { surface.signedDistance(it) * outward >= -tolerance.linear }

        private val Face.outward: Double get() = if (forward) 1.0 else -1.0
    }
}
