package dittocad.kernel.construct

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
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.over
import dittocad.kernel.topology.withLoops
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sign

internal fun removeRolledRim(body: Body, closing: Set<FaceName>, rounds: List<Round>, tolerance: Tolerance): Body? {
    val one = rounds.singleOrNull() ?: return null
    if (!one.arc.convex || one.chain != setOf(one.face) || closing != one.chain) return null
    val face = body.faceNamed(one.face) ?: return null
    return if (face.surface is Torus) outcomeOf { RolledRim(body, tolerance.over(body)).removed(face) }.orNull() else null
}

/** A round between a cone and a cylinder ends on a smaller round against a wall at each end. */
internal class RolledRim(private val body: Body, private val fit: Tolerance, private val incident: (Edge) -> List<Face> = body::facesOn) {
    private fun across(face: Face, edge: Edge) = incident(edge).singleOrNull { it !== face }

    fun removed(pick: Face): Body? {
        val sections = 4
        if (pick.surface !is Torus || pick.edges.size != sections || !pick.forward) return null
        val around = pick.edges.associateWith { across(pick, it) ?: return null }
        return closeRim(pick, around)
    }

    private fun closeRim(pick: Face, around: Map<Edge, Face>): Body? {
        val cylinder = around.values.singleOrNull { it.surface is Cylinder } ?: return null
        val cone = around.values.singleOrNull { it.surface is Cone } ?: return null
        val ends = around.filterValues { it !== cylinder && it !== cone }
        return Rim(pick, cylinder, cone).close(ends)
    }

    private fun common(first: Edge, second: Edge) = listOf(first.startVertex, first.endVertex).singleOrNull {
        it === second.startVertex || it === second.endVertex
    }

    private fun between(a: Face, b: Face) = a.edges.singleOrNull { b in incident(it) }

