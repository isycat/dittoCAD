package dittocad.kernel.construct

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.hermiteThrough
import dittocad.kernel.geometry.partedAlongV
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.FIT_MARGIN
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.withLoops
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.math.ulp

internal class CornerSeam(shaft: Face, turn: Face, private val cove: Face, private val flat: Face) {
    private val seam = turn.edges.single { it in cove.edges }
    private val around = listOf(shaft, cove, flat, turn)
    private val ends = around.indices.map { index ->
        val before = around[(index + around.lastIndex) % around.size]
        around[index].edges.single { it in before.edges && (it.startsHere() || it.endsHere()) }
    }

    private fun Edge.startsHere() = startVertex === seam.startVertex || startVertex === seam.endVertex
    private fun Edge.endsHere() = endVertex === seam.startVertex || endVertex === seam.endVertex

    fun fill(body: Body, sheet: OffsetSurface, name: FaceName, fit: Tolerance): Body? {
        val bore = cove.surface as Cylinder
        val plane = flat.surface as Plane
        val at = ends[2].midpoint
        val trace = CornerTrace(sheet, bore, plane, at, ends[0], fit)
        val splits = trace.ends() ?: return null
        return cut(body, splits, fit) { vertices ->
            trace.rails(vertices)?.let { rails -> Cover(rails, trace.patches(rails, name)) }
        }
    }

    class Cover(val rails: List<List<Edge>>, val faces: List<Face>)

    fun cut(body: Body, splits: List<Vec3>, fit: Tolerance, cover: (List<Vertex>) -> Cover?): Body? {
        val tips = ends.zip(splits).map { (edge, p) -> trimmed(edge, p, fit) ?: return null }
        val cuts = ends.zip(tips.map { it.second }).toMap()
        val patch = cover(tips.map { it.first }) ?: return null
        val pieces = around.zip(patch.rails).associate { (side, links) ->
            val loops = side.loops.map { loop -> replaced(loop, cuts, links) }
            side to listOf(side.withLoops(loops))
        }
        return carriedBody(body, pieces, patch.faces)
    }

    private fun trimmed(edge: Edge, point: Vec3, fit: Tolerance): Pair<Vertex, Edge>? {
        val at = edge.parameterOf(point)
        val vertex = Vertex(edge.curve.point(at))
        if (vertex.position.distanceTo(point) > fit.linear || at <= edge.start || at >= edge.end) return null
        return vertex to if (edge.startsHere()) {
            Edge(edge.curve, at, edge.end, vertex, edge.endVertex)
        } else {
            Edge(edge.curve, edge.start, at, edge.startVertex, vertex)
        }
    }

    private fun replaced(loop: Loop, cuts: Map<Edge, Edge>, links: List<Edge>): Loop {
        val uses = loop.coedges.filter { it.edge !== seam }.map { Coedge(cuts[it.edge] ?: it.edge, it.forward) }
        val patched = uses.flatMapIndexed { index, use ->
            val next = uses[(index + 1) % uses.size]
            val fill = when {
                use.endVertex === next.startVertex -> emptyList()
                use.endVertex === links.first().startVertex -> links.map { Coedge(it, true) }
                else -> links.asReversed().map { Coedge(it, false) }
            }
            listOf(use) + fill
        }
        return Loop(patched)
    }
}

