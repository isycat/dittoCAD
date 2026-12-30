package dittocad.kernel.blend

import dittocad.kernel.construct.SurfaceMove
import dittocad.kernel.construct.smoothAlong
import dittocad.kernel.diagnostics.tried
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import kotlin.math.abs

// Keep the radial ends of a rim only where the new cutter stops in the same planes.
internal class GroovedRails(private val full: Body, private val band: Face, private val fit: Tolerance) {
    private val rails = mutableMapOf<Edge, Curve>()
    private val ends = mutableMapOf<Vertex, Vec3>()
    private val caps = mutableListOf<Vec3>()

    fun follow(from: Body, edge: Edge, first: Double, value: Double): SurfaceMove? = tried {
        val uses = from.usesOf.getValue(edge)
        val walls = uses.single { it.second.forward }.first to uses.single { !it.second.forward }.first
        fun roll(radius: Double) = VaryingSection.rolled(edge, walls, radius, band.name.value, fit)
        val was = roll(first) ?: return@tried null
        val next = roll(value) ?: return@tried null
        if (!was.surface.coincidesWith(band.surface, fit, edge.midpoint)) return@tried null
        val torus = next.surface as? Torus ?: return@tried null
        if (torus.major <= torus.minor || !band.edges.all { follows(it, was, next) }) return@tried null
        if (ends.isEmpty() || !stopsAtCaps(from, next)) return@tried null
        RailMove(band, torus, value - first, rails, ends)
    }

    private fun follows(edge: Edge, was: VaryingSection, next: VaryingSection): Boolean {
        val side = full.facesOn(edge).singleOrNull { it !== band } ?: return false
        val arc = edge.curve as? Circle
        val plane = side.surface as? Plane
        return when {
            smoothAlong(edge, band, side, fit) -> contact(edge, side, was, next)
            plane != null && arc != null -> abs(arc.radius - was.size) > fit.linear || cap(edge, arc, plane, next)
            else -> edge.curve is IntersectionCurve && (side.surface is Plane || side.surface is Cylinder)
        }
    }

    private fun contact(edge: Edge, side: Face, was: VaryingSection, next: VaryingSection): Boolean = tried {
        val wall = listOf(was.first, was.second).singleOrNull { it.name == side.name && it.surface == side.surface }
            ?: return@tried false
        val old = if (wall === was.first) was.onFirst else was.onSecond
        if (!old.coincidesWith(edge.curve, fit)) return@tried false
        val curve = if (wall === was.first) next.onFirst else next.onSecond
        rails[edge] = curve
        listOf(edge.startVertex, edge.endVertex).all { v ->
            val p = curve.point(curve.parameter(v.position))
            val held = full.facesAt.getValue(v).all { face ->
                val surface = if (face === band) next.surface else face.surface
                abs(surface.signedDistance(p)) <= fit.linear
            }
            held && ends.getOrPut(v) { p }.distanceTo(p) <= fit.linear
        }
    } == true

    private fun cap(edge: Edge, arc: Circle, plane: Plane, next: VaryingSection): Boolean = tried {
        val path = next.path as? Circle ?: return@tried false
        val angle = path.parameter(arc.frame.origin)
        val centre = path.point(angle)
        if ((plane.frame.z cross arc.frame.z).length > fit.angular) return@tried false
        if ((path.derivative(angle).normalized() cross arc.frame.z).length > fit.angular) return@tried false
        if (abs(plane.signedDistance(centre)) > fit.linear) return@tried false
        rails[edge] = Circle(arc.frame.copy(origin = centre), next.size)
        caps += centre
        true
    } == true

    private fun stopsAtCaps(from: Body, section: VaryingSection): Boolean = tried {
        if (caps.isEmpty()) return@tried true
        val wedge = varyingWedge(section.edge, section.first, section.second, section)
        val chain = listOf(wedge)
        val pieces = listOf(section)
        val vertices = listOf(wedge.edge.startVertex, wedge.edge.endVertex)
        if (vertices.any { endWalls(from, wedge, it, fit).isNotEmpty() || !runsOut(from, wedge, it, fit) }) return@tried false
        val past = endsPast(chain, pieces) { piece, end -> metAgain(from, piece, end, fit) ?: piece.size }
        val span = endedOnRounds(from, chain, pieces, past, fit)
        val stops = listOf(span.first, span.second).map(section.path::point)
        caps.size == stops.size && caps.map { p ->
            stops.singleOrNull { p.distanceTo(it) <= fit.linear } ?: return@tried false
        }.distinct().size == stops.size
    } == true

    companion object {
        fun applies(from: Body, edge: Edge, band: Face): Boolean {
            if (edge.curve !is Circle || !band.forward || band.loops.size != 1) return false
            val walls = from.facesOn(edge)
            return walls.any { it.surface is Cylinder } && walls.any { it.surface is Plane || it.surface is Cone }
        }
    }
}
