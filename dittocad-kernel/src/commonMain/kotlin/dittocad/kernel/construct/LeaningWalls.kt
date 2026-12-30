package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * What keeps a shell's walls at their [thickness] under the flat faces that lean beside a flat face opened straight.
 *
 * Where a face runs smoothly into the opened one, as a fillet along its edge, every face moves in and the hollow is
 * carried up to the opened face by its own outline, straight ([Shells.shell]). Beside a face that leans, a chamfer
 * along another edge, that takes too much: the wall under the leaning face must stay as thick as the rest, measured
 * square to it, up to the opened face. So the hollow and its way out are each cut back to the leaning face's own
 * offset: what of them lies between that face and its plane moved in is taken off them, by a block standing on the
 * moved plane, reaching past the leaning face's outline as far as the offsets of the faces round it can.
 *
 * Leaning faces that are flat, meet the opened face along a straight edge and meet their other neighbours smoothly or
 * in edges that stand out of the body each get such a block; any other is refused, and says so. Where any leaning face
 * is not flat or meets the opened face otherwise, as an eased chamfer's band, the way out instead stays within the body
 * moved in round them all and out through the opened face ([curved]).
 */
internal class LeaningWalls(private val body: Body, private val thickness: Double, private val tolerance: Tolerance) {
    /**
     * A leaning [face] beside an opened one, the [block] that cuts the hollow back to its offset, and the block's face
     * [inner] that lies on that offset: what the hollow is left with there. A block that [bounds] the way out is what
     * it must stay within instead, and leaves the hollow as it is.
     */
    class Wall(val face: Face, val block: Body, val inner: FaceName, val bounds: Boolean = false)

    private fun smoothAt(a: Face, b: Face, at: Vec3): Boolean = (b.normalAt(at) dot a.normalAt(at)) >= 1.0 - SMOOTH_NORMALS

    private fun leaningAt(a: Face, b: Face, at: Vec3): Boolean {
        val cosine = b.normalAt(at) dot a.normalAt(at)
        return abs(cosine) > SMOOTH_NORMALS && cosine < 1.0 - SMOOTH_NORMALS
    }

    private fun isSmoothAlong(face: Face, other: Face, edge: Edge): Boolean = smoothAt(face, other, edge.startVertex.position) ||
        smoothAt(face, other, edge.midpoint) ||
        smoothAt(face, other, edge.endVertex.position)

    private fun isLeaningAlong(face: Face, other: Face, edge: Edge): Boolean = leaningAt(face, other, edge.startVertex.position) ||
        leaningAt(face, other, edge.midpoint) ||
        leaningAt(face, other, edge.endVertex.position)

    /** Whether a face beside [face] runs smoothly into it somewhere, as a fillet round it does. */
    fun smooth(face: Face): Boolean = face.edges.any { edge ->
        body.facesOn(edge).any { other -> other !== face && isSmoothAlong(face, other, edge) }
    }

    /** The faces beside [face] that lean towards it or away from it: neither square to it nor smooth into it. */
    fun leaning(face: Face): List<Face> {
        val found = LinkedHashSet<Face>()
        for (edge in face.edges) {
            for (other in body.facesOn(edge)) {
                if (other !== face && other !in found && isLeaningAlong(face, other, edge)) found.add(other)
            }
        }
        return found.toList()
    }

    /**
     * The walls to keep beside [opened], named after [name]: one for each face that leans beside it, where each is flat
     * along a straight edge, else one for them all ([curved]), its faces named as the hollow's behind them are, by [behind].
     */
    fun beside(opened: Face, name: (FaceName) -> String, behind: (FaceName) -> FaceName): List<Wall> {
        val openedEdges = opened.edges
        val (flat, others) = leaning(opened).partition { wall ->
            val shared = openedEdges.filter { wall in body.facesOn(it) }
            wall.surface is Plane && shared.singleOrNull()?.curve is Line
        }
        // A flat one running smoothly on into one that is not, as an eased chamfer's middle into its ends, keeps its wall
        // with it: the block under the flat one alone would meet the other's surface where they touch.
        return if (others.isEmpty()) flat.map { flatWall(opened, it, name) } else listOf(curved(opened, others.first(), behind))
    }

