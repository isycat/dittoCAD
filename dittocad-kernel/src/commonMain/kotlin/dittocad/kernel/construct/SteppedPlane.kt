package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.boolean.Simplifier
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.asSpline
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesSince
import dittocad.kernel.topology.over
import dittocad.kernel.topology.withLoops
import kotlin.math.abs

internal class SteppedPlane(
    private val body: Body,
    private val face: Face,
    asked: Tolerance,
    private val neighbours: (Edge) -> List<Face> = body::facesOn,
) {
    private val tolerance = asked.over(body)
    private val normal = face.normalAt(face.edges.first().midpoint)

    fun moved(by: Vec3): Body? {
        val uses = face.loops.singleOrNull()?.coedges ?: return null
        val distance = normal dot by
        if ((by - normal * distance).length > tolerance.linear || abs(distance) <= tolerance.linear) return null
        val sides = sides(uses, distance) ?: return RoundedHub(body, face, neighbours).moved(by)
        val strips = if (sides.all { it.flat }) flat(sides, distance) else curved(sides, distance)
        return strips?.let { joined(listOf(it), normal * distance) }
    }

    // When the walls cannot follow the move, carry the outline and continue only the walls parallel to the move.
    fun carried(by: Vec3): Body? {
        val distance = normal dot by
        val invalid = !distance.isFinite() || abs(distance) <= tolerance.linear || (by - normal * distance).length > tolerance.linear
        if (invalid) return null
        val delta = normal * distance
        return carriedAligned(distance, delta) ?: TaperedHub(body, face, tolerance, neighbours).moved(distance)
            ?: outcomeOf { SphericalRim(body, face, tolerance, neighbours).moved(distance) }.orNull()
            ?: liftedRings(delta)?.let { joined(it, delta) }
    }

    private fun liftedRings(delta: Vec3): List<List<Strip>>? = face.loops.map { loop -> liftedLoop(loop, delta) ?: return null }

    private data class CandidateSide(val use: Coedge, val other: Face, val held: Boolean, val lean: Double)

    private fun carriedAligned(distance: Double, delta: Vec3): Body? {
        val rawSides = face.loops.singleOrNull()?.let(::candidateSides) ?: return null
        val allLeaning = rawSides.indices.filter { rawSides[it].lean.let { l -> l > tolerance.angular && l < 0.99 } }
        val laidPair = allLeaning.takeIf { it.isNotEmpty() }
            ?.let { Prisms.of(face, distance, face.name.value, tolerance).orNull() }
            ?.let { prism -> leaningSubsets(rawSides, allLeaning).firstNotNullOfOrNull { layOntoWalls(prism, rawSides, it) } }
            ?: return null
        val (laid, laidIdx) = laidPair
        val sides = rawSides.mapIndexed { i, side -> Side(side.use, side.other.takeIf { side.held || i in laidIdx }) }
        return stripsOn(laid, sides, distance > 0.0)?.let { joined(listOf(it), delta) } ?: applyLaidVolume(laid, distance)
    }

    private fun candidateSides(loop: Loop): List<CandidateSide>? = loop.coedges.map { use ->
        val other = neighbours(use.edge).singleOrNull { it !== face } ?: return null
        val held = continues(other)
        val generator = other.surface is Cylinder && use.edge.curve is Line
        if (!held && generator && abs(other.normalAtMiddleOf(use.edge) dot normal) <= tolerance.angular) return null
        val lean = if (!held && !smoothAlong(use.edge, face, other, tolerance)) {
            abs(face.normalAtMiddleOf(use.edge) dot other.normalAtMiddleOf(use.edge))
        } else {
            0.0
        }
        CandidateSide(use, other, held, lean)
    }

    private fun leaningSubsets(rawSides: List<CandidateSide>, allLeaning: List<Int>): List<List<Int>> {
        val shallow = allLeaning.filter { rawSides[it].lean < 0.5 }
        val nonGenCyl = shallow.filterNot { i ->
            val side = rawSides[i]
            side.other.surface is Cylinder && side.use.edge.curve is Line
        }
        return listOf(allLeaning, shallow, nonGenCyl).distinct().filter { it.isNotEmpty() }
    }

    private fun layOntoWalls(prism: Body, rawSides: List<CandidateSide>, subset: List<Int>): Pair<Body, Set<Int>>? {
        val onto = subset.mapNotNull { i ->
            val side = rawSides[i]
            val panel = prism.faceCalled(panelName(i)) ?: return null
            val held = (side.other.normalAtMiddleOf(side.use.edge) dot panel.normalAtMiddleOf(side.use.edge)) > 0.0
            panel.name to (side.other.surface to (side.other.forward == held))
        }.toMap()
        val laid = outcomeOf { Resurfacing(prism, OntoWalls(onto, tolerance, flips = true), tolerance).result() }.orNull() ?: return null
        return (laid to subset.toSet()).takeIf { BodyCheck.findings(laid, tolerance).isEmpty() }
    }

    private fun applyLaidVolume(laid: Body, distance: Double): Body? {
        val made = (if (distance > 0.0) Booleans.union(body, laid, tolerance) else Booleans.subtract(body, laid, tolerance)).orNull()
            ?: return null
        val endRole = FaceName("${face.name.value}.${if (distance > 0.0) ExtrusionRoles.TOP else ExtrusionRoles.BOTTOM}")
        val renamed = made.facesAnswering(endRole).associateWith { f ->
            listOf(Face(f.surface, f.forward, f.loops, face.name, f.origins - endRole + face.origins + face.name))
        }
        val named = if (renamed.isEmpty()) made else carriedBody(made, renamed, emptyList())
        val near = named.facesSince(body).map { it.bounds }.reduceOrNull(Aabb::union) ?: face.bounds
        val dv = -MassProperties.taken(body, named, near)
        val minVol = tolerance.linear * tolerance.linear * tolerance.linear
        val valid = named.faceNamed(face.name) != null && dv * distance > 0.0 && abs(dv) > minVol
        return named.takeIf { valid && BodyCheck.soundSince(it, listOf(body), tolerance) }
    }

    private fun liftedLoop(loop: Loop, delta: Vec3): List<Strip>? {
        val sides = loop.coedges.map { use ->
            val other = neighbours(use.edge).singleOrNull { it !== face } ?: return null
            val held = continues(other)
            // A plane through a bore axis cannot detach a step tangent to the bore along a generator.
            val generator = other.surface is Cylinder && use.edge.curve is Line
            if (!held && generator && abs(other.normalAtMiddleOf(use.edge) dot normal) <= tolerance.angular) return null
            Side(use, other.takeIf { held })
        }
        return lifted(sides, delta)
    }

    private fun continues(wall: Face) = when (val surface = wall.surface) {
        is Plane -> abs(surface.frame.z dot normal) <= tolerance.angular
        is Cylinder -> (surface.frame.z cross normal).length <= tolerance.angular
        else -> false
    }

    private fun round(side: Side, delta: Vec3): Strip? {
        val use = side.use
        val edge = use.edge
        val arc = edge.curve as? Circle ?: return null
        if (!edge.isClosed || (arc.frame.z cross normal).length > tolerance.angular) return null
        val moved = arc.copy(frame = arc.frame.copy(origin = arc.frame.origin + delta))
        val tip = Vertex(moved.point(edge.start))
        val top = Coedge(Edge(moved, edge.start, edge.end, tip, tip), use.forward)
        val out = ((arc.frame.z dot delta) > 0) == use.forward
        return Strip(side, top, Cylinder(arc.frame, arc.radius), out, listOf(top.reversed()))
    }

    private fun lifted(sides: List<Side>, delta: Vec3): List<Strip>? {
        sides.singleOrNull()?.let { return round(it, delta)?.let(::listOf) }
        val rails = sides.map { side ->
            val corner = side.use.startVertex
            Coedge(line(corner, Vertex(corner.position + delta)), true)
        }
        val shift = Transform.translation(delta)
        return sides.mapIndexed { i, side ->
            val a = rails[i]
            val b = rails[(i + 1) % rails.size]
            val edge = side.use.edge
            val follows = side.use.forward
            val from = if (follows) a.endVertex else b.endVertex
            val to = if (follows) b.endVertex else a.endVertex
            val top = Edge(edge.curve.transformed(shift), edge.start, edge.end, from, to)
            val (surface, positive) = swept(edge, delta) ?: return null
            Strip(side, a, b, Coedge(top, follows), surface, follows == positive)
        }
    }

    private fun swept(edge: Edge, delta: Vec3): Pair<Surface, Boolean>? = when (val curve = edge.curve) {
        is Line -> Plane(Frame.fromZ(edge.midpoint, curve.direction cross delta)) to true
        is Circle -> if ((curve.frame.z cross normal).length > tolerance.angular) {
            null
        } else {
            Cylinder(curve.frame, curve.radius) to ((curve.frame.z dot delta) > 0.0)
        }
        else -> {
            val rail = curve.asSpline(edge.start, edge.end, tolerance.linear)
            val net = rail.points.map { listOf(it, it + delta) }
            val weights = rail.weights?.map { listOf(it, it) }
            BSplineSurface(rail.degree, 1, rail.knots, listOf(0.0, 0.0, 1.0, 1.0), net, weights) to true
        }
    }

    private fun sides(uses: List<Coedge>, distance: Double): List<Side>? {
        val sides = uses.map { use ->
            val other = neighbours(use.edge).singleOrNull { it !== face } ?: return null
            Side(use, other.takeUnless { smoothAlong(use.edge, face, other, tolerance) })
        }
        val kept = if (distance > 0.0 && sides.all { it.flat }) acrossGaps(sides) else sides
        return kept.takeIf { list -> list.any { it.wall == null } }
    }

    private fun acrossGaps(sides: List<Side>): List<Side> {
        val corners = sides.indices.filter { i ->
            (sides[i].along - sides[(i + sides.lastIndex) % sides.size].along).length > tolerance.angular
        }
        if (corners.size == sides.size || corners.isEmpty()) return sides
        val continued = buildMap {
            (corners + (corners.first() + sides.size)).zipWithNext { start, end ->
                val first = sides[start]
                val last = sides[(end - 1) % sides.size]
                val plane = first.wall?.surface as? Plane ?: return@zipWithNext
                if (last.wall == null || (first.out - last.out).length > tolerance.angular) return@zipWithNext
                val middle = (start + 1 until end - 1).map { it % sides.size }
                if (middle.any { abs(plane.signedDistance(sides[it].use.endVertex.position)) > tolerance.linear }) return@zipWithNext
                middle.filter { sides[it].wall == null || (sides[it].out - first.out).length > tolerance.angular }
                    .forEach { put(it, first.out) }
            }
        }
        return sides.mapIndexed { i, side -> continued[i]?.let { Side(side.use, null, it) } ?: side }
    }

    private fun joined(rings: List<List<Strip>>, by: Vec3): Body? {
        val strips = rings.flatten()
        val rims = rings.map { parts -> Loop(parts.map { it.top }) }
        val cap = Face(face.surface.transformed(Transform.translation(by)), face.forward, rims, face.name, face.origins)
        val shortened = shortened(rings)
        val changed = strips.filter { it.side.wall != null }.groupBy { checkNotNull(it.side.wall) }.mapValues { (wall, parts) ->
            val edges = parts.associateBy { it.side.use.edge }
            val loops = wall.loops.map { loop ->
                val path = loop.coedges.flatMap { edges[it.edge]?.back ?: listOf(it) }
                val boundary = path.flatMap { use ->
                    val replacement = shortened[use.edge] ?: return@flatMap listOf(use)
                    if (use.forward) replacement else replacement.map(Coedge::reversed)
                }
                Loop(boundary)
            }
            wall.withLoops(loops)
        }
        val added = strips.mapIndexedNotNull { index, strip -> strip.step(face.name, index) }
        if (strips.any { it.side.continued != null }) {
            val merged = Simplifier(tolerance).run(listOf(cap) + changed.values + added)
            val removed = (changed.keys + face).associateWith { emptyList<Face>() }
            val result = carriedBody(body, removed, merged)
            return result.takeIf { BodyCheck.soundSince(it, listOf(body), tolerance) }
        }
        return CrossingWalls(body, face, tolerance).join(listOf(cap), added, changed, (normal dot by) > 0.0)
    }

    private fun shortened(rings: List<List<Strip>>): Map<Edge, List<Coedge>> = buildMap {
        rings.filter { it.size > 1 }.forEach { ring ->
            ring.forEachIndexed { index, strip ->
                val before = ring[(index + ring.lastIndex) % ring.size].side.wall ?: return@forEachIndexed
                val after = strip.side.wall ?: return@forEachIndexed
                if (before === after) return@forEachIndexed
                val corner = strip.side.use.startVertex
                val edge = body.edgesEnding(corner).singleOrNull {
                    val pair = neighbours(it)
                    before in pair && after in pair
                } ?: return@forEachIndexed
                val rail = strip.back.last().edge
                if (edge.curve is Line && rail.curve is Line) {
                    val moved = continued(edge, corner, strip.top.startVertex) ?: return@forEachIndexed
                    put(edge, listOf(Coedge(moved, true)))
                    put(rail, emptyList())
                }
            }
        }
    }

    private fun continued(edge: Edge, old: Vertex, tip: Vertex): Edge? {
        val a = if (edge.startVertex === old) tip else edge.startVertex
        val b = if (edge.endVertex === old) tip else edge.endVertex
        val along = edge.endVertex.position - edge.startVertex.position
        return if ((b.position - a.position) dot along > 0.0) line(a, b) else null
    }

    private fun flat(sides: List<Side>, distance: Double): List<Strip>? {
        val rails = sides.indices.map { index ->
            val side = sides[index]
            val previous = sides[(index + sides.lastIndex) % sides.size]
            val corner = side.use.startVertex
            val along = previous.out cross side.out
            val rise = normal dot along
            val delta = when {
                abs(rise) > tolerance.angular -> along * (distance / rise)
                (side.out - previous.out).length <= tolerance.angular && (side.continued != null || previous.continued != null) -> {
                    val across = normal - side.out * (normal dot side.out)
                    across * (distance / (normal dot across))
                }
                previous.wall == null && side.wall == null -> normal * distance
                else -> return null
            }
            Coedge(line(corner, Vertex(corner.position + delta)), true)
        }
        return sides.mapIndexed { i, side ->
            val start = rails[i]
            val end = rails[(i + 1) % rails.size]
            if ((end.endVertex.position - start.endVertex.position) dot side.along <= tolerance.linear) return null
            val top = Coedge(line(start.endVertex, end.endVertex), true)
            val surface = Plane(Frame.fromZ(side.use.startVertex.position, side.out.normalized()))
            Strip(side, start, end, top, surface, distance > 0.0)
        }
    }

    private fun curved(sides: List<Side>, distance: Double): List<Strip>? {
        val prism = Prisms.of(face, distance, face.name.value, tolerance).orNull() ?: return null
        val onto = sides.mapIndexedNotNull { i, side ->
            val wall = side.wall ?: return@mapIndexedNotNull null
            val panel = prism.faceCalled(panelName(i)) ?: return null
            val held = (wall.normalAtMiddleOf(side.use.edge) dot panel.normalAtMiddleOf(side.use.edge)) > 0.0
            panel.name to (wall.surface to (wall.forward == held))
        }.toMap()
        val laid = if (onto.isEmpty()) {
            prism
        } else {
            outcomeOf { Resurfacing(prism, OntoWalls(onto, tolerance, flips = true), tolerance).result() }.orNull() ?: return null
        }
        return stripsOn(laid, sides, distance > 0.0)
    }

    private fun panelName(index: Int) = FaceName("${face.name.value}.${ExtrusionRoles.side(0, index)}")

    private fun stripsOn(laid: Body, sides: List<Side>, out: Boolean): List<Strip>? {
        val panels = sides.indices.mapNotNull { laid.faceCalled(panelName(it)) }
        val role = if (out) ExtrusionRoles.TOP else ExtrusionRoles.BOTTOM
        val cap = laid.faceCalled(FaceName("${face.name.value}.$role"))?.takeIf { panels.size == sides.size }
        val tops = cap?.let { tops(laid, panels, it, out) } ?: return null
        val rails = rails(laid, panels, tops, sides) ?: return null
        return sides.mapIndexed { i, side ->
            val panel = panels[i]
            val top = tops[i]
            val next = rails[(i + 1) % sides.size]
            Strip(side, rails[i], next, top, panel.surface, panel.forward == out)
        }
    }

    private fun tops(laid: Body, panels: List<Face>, cap: Face, out: Boolean): List<Coedge>? {
        return panels.map { panel ->
            val rim = panel.loops.singleOrNull()?.coedges ?: return null
            val use = rim.singleOrNull { cap in laid.facesOn(it.edge) } ?: return null
            if (out) use.reversed() else use
        }.takeIf { rim -> rim.indices.all { i -> rim[i].endVertex === rim[(i + 1) % rim.size].startVertex } }
    }

    private fun rails(laid: Body, panels: List<Face>, tops: List<Coedge>, sides: List<Side>): List<Coedge>? {
        return tops.mapIndexed { i, top ->
            val start = sides[i].use.startVertex
            val panel = panels[i]
            val previous = panels[(i + panels.lastIndex) % panels.size]
            val rail = panel.edges.singleOrNull {
                previous in laid.facesOn(it) && (it.startVertex === top.startVertex || it.endVertex === top.startVertex)
            } ?: return null
            ascending(rail, top.startVertex, start) ?: return null
        }
    }

    private fun ascending(edge: Edge, tip: Vertex, start: Vertex): Coedge? {
        val up = Coedge(edge, edge.endVertex === tip)
        if (up.startVertex.position.distanceTo(start.position) > tolerance.linear) return null
        val ends = if (up.forward) start to tip else tip to start
        return Coedge(Edge(edge.curve, edge.start, edge.end, ends.first, ends.second), up.forward)
    }

    private inner class Side(val use: Coedge, val wall: Face?, val continued: Vec3? = null) {
        val flat get() = use.edge.curve is Line && (wall == null || wall.surface is Plane)
        val along get() = (use.endVertex.position - use.startVertex.position).normalized()
        val out get() = continued ?: wall?.normalAtMiddleOf(use.edge) ?: (along cross normal)
    }

    private class Strip(val side: Side, val top: Coedge, val surface: Surface, val forward: Boolean, val back: List<Coedge>) {
        constructor(side: Side, start: Coedge, end: Coedge, top: Coedge, surface: Surface, forward: Boolean) :
            this(side, top, surface, forward, listOf(end, top.reversed(), start.reversed()))

        fun step(name: FaceName, index: Int): Face? {
            if (side.wall != null) return null
            val base = listOf(side.use)
            val loops = if (side.use.edge.isClosed) listOf(Loop(base), Loop(back)) else listOf(Loop(base + back))
            return Face(surface, forward, loops, FaceName("${name.value}~step$index"))
        }
    }

    private fun line(a: Vertex, b: Vertex): Edge {
        val delta = b.position - a.position
        return Edge(Line(a.position, delta.normalized()), 0.0, delta.length, a, b)
    }
}
