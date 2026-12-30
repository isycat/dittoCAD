package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.foldsOffset
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesCalledAny
import dittocad.kernel.topology.heldOn
import dittocad.kernel.topology.localUses
import dittocad.kernel.topology.reachable
import dittocad.kernel.topology.withLoops
import kotlin.math.abs

private typealias Rails = Set<Edge>

internal class FoldedRounds(
    private val body: Body,
    private val wall: Double,
    private val part: Set<Face>,
    move: OffsetMove,
    private val fit: Tolerance,
) {
    private val closing = part.filter(move::closesUp).toSet()

    fun reduced(): Body? {
        val lost = part.asSequence().filterNot { it in closing }.mapNotNull { face -> rails(face)?.let { face to it } }.toMap()
        if (lost.isEmpty()) return null
        val byName = lost.mapKeys { it.key.name }
        return Collapse(body, closing + lost.keys, fit.linear) { f, e -> byName[f.name]?.let { e in it } }.result()
    }

    fun underOpening(slot: Face): Body? {
        val folded = part.filter { face ->
            val surface = face.surface as? BSplineSurface
            surface != null && face.loops.size == 1 && surface.foldsOffset(if (face.forward) -wall else wall)
        }.toSet()
        if (body.facesBeside(slot).none { it in folded }) return null
        val gone = closing + folded
        val rims = folded.mapNotNull { face -> supports(face, gone)?.let { face to it } }.toMap()
        val sections = rims.mapValues { (face, rails) -> face.edges.filterNot { it in rails }.mapNotNull { section(face, it) } }
        if (rims.size != folded.size || !closesTogether(folded, sections)) return null
        val byName = rims.mapKeys { it.key.name }
        val reduced = Collapse(body, gone, fit.linear) { f, e -> byName[f.name]?.let { e in it } }.result()
        val affected = folded.flatMap { body.facesBeside(it) }.filterNot { it in gone }.map { it.name }.toSet()
        return withoutRetracedLoops(reduced, affected)
    }

    private fun closesTogether(folded: Set<Face>, sections: Map<Face, List<Double>>): Boolean {
        if (sections.values.any { radii -> radii.any { it > wall + fit.linear } }) return false
        val seeds = sections.filterValues { radii -> radii.any { abs(it - wall) <= fit.linear } }.keys
        val linked = mutableSetOf<Face>()
        for (seed in seeds) {
            if (seed !in linked) linked += reachable(seed) { face -> body.facesBeside(face).filter { it in folded } }
        }
        return linked == folded
    }

    private fun supports(face: Face, gone: Set<Face>): Rails? {
        val rails = face.edges.mapNotNull { edge ->
            val other = side(face, edge)
            if (other != null && other !in gone && touchesAlong(face, other, edge)) edge to other else null
        }
        return rails.map { it.first }.toSet().takeIf { rails.map { it.second }.distinct().size == 2 }
    }

    private fun touchesAlong(face: Face, other: Face, edge: Edge): Boolean =
        listOf(edge.startVertex.position, edge.midpoint, edge.endVertex.position).all { p ->
            val alignment = face.normalAt(p) dot other.normalAt(p)
            wall * (1.0 - alignment) <= fit.linear
        }

    private fun section(face: Face, edge: Edge): Double? {
        val arc = edge.curve as? Circle ?: return null
        val outward = (face.normalAt(edge.midpoint) dot (edge.midpoint - arc.frame.origin)) > 0
        return arc.radius.takeIf { outward }
    }

    // A split rail can return along itself when both ends close, leaving a loop with no area.
    private fun withoutRetracedLoops(reduced: Body, affected: Set<FaceName>): Body {
        val replaced = reduced.facesCalledAny(affected).mapNotNull { face ->
            val loops = face.loops.filterNot { loop ->
                val uses = loop.coedges
                uses.size == 2 && uses.first() == uses.last().reversed() && reduced.localUses(uses.first().edge).size == 2
            }
            if (loops.size == face.loops.size) null else face to listOf(face.withLoops(loops))
        }.toMap()
        return if (replaced.isEmpty()) reduced else carriedBody(reduced, replaced, emptyList())
    }

    private fun rails(face: Face): Rails? {
        if (face.loops.size != 1) return null
        return when (val surface = face.surface) {
            is BSplineSurface -> {
                val supports = continued(face) ?: joined(face)
                supports?.takeIf { surface.foldsOffset(if (face.forward) -wall else wall) }
            }
            is Torus -> spindle(face, surface)
            else -> null
        }
    }

    private fun side(face: Face, edge: Edge) = body.facesOn(edge).singleOrNull { it !== face }

    private fun continued(face: Face): Rails? {
        val edges = face.loops.single().coedges.map { it.edge }
        val simple = edges.size == 4 && edges.toSet().size == edges.size
        if (!simple) return null
        val end = edges.indexOfFirst { e ->
            val arc = e.curve as? Circle
            val closes = arc != null && arc.radius < wall && side(face, e) in closing
            closes && (face.normalAt(e.midpoint) dot (e.midpoint - arc.frame.origin)) > 0
        }
        if (end < 0) return null
        val guide = edges[end].curve as Circle
        val far = edges[(end + 2) % edges.size]
        val rails = edges.filterIndexed { i, _ -> i % 2 != end % 2 }.toSet()
        val walls = rails.mapNotNull { side(face, it) }.toSet()
        val across = opposite(guide, far, face, walls)
        return rails.takeIf { walls.size == 2 && across && touches(guide, walls) }
    }

    fun restored(made: Body, name: String): Body? {
        val patches = closing.flatMap(body::facesBeside).distinct().filter {
            it.forward && it.surface is BSplineSurface && joined(it) != null && made.faceCalled(inner(name, it)) == null
        }
        val precision = fit.heldOn(body)
        val restored = patches.fold(made) { solid, patch ->
            val corner = corner(solid, patch, name) ?: return@fold solid
            corner.fill(solid, OffsetSurface(patch.surface as BSplineSurface, -wall), inner(name, patch), precision) ?: return null
        }
        return restored.takeIf { patches.isEmpty() || BodyCheck.soundSince(it, listOf(made), precision) }
    }

    private fun inner(name: String, face: Face) = FaceName("$name.${face.name.value}")

    private fun corner(solid: Body, patch: Face, name: String): CornerSeam? {
        val sides = body.facesBeside(patch).mapNotNull { solid.faceCalled(inner(name, it)) }
        val turn = sides.singleOrNull { it.surface is Torus }
        val shaft = sides.singleOrNull { it.surface is Cylinder && !it.forward }
        val cove = sides.singleOrNull { it.surface is Cylinder && it.forward }
        return if (turn != null && shaft != null && cove != null) besideFlat(solid, shaft, turn, cove) else null
    }

    private fun besideFlat(solid: Body, shaft: Face, turn: Face, cove: Face): CornerSeam? {
        val common = solid.facesBeside(turn).intersect(solid.facesBeside(cove))
        val flat = common.singleOrNull { it.surface is Plane } ?: return null
        val axis = (cove.surface as Cylinder).frame.z
        val plane = flat.surface as Plane
        val seam = turn.edges.singleOrNull { it in cove.edges } ?: return null
        val along = abs(plane.frame.z dot axis) <= fit.angular
        val ends = listOf(seam.startVertex, seam.endVertex).map(solid::edgesEnding)
        val meets = ends.all { it.size == 3 } && listOf(shaft, flat).all { face ->
            ends.count { pair -> pair.count { it in face.edges } == 2 } == 1
        }
        return if (along && meets) CornerSeam(shaft, turn, cove, flat) else null
    }

    private fun touches(arc: Circle, walls: Set<Face>): Boolean = walls.all { side ->
        val sign = if (side.forward) 1.0 else -1.0
        abs(side.surface.signedDistance(arc.frame.origin) * sign + arc.radius) <= fit.linear
    }

    private fun opposite(arc: Circle, far: Edge, face: Face, walls: Set<Face>): Boolean {
        val other = far.curve as? Circle
        if (other != null) return abs(other.radius - arc.radius) <= fit.linear && touches(other, walls)
        val next = side(face, far) ?: return false
        return when (val support = next.surface) {
            is Torus -> next in closing && abs(support.minor - arc.radius) <= fit.linear
            is Cylinder -> next.forward && walls.any { end ->
                val turn = end.surface as? Torus
                val matching = turn != null && !end.forward && abs(turn.minor - arc.radius) <= fit.linear
                matching && abs(turn.major - turn.minor - support.radius) <= fit.linear
            }
            else -> false
        }
    }

    // Opposite concave sides meet on the surviving barrel when the smaller convex cylinder closes.
    private fun joined(face: Face): Rails? {
        val links = face.edges.associateWith { side(face, it) }
        val rails = links.filter { (edge, side) ->
            val radius = (edge.curve as? Circle)?.radius
            val concave = side != null && !side.forward && (side.surface is Cylinder || side.surface is Torus)
            concave && radius != null && radius < wall
        }
        val supports = (links - rails.keys).values.filterNotNull().toSet()
        val closed = supports.singleOrNull { it in closing }?.surface as? Cylinder
        if (rails.size != 2 || supports.size != 2 || closed == null) return null
        val rest = supports.single { it !in closing }
        val shaft = rest.surface as? Cylinder
        val torus = rails.values.singleOrNull { it?.surface is Torus }?.surface as? Torus
        val cove = rails.values.singleOrNull { it?.surface is Cylinder }?.surface as? Cylinder
        if (shaft == null || torus == null || cove == null) return null
        val arcs = rails.keys.map { it.curve as Circle }
        val same = arcs.all { abs(it.radius - closed.radius) <= fit.linear }
        return rails.keys.takeIf { same && rest.forward && torus.commonContact(shaft, cove, fit) != null }
    }

    // As the offset pin closes, its concave return would extend through its axis.
    private fun spindle(face: Face, ring: Torus): Rails? {
        val turns = !face.forward && ring.major < ring.minor + wall && face.edges.size == 4
        if (!turns) return null
        val sides = face.edges.associateWith { side(face, it) }
        val pin = sides.values.singleOrNull { it in closing && it?.surface is Cylinder } ?: return null
        val bowl = sides.filterValues { it != null && it.surface is Cylinder && !it.forward }.keys.singleOrNull()
        val cap = sides.filterValues { it?.surface is Plane && it in body.facesBeside(pin) }.keys.singleOrNull()
        val end = cap?.let { sides[it] }
        val beyond = end != null && movedPast(end, ring)
        val holds = beyond && touches(pin.surface as Cylinder, ring)
        return if (holds && bowl != null) setOf(cap, bowl) else null
    }

    private fun touches(cylinder: Cylinder, ring: Torus): Boolean {
        val aligned = (cylinder.frame.z cross ring.frame.z).length <= fit.angular
        val centered = ((cylinder.frame.origin - ring.frame.origin) cross ring.frame.z).length <= fit.linear
        return aligned && centered && abs(cylinder.radius + ring.minor - ring.major) <= fit.linear
    }

    private fun movedPast(end: Face, ring: Torus): Boolean {
        val normal = end.normalAt(ring.frame.origin)
        val plane = end.surface as Plane
        val extent = (plane.frame.origin - ring.frame.origin) dot normal
        return abs(normal dot ring.frame.z) <= fit.angular && extent > fit.linear && extent < wall - fit.linear
    }
}
