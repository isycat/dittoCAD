package dittocad.kernel.blend

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.edgesMeeting
import dittocad.kernel.topology.heldOn
import dittocad.kernel.topology.over
import dittocad.kernel.topology.withLoops

/**
 * A fillet of a run of [edges] of [body] whose last edge ends where a face beside it narrows to nothing ([tipOf]), as a ledge
 * between a wall and a slot that comes to touch it. As far as that face is wide enough the run is filleted as any other,
 * up to a flat end across it; from there on the ball rolls over the face's rim ([OverRims]), and its one face, with the
 * strip beside it, takes the place of that flat end, down to nothing at the tip.
 */
internal class TipEnd(
    private val body: Body,
    private val edges: List<Edge>,
    private val radius: Double,
    private val name: String,
    private val asked: Tolerance,
) {
    private val tolerance = asked.over(body)

    private val ends = edges.runEnds()

    /**
     * The fillet; null where the run ends at no tip or at two, or where the solid made is not sound or still shows some of the
     * cutter.
     */
    fun made(): Body? = outcomeOf { rolled()?.let { (overs, roll) -> closed(overs, roll) } }.orNull()
        ?.takeIf { !it.keepsCutter(body, name) && BodyCheck.wholeSince(it, listOf(body), asked.heldOn(body)) }

    private val tip: Vertex? = ends.entries.singleOrNull { (end, edge) ->
        body.edgesEnding(end).any { rim -> rim !== edge && besideOne(rim, edge) && tipOf(edge, rim, end, radius, tolerance) }
    }?.key

    private fun besideOne(rim: Edge, edge: Edge): Boolean = body.facesOn(rim).any { it in body.facesOn(edge) }

    /** The ball rolled over the rim that comes to the tip, and over no other. */
    private fun rolled(): Pair<OverRims, OverRoll>? {
        val at = tip ?: return null
        val overs = OverRims.of(body, listOf(ends.getValue(at)), radius, name, tolerance, tip = at)
        val roll = overs?.rolls?.values?.singleOrNull()?.takeIf { it.tip === at }
        return roll?.let { overs to it }
    }

    private fun closed(overs: OverRims, roll: OverRoll): Body? {
        val tip = tip ?: return null
        val last = ends.getValue(tip)
        val split = checkNotNull(roll.edge.otherVertex(tip))
        val rest = edges.filter { it !== last } + (overs.edges - roll.edge)
        val flat = CarriedCut.of(overs.body, rest, Section.Round(radius), name, asked, steps = setOf(split)) ?: return null
        val left = MadeUpEnds(overs.body, rest, radius, name, asked).off(flat, keep = setOf(split))
        val on = RunEnds(overs.body, rest.runEnds() - split, radius, name, asked).goneOn(left)
        return Strip(on, overs, roll, split, tip).closed()
    }

    /** What [on], filleted up to a flat end at [split], still has between there and the [tip], under where [roll]'s ball goes. */
    private inner class Strip(
        private val on: Body,
        private val overs: OverRims,
        private val roll: OverRoll,
        private val split: Vertex,
        private val tip: Vertex,
    ) {
        private val onRim = overs.jointAt(split)?.contacts?.get(roll.edge to roll.wall)
        private val foot = along(roll.edge, split)
        private val rim = onRim?.let { along(roll.rim, it) }
        private val end = foot?.let { edge -> listOf(edge.startVertex, edge.endVertex).minBy { it.position.distanceTo(split.position) } }
        private val wall = rim?.let { edge -> foot?.let(on::facesOn)?.singleOrNull { it in on.facesOn(edge) } }
        private val floor = foot?.let(on::facesOn)?.singleOrNull { it !== wall }

        /** The flat end's face. */
        private val cap = end?.let { on.facesAt[it] }.orEmpty().singleOrNull { it !== wall && it !== floor }
        private val under = cap?.edges?.singleOrNull { floor in on.facesOn(it) }
        private val across = cap?.edges?.singleOrNull { wall in on.facesOn(it) }
        private val arc = cap?.edges?.singleOrNull { it !== under && it !== across }

        /** The edge of [on] that runs as [edge] does, from the tip to [to]. */
        private fun along(edge: Edge, to: Vertex): Edge? =
            on.edgesMeeting(Aabb(tip.position, tip.position), tolerance.linear).singleOrNull { one ->
                TipEndWork.edgesChecked++
                val ends = listOf(one.startVertex, one.endVertex)
                listOf(tip, to).all { at -> ends.any { near(it.position, at.position) } } && near(one.midpoint, edge.midpoint)
            }

        private fun near(p: Vec3, q: Vec3): Boolean = p.distanceTo(q) <= tolerance.linear

        /** [on] with the ball's face in place of the flat end's and the strip's. */
        fun closed(): Body? {
            // The strip's two sides and the flat end's three, and the faces beside them.
            if (listOf(foot, rim, under, across, arc, wall, floor, cap).any { it == null }) return null
            val faces = listOfNotNull(wall, floor, cap)
            val (from, to) = checkNotNull(under?.otherVertex(checkNotNull(end))) to checkNotNull(foot?.otherVertex(checkNotNull(end)))
            val contact = along(roll.floorContact, from, to, roll.edge.midpoint)
            val name = FaceName(listOf(roll.first.name.value, roll.second.name.value).sorted().joinToString("|", "$name[", "]#1"))
            val surface = overs.surfaceOf(roll)
            val loop = closedLoop(listOfNotNull(arc, contact, rim), surface, false)
            val left = mapOf(
                faces[0] to without(faces[0], setOf(foot, across, rim), emptyList()),
                faces[1] to without(faces[1], setOf(foot, under), listOf(contact)),
                faces[2] to emptyList(),
            )
            return carriedBody(on, left, listOf(Face(surface, false, listOf(loop), name)))
        }
    }

    /**
     * [face] with the edges [gone], which follow each other in one of its loops, given up for [instead]: none where they went round
     * the whole of it, as round a strip the fillet parts from the rest.
     */
    private fun without(face: Face, gone: Set<Edge?>, instead: List<Edge>): List<Face> {
        val loops = face.loops.mapNotNull { loop ->
            val (off, kept) = loop.coedges.map { it.edge }.partition(gone::contains)
            if (off.isEmpty()) loop else (kept + instead).takeIf { it.isNotEmpty() }?.let { closedLoop(it, face.surface, face.forward) }
        }
        return if (loops.isEmpty()) emptyList() else listOf(face.withLoops(loops))
    }
}

internal object TipEndWork {
    var edgesChecked = 0

    fun reset() {
        edgesChecked = 0
    }
}
