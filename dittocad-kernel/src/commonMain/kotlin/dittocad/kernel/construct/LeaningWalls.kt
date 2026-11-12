package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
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
 * Built for leaning faces that are flat, meet the opened face along a straight edge and meet their other neighbours
 * smoothly or in edges that stand out of the body; any other is refused, and says so.
 */
internal class LeaningWalls(private val body: Body, private val thickness: Double, private val tolerance: Tolerance) {
    private val facesOf: Map<Edge, List<Face>> = facesOfEdges(body)

    /**
     * A leaning [face] beside an opened one, the [block] that cuts the hollow back to its offset, and the block's face
     * [inner] that lies on that offset: what the hollow is left with there.
     */
    class Wall(val face: Face, val block: Body, val inner: FaceName)

    /** The cosine between [face]'s normal and each neighbour's, at the ends and the middle of each edge they share. */
    private fun leans(face: Face): List<Pair<Face, Double>> = face.edges.flatMap { edge ->
        val others = facesOf.getValue(edge).filter { it !== face }
        listOf(edge.startVertex.position, edge.midpoint, edge.endVertex.position).flatMap { at ->
            others.map { it to (it.normalAt(at) dot face.normalAt(at)) }
        }
    }

    /** Whether a face beside [face] runs smoothly into it somewhere, as a fillet round it does. */
    fun smooth(face: Face): Boolean = leans(face).any { it.second >= 1.0 - SMOOTH_NORMALS }

    /** The faces beside [face] that lean towards it or away from it: neither square to it nor smooth into it. */
    fun leaning(face: Face): List<Face> =
        leans(face).filter { abs(it.second) > SMOOTH_NORMALS && it.second < 1.0 - SMOOTH_NORMALS }.map { it.first }.distinct()

    /** The walls to keep beside [opened], named after [name]: one for each face that leans beside it. */
    fun beside(opened: Face, name: (FaceName) -> String): List<Wall> = leaning(opened).map { wall ->
        val shared = opened.edges.filter { wall in facesOf.getValue(it) }
        val edge = shared.singleOrNull()?.takeIf { wall.surface is Plane && it.curve is Line }
            ?: refuse(opened, wall, "is not flat along one straight edge")
        val out = wall.normalAt(edge.midpoint)
        val along = (edge.endVertex.position - edge.startVertex.position).normalized()
        val across = out cross along
        val middle = wall.loops.flatMap { loop -> loop.coedges.map { it.startVertex.position } }.let { corners ->
            corners.fold(Vec3.ZERO) { sum, corner -> sum + corner } / corners.size.toDouble()
        }
        // Past the edge shared with the opened face the block reaches to where the moved plane meets that face; past the
        // others to where it meets their offsets.
        val others = wall.edges.filter { it !== edge }.flatMap { other ->
            facesOf.getValue(other).filter { it !== wall }.map { other to it }
        }
        // A face that runs smoothly on from the leaning one, as a chamfer's cone round a corner, ends the wall where it
        // begins; one that turns back into the body would have the block cut what is not under the leaning face.
        others.firstOrNull { (other, beyond) ->
            val normal = beyond.normalAt(other.midpoint)
            (out dot normal) < 1.0 - SMOOTH_NORMALS && ((middle - other.midpoint) dot normal) >= 0.0
        }?.let { refuse(opened, wall, "meets ${it.second.name} in an edge that does not stand out of the body") }
        val cosine = out dot opened.normalAt(edge.midpoint)
        val sine = (out cross opened.normalAt(edge.midpoint)).length
        val towards = thickness * (1.0 + maxOf(0.0, cosine / sine))
        val spread = others.maxOfOrNull { (other, beyond) -> halfTangent(out dot beyond.normalAt(other.midpoint)) } ?: 0.0
        val away = thickness * (1.0 + spread)
        val corners = wall.loops.flatMap { loop -> loop.coedges.map { it.startVertex.position - edge.midpoint } }
        val up = if (((edge.midpoint - middle) dot across) > 0.0) 1.0 else -1.0
        val lengths = corners.map { it dot along }
        val widths = corners.map { it dot across } + listOf(up * towards)
        val low = widths.min() - if (up > 0.0) away else 0.0
        val high = widths.max() + if (up > 0.0) 0.0 else away
        val origin = edge.midpoint - out * thickness + along * lengths.min() + across * low
        val size = Vec3(lengths.max() - lengths.min(), high - low, 2 * thickness)
        val named = name(wall.name)
        when (val block = Solids.box(size, named, Frame(origin, along, across), tolerance)) {
            is Outcome.Done -> Wall(wall, block.value, FaceName("$named.$INNER"))
            is Outcome.Failed -> refuse(opened, wall, "is too small to keep a wall under")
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