    private fun flatWall(opened: Face, wall: Face, name: (FaceName) -> String): Wall {
        val edge = opened.edges.single { wall in body.facesOn(it) }
        val out = wall.normalAtMiddleOf(edge)
        val along = (edge.endVertex.position - edge.startVertex.position).normalized()
        val across = out cross along
        val cornerPositions = wall.loops.flatMap { loop -> loop.coedges.map { it.startVertex.position } }
        val middle = cornerPositions.fold(Vec3.ZERO) { sum, corner -> sum + corner } / cornerPositions.size.toDouble()
        // Past the edge shared with the opened face the block reaches to where the moved plane meets that face; past the
        // others to where it meets their offsets.
        val others = wall.edges.filter { it !== edge }.flatMap { other ->
            body.facesOn(other).filter { it !== wall }.map { other to it }
        }
        // A face that runs smoothly on from the leaning one, as a chamfer's cone round a corner, ends the wall where it
        // begins; one that turns back into the body would have the block cut what is not under the leaning face.
        others.firstOrNull { (other, beyond) ->
            val normal = beyond.normalAtMiddleOf(other)
            (out dot normal) < 1.0 - SMOOTH_NORMALS && ((middle - other.midpoint) dot normal) >= 0.0
        }?.let { refuse(opened, wall, "meets ${it.second.name} in an edge that does not stand out of the body") }
        val openedNormal = opened.normalAtMiddleOf(edge)
        val cosine = out dot openedNormal
        val sine = (out cross openedNormal).length
        val towards = thickness * (1.0 + maxOf(0.0, cosine / sine))
        val spread = others.maxOfOrNull { (other, beyond) -> halfTangent(out dot beyond.normalAtMiddleOf(other)) } ?: 0.0
        val away = thickness * (1.0 + spread)
        val up = if (((edge.midpoint - middle) dot across) > 0.0) 1.0 else -1.0
        val bounds = projectCorners(cornerPositions, Frame(edge.midpoint, along, across), up * towards)
        val low = bounds.minWid - if (up > 0.0) away else 0.0
        val high = bounds.maxWid + if (up > 0.0) 0.0 else away
        val origin = edge.midpoint - out * thickness + along * bounds.minLen + across * low
        val size = Vec3(bounds.maxLen - bounds.minLen, high - low, 2 * thickness)
        val named = name(wall.name)
        return when (val block = Solids.box(size, named, Frame(origin, along, across), tolerance)) {
            is Outcome.Done -> Wall(wall, block.value, FaceName("$named.$INNER"))
            is Outcome.Failed -> refuse(opened, wall, "is too small to keep a wall under")
        }
    }

    private class ProjectedBounds(val minLen: Double, val maxLen: Double, val minWid: Double, val maxWid: Double)

    private fun projectCorners(corners: List<Vec3>, frame: Frame, initialWidth: Double): ProjectedBounds {
        var minLen = Double.POSITIVE_INFINITY
        var maxLen = Double.NEGATIVE_INFINITY
        var minWid = initialWidth
        var maxWid = initialWidth
        for (pos in corners) {
            val rel = pos - frame.origin
            val len = rel dot frame.x
            val wid = rel dot frame.y
            if (len < minLen) minLen = len
            if (len > maxLen) maxLen = len
            if (wid < minWid) minWid = wid
            if (wid > maxWid) maxWid = wid
        }
        return ProjectedBounds(minLen, maxLen, minWid, maxWid)
    }

    /**
     * What the way out through [opened] must stay within beside a leaning [wall] that is not flat or meets the opened face
     * along no one straight edge, as an eased chamfer's band: the body with every face moved in by the thickness, as the
     * hollow's are, but for the opened face and those it runs smoothly on into, which move out by it. Within it the way
     * out keeps clear of every leaning face's offset, the wall under each as thick as the rest, and reaches past the
     * opened face; the hollow lies within it already.
     */
    private fun curved(opened: Face, wall: Face, behind: (FaceName) -> FaceName): Wall {
        val visited = LinkedHashSet<Face>()
        val queue = ArrayDeque<Face>()
        visited.add(opened)
        queue.addLast(opened)
        while (queue.isNotEmpty()) enqueueSmoothNeighbours(queue.removeFirst(), visited, queue)
        val out = visited.mapTo(LinkedHashSet(visited.size)) { it.name }
        // By name: the faces a move passes through are made anew at each change in how they meet, as a corner splits.
        val move = OffsetMove({ if (it.name in out) thickness else -thickness }, tolerance, true)
        val within = outcomeOf { Resurfacing(body, move, tolerance, behind).result() }
        return when (within) {
            is Outcome.Done -> Wall(wall, within.value, behind(wall.name), bounds = true)
            is Outcome.Failed -> refuse(opened, wall, "the body moved in round it and out through the opened face is not built")
        }
    }

    private fun enqueueSmoothNeighbours(face: Face, visited: MutableSet<Face>, queue: ArrayDeque<Face>) {
        for (edge in face.edges) {
            for (other in body.facesOn(edge)) {
                if (other !== face && other !in visited && isSmoothAlong(face, other, edge)) {
                    visited.add(other)
                    queue.addLast(other)
                }
            }
        }
    }

    /** The tangent of half the angle whose cosine is [cosine]: how far, in thicknesses, two offsets meet past an edge. */
    private fun halfTangent(cosine: Double): Double = sqrt(maxOf(0.0, 1.0 - cosine * cosine)) / (1.0 + cosine)

    private fun refuse(opened: Face, wall: Face, why: String): Nothing = fail(
        FailureKind.UNSUPPORTED_GEOMETRY,
        "a shell opened through ${opened.name}, which one face beside it runs smoothly into, cannot yet keep its wall " +
            "under ${wall.name}, which leans beside it and $why",
        listOf(wall.bounds.center),
        listOf(opened.name, wall.name),
        "open the shell through another face",
    )

    companion object {
        /** A block's face on the leaning face's offset: the box's bottom. */
        const val INNER = "bottom"
    }
}
