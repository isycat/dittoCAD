package dittocad.kernel.blend

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.chainedLoops
import dittocad.kernel.construct.straightEdge
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Transform
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.withLoops
import kotlin.math.abs

/** A complete blend around a flat end, with the same setbacks along the cap and sides all the way round. */
class UprightRim private constructor(private val end: Face, private val strips: List<RimStrip>, val corner: BlendCorner) {
    val cap: FaceName = end.name
    val sides: Set<FaceName> = strips.mapTo(linkedSetOf()) { it.wall.name }
    val faces: Set<FaceName> = strips.mapTo(linkedSetOf()) { it.patch.name }
    val fillet: Boolean = strips.first().patch.surface is Cylinder
    val size: Double = strips.first().width
    val second: Double = strips.first().height

    /** Extend the walls along their generators until they meet the cap. */
    fun removed(body: Body, tolerance: Tolerance): Body? {
        if (body.faceCalled(cap) !== end) return null
        val shift = Transform.translation(end.normalAt(end.edges.first().midpoint) * second)
        val rails = strips.mapTo(mutableSetOf()) { it.foot.edge }
        val vertices = strips.map { it.foot.startVertex }
        val moved = vertices.associateWith { Vertex(shift.point(it.position)) }
        val seams = vertices.mapNotNull { seamAt(body, it, rails) }
        if (seams.size != vertices.size || rails.any { it.startVertex !in moved || it.endVertex !in moved }) return null
        val changes = rails.associateWith { edge ->
            Edge(edge.curve.transformed(shift), edge.start, edge.end, moved.getValue(edge.startVertex), moved.getValue(edge.endVertex))
        }
        val raisedSeams = seams.associateWith { seam ->
            straightEdge(moved[seam.startVertex] ?: seam.startVertex, moved[seam.endVertex] ?: seam.endVertex)
        }
        return raised(body, changes + raisedSeams, tolerance)
    }

    /** The straight edge between two of the walls that ends at [at], a corner of the rim's [rails]. */
    private fun seamAt(body: Body, at: Vertex, rails: Set<Edge>): Edge? = body.edgesEnding(at)
        .singleOrNull { edge -> edge !in rails && body.facesOn(edge).all { it.name in sides } }
        ?.takeIf { it.curve is Line }

    private fun raised(body: Body, edges: Map<Edge, Edge>, fit: Tolerance): Body? {
        fun altered(use: Coedge) = edges[use.edge]?.let { Coedge(it, use.forward) } ?: use
        val loop = chainedLoops(strips.map { altered(it.foot).reversed() }, emptyList())?.singleOrNull() ?: return null
        val walls = strips.associate { strip ->
            val face = strip.wall
            face to listOf(face.withLoops(face.loops.map { Loop(it.coedges.map(::altered)) }))
        }
        val gone = strips.associate { it.patch to emptyList<Face>() }
        val bare = carriedBody(body, walls + gone + (end to listOf(end.withLoops(listOf(loop)))), emptyList())
        return bare.takeIf { BodyCheck.findingsSince(it, listOf(body), fit).isEmpty() }
    }

    private fun matches(body: Body, fit: Tolerance): Boolean {
        val made = remade(body, fit) ?: return false
        val top = made.faceCalled(cap) ?: return false
        return sameRimPatch(end, top, fit) && strips.all { strip ->
            made.faceCalled(strip.wall.name)?.let(made::facesBeside).orEmpty().any { sameRimPatch(strip.patch, it, fit) }
        }
    }

    /** [body] with the blend taken off and made again. */
    private fun remade(body: Body, fit: Tolerance): Body? {
        val bare = removed(body, fit) ?: return null
        val edges = bare.faceCalled(cap)?.edges ?: return null
        val name = "${cap.value}.rim"
        return if (fillet) {
            Blends.fillet(bare, edges, size, name, fit, corner = corner)
        } else {
            Blends.chamfer(bare, edges, size, name, fit, second = second, along = setOf(cap), corner = corner)
        }.orNull()
    }

