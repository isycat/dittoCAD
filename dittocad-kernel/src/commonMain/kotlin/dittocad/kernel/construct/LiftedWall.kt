package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Frame
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.abs

// From the hollow towards the opening the neighbouring walls go on, except where they meet it smoothly.
internal class LiftedWall(
    private val floor: Face,
    private val core: Body,
    private val slot: Face,
    private val name: String,
    private val fit: Tolerance,
    private val neighbours: (Edge) -> List<Face> = core::facesOn,
) {
    private val cap = slot.surface as Plane
    private val lower = floor.loops.single()
    private val edges = lower.coedges
    private val normal = floor.normalAt(edges.first().edge.midpoint)
    private val sides = edges.map(::wall)
    private val guides = WallGuides(cap, fit, slot.name)

    private fun next(i: Int) = (i + 1) % edges.size

    private fun previous(i: Int) = (i + edges.lastIndex) % edges.size

    private fun wall(use: Coedge): Surface {
        val edge = use.edge
        val beside = neighbours(edge).singleOrNull { it !== floor } ?: refuse()
        val support = beside.surface
        if (support !is Plane && support !is Cylinder) refuse()
        val tangent = (normal dot beside.normalAt(edge.midpoint)) >= 1 - fit.angular
        if (!tangent) return support
        val chord = use.endVertex.position - use.startVertex.position
        if (edge.curve !is Line || chord.length <= fit.linear) refuse()
        return Plane(Frame(use.startVertex.position, chord.normalized(), normal))
    }

    private fun rising(i: Int): Coedge {
        val a = sides[previous(i)]
        val b = sides[i]
        val vertex = edges[i].startVertex
        val guide = core.facesAt[vertex].orEmpty()
            .flatMapTo(LinkedHashSet()) { it.edges }
            .filter { it.startVertex === vertex || it.endVertex === vertex }
            .singleOrNull { edge ->
                val faces = neighbours(edge)
                faces.any { it.surface === a } && faces.any { it.surface === b }
            }?.curve ?: guides.between(a, b)
        return guides.up(guide, vertex)
    }

    fun tool(): Body? {
        val initial = edges.indices.map(::rising)
        val ends = edges.indices.filter { turned(initial[it], initial[next(it)]) }.toSet()
        if (ends.any { next(it) in ends }) refuse()
        val tips = ends.associateWith { i ->
            if (sides[i] !is Cylinder) refuse()
            val point = guides.tip(initial[i], initial[next(i)])
            val line = guides.between(sides[previous(i)], sides[next(i)]) as? Line ?: refuse()
            guides.up(line, point)
        }
        val paths = edges.indices.map { i ->
            val rise = initial[i]
            val extra = tips[previous(i)] ?: tips[i]
            if (extra == null) listOf(rise) else listOf(guides.use(rise.edge.curve, rise.startVertex, extra.startVertex), extra)
        }
        return lifted(paths, tips.keys)
    }

    private fun turned(a: Coedge, b: Coedge): Boolean {
        val before = b.startVertex.position - a.startVertex.position
        val after = b.endVertex.position - a.endVertex.position
        return (before dot after) <= 0.0
    }

    private fun lifted(paths: List<List<Coedge>>, ends: Set<Int>): Body? {
        val top = edges.indices.map { i ->
            if (i in ends) {
                null
            } else {
                val crest = guides.between(sides[i], cap)
                guides.use(crest, paths[i].last().endVertex, paths[next(i)].last().endVertex)
            }
        }
        val sidesOut = edges.indices.map { i ->
            val left = paths[i].let { if (i in ends) it.take(1) else it }
            val right = paths[next(i)].let { if (i in ends) it.take(1) else it }
            val span = listOf(edges[i]) + right + listOfNotNull(top[i]?.reversed()) + left.asReversed().map(Coedge::reversed)
            patch(i, Loop(span))
        }
        val base = Face(floor.surface, !floor.forward, listOf(lower.reversed()), FaceName("$name.base"))
        val cover = Face(cap, slot.forward, listOf(Loop(top.filterNotNull())), FaceName("$name.cover"))
        return Body(sidesOut + base + cover).takeIf { BodyCheck.findings(it, fit).isEmpty() }
    }

    private fun patch(i: Int, loop: Loop): Face {
        val use = edges[i]
        val out = (use.endVertex.position - use.startVertex.position) cross normal
        val support = sides[i]
        val along = (support.normal(support.parameters(use.edge.midpoint)) dot out) > 0
        return Face(support, along, listOf(loop), FaceName("$name.lift$i"))
    }

    private fun refuse(): Nothing {
        fail(FailureKind.UNSUPPORTED_GEOMETRY, "the walls around ${slot.name} do not reach the lip", faces = listOf(slot.name))
    }
}

private class WallGuides(private val cap: Plane, private val fit: Tolerance, private val slot: FaceName) {
    fun between(a: Surface, b: Surface): Curve {
        val result = intersect(a, b, fit) as? SurfaceIntersection.Curves
        return result?.curves?.singleOrNull() ?: refuse()
    }

    fun up(curve: Curve, start: Vertex): Coedge {
        val end = when (curve) {
            is Line -> {
                val slope = cap.frame.z dot curve.direction
                if (abs(slope) <= fit.angular) refuse()
                curve.point(-cap.signedDistance(curve.origin) / slope)
            }
            is Circle -> {
                val roots = curveSurfaceContact(curve, 0.0, 2 * PI, cap, fit).parameters
                roots.map(curve::point).minByOrNull { it.distanceTo(start.position) } ?: refuse()
            }
            else -> refuse()
        }
        val guide = use(curve, start, Vertex(end))
        if (guide.edge.extremes(cap.frame.z).isNotEmpty()) refuse()
        return guide
    }

    // The circular and straight guides meet at the tangent before reaching the lip.
    fun tip(a: Coedge, b: Coedge): Vertex {
        val edges = listOf(a.edge, b.edge)
        val line = edges.singleOrNull { it.curve is Line }?.curve as? Line ?: refuse()
        val arc = edges.singleOrNull { it.curve is Circle }?.curve as? Circle ?: refuse()
        if ((line.direction cross arc.frame.z).length > fit.angular) refuse()
        val point = line.point(line.parameter(arc.frame.origin))
        if (edges.any { it.passing(point, fit.linear) == null }) refuse()
        return Vertex(point)
    }

    fun use(curve: Curve, a: Vertex, b: Vertex): Coedge {
        val supported = curve is Line || curve is Circle || curve is Ellipse
        if (!supported || a.position.distanceTo(b.position) <= fit.linear) refuse()
        val from = curve.parameter(a.position)
        val raw = curve.parameter(b.position)
        val period = curve.period
        val to = when {
            period == null -> raw
            raw > from + PI -> raw - period
            raw < from - PI -> raw + period
            else -> raw
        }
        if (from == to) refuse()
        val edge = if (from < to) Edge(curve, from, to, a, b) else Edge(curve, to, from, b, a)
        if (edge.endGap > fit.linear) refuse()
        return Coedge(edge, from < to)
    }

    private fun refuse(): Nothing {
        fail(FailureKind.UNSUPPORTED_GEOMETRY, "the corners of the opening at $slot do not follow its walls", faces = listOf(slot))
    }
}
