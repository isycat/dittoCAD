package dittocad.kernel.blend

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.NormalFoot
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.abs

/**
 * A chamfer of [distance] along a curved edge: each face is cut where its points lie at that distance from the edge in
 * the edge's normal planes, as a straight edge's and a square rim's chamfers are, and the chamfer runs straight across
 * from one cut to the other in each normal plane. Along a closed edge it is a band; along an open one it ends where the
 * faces at the edge's ends cut it.
 */
internal class ChamferBand(
    val edge: Edge,
    uses: List<Pair<Face, Coedge>>,
    val distance: Double,
    val name: String,
    private val over: ClosedFloatingPointRange<Double>?,
    private val continued: Pair<Face, BSplineSurface>?,
) {
    constructor(
        edge: Edge,
        uses: List<Pair<Face, Coedge>>,
        distance: Double,
        name: String,
        over: ClosedFloatingPointRange<Double>? = null,
    ) : this(edge, uses, distance, name, over, null)

    val first: Face = uses.single { it.second.forward }.first
    val second: Face = uses.single { !it.second.forward }.first

    /** The face's normal crossed with the way the face uses the edge points into the face. */
    private fun foot(face: Face): NormalFoot {
        val besideSpline = first.surface is BSplineSurface || second.surface is BSplineSurface
        val side = (if (face.forward) 1.0 else -1.0) * (if (face === first) 1.0 else -1.0)
        // A line runs on without end: the cut is taken about the edge, as far again past either end as the edge is long.
        val within = over ?: when {
            edge.curve is Circle && !edge.isClosed && besideSpline -> edge.start..edge.end
            edge.curve is Line -> (edge.end - edge.start).let { length -> edge.start - length..edge.end + length }
            else -> null
        }
        val support = continued?.takeIf { it.first === face }?.second ?: face.surface
        return NormalFoot(edge.curve, support, distance, side, within)
    }

    private val onFirst = foot(first)
    private val onSecond = foot(second)

    /** Where the chamfer cuts [face], one of its two. */
    fun contactOn(face: Face): Curve = if (face === first) onFirst else onSecond

    val surface = Ruled(onFirst, onSecond)

    /** Whether the edge is convex: the second face turns away from the first's side of it. */
    val convex: Boolean by lazy {
        val at = edge.curve.point(edge.start)
        ((first.normalAt(at) cross edge.curve.derivative(edge.start)) dot second.normalAt(at)) < 0.0
    }

    /** The chamfer's outward normal points towards the edge it removes, or away from the edge it fills. */
    val forward: Boolean by lazy {
        val t = edge.start
        val middle = surface.point(Vec2(t, HALF))
        ((surface.normal(Vec2(t, HALF)) dot (edge.curve.point(t) - middle)) > 0.0) == convex
    }

    /** Exact analytic revolved chamfer surface and contact circles where a closed circular edge lies between two coaxial faces. */
    private val revolved: Triple<Surface, Circle, Circle>? by lazy { coaxialBand() }

    private fun coaxialBand(): Triple<Surface, Circle, Circle>? {
        val circle = (edge.curve as? Circle)?.takeIf { edge.isClosed && continued == null } ?: return null
        val tol = Tolerance.DEFAULT
        val ok = coaxial(first.surface, circle.frame.origin, circle.frame.z, tol) &&
            coaxial(second.surface, circle.frame.origin, circle.frame.z, tol)
        return if (!ok) null else analyticBand(circle, tol)
    }

    private fun analyticBand(circle: Circle, tol: Tolerance): Triple<Surface, Circle, Circle>? {
        val axis = circle.frame.z
        val origin = circle.frame.origin
        val (p1, p2) = onFirst.point(edge.start) to onSecond.point(edge.start)
        val (z1, z2) = ((p1 - origin) dot axis) to ((p2 - origin) dot axis)
        val (r1, r2) = ((p1 - origin) - axis * z1).length to ((p2 - origin) - axis * z2).length
        val c1 = Circle(Frame(origin + axis * z1, circle.frame.x, circle.frame.y), r1)
        val c2 = Circle(Frame(origin + axis * z2, circle.frame.x, circle.frame.y), r2)
        val probe = edge.start + (edge.end - edge.start) * (HALF * HALF)
        val matches = r1 > tol.linear && r2 > tol.linear &&
            c1.point(edge.start).distanceTo(p1) <= tol.linear &&
            c2.point(edge.start).distanceTo(p2) <= tol.linear &&
            c1.point(probe).distanceTo(onFirst.point(probe)) <= tol.linear &&
            c2.point(probe).distanceTo(onSecond.point(probe)) <= tol.linear
        if (!matches) return null
        val (dz, dr) = (z2 - z1) to (r2 - r1)
        val frame = Frame(origin + axis * z1, circle.frame.x, circle.frame.y)
        val analytic: Surface = when {
            abs(dz) <= tol.linear -> Plane(frame)
            abs(dr) <= tol.linear -> Cylinder(frame, r1)
            else -> Cone(frame, r1, dr / dz)
        }
        return Triple(analytic, c1, c2)
    }

    private fun coaxial(surface: Surface, origin: Vec3, axis: Vec3, tol: Tolerance): Boolean = when (surface) {
        is Plane -> (surface.frame.z cross axis).length <= tol.angular
        is Cylinder -> (surface.frame.z cross axis).length <= tol.angular && surface.frame.offAxis(origin) <= tol.linear
        is Cone -> (surface.frame.z cross axis).length <= tol.angular && surface.frame.offAxis(origin) <= tol.linear
        is Sphere -> ((surface.frame.origin - origin) cross axis).length <= tol.linear
        is Torus -> (surface.frame.z cross axis).length <= tol.angular && surface.frame.offAxis(origin) <= tol.linear
        else -> false
    }

    /** A closed edge's cut by [curve], all the way round. */
    private fun allRound(curve: Curve): Edge {
        val vertex = Vertex(curve.point(edge.start))
        return Edge(curve, edge.start, edge.end, vertex, vertex)
    }

    private val firstRound by lazy { allRound(revolved?.second ?: onFirst) }
    private val secondRound by lazy { allRound(revolved?.third ?: onSecond) }

    /** The cut that replaces a closed edge on [face], used as the face used the edge; an open edge's cuts come from its ends. */
    fun contactUse(face: Face): Coedge? = when {
        !edge.isClosed -> null
        face === first -> Coedge(firstRound, true)
        face === second -> Coedge(secondRound, false)
        else -> null
    }

    /** The band along a closed edge. */
    val band: Face by lazy {
        val bandSurface = revolved?.first ?: surface
        val bandForward = revolved?.let { (analytic, c1, c2) ->
            val mid = (c1.point(edge.start) + c2.point(edge.start)) * HALF
            ((analytic.normal(analytic.parameters(mid)) dot (edge.curve.point(edge.start) - mid)) > 0.0) == convex
        } ?: forward
        Face(
            bandSurface,
            bandForward,
            listOf(Loop(listOf(Coedge(firstRound, false))), Loop(listOf(Coedge(secondRound, true)))),
            faceName,
        )
    }

    /** The name of the chamfer's face: the chamfer's, with the two faces it lies between. */
    val faceName: FaceName get() = FaceName(listOf(first.name.value, second.name.value).sorted().joinToString("|", "$name[", "]"))

    private companion object {
        const val HALF = 0.5
    }
}
