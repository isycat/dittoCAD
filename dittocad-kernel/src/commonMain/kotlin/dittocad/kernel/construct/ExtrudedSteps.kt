package dittocad.kernel.construct

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.between
import dittocad.kernel.geometry.offsetInPlane
import dittocad.kernel.geometry.transposed
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.over
import dittocad.kernel.topology.withLoops
import kotlin.math.abs

// The normal of an extrusion stays in the end plane along each profile.
internal class ExtrudedSteps(
    private val body: Body,
    private val face: Face,
    asked: Tolerance,
    private val neighbours: (Edge) -> List<Face> = body::facesOn,
) {
    private val fit = asked.over(body)
    private val precision = asked

    fun moved(distance: Double): Body? = section(distance)?.let { cut ->
        val landing = cut.landing
        if (SplineSheets(landing, fit).regular()) {
            Step(cut.axis, distance, cut.uses).join(landing, cut.walls, cut.sides)
        } else {
            ClosingProfile(body, face, fit, distance).join(cut.walls, cut.sides, cut.axis)
        }
    }

    fun supported(distance: Double): Body? {
        if (distance <= fit.linear) return null
        val cut = section(distance) ?: return null
        val continuation = ProfileSupport(body, face, fit, neighbours)
        val support = continuation.between(cut.sides) ?: return null
        return if (SplineSheets(cut.landing, fit).regular()) {
            Step(cut.axis, distance, cut.uses).supported(cut, support, continuation)
        } else {
            null
        }
    }

    internal class Section(
        val axis: Vec3,
        val uses: List<Coedge>,
        val walls: Map<Coedge, Face>,
        val sides: List<Coedge>,
        val landing: OffsetSurface,
    )

    private fun section(distance: Double): Section? {
        val surface = face.surface as? BSplineSurface ?: return null
        val uses = face.loops.singleOrNull()?.coedges ?: return null
        return direction(surface)?.takeIf { valid(uses, distance) }?.let { lifted(surface, it, distance, uses) }
    }

    private fun valid(uses: List<Coedge>, distance: Double) =
        abs(distance) > fit.linear && uses.map { it.startVertex }.distinct().size == uses.size

    private fun lifted(surface: BSplineSurface, axis: Vec3, distance: Double, uses: List<Coedge>): Section? {
        val (ends, sides) = uses.partition { it.edge.curve is BSplineCurve }
        if (ends.size != 2 || sides.size != ends.size || !sides.all { along(it.edge, axis) }) return null
        val walls = ends.associateWith { cap(it.edge, axis) ?: return null }
        val landing = OffsetSurface(surface, if (face.forward) distance else -distance)
        return Section(axis, uses, walls, sides, landing).takeIf { walls.values.distinct().size == ends.size }
    }

    private fun cap(edge: Edge, axis: Vec3): Face? {
        val owner = neighbours(edge).singleOrNull { it !== face } ?: return null
        val plane = owner.surface as? Plane ?: return null
        return owner.takeIf { (plane.frame.z cross axis).length <= fit.angular }
    }

    private fun along(edge: Edge, axis: Vec3): Boolean {
        val line = edge.curve as? Line ?: return false
        return (line.direction cross axis).length <= fit.angular
    }

    private fun direction(base: BSplineSurface): Vec3? {
        val s = when {
            base.degreeV == 1 -> base
            base.degreeU == 1 -> base.transposed()
            else -> return null
        }
        if (s.net.first().size != 2 || s.weights != null) return null
        val delta = s.net.first().last() - s.net.first().first()
        val same = s.net.all { row -> (row.last() - row.first() - delta).length <= fit.linear }
        return if (same && delta.length > fit.linear) delta.normalized() else null
    }

    private inner class Step(val axis: Vec3, val distance: Double, val uses: List<Coedge>) {
        private val rails = uses.associate { use ->
            val v = use.startVertex
            val delta = face.normalAt(v.position) * distance
            v to Edge(Line(v.position, delta.normalized()), 0.0, delta.length, v, Vertex(v.position + delta))
        }

        fun join(landing: OffsetSurface, ends: Map<Coedge, Face>, sides: List<Coedge>): Body? {
            val lifted = ends.keys.associateWith { profile(it) ?: return null }
            val panels = sides.associateWith { strip(it) ?: return null }
            val rim = lifted + panels.mapValues { it.value.top }
            val surface = Face(landing, face.forward, listOf(Loop(uses.map(rim::getValue))), face.name, face.origins)
            val steps = panels.values.mapIndexed { i, strip -> strip.panel(FaceName("${face.name.value}~step$i"), rails) }
            val walls = ends.entries.associate { (use, owner) -> owner to extended(owner, use, lifted.getValue(use)) }
            return CrossingWalls(body, face, fit).join(listOf(surface), steps, walls, distance > 0)
        }

        fun supported(cut: Section, support: ProfileSupport.Support, continuation: ProfileSupport): Body? {
            val rims = cut.walls.keys.associateWith { profile(it, precision.linear) ?: return null }
            val panel = strip(support.step) ?: return null
            return continuation.join(cut, rims, support, panel, rails)
        }

        private fun profile(use: Coedge, accuracy: Double = fit.linear): Coedge? {
            val edge = use.edge
            val a = rails.getValue(edge.startVertex).endVertex
            val b = rails.getValue(edge.endVertex).endVertex
            val base = (edge.curve as BSplineCurve).between(edge.start, edge.end)
            val left = axis cross base.derivative(edge.start)
            val shift = if ((left dot face.normalAt(edge.startVertex.position)) > 0) distance else -distance
            val rim = base.offsetInPlane(shift, axis, accuracy)
            val top = Edge(rim, rim.from, rim.to, a, b)
            return Coedge(top, use.forward).takeIf { top.endGap <= fit.linear }
        }

        private fun strip(use: Coedge): NormalSteps.Strip? {
            val a = rails.getValue(use.edge.startVertex)
            val b = rails.getValue(use.edge.endVertex)
            val delta = b.endVertex.position - a.endVertex.position
            if ((delta cross axis).length > fit.linear || delta.length <= fit.linear) return null
            val edge = Edge(Line(a.endVertex.position, delta.normalized()), 0.0, delta.length, a.endVertex, b.endVertex)
            val normal = delta cross (a.endVertex.position - a.startVertex.position)
            val plane = Plane(Frame.fromZ(a.startVertex.position, normal))
            return NormalSteps.Strip(use, Coedge(edge, use.forward), plane, use.forward)
        }

        private fun extended(owner: Face, use: Coedge, lifted: Coedge): Face {
            fun path(side: Coedge) = if (side.edge !== use.edge) {
                listOf(side)
            } else {
                val a = Coedge(rails.getValue(side.startVertex), true)
                val b = Coedge(rails.getValue(side.endVertex), false)
                listOf(a, lifted.reversed(), b)
            }
            return owner.withLoops(owner.loops.map { Loop(it.coedges.flatMap(::path)) })
        }
    }
}
