package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import kotlin.math.abs

internal class TurnedEnds(
    private val body: Body,
    private val face: Face,
    private val fit: Tolerance,
    private val neighbours: (Edge) -> List<Face> = body::facesOn,
) {
    private val old = face.surface as Cylinder
    private val frame = old.frame

    private fun across(edge: Edge, from: Face) = neighbours(edge).singleOrNull { it !== from }

    private fun ring(edge: Edge): Circle? {
        val c = edge.curve as? Circle ?: return null
        val coaxial = frame.offAxis(c.frame.origin) <= fit.linear && (frame.z cross c.frame.z).length <= fit.angular
        return c.takeIf { edge.isClosed && coaxial }
    }

    private fun shifted(rim: Edge, radius: Double, level: Circle): Edge {
        val c = rim.curve as Circle
        val moved = c.copy(frame = c.frame.copy(origin = level.frame.origin), radius = radius)
        val v = Vertex(moved.point(rim.start))
        return Edge(moved, rim.start, rim.end, v, v)
    }

    private fun fitted(wall: Face, change: Map<Edge, Edge>, sheet: Surface = wall.surface, turn: Boolean = false): Face {
        val loops = wall.loops.map { loop ->
            val use = loop.coedges.singleOrNull() ?: return@map loop
            val replacement = change[use.edge] ?: return@map loop
            val same = ((replacement.curve as Circle).frame.z dot (use.edge.curve as Circle).frame.z) > 0
            Loop(listOf(Coedge(replacement, use.forward == same)))
        }
        return Face(sheet, wall.forward != turn, loops, wall.name, wall.origins)
    }

    private class End(val edge: Edge, val changes: Map<Face, List<Face>>, val crossed: Boolean)

    fun moved(distance: Double): Body? {
        if (!face.forward || !distance.isFinite() || distance >= -fit.linear) return null
        val radius = old.radius + distance
        if (face.edges.size != 2 || face.loops.size != 2 || radius <= fit.linear) return null
        return joined(radius) ?: face.edges.firstNotNullOfOrNull { collar(it, radius) }
    }

    private fun joined(r: Double): Body? {
        val ends = face.edges.associateWith { end(it, r) ?: return null }
        if (ends.values.none { it.crossed }) return null
        val changes = ends.values.flatMap { it.changes.entries }
        val sides = changes.associate { it.toPair() }
        if (sides.size != changes.size || face in sides) return null
        val shaft = fitted(face, ends.mapValues { it.value.edge }, old.copy(radius = r))
        val next = carriedBody(body, sides + (face to listOf(shaft)), emptyList())
        return next.takeIf { BodyCheck.soundSince(it, listOf(body), fit) }
    }

    private fun collar(rim: Edge, target: Double): Body? {
        val lip = ring(rim) ?: return null
        val landing = across(rim, face) ?: return null
        if (landing.surface !is Plane || landing.loops.size != 2) return null
        val far = landing.edges.singleOrNull { it !== rim }?.let(::ring) ?: return null
        if (far.radius <= lip.radius) return null
        val end = face.edges.single { it !== rim }
        val low = ring(end) ?: return null
        val depth = (low.frame.origin - lip.frame.origin) dot frame.z
        return Collar(landing, rim, lip, target, depth).closed(end)
    }

    private inner class Collar(val landing: Face, val rim: Edge, val lip: Circle, val target: Double, val depth: Double) {
        private val consumed = mutableSetOf<Face>()

        tailrec fun closed(edge: Edge, previous: Face = face): Body? {
            if (!consumed.add(previous)) return null
            val wall = across(edge, previous)?.takeUnless { it === landing } ?: return null
            val level = ring(edge)?.takeIf(::beyond) ?: return null
            return if (wall.surface is Cylinder && !wall.forward) {
                joined(wall, edge, level)
            } else {
                val next = inward(wall, edge, level) ?: return null
                closed(next, wall)
            }
        }

        private fun beyond(level: Circle): Boolean {
            val position = (level.frame.origin - lip.frame.origin) dot frame.z
            return position * depth > 0 && abs(position) >= abs(depth) - fit.linear
        }

        private fun inward(wall: Face, edge: Edge, level: Circle): Edge? {
            if (wall.loops.size != 2 || (wall.surface !is Plane && wall.surface !is Cone)) return null
            val next = wall.edges.singleOrNull { it !== edge } ?: return null
            val other = ring(next) ?: return null
            return next.takeIf { level.radius > other.radius && other.radius >= target - fit.linear }
        }

        private fun joined(wall: Face, edge: Edge, level: Circle): Body? {
            if (abs(level.radius - target) > fit.linear) return null
            val shift = lip.frame.origin - level.frame.origin
            val swept = edge.bounds.including(edge.bounds.min + shift).including(edge.bounds.max + shift)
            if (wall.edgeTree.where { it.overlaps(swept, fit.linear) }.any { wall.edges[it] !== edge }) return null
            val meeting = shifted(rim, level.radius, lip)
            val plate = fitted(landing, mapOf(rim to meeting))
            val bore = fitted(wall, mapOf(edge to meeting))
            val changed = consumed.associateWith { emptyList<Face>() } + mapOf(landing to listOf(plate), wall to listOf(bore))
            val made = carriedBody(body, changed, emptyList())
            return made.takeIf { BodyCheck.soundSince(it, listOf(body), fit) }
        }
    }

    private fun end(edge: Edge, target: Double): End? {
        val rim = ring(edge) ?: return null
        val wall = across(edge, face) ?: return null
        val other = wall.edges.singleOrNull { it !== edge }
        return when {
            wall.surface is Plane -> shoulder(wall, edge, rim, other, target)
            other != null && wall.loops.size == 2 -> corner(wall, edge, rim, other, target)
            else -> null
        }
    }

    private fun shoulder(wall: Face, edge: Edge, rim: Circle, other: Edge?, target: Double): End? {
        val put = shifted(edge, target, rim)
        val turn = if (other != null && wall.loops.size == 2) {
            val limit = ring(other) ?: return null
            val side = across(other, wall) ?: return null
            side.surface is Cylinder && side.forward && limit.radius < old.radius && limit.radius > target
        } else {
            false
        }
        val cap = fitted(wall, mapOf(edge to put), turn = turn)
        return End(put, mapOf(wall to listOf(cap)), turn)
    }

    private fun corner(wall: Face, edge: Edge, rim: Circle, other: Edge, target: Double): End? {
        val lip = ring(other) ?: return null
        val plane = across(other, wall)?.takeIf { it.surface is Plane && it !== face } ?: return null
        val tip = Corner(wall, edge, plane, other)
        return when (val surface = wall.surface) {
            is Cone -> tip.bevel(lip, target)
            is Torus -> tip.roll(rim, lip, target, surface)
            else -> null
        }
    }

    private inner class Corner(val wall: Face, val edge: Edge, val plane: Face, val other: Edge) {
        fun bevel(lip: Circle, target: Double): End? {
            val passed = lip.radius < old.radius && target < lip.radius
            if (!wall.forward || !passed || plane.edges.size != 1) return null
            val put = shifted(edge, target, lip)
            val cap = fitted(plane, mapOf(other to put))
            return End(put, mapOf(wall to emptyList(), plane to listOf(cap)), true)
        }

        fun roll(rim: Circle, lip: Circle, target: Double, surface: Torus): End? {
            val radius = surface.major + (target - old.radius)
            val rounded = smoothAlong(edge, face, wall, fit) && smoothAlong(other, wall, plane, fit)
            if (!rounded || radius <= surface.minor || abs(surface.major - lip.radius) > fit.linear) return null
            val put = shifted(edge, target, rim)
            val top = shifted(other, radius, lip)
            val arc = fitted(wall, mapOf(edge to put, other to top), surface.copy(major = radius))
            val cap = fitted(plane, mapOf(other to top))
            return End(put, mapOf(wall to listOf(arc), plane to listOf(cap)), false)
        }
    }
}
