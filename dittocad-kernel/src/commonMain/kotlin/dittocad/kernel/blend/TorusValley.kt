package dittocad.kernel.blend

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.spanAlong
import dittocad.kernel.topology.withLoops
import kotlin.math.abs
import kotlin.math.sqrt

internal class TorusValley(
    private val body: Body,
    private val edge: Edge,
    private val radius: Double,
    private val tolerance: Tolerance,
    private val meeting: (Aabb, Double) -> List<Face> = body::facesMeeting,
) {
    private val first = listOf(edge.startVertex, edge.endVertex)
    private val p = first.first().position
    private val axis = (first.last().position - p).normalized()
    private val epsilon = tolerance.linear
    private val sides = body.facesOn(edge).toList()

    private class Rail(val edge: Edge, val cap: Face, val foot: Vertex)
    private class Wall(val top: Edge, val rim: Face, val rail: Rail, val end: Rail?)
    private class Section(val x: Vec3, val y: Vec3, val c: Double, val s: Double, val reach: Double, val centre: Vec3)
    private class End(val arc: Edge, val face: Face, val trimmed: Map<Edge, Edge>)

    private fun across(e: Edge, v: Vertex) = if (e.startVertex === v) e.endVertex else e.startVertex

    private fun next(face: Face, e: Edge, v: Vertex) = face.edges.singleOrNull {
        it !== e && (it.startVertex === v || it.endVertex === v)
    }

    private fun opposed(face: Face, along: Edge) = body.facesOn(along).singleOrNull { it !== face && it.forward }

    private fun end(face: Face, rail: Rail, i: Int): Rail? {
        val foot = across(rail.edge, rail.foot)
        val stop = next(face, rail.edge, foot)?.takeIf { across(it, foot) === first[i] } ?: return null
        val cap = opposed(face, stop)?.takeIf { it.surface is Cone } ?: return null
        return Rail(stop, cap, foot)
    }

    private fun rim(face: Face, top: Edge, far: Face, i: Int): Wall? {
        val start = listOf(top.startVertex, top.endVertex).sortedBy { it.position dot axis }[i]
        val part = next(face, top, start) ?: return null
        val rim = opposed(face, part)?.takeIf { it.surface is Torus } ?: return null
        val rail = Rail(part, rim, start)
        val pole = across(part, start) === first[i]
        val stop = if (pole) null else end(face, rail, i)
        return Wall(top, far, rail, stop).takeIf { pole || stop != null }
    }

    private fun wall(face: Face, i: Int): Wall? {
        val top = face.edges.singleOrNull { candidate ->
            val parallel = candidate.curve as? Line
            candidate !== edge && parallel != null && (parallel.direction cross axis).length <= tolerance.angular
        } ?: return null
        val far = opposed(face, top)?.takeIf { it.surface is Cylinder } ?: return null
        return rim(face, top, far, i)
    }

    private fun profile(left: Wall, right: Wall): Section? {
        val a = left.rail.foot.position
        val b = right.rail.foot.position
        val base = (a + b) / 2.0
        val root = p + axis * ((a - p) dot axis)
        val length = a.distanceTo(root)
        val x = (base - root).normalized()
        val y = (b - a).normalized()
        val d = a.distanceTo(b) / 2.0
        val c = base.distanceTo(root) / length
        val s = d / length
        val aligned = abs(x dot y) < tolerance.angular && abs(axis dot y) < tolerance.angular && abs(axis dot x) < tolerance.angular
        val inside = sides.all { (it.normalAt(p) dot x) > tolerance.angular }
        val reaches = d > epsilon && d + epsilon < radius * c
        if (!aligned || !inside || !reaches) return null
        return Section(x, y, c, s, base.distanceTo(root), base + x * sqrt(radius * radius - d * d))
    }

    private fun atPole(face: Face, walls: List<List<Wall>>): Boolean {
        val plane = face.surface as? Plane ?: return false
        if ((plane.frame.z cross axis).length > tolerance.angular) return false
        return first.indices.any { i ->
            val tip = first[i]
            val pole = walls[i].all { it.end == null }
            pole && abs(plane.signedDistance(tip.position)) <= epsilon && body.edgesAt[tip].orEmpty().any { face in body.facesOn(it) }
        }
    }

    private fun clear(s: Section, walls: List<List<Wall>>): Boolean {
        val faces = sides + walls.flatten().flatMap { listOfNotNull(it.rim, it.rail.cap, it.end?.cap) }
        val points = first.flatMap { v ->
            listOf(v.position) + walls.first().map { w ->
                val a = w.rail.foot.position
                a + axis * ((v.position - a) dot axis)
            }
        }
        val axes = listOf(axis, s.x, s.y) + sides.map { it.normalAt(p) }
        return meeting(Aabb.of(points), epsilon).all { face ->
            face in faces || atPole(face, walls) || axes.any { direction ->
                val bound = face.spanAlong(direction)
                val from = bound?.start ?: -face.extent.reachAlong(Vec3.ZERO, -direction)
                val to = bound?.endInclusive ?: face.extent.reachAlong(Vec3.ZERO, direction)
                points.all { (it dot direction) < from - epsilon } || points.all { (it dot direction) > to + epsilon }
            }
        }
    }

    private inner class Cap(val i: Int, val sides: List<Wall>, val s: Section, val label: String) {
        private val torus = sides.first().rail.cap.surface as Torus
        private val origin = torus.frame.origin + s.x * torus.major
        private val up = if (i == 0) -axis else axis
        private val basis = ContactSheet.Directions(origin, s.x, s.y, up)
        private val sheet = ContactSheet(basis, torus, radius, s.c, s.s, epsilon)
        private val rails = sides.map(Wall::rail)
        private val cone = sides.mapNotNull(Wall::end)
        private val forward = ((up cross s.y) dot s.x) > 0.0

        private fun seated(w: Wall): Boolean {
            val cap = w.rail.cap.surface as Torus
            val shape = w.rim.surface as Cylinder
            val a = w.rail.foot.position
            val rad = a - torus.frame.origin
            val bound = abs(rad.length - torus.major - torus.minor) <= epsilon && abs(rad dot axis) <= epsilon
            val inPlane = abs(cap.major - torus.major) <= epsilon && abs(cap.minor - torus.minor) <= epsilon
            val aligned = (cap.frame.z cross axis).length <= tolerance.angular && (shape.frame.z cross axis).length <= tolerance.angular
            val coaxial = ((shape.frame.origin - cap.frame.origin) cross axis).length <= epsilon
            val outer = abs(shape.radius - cap.major - cap.minor) <= epsilon && coaxial
            return bound && inPlane && aligned && outer && torus.frame.origin.distanceTo(cap.frame.origin) <= epsilon
        }

        private fun valid(): Boolean {
            if (torus.major <= torus.minor || sides.any { !seated(it) }) return false
            val tip = first[i].position - origin
            if ((tip cross up).length > epsilon || (tip dot up) < torus.minor - epsilon) return false
            return if (cone.isEmpty()) {
                abs((tip dot up) - torus.minor) <= epsilon
            } else {
                val shape = cone.first().cap.surface as Cone
                val direction = (shape.frame.z dot up)
                val coaxial = ((shape.frame.origin - torus.frame.origin) cross up).length <= epsilon
                val aligned = (shape.frame.z cross up).length <= tolerance.angular && coaxial
                val trim = cone.all { it.cap === cone.first().cap && abs(torus.signedDistance(it.foot.position)) < epsilon }
                cone.size == sides.size && trim && aligned && direction * shape.slope < 0.0
            }
        }

        private fun arc(): Edge {
            val a = rails.first().foot
            val b = rails.last().foot
            val centre = s.centre + axis * ((a.position - s.centre) dot axis)
            val circle = Circle(Frame.fromZ(centre, s.x cross s.y), radius)
            return along(circle, a, b, centre - s.x * radius)
        }

        private fun rail(shape: BSplineSurface, index: Int, before: Rail): Edge {
            val col = if (index == 0) 0 else shape.net.first().lastIndex
            val boundary = BSplineCurve(shape.degreeU, shape.knotsU, shape.net.map { it[col] })
            return Edge(boundary, shape.spanU.start, shape.spanU.endInclusive, before.foot, across(before.edge, before.foot))
        }

        private fun face(shape: BSplineSurface, edges: List<Edge>, start: Edge, end: Edge?): Face {
            val from = edges.first()
            val to = edges.last()
            val begin = Coedge(start, start.startVertex === to.startVertex)
            val stop = end?.let { Coedge(it, it.startVertex === from.endVertex) }
            val loop = Loop(listOfNotNull(Coedge(from, true), stop, Coedge(to, false), begin))
            return Face(shape, forward, listOf(if (forward) loop else loop.reversed()), FaceName("$label.$i"))
        }

        private fun stop(): Double? {
            val foot = cone.first().foot.position - torus.frame.origin
            val height = foot dot up
            val width = (foot cross up).length - torus.major
            if (width <= epsilon || height <= width + epsilon) return null
            val shape = cone.first().cap.surface as Cone
            val normal = abs(shape.slope * (up dot shape.frame.z) * width + height) <= epsilon
            val level = cone.all { abs(((it.foot.position - torus.frame.origin) dot up) - height) <= epsilon }
            return (height / (torus.minor + width)).takeIf { normal && level }
        }

        private fun latitude(): Edge {
            val one = cone.first().foot
            val two = cone.last().foot
            val o = torus.frame.origin + up * ((one.position - torus.frame.origin) dot up)
            val r = one.position.distanceTo(o)
            return along(Circle(Frame.fromZ(o, axis), r), one, two, o + s.x * r)
        }

        private fun inside(p: Vec3): Boolean {
            val r = p - origin
            val height = r dot up
            val depth = r dot s.x
            val width = abs(r dot s.y)
            val confined = height >= -epsilon && height <= torus.minor + epsilon && depth <= s.reach + epsilon
            return confined && width * s.c <= depth * s.s + epsilon
        }

        // Match the cone over the last part of the roll, with as much turn as remains between its normal and the axis.
        private fun fitted(): BSplineSurface? {
            if (cone.isEmpty()) return sheet.patch(1.0)
            val limit = stop() ?: return null
            val radial = 2.0 * limit
            val axial = 1.0 - limit * limit
            return sheet.patch(limit, (radial - axial) / (radial + axial))
        }

        fun built(): End? {
            if (!valid()) return null
            val shape = fitted()?.takeIf { it.net.all { row -> row.all(::inside) } } ?: return null
            val start = arc()
            val stop = if (cone.isEmpty()) null else latitude()
            val edges = rails.mapIndexed { j, side -> rail(shape, j, side) }
            val cap = face(shape, edges, start, stop)
            val trim = rails.map(Rail::edge).zip(edges)
            val merged = if (stop == null) emptyList() else cone.map { it.edge to stop }
            return End(start, cap, (trim + merged).toMap())
        }
    }

    private fun patch(face: Face, changes: Map<Edge, Edge>): Face {
        val loops = face.loops.map { loop ->
            if (loop.coedges.none { it.edge in changes }) {
                loop
            } else {
                val uses = loop.coedges.mapNotNull { use ->
                    val edge = changes[use.edge] ?: return@mapNotNull use
                    if (use.startVertex === edge.startVertex || use.startVertex === edge.endVertex) {
                        Coedge(edge, edge.startVertex === use.startVertex)
                    } else {
                        null
                    }
                }
                Loop(uses)
            }
        }
        return face.withLoops(loops)
    }

    private fun joined(s: Section, walls: List<List<Wall>>, name: String): Body? {
        val label = sides.map { it.name.value }.sorted().joinToString("|", "$name[", "]")
        val ends = walls.mapIndexed { i, pair -> Cap(i, pair, s, label).built() ?: return null }
        val band = Cylinder(Frame.fromZ(s.centre, axis), radius)
        val loop = closedLoop(walls.first().map(Wall::top) + ends.map(End::arc), band, false)
        val fillet = Face(band, false, listOf(loop), FaceName(label))
        val trimmed = ends.flatMap { it.trimmed.toList() }.toMap()
        val caps = walls.flatten().flatMap { listOfNotNull(it.rail.cap, it.end?.cap) }.distinct()
        val changes = caps.associateWith { listOf(patch(it, trimmed)) } + sides.associateWith { emptyList<Face>() }
        val made = carriedBody(body, changes, listOf(fillet) + ends.map(End::face))
        return made.takeIf { BodyCheck.soundSince(it, listOf(body), tolerance) }
    }

    private fun usesBoth(walls: List<List<Wall>>): Boolean = sides.indices.all { i ->
        val plane = sides[i]
        val trimmed = walls.flatMap { pair -> listOfNotNull(pair[i].rail.edge, pair[i].end?.edge) }
        val covered = trimmed + listOf(edge, walls.first()[i].top)
        plane.edges.size == covered.size && plane.edges.all { it in covered }
    }

    fun made(name: String): Body? = outcomeOf {
        if (sides.size != first.size || sides.any { it.surface !is Plane || it.loops.size != 1 }) return@outcomeOf null
        val walls = first.indices.map { i -> sides.map { wall(it, i) ?: return@outcomeOf null } }
        val pair = walls.first().takeIf { usesBoth(walls) } ?: return@outcomeOf null
        profile(pair.first(), pair.last())?.let { s ->
            if (clear(s, walls)) joined(s, walls, name) else null
        }
    }.orNull()
}
