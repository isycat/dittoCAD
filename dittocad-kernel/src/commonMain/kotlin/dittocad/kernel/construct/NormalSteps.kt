package dittocad.kernel.construct

import dittocad.kernel.boolean.Simplifier
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.asCubic
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.over
import dittocad.kernel.topology.spanAlong
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

internal class NormalSteps(
    private val body: Body,
    private val face: Face,
    asked: Tolerance,
    private val made: Tolerance = asked,
    /** Whether walls stand on the edges where the face meets another at an angle too, as where that one falls away from it. */
    private val everyEdge: Boolean = false,
    private val neighbours: (Edge) -> List<Face> = body::facesOn,
) {
    private val tolerance = asked.over(body)

    fun moved(distance: Double): Body? {
        val advance = if (face.forward) distance else -distance
        val landing = offset(advance) ?: return null
        val uses = boundary(distance) ?: return null
        val rails = uses.map { it.startVertex }.distinct().associateWith { rail(it, distance) }
        return joined(landing, uses, rails, advance)
    }

    private fun joined(landing: Surface, uses: List<Coedge>, rails: Map<Vertex, Edge>, advance: Double): Body? {
        val sheets = (landing as? OffsetSurface)?.let { SplineSheets(it, tolerance, made) }
        if (sheets != null && !sheets.regular()) return null
        val sides = uses.associateWith { use -> strip(use, rails, advance, sheets) ?: ruled(use, rails, landing) ?: return null }
        val loops = face.loops.map { loop -> Loop(loop.coedges.map { sides.getValue(it).top }) }
        val cap = Face(landing, face.forward, loops, face.name, face.origins)
        val panels = sides.values.mapIndexed { index, side -> side.panel(FaceName("${face.name.value}~step$index"), rails) }
        // Join strips on the same surface but keep each arc shared with an unchanged neighbour.
        val walls = if (sheets == null) Simplifier(tolerance).mergeFaces(panels) else panels
        return CrossingWalls(body, face, tolerance).join(listOf(cap), walls, emptyMap(), (advance > 0.0) == face.forward)
    }

    fun offset(advance: Double): Surface? = when (val surface = face.surface) {
        is BSplineSurface -> OffsetSurface(surface, advance)
        is Sphere -> surface.copy(radius = surface.radius + advance).takeIf { it.radius > tolerance.linear }
        is Cylinder -> surface.copy(radius = surface.radius + advance).takeIf { it.radius > tolerance.linear }
        is Cone -> surface.copy(radius = surface.radius + advance * hypot(1.0, surface.slope))
        is Torus -> surface.copy(minor = surface.minor + advance).takeIf {
            it.minor > tolerance.linear && it.major - maxOf(it.minor, surface.minor) * steepest(surface) > tolerance.linear
        }
        else -> null
    }

    /** The most the face's normal leans square to the axis of [torus], from none to one: it comes nearest the axis there once offset. */
    private fun steepest(torus: Torus): Double {
        val heights = face.spanAlong(torus.frame.z) ?: return 1.0
        val lowest = (torus.frame.origin dot torus.frame.z).let { it.coerceIn(heights) - it } / torus.minor
        return sqrt((1.0 - lowest * lowest).coerceAtLeast(0.0))
    }

    private fun boundary(distance: Double): List<Coedge>? {
        if (abs(distance) <= tolerance.linear || face.edges.isEmpty()) return null
        val uses = face.loops.flatMap { it.coedges }
        return uses.takeIf { uses.size == face.edges.size && (everyEdge || uses.all { smooth(it.edge) }) }
    }

    private fun smooth(edge: Edge): Boolean {
        val other = neighbours(edge).singleOrNull { it !== face } ?: return false
        return smoothAlong(edge, face, other, tolerance)
    }

    private fun rail(v: Vertex, distance: Double): Edge = rail(v, face.normalAt(v.position) * distance).edge

    fun strip(use: Coedge, rails: Map<Vertex, Edge>, advance: Double, sheets: SplineSheets?): Strip? {
        val edge = use.edge
        val a = rails.getValue(edge.startVertex)
        val b = rails.getValue(edge.endVertex)
        if (sheets != null) {
            return sheets.strip(edge, a.endVertex, b.endVertex)?.let { (rim, surface) ->
                Strip(use, Coedge(rim, use.forward), surface, use.forward)
            }
        }
        val (rim, surface) = when (val curve = edge.curve) {
            is Circle -> circular(curve, advance)
            is Line -> straight(curve, a, b)
            else -> null
        } ?: return null
        return standing(use, Edge(rim, edge.start, edge.end, a.endVertex, b.endVertex), surface)
    }

    /** The wall over an edge that is no circle or line: along the face's normals from the edge itself up to the face offset, [landing]. */
    private fun ruled(use: Coedge, rails: Map<Vertex, Edge>, landing: Surface): Strip? {
        val edge = use.edge
        val curve = when (val drawn = edge.curve) {
            is Ellipse, is BSplineCurve -> drawn
            is Circle, is Line -> return null
            // A traced curve is searched for at each point asked: the wall runs along a spline through it.
            else -> drawn.asCubic(edge.start, edge.end, tolerance.linear)
        }
        if (landing is OffsetSurface) return null
        val rim = ContactCurve(curve, landing)
        val top = Edge(rim, edge.start, edge.end, rails.getValue(edge.startVertex).endVertex, rails.getValue(edge.endVertex).endVertex)
        return standing(use, top, Ruled(curve, rim, edge.start..edge.end))
    }

    private fun standing(use: Coedge, top: Edge, surface: Surface): Strip {
        val edge = use.edge
        val tangent = edge.curve.derivative((edge.start + edge.end) / 2)
        val outward = tangent cross (top.midpoint - edge.midpoint)
        val normal = surface.normal(surface.parameters(edge.midpoint))
        return Strip(use, Coedge(top, use.forward), surface, ((normal dot outward) > 0.0) == use.forward)
    }

    /** The circle [curve], an edge of the face, where the face offset by [advance] has it, and the surface swept between. */
    fun circular(curve: Circle, advance: Double): Pair<Circle, Surface>? {
        val shift = shift(curve, advance) ?: return null
        if (curve.radius + shift.across <= tolerance.linear) return null
        return shift.lift(curve) to shift.swept(curve)
    }

    private fun straight(curve: Line, a: Edge, b: Edge): Pair<Line, Plane>? {
        val shift = a.endVertex.position - a.startVertex.position
        if (shift.distanceTo(b.endVertex.position - b.startVertex.position) > tolerance.linear) return null
        if (face.surface !is Cone && face.surface !is Cylinder) return null
        val axis = curve.direction cross shift
        return if (axis.length > tolerance.angular * shift.length) {
            curve.copy(origin = curve.origin + shift) to Plane(Frame.fromZ(curve.origin, axis))
        } else {
            null
        }
    }

    private fun coaxial(frame: Frame, circle: Circle) =
        (circle.frame.z cross frame.z).length <= tolerance.angular && frame.offAxis(circle.frame.origin) <= tolerance.linear

    private fun components(height: Double, radius: Double, size: Double, advance: Double): Shift {
        fun component(value: Double) = if (abs(value) <= size * tolerance.angular) 0.0 else value * advance / size
        return Shift(component(height), component(radius))
    }

    // The normals round a latitude turn with it. Their axial and radial components stay constant.
    private fun shift(circle: Circle, advance: Double): Shift? {
        val axis = circle.frame.z
        val centre = circle.frame.origin
        return when (val surface = face.surface) {
            is Sphere -> {
                if (circle.frame.offAxis(surface.frame.origin) > tolerance.linear) return null
                val height = (centre - surface.frame.origin) dot axis
                components(height, circle.radius, surface.radius, advance)
            }
            is Cylinder -> Shift(0.0, advance).takeIf { coaxial(surface.frame, circle) }
            is Cone -> {
                if (!coaxial(surface.frame, circle)) return null
                val across = advance / hypot(1.0, surface.slope)
                Shift(-surface.slope * across * (axis dot surface.frame.z), across)
            }
            is Torus -> {
                val frame = surface.frame
                val delta = centre - frame.origin
                when {
                    coaxial(frame, circle) -> components(delta dot axis, circle.radius - surface.major, surface.minor, advance)
                    abs(delta.length - surface.major) <= tolerance.linear && abs(delta dot frame.z) <= tolerance.linear &&
                        abs(axis dot frame.z) <= tolerance.angular && abs(delta dot axis) <= tolerance.linear -> Shift(0.0, advance)
                    else -> null
                }
            }
            else -> null
        }
    }

    private class Shift(val along: Double, val across: Double) {
        fun lift(circle: Circle) = Circle(circle.frame.copy(origin = circle.frame.origin + circle.frame.z * along), circle.radius + across)

        fun swept(circle: Circle): Surface = when {
            along == 0.0 -> Plane(circle.frame)
            across == 0.0 -> Cylinder(circle.frame, circle.radius)
            else -> Cone(circle.frame, circle.radius, across / along)
        }
    }

    companion object {
        /** The straight edge from [v] by [delta]. */
        fun rail(v: Vertex, delta: Vec3): Coedge =
            Coedge(Edge(Line(v.position, delta.normalized()), 0.0, delta.length, v, Vertex(v.position + delta)), true)
    }

    class Strip(val base: Coedge, val top: Coedge, val surface: Surface, val forward: Boolean) {
        fun panel(name: FaceName, rails: Map<Vertex, Edge>): Face {
            val loops = if (base.edge.isClosed) {
                listOf(Loop(listOf(base)), Loop(listOf(top.reversed())))
            } else {
                val end = Coedge(rails.getValue(base.endVertex), true)
                val start = Coedge(rails.getValue(base.startVertex), false)
                listOf(Loop(listOf(base, end, top.reversed(), start)))
            }
            return Face(surface, forward, loops, name)
        }
    }
}
