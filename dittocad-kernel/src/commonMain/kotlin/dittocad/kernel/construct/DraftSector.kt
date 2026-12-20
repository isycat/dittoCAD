package dittocad.kernel.construct

import dittocad.kernel.blend.closedLoop
import dittocad.kernel.construct.ChamferSector.Span
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.over
import dittocad.kernel.topology.withLoops
import kotlin.math.abs
import kotlin.math.sqrt

// When a drafted bevel reaches the opposite bevel before the cylindrical tip, the two cones meet on a circle.
internal class DraftSector(private val body: Body, asked: Tolerance, private val adjacent: (Edge) -> List<Face> = body::facesOn) {
    private val fit by lazy { asked.over(body) }
    private val sectors by lazy { ChamferSector(body, fit, adjacent) }
    private val edges by lazy { SectorEdges(body, fit, adjacent) }

    fun drafted(face: Face, angle: Double, neutral: Frame): Body? {
        val cone = face.surface as? Cone ?: return null
        if ((cone.frame.z cross neutral.z).length > fit.angular) return null
        val front = sectors.span(face) ?: return null
        if (!front.flat.face.surface.coincidesWith(Plane(neutral), fit, front.flat.edge.midpoint)) return null
        return outcomeOf {
            val move = DraftMove(setOf(face.name), angle, neutral, fit)
            val target = move.surfaceOf(face) as? Cone ?: return@outcomeOf null
            Sector(face, front, target).drafted()
        }.orNull()
    }

    private class Wall(val old: Face, val new: Face, val upper: Edge, val lower: Edge, val point: Vertex)

    private class Flank(val face: Face, val top: Vertex, val bottom: Vertex, val gone: Set<Edge>)

    private inner class Sector(val face: Face, val front: Span, val target: Cone) {
        private val axis = target.frame.z
        private val tip = front.tip.face
        private val origin = front.frame.origin

        fun drafted(): Body? {
            val around = edges.around(tip) ?: return null
            val opposite = around.singleOrNull { it.face !== face && it.face.surface is Cone }?.face ?: return null
            val back = sectors.span(opposite) ?: return null
            val walls = front.sides.map { it.face }.toSet()
            val bounded = back.tip.face === tip && walls == back.sides.map { it.face }.toSet()
            val sides = around.filter { it.face in walls }
            return if (bounded && sides.size + 2 == around.size) meeting(opposite, back, sides) else null
        }

        private fun meeting(opposite: Face, back: Span, sides: List<SectorSide>): Body? {
            val far = opposite.surface as Cone
            val length = (origin - back.frame.origin) dot axis
            val rate = far.slope * (axis dot far.frame.z)
            if (rate <= fit.angular || target.slope >= -fit.angular || length <= fit.linear) return null
            val base = (back.flat.edge.curve as Circle).radius
            val inset = (target.radius - target.slope * length - base) / (rate - target.slope)
            val radius = base + rate * inset
            if (radius >= front.radius - fit.linear || radius <= maxOf(target.radius, base) + fit.linear) return null
            val centre = back.frame.origin + axis * inset
            val circle = Circle(target.frame.copy(origin = centre), radius)
            return joined(opposite, back, sides, circle)
        }

        private fun joined(opposite: Face, back: Span, sides: List<SectorSide>, circle: Circle): Body? {
            val walls = sides.map { wall(it, back, opposite, circle) ?: return null }
            val across = edges.borders.between(circle, walls.first().point, walls.last().point)?.edge ?: return null
            val frontLoop = closedLoop(walls.map { it.upper } + front.flat.edge + across, target, true)
            val rearLoop = closedLoop(walls.map { it.lower } + back.flat.edge + across, opposite.surface, true)
            val turned = Face(target, true, listOf(frontLoop), face.name, face.origins)
            val ends = mapOf(face to listOf(turned), opposite to listOf(opposite.withLoops(listOf(rearLoop))))
            val flanks = walls.associate { it.old to listOf(it.new) }
            return edges.built(ends + flanks + (tip to emptyList()), emptyList())
        }

        private fun wall(side: SectorSide, back: Span, opposite: Face, circle: Circle): Wall? {
            val line = side.edge.curve as? Line ?: return null
            if ((line.direction cross axis).length > fit.angular) return null
            val flank = flank(side, back) ?: return null
            return contact(side, circle, flank.top, flank.bottom)?.let { cut(flank, opposite.surface as Cone, it) }
        }

        private fun flank(side: SectorSide, back: Span): Flank? {
            val old = side.face
            val a = front.sides.single { it.face === old }.edge
            val b = back.sides.single { it.face === old }.edge
            val top = edges.shared(a, front.flat.edge) ?: return null
            val bottom = edges.shared(b, back.flat.edge) ?: return null
            return Flank(old, top, bottom, setOf(a, b, side.edge))
        }

        private fun cut(flank: Flank, far: Cone, point: Vertex): Wall? {
            val upper = trim(target, flank.face, flank.top, point) ?: return null
            val lower = trim(far, flank.face, point, flank.bottom) ?: return null
            val next = edges.change(flank.face, flank.gone, listOf(upper, lower))
            return next?.let { Wall(flank.face, it, upper, lower, point) }
        }

        private fun trim(cone: Cone, wall: Face, a: Vertex, b: Vertex): Edge? {
            val curve = edges.borders.crossing(cone, wall.surface, a, b) ?: return null
            return edges.borders.between(curve, a, b)?.edge
        }

        // All three contacts must be on the same side of the line of centres.
        private fun contact(side: SectorSide, circle: Circle, a: Vertex, b: Vertex): Vertex? {
            val wall = side.face.surface as Cylinder
            val centre = circle.frame.origin
            val offset = wall.frame.origin - centre
            val across = offset - axis * (offset dot axis)
            val distance = across.length
            if (distance <= fit.linear) return null
            val along = across / distance
            val normal = axis cross along
            fun branch(point: Vec3) = normal dot (point - centre)
            val start = branch(side.edge.midpoint)
            if (start * branch(a.position) <= 0.0 || start * branch(b.position) <= 0.0) return null
            val radius = circle.radius
            val foot = (distance * distance + (radius - wall.radius) * (radius + wall.radius)) / (2 * distance)
            val width = (radius - foot) * (radius + foot)
            return if (width > fit.linear * fit.linear) {
                val height = if (start > 0) sqrt(width) else -sqrt(width)
                Vertex(centre + along * foot + normal * height)
            } else {
                null
            }
        }
    }
}