    companion object {
        /** A corner belongs to the row only when rolling or cutting the restored rim gives back every patch. */
        fun read(body: Body, cap: Face, tolerance: Tolerance): UprightRim? = read(body, cap, tolerance, body::facesOn)

        internal fun read(body: Body, cap: Face, tolerance: Tolerance, incident: (Edge) -> List<Face>): UprightRim? {
            if (cap.surface !is Plane || cap.loops.size != 1) return null
            val measured = RimSections(body, cap, tolerance, incident)
            val runs = measured.runs() ?: return null
            val corners = measured.corners(runs) ?: return null
            val mode = if (corners.first().patch.surface is BSplineSurface) BlendCorner.EVEN else BlendCorner.TOOL_ACCURATE
            val rim = UprightRim(cap, runs + corners, mode)
            val each = rim.sides.size == runs.size + corners.size && rim.faces.size == rim.sides.size
            return rim.takeIf { each && outcomeOf { it.matches(body, tolerance) }.orNull() == true }
        }
    }
}

private class RimStrip(val patch: Face, val wall: Face, val foot: Coedge, val width: Double, val height: Double)

private class RimSections(
    private val body: Body,
    private val cap: Face,
    private val fit: Tolerance,
    private val incident: (Edge) -> List<Face>,
) {
    private val up = cap.normalAt(cap.edges.first().midpoint)

    fun runs(): List<RimStrip>? {
        val runs = cap.edges.filter { it.curve is Line }.map { run(it) ?: return null }
        val first = runs.firstOrNull() ?: return null
        val round = first.patch.surface is Cylinder
        return runs.takeIf {
            runs.all { strip ->
                (strip.patch.surface is Cylinder) == round &&
                    abs(strip.height - first.height) <= fit.linear && abs(strip.width - first.width) <= fit.linear
            }
        }
    }

    private fun run(high: Edge): RimStrip? {
        val patch = incident(high).singleOrNull { it !== cap } ?: return null
        if (patch.surface !is Plane && patch.surface !is Cylinder) return null
        val low = across(patch, high) ?: return null
        val wall = incident(low).singleOrNull { it !== patch } ?: return null
        val out = wall.normalAt(low.midpoint)
        val width = (low.midpoint - high.midpoint) dot out
        val height = (high.midpoint - low.midpoint) dot up
        val upright = wall.surface is Plane && abs(up dot out) <= fit.angular
        val foot = wall.loops.flatMap { it.coedges }.singleOrNull { it.edge === low }
        return if (upright && foot != null && minOf(width, height) > fit.linear) RimStrip(patch, wall, foot, width, height) else null
    }

    /** The other straight edge of [patch] along [high]. */
    private fun across(patch: Face, high: Edge): Edge? {
        val along = (high.endVertex.position - high.startVertex.position).normalized()
        return patch.edges.singleOrNull { edge ->
            val line = edge.curve as? Line
            edge !== high && line != null && (line.direction cross along).length <= fit.angular
        }
    }

    fun corners(runs: List<RimStrip>): List<RimStrip>? {
        val straight = runs.mapTo(mutableSetOf()) { it.patch }
        val beside = runs.flatMapTo(mutableSetOf()) { body.facesBeside(it.patch) }
        val around = beside - cap - straight - runs.mapTo(mutableSetOf()) { it.wall }
        if (around.isEmpty() || body.facesBeside(cap).any { it !in straight && it !in around }) return null
        return around.map { corner(it, runs.first()) ?: return null }
    }

    private fun corner(patch: Face, run: RimStrip): RimStrip? {
        if (patch.surface !is BSplineSurface && patch.surface !is Cone && patch.surface !is Torus) return null
        val low = patch.edges.singleOrNull { edge ->
            val arc = edge.curve as? Circle
            arc != null && (arc.frame.z cross up).length <= fit.angular &&
                abs((edge.midpoint - run.foot.edge.midpoint) dot up) <= fit.linear
        } ?: return null
        val wall = incident(low).singleOrNull { it !== patch } ?: return null
        val cylinder = wall.surface as? Cylinder ?: return null
        if (cylinder.radius >= run.width - fit.linear || (cylinder.frame.z cross up).length > fit.angular) return null
        val foot = wall.loops.flatMap { it.coedges }.singleOrNull { it.edge === low } ?: return null
        return RimStrip(patch, wall, foot, run.width, run.height)
    }
}
