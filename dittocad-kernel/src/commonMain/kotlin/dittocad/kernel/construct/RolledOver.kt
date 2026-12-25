package dittocad.kernel.construct

import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.beyond
import dittocad.kernel.geometry.intersect
import dittocad.kernel.geometry.widened
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.facesCalledAny

/** The fillets among [all] rolled over an end of a face of [closing], run on round their ball for [turns] radii over the gap it leaves. */
internal class RolledOver(
    private val body: Body,
    private val closing: Set<FaceName>,
    all: List<Round>,
    private val turns: Double,
    private val tolerance: Tolerance,
) {
    private class Rolled(val off: Face, val face: Face, val over: Edge, val surface: Surface, val reach: Double) {
        val spline: BSplineSurface? get() = surface as? BSplineSurface
    }

    private val edgeRuns = EdgeRuns(body, tolerance)

    private val rounds = all.associateBy { it.face }

    private val met: List<Pair<Rolled, Tip>> = body.facesCalledAny(closing)
        .flatMap { off -> off.edges.mapNotNull { rolling(off, it) } }
        .mapNotNull { run -> outcomeOf { tipOf(run) }.orNull()?.let { run to it } }

    /** The B-spline fillets' surfaces, run on past the edges they were rolled over. */
    val surfaces: Map<Face, BSplineSurface> = met.map { it.first }.mapNotNull { run -> run.spline?.let { run.face to it } }.toMap()

    /** Where the edge two sides meet in ends on such a fillet, and its own corners that stay, by the names of their faces. */
    val tips: Map<Set<FaceName>, Vec3> = met.flatMap { (run, tip) -> listOf(tip) + staying(run) }.associate { it.faces to it.at }

    private class Tip(val faces: Set<FaceName>, val at: Vec3)

    private fun staying(run: Rolled): List<Tip> = listOf(run.over.startVertex, run.over.endVertex).map { corner ->
        val faces = body.edgesEnding(corner).flatMap(body::facesOn).mapTo(LinkedHashSet()) { it.name }
        Tip(faces - closing, corner.position)
    }

    private fun rolling(off: Face, over: Edge): Rolled? {
        val face = body.facesOn(over).singleOrNull { it.name !in closing } ?: return null
        val round = rounds[face.name]?.takeIf { over in it.rails && off.name in it.sides.first + it.sides.second } ?: return null
        val surface = if (face.surface is BSplineSurface) runOn(face, over, round) else face.surface
        return surface?.let { Rolled(off, face, over, it, round.radius * turns) }
    }

    private fun runOn(face: Face, over: Edge, round: Round): BSplineSurface? {
        val (surface, border) = railBorder(face.surface, over, face) ?: return null
        return surface.widened(border, round.radius, if (round.arc.convex == face.forward) -1.0 else 1.0, round.radius * turns)
    }

    private fun tipOf(run: Rolled): Tip? {
        val ends = listOf(run.over.startVertex, run.over.endVertex)
        val (a, b) = ends.map { sideAt(run, it) ?: return null }
        val middle = run.over.midpoint
        val use = run.off.loops.flatMap { it.coedges }.singleOrNull { it.edge === run.over } ?: return null
        val along = run.over.curve.derivative(run.over.curve.parameter(middle)) * (if (use.forward) 1.0 else -1.0)
        val gap = run.off.normalAt(middle) cross along
        val box = Aabb.of(ends.map { it.position } + middle).grown(run.reach)
        val seams = (intersect(a.surface, b.surface, tolerance, box) as? SurfaceIntersection.Curves)?.curves.orEmpty()
        return seams.flatMap { edgeRuns.contacts(it, run.surface, middle, box.size.length) }
            .filter { box.contains(it) && (it - middle) dot gap > 0.0 && run.surface.beyond(it) <= tolerance.linear }
            .minByOrNull { it.distanceTo(middle) }
            ?.let { Tip(setOf(a.name, b.name, run.face.name), it) }
    }

    /** The face that stays beside the one that comes off at [corner], an end of the edge it was rolled over. */
    private fun sideAt(run: Rolled, corner: Vertex): Face? =
        run.off.edges.singleOrNull { it !== run.over && (it.startVertex === corner || it.endVertex === corner) }
            ?.let { rail -> body.facesOn(rail).singleOrNull { it.name !in closing } }
}