    private inner class Rim(val pick: Face, val barrel: Face, val taper: Face) {
        private val cone = taper.surface as Cone
        private val pipe = barrel.surface as Cylinder
        private val axis = cone.frame.z * sign(cone.slope)

        private fun aligned(): Boolean {
            val parallel = (axis cross pipe.frame.z).length <= fit.angular
            return parallel && cone.frame.offAxis(pipe.frame.origin) <= fit.linear && abs(cone.slope) > fit.angular
        }

        fun close(ends: Map<Edge, Face>): Body? {
            if (!aligned() || !barrel.forward || !taper.forward) return null
            val around = between(pick, barrel) ?: return null
            val along = between(pick, taper) ?: return null
            val ring = around.curve as? Circle ?: return null
            if (around.end - around.start >= PI || along.curve !is Circle) return null
            val centre = cone.frame.origin + cone.frame.z * ((pipe.radius - cone.radius) / cone.slope)
            val circle = Circle(ring.frame.copy(origin = centre), pipe.radius)
            val rim = Circle(Frame.fromZ(centre, axis), pipe.radius)
            val turns = ends.map { (edge, patch) -> Side(edge, patch).turn(rim, around, along) ?: return null }
            return closeBetween(around, along, circle, turns)
        }

        private fun closeBetween(around: Edge, along: Edge, circle: Circle, turns: List<Turn>): Body? {
            val moved = turns.flatMap { it.moved.entries }.associate { it.toPair() }
            val a = moved[around.startVertex] ?: return null
            val b = moved[around.endVertex] ?: return null
            val edge = Edge(circle, around.start, around.end, a, b)
            return joined(around, along, edge, turns)
        }

        private fun joined(around: Edge, along: Edge, edge: Edge, turns: List<Turn>): Body? {
            val changed = turns.flatMap { it.changed.entries }.associate { it.toPair() } + (around to edge)
            val moved = turns.flatMap { it.moved.entries }.associate { it.toPair() }
            val rows = turns.associate { it.face to it.surface }
            val across = turns.associate { it.rail.startVertex to it.rail }
            if (rows.size != 2 || across.size != 2 || moved.size != across.size * 2) return null
            val touched = changed.keys.flatMapTo(LinkedHashSet(), incident) + taper
            val made = touched.filterNot { it === pick }.associateWith { face ->
                val loops = face.loops.map { loop ->
                    val uses = loop.coedges.flatMap { use ->
                        val next = changed[use.edge]
                        when {
                            use.edge === along -> path(use, edge, across) ?: return null
                            next == null -> listOf(use)
                            else -> listOf(Coedge(next, (moved[use.startVertex] ?: use.startVertex) === next.startVertex))
                        }
                    }
                    Loop(uses)
                }
                listOf(replaced(face, rows[face], loops))
            }
            val result = carriedBody(body, made + (pick to emptyList()), emptyList())
            val tangent = turns.all { turn -> continuous(result, made.getValue(turn.face).single(), turn.mitre) }
            return result.takeIf { tangent && BodyCheck.soundSince(it, listOf(body), fit) }
        }

        private fun continuous(result: Body, patch: Face, mitre: Edge): Boolean = patch.edges.all { seam ->
            if (seam === mitre) return@all true
            val other = result.facesOn(seam).singleOrNull { it !== patch } ?: return@all false
            smoothAlong(seam, patch, other, fit)
        }

        private fun path(use: Coedge, edge: Edge, across: Map<Vertex, Edge>): List<Coedge>? {
            val before = across[use.startVertex] ?: return null
            val after = across[use.endVertex] ?: return null
            return listOf(Coedge(before, true), Coedge(edge, before.endVertex === edge.startVertex), Coedge(after, false))
        }

        private fun replaced(face: Face, surface: BSplineSurface?, loops: List<Loop>): Face {
            if (surface == null) return face.withLoops(loops)
            val start = Vec2(0.0, 0.0)
            val forward = (surface.normal(start) dot face.normalAt(surface.point(start))) > 0.0
            return Face(surface, forward, loops, face.name, face.origins)
        }

        private inner class Side(val edge: Edge, val patch: Face) {
            fun turn(rim: Circle, around: Edge, along: Edge): Turn? {
                if (patch.surface !is BSplineSurface || patch.edges.size != pick.edges.size) return null
                val at = common(edge, around) ?: return null
                val from = common(edge, along) ?: return null
                val side = patch.edges.mapNotNull { across(patch, it) }.singleOrNull { it.surface is Plane } ?: return null
                val pipeEnd = patch.edges.singleOrNull { it !== edge && common(it, edge) === at } ?: return null
                val line = between(patch, side) ?: return null
                val normal = side.normalAt(line.midpoint)
                val radius = radius(pipeEnd, normal) ?: return null
                val shape = ConeMitre(rim, abs(cone.slope), normal, radius, from.position, at.position)
                val patchMade = shape.patch(fit) ?: return null
                return ends(patchMade, line, pipeEnd, from, at)
            }

            private fun radius(pipeEnd: Edge, normal: Vec3): Double? {
                val round = across(patch, pipeEnd) ?: return null
                val support = round.surface as? Cylinder ?: return null
                if (!round.forward || (support.frame.z cross axis).length > fit.angular) return null
                return support.radius.takeIf { abs(normal dot axis) <= fit.angular && tangent() }
            }

            private fun tangent() = patch.edges.all { seam ->
                val other = across(patch, seam) ?: return@all false
                smoothAlong(seam, patch, other, fit)
            }

            private fun ends(made: BSplineSurface, line: Edge, pipeEnd: Edge, from: Vertex, at: Vertex): Turn? {
                val foot = common(line, pipeEnd) ?: return null
                val base = if (line.startVertex === foot) line.endVertex else line.startVertex
                val weights = made.weights ?: return null
                val top = made.net.last()
                val a = Vertex(top.first())
                val b = Vertex(top.last())
                val moved = mapOf(foot to a, at to b)
                val mitre = BSplineCurve(made.degreeV, made.knotsV, top, weights.last())
                fun border(i: Int) = BSplineCurve(made.degreeU, made.knotsU, made.net.map { it[i] }, weights.map { it[i] })
                val rail = Edge(border(top.lastIndex), 0.0, 1.0, from, b)
                val fresh = mapOf(edge to rail, pipeEnd to Edge(mitre, 0.0, 1.0, a, b), line to Edge(border(0), 0.0, 1.0, base, a))
                val extra = moved.map { (old, new) -> extension(old, new) ?: return null }
                return Turn(patch, made, rail, fresh.getValue(pipeEnd), moved, fresh + extra)
            }

            private fun extension(old: Vertex, new: Vertex): Pair<Edge, Edge>? {
                val leg = body.edgesEnding(old).singleOrNull { it !in patch.edges && it !in pick.edges } ?: return null
                val line = leg.curve as? Line ?: return null
                val t = line.parameter(new.position)
                if (line.point(t).distanceTo(new.position) > fit.linear) return null
                return when {
                    leg.startVertex === old && t < leg.start -> leg to Edge(line, t, leg.end, new, leg.endVertex)
                    leg.endVertex === old && t > leg.end -> leg to Edge(line, leg.start, t, leg.startVertex, new)
                    else -> null
                }
            }
        }
    }

    private class Turn(
        val face: Face,
        val surface: BSplineSurface,
        val rail: Edge,
        val mitre: Edge,
        val moved: Map<Vertex, Vertex>,
        val changed: Map<Edge, Edge>,
    )
}
