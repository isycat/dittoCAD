package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.quadraticRoots
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.withLoops
import kotlin.math.abs

internal class PairedGroove(
    private val body: Body,
    private val tolerance: Tolerance,
    private val neighbours: (Edge) -> List<Face> = body::facesOn,
) {
    // Each strip has two rails and two ends.
    private val stripEdges = 4
    private val borders = RoundBorders(tolerance)

    private fun across(face: Face, edge: Edge) = neighbours(edge).singleOrNull { it !== face }

    fun moved(face: Face, distance: Double): Body? {
        if (face.forward || face.surface !is Cylinder || distance <= tolerance.linear) return null
        if (face.edges.size != stripEdges) return null
        return face.edges.firstNotNullOfOrNull { edge ->
            if (edge.curve is Line) across(face, edge)?.let { joined(face, it, distance) } else null
        }
    }

    private fun joined(first: Face, floor: Face, distance: Double): Body? {
        if (floor.surface !is Plane || floor.edges.size != stripEdges) return null
        val second = floor.edges.mapNotNull { across(floor, it) }.singleOrNull {
            it !== first && it.surface is Cylinder && !it.forward
        } ?: return null
        val a = side(first, floor) ?: return null
        val b = side(second, floor) ?: return null
        if (((first.surface as Cylinder).frame.z cross (second.surface as Cylinder).frame.z).length > tolerance.angular) return null
        if (a.stock !== b.stock || a.flank === b.flank) return null
        val merged = section(a, b, floor, distance) ?: return null
        val result = patch(a, b, floor, merged) ?: return null
        return result.takeIf { BodyCheck.soundSince(it, listOf(body), tolerance) }
    }

    private fun side(round: Face, floor: Face): Side? {
        if (round.edges.size != stripEdges || round.loops.size != 1) return null
        val rails = round.edges.filter { it.curve is Line }
        val root = rails.singleOrNull { across(round, it) === floor } ?: return null
        val rail = rails.singleOrNull { it !== root } ?: return null
        return flank(round, floor, root, rail)
    }

    private fun flank(round: Face, floor: Face, root: Edge, rail: Edge): Side? {
        val flank = across(round, rail)?.takeIf { it.surface is Plane && it.edges.size == 2 && it.loops.size == 1 } ?: return null
        val lip = flank.edges.single { it !== rail }
        val stock = across(flank, lip)?.takeIf { it.surface is Cylinder && it.forward } ?: return null
        val smooth = smoothAlong(root, round, floor, tolerance) && smoothAlong(rail, round, flank, tolerance)
        return if (smooth) Side(round, root, flank, rail, lip, stock) else null
    }

    // The centre travels on the flank bisector. The moved midpoint fixes its distance from the corner.
    private fun section(a: Side, b: Side, floor: Face, distance: Double): Cylinder? {
        val old = a.round.surface as Cylinder
        val axis = old.frame.z
        val normal = floor.normalAtMiddleOf(a.root)
        val u = a.normal
        val v = b.normal
        if (abs(axis dot v) > tolerance.angular || (u cross v).length <= tolerance.angular) return null
        val bisector = (u + v).normalized()
        val travel = bisector / (bisector dot u)
        val left = normal cross u
        if ((left dot (v cross normal)) <= 0 || (normal dot bisector) <= 0 || left.length <= tolerance.angular) return null
        val along = (axis cross u).normalized()
        val corner = a.rail.midpoint + along * (((b.rail.midpoint - a.rail.midpoint) dot v) / (along dot v))
        val centre = a.rail.midpoint + u * old.radius
        val target = centre + (normal + u).normalized() * (distance - old.radius)
        val delta = target - corner
        val radii = quadraticRoots((travel dot travel) - 1, -2 * (delta dot travel), delta dot delta)
        return radii.mapNotNull { radius ->
            val point = corner + travel * radius
            if (radius <= old.radius || ((point - a.root.midpoint) dot normal) <= radius) return@mapNotNull null
            val passed = listOf(a, b).all { ((point - it.normal * radius - it.rail.midpoint) dot normal) > tolerance.linear }
            if (!passed) return@mapNotNull null
            val sight = (point - target) / radius
            if (((u cross sight) dot (sight cross v)) < 0 || (sight dot bisector) <= 0) return@mapNotNull null
            Cylinder(old.frame.copy(origin = point), radius)
        }.singleOrNull()
    }

    private fun shortened(side: Side, blend: Cylinder): Trim? {
        val stock = side.stock.surface as Cylinder
        val origin = blend.frame.origin - side.normal * blend.radius
        val axis = blend.frame.z
        val delta = origin - stock.frame.origin
        val z = stock.frame.z
        val d = delta - z * (z dot delta)
        val w = axis - z * (z dot axis)
        val ends = quadraticRoots(w dot w, 2 * (w dot d), (d dot d) - stock.radius * stock.radius)
        if (ends.size != 2) return null
        val original = side.flank.loops.single().coedges.single { it.edge === side.rail }
        val along = original.endVertex.position - original.startVertex.position
        val (a, b) = ends.sortedBy { it * (axis dot along) }.map { Vertex(origin + axis * it) }
        if (side.lip.distanceTo(a.position) > tolerance.linear || side.lip.distanceTo(b.position) > tolerance.linear) return null
        val step = b.position - a.position
        val rail = Coedge(Edge(Line(a.position, step.normalized()), 0.0, step.length, a, b), true)
        val lip = borders.crossing(side.flank.surface, stock, b, a)?.let { borders.between(it, b, a) }
        return lip?.takeIf { side.lip.distanceTo(it.edge.midpoint) <= tolerance.linear }?.let { Trim(rail, it) }
    }

    private fun patch(a: Side, b: Side, floor: Face, blend: Cylinder): Body? {
        val stock = a.stock
        val loop = stock.loops.singleOrNull { it.coedges.any { use -> use.edge === a.lip } } ?: return null
        val recess = setOf(a.flank, b.flank, a.round, b.round, floor)
        if (loop.coedges.size != 2 * stripEdges || loop.coedges.any { across(stock, it.edge) !in recess }) return null
        return assembled(a, b, floor, blend, loop)
    }

    private fun assembled(a: Side, b: Side, floor: Face, blend: Cylinder, loop: Loop): Body? {
        val stock = a.stock
        val trims = listOf(a, b).map { shortened(it, blend) ?: return null }
        val (groove, cut) = boundaries(trims, blend, stock) ?: return null
        val (left, right) = trims
        val next = Face(blend, false, groove, a.round.name, a.round.origins + b.round.origins)
        val changes = mapOf(
            a.round to listOf(next),
            b.round to emptyList(),
            floor to emptyList(),
            a.flank to listOf(a.flank.withLoops(listOf(Loop(listOf(left.rail, left.lip))))),
            b.flank to listOf(b.flank.withLoops(listOf(Loop(listOf(right.rail, right.lip))))),
            stock to listOf(stock.withLoops(stock.loops.map { if (it === loop) cut else it })),
        )
        return carriedBody(body, changes, emptyList())
    }

    private fun boundaries(trims: List<Trim>, blend: Cylinder, stock: Face): Pair<List<Loop>, Loop>? {
        val ends = trims.zip(trims.reversed()).mapNotNull { (from, to) ->
            val start = from.rail.startVertex
            val end = to.rail.endVertex
            borders.crossing(blend, stock.surface, start, end)?.let { borders.between(it, start, end) }?.edge
        }
        if (ends.size != trims.size) return null
        val groove = chainedLoops(trims.map { it.rail.reversed() }, ends) ?: return null
        return chainedLoops(trims.map { it.lip.reversed() }, ends)?.singleOrNull()?.let { groove to it }
    }

    private class Side(val round: Face, val root: Edge, val flank: Face, val rail: Edge, val lip: Edge, val stock: Face) {
        val normal = flank.normalAtMiddleOf(rail)
    }

    private class Trim(val rail: Coedge, val lip: Coedge)
}
