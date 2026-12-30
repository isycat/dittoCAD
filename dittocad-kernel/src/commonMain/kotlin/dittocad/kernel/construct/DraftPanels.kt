package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.tried
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.over
import kotlin.math.PI

// At a planar end the wedge's cap becomes part of the end face. The other panels stay whole.
internal class DraftPanels private constructor(
    private val source: Body,
    private val face: Face,
    private val neutral: Frame,
    private val full: Body,
    private val draft: Start,
    private val local: Set<Face>,
) : DragRefit {
    private class Start(val angle: Double, val tolerance: Tolerance)

    private val first = draft.angle
    private val fit = draft.tolerance
    private val patch = Body(local.toList())
    private val names = local.mapTo(LinkedHashSet()) { it.name }

    override fun agrees(value: Double, expected: Body): Boolean {
        if (value == first || value == 0.0) return false
        return local.all { was ->
            val other = expected.facesCalled(was.name).singleOrNull() ?: return@all false
            was.origins == other.origins && was.forward == other.forward &&
                was.edges.filter { it in face.edges }.all { it in other.edges }
        } && proves(value, expected, patch, fit)
    }

    override fun at(value: Double): Body? = tried {
        if (value == first) return@tried full
        if (value == 0.0) return@tried source
        if (!value.isFinite() || value < first || value >= PI / 2) return@tried null
        val move = DraftMove(setOf(face.name), value, neutral, fit)
        val wall = move.surfaceOf(face) as? BSplineSurface ?: return@tried null
        val part = WedgeDraft(source, face, wall, move.forwardOf(face), fit).panels() ?: return@tried null
        attached(part.first, part.second)
    }

    private fun attached(out: Boolean, tool: Body): Body? = run {
        val top = tool.facesCalled(face.name).singleOrNull() ?: return@run null
        val panels = tool.facesBeside(top).filterNot { it.surface === face.surface }
        val cap = panels.singleOrNull { it.name !in names } ?: return@run null
        val seam = cap.edges.singleOrNull { it in face.edges } ?: return@run null
        val end = source.facesOn(seam).singleOrNull { it !== face } ?: return@run null
        val placed = local.singleOrNull { it.name == end.name } ?: return@run null
        if (!sameEnd(cap, end, placed, out)) return@run null
        val pieces = (panels + top).associateBy { if (it === cap) placed.name else it.name }
        if (pieces.keys != names || pieces.size != panels.size + 1) return@run null
        val sides = pieces.entries.associate { it.value to it.key }
        val joins = paired(tool, pieces, sides, out) ?: return@run null
        stitched(pieces, joins, placed, out)
    }

    private fun sameEnd(cap: Face, end: Face, placed: Face, out: Boolean): Boolean {
        if (placed.surface !is Plane || placed.surface != cap.surface || placed.forward != end.forward) return false
        if (cap.surface != end.surface) return false
        val seam = cap.loops.singleOrNull()?.coedges?.singleOrNull { it.edge in face.edges } ?: return false
        val mate = end.loops.flatMap { it.coedges }.singleOrNull { it.edge === seam.edge } ?: return false
        return (seam.forward != mate.forward) == out
    }

    private fun paired(
        tool: Body,
        pieces: Map<FaceName, Face>,
        sides: Map<Face, FaceName>,
        out: Boolean,
    ): MutableMap<Pair<FaceName, FaceName>, Coedge>? {
        val joins = linkedMapOf<Pair<FaceName, FaceName>, Coedge>()
        for ((name, piece) in pieces) {
            val loop = piece.loops.singleOrNull() ?: return null
            for (use in loop.coedges) {
                val other = tool.facesOn(use.edge).singleOrNull { it !== piece }
                val beside = sides[other] ?: continue
                if (joins.put(name to beside, if (out) use else use.reversed()) != null) return null
            }
        }
        return joins
    }

    private fun stitched(
        pieces: Map<FaceName, Face>,
        joins: MutableMap<Pair<FaceName, FaceName>, Coedge>,
        end: Face,
        out: Boolean,
    ): Body? = run {
        val layout = Layout(full, local)
        val changes = local.associateWith { was ->
            val piece = pieces.getValue(was.name)
            if (was !== end && (piece.forward == was.forward) != out) return@run null
            if (was.surface::class != piece.surface::class) return@run null
            val loops = was.loops.map { loop ->
                val uses = loop.coedges.map { use ->
                    val other = full.facesOn(use.edge).singleOrNull { it !== was } ?: return@run null
                    if (other in local) {
                        joins.remove(was.name to other.name) ?: return@run null
                    } else {
                        if (was !== end && use.edge !in piece.edges) return@run null
                        use
                    }
                }
                Loop(uses)
            }
            val now = Face(if (was === end) was.surface else piece.surface, was.forward, loops, was.name, was.origins)
            if (!layout.keeps(was, now, fit)) return@run null
            listOf(now)
        }
        if (joins.isNotEmpty()) return@run null
        val result = carriedBody(full, changes, emptyList())
        result.takeIf {
            BodyCheck.newFindings(it, listOf(full), fit).isEmpty() && clearForRefit(full, it, names - end.name, fit)
        }
    }

    companion object {
        fun prepare(
            from: Body,
            made: Body,
            faces: Set<FaceName>,
            angle: Double,
            neutral: Frame,
            tolerance: Tolerance = Tolerance.DEFAULT,
        ): DragRefit? = tried {
            val name = faces.singleOrNull() ?: return@tried null
            val seed = from.facesCalled(name).singleOrNull() ?: return@tried null
            val wall = made.facesCalled(name).singleOrNull() ?: return@tried null
            if (wall.surface !is BSplineSurface || seed.loops.size != 1 || wall.loops.size != 1) return@tried null
            val held = seed.edges.toSet()
            val local = wall.edges.filterNot { it in held }.flatMapTo(LinkedHashSet(), made::facesOn)
            if (wall !in local) return@tried null
            if (local.any { made.facesCalled(it.name).size != 1 }) return@tried null
            val fit = tolerance.over(from)
            val change = DraftMove(faces, angle, neutral, fit)
            if (wall.surface != change.surfaceOf(seed) || wall.forward != change.forwardOf(seed)) return@tried null
            DraftPanels(from, seed, neutral, made, Start(angle, fit), local)
        }
    }
}