// Across each section keep the sheet up to the plane, then the cove, then its original line of contact.
private class CornerTrace(
    private val sheet: OffsetSurface,
    private val bore: Cylinder,
    private val plane: Plane,
    private val join: Vec3,
    start: Edge,
    private val fit: Tolerance,
) {
    private val spline: BSplineSurface = sheet.base
    private val low = spline.knotsV.first()
    private val high = spline.knotsV.last()
    val reversed = start.distanceTo(sheet.point(Vec2(spline.knotsU.first(), high))) <= fit.linear
    private val end = point(0.0, 1.0)
    private val direction = (plane.frame.z cross bore.frame.z).let { if (((end - join) dot it) > 0) it else -it }
    private val split by lazy { boundary { height(onWall(it)) < 0 } }
    private val contact by lazy {
        val toward = along(onWall(split))
        split + (1 - split) * boundary { along(onWall(split + (1 - split) * it)) * toward > 0 }
    }

    private fun height(p: Vec3) = (p - join) dot direction
    private fun along(p: Vec3) = (p - end) dot bore.frame.z
    private fun gap(p: Vec3) = if (height(p) > 0) bore.signedDistance(p) else -plane.signedDistance(p)

    private fun parameters(u: Double, v: Double): Vec2 {
        val knots = spline.knotsU
        return Vec2(knots.first() + (knots.last() - knots.first()) * u, low + (high - low) * if (reversed) 1 - v else v)
    }

    private fun point(u: Double, v: Double) = sheet.point(parameters(u, v))

    private fun width(v: Double) = boundary { gap(point(it, v)) > 0 }
    private fun onWall(v: Double) = point(width(v), v)

    fun ends(): List<Vec3>? {
        if (gap(point(0.0, 0.0)) <= fit.linear) return null
        if (gap(point(1.0, 0.0)) >= -fit.linear || height(onWall(0.0)) >= 0 || height(end) <= 0) return null
        val at = onWall(split)
        val joins = abs(height(at)) <= fit.linear && abs(gap(at)) <= fit.linear && abs(along(onWall(contact))) <= fit.linear
        return if (joins && split < contact && contact < 1) listOf(point(0.0, 0.0), end, at, onWall(0.0)) else null
    }

    fun rails(vertices: List<Vertex>): List<List<Edge>>? {
        val (a, b, d, c) = vertices
        val e = Vertex(onWall(contact))
        val last = boundary { height(point(it, 1.0)) > height(e.position) }
        val first = width(0.0)
        if (point(last, 1.0).distanceTo(e.position) > fit.linear) return null
        val across = Vertex(point(0.0, contact))
        return listOf(
            listOf(edge(a, across) { point(0.0, contact * it) }, edge(across, b) { point(0.0, contact + (1 - contact) * it) }),
            listOf(edge(b, e) { point(last * it, 1.0) }, edge(e, d) { onWall(contact + (split - contact) * it) }),
            listOf(edge(d, c) { onWall(split * (1 - it)) }),
            listOf(edge(c, a) { point(first * (1 - it), 0.0) }),
        )
    }

    fun patches(rails: List<List<Edge>>, name: FaceName): List<Face> {
        val (shaft, cove, flat, turn) = rails
        val across = shaft.first().endVertex
        val tip = cove.first().endVertex
        val reach = width(contact)
        val seam = edge(across, tip) { point(reach * it, contact) }
        val halves = spline.partedAlongV(parameters(0.0, contact).y)
        val (wide, narrow) = if (reversed) halves.second to halves.first else halves
        fun face(s: BSplineSurface, use: Coedge, edges: List<Edge>, id: FaceName): Face {
            val loop = Loop(listOf(use) + edges.map { Coedge(it, true) })
            return Face(OffsetSurface(s, sheet.distance), false, listOf(if (reversed) loop.reversed() else loop), id)
        }
        val main = listOf(cove.last(), flat.single(), turn.single(), shaft.first())
        val cap = listOf(shaft.last(), cove.first())
        return listOf(
            face(wide, Coedge(seam, true), main, name),
            face(narrow, Coedge(seam, false), cap, FaceName("${name.value}.end")),
        )
    }

    private fun edge(a: Vertex, b: Vertex, exact: (Double) -> Vec3): Edge {
        val from = a.position - exact(0.0)
        val to = b.position - exact(1.0)
        val at = { t: Double -> exact(t) + from * (1 - t) + to * t }
        val step = sqrt(1.0.ulp)
        val slope = { t: Double ->
            val before = maxOf(0.0, t - step)
            val after = minOf(1.0, t + step)
            (at(after) - at(before)) / (after - before)
        }
        val curve = hermiteThrough(at, slope, 0.0, 1.0, minOf(fit.linear, LOOSEST_FIT) / FIT_MARGIN)
        return Edge(curve, 0.0, 1.0, a, b)
    }

    private inline fun boundary(before: (Double) -> Boolean): Double {
        var a = 0.0
        var b = 1.0
        while (true) {
            val mid = (a + b) / 2
            if (mid == a || mid == b) return mid
            if (before(mid)) a = mid else b = mid
        }
    }
}
