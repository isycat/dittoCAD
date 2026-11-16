package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.gradient
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.test.assertEquals

/** One of [rim]'s two halves, from [from] round to [to], and the other half back. */
private fun halves(rim: Edge, from: Vertex, to: Vertex): Pair<Edge, Edge> {
    val start = rim.curve.parameter(from.position)
    val period = rim.end - rim.start
    val middle = rim.curve.parameter(to.position).let { if (it <= start) it + period else it }
    return Edge(rim.curve, start, middle, from, to) to Edge(rim.curve, middle, start + period, to, from)
}

/**
 * [body] with its cylinder face [name], which two whole rims bound, in two halves named `name.a` and `name.b`:
 * each rim in two pieces, a straight seam up the wall from the lower rim's start and from the point across from it.
 * With [apart] the second half lies on a copy of the cylinder placed from further up its axis; with [ownNames] each
 * half answers to its own name alone, as a file's faces do, and not to the face it was cut from.
 */
fun halvedWall(body: Body, name: FaceName, apart: Boolean = false, ownNames: Boolean = false): Body {
    val wall = body.faces.single { it.name == name }
    val cylinder = wall.surface as Cylinder
    val axis = cylinder.frame
    val (low, high) = wall.loops.map { it.coedges.single().edge }.sortedBy { it.midpoint dot axis.z }
    val start = low.startVertex.position
    val opposite = axis.origin * 2.0 - start + axis.z * (((start - axis.origin) dot axis.z) * 2)
    val foot = listOf(low.startVertex, Vertex(low.curve.point(low.curve.parameter(opposite))))
    // Each seam runs up the wall to where it meets the face across the upper rim.
    val top = body.faces.single { it !== wall && high in it.edges }.surface
    val head = foot.map { from ->
        val up = (0 until 20).fold(0.0) { s, _ ->
            val at = from.position + axis.z * s
            s - top.signedDistance(at) / (top.gradient(at) dot axis.z)
        }
        Vertex(from.position + axis.z * up)
    }
    val arcs = mapOf(low to halves(low, foot[0], foot[1]), high to halves(high, head[0], head[1]))
    val seams = foot.zip(head).map { (from, to) ->
        val rise = to.position - from.position
        Edge(Line(from.position, rise.normalized()), 0.0, rise.length, from, to)
    }
    // Each rim's one coedge becomes its two arcs, in the order the coedge runs them.
    val split = { coedge: Coedge ->
        arcs[coedge.edge]?.let { (first, second) ->
            (if (coedge.forward) listOf(first, second) else listOf(second, first)).map { Coedge(it, coedge.forward) }
        } ?: listOf(coedge)
    }
    val around = wall.loops.flatMap { it.coedges }.flatMap(split)
    // A half is an arc of one rim, the seam at its end, the arc of the other rim that starts there, and the seam back.
    val across = (foot.zip(head) + head.zip(foot)).toMap()
    val seamFrom = { from: Vertex ->
        seams.single { it.startVertex === from || it.endVertex === from }.let {
            Coedge(
                it,
                it.startVertex === from,
            )
        }
    }
    val half = { first: Coedge ->
        val second = around.single { it.startVertex === across.getValue(first.endVertex) }
        Loop(listOf(first, seamFrom(first.endVertex), second, seamFrom(second.endVertex)))
    }
    val firsts = around.filter { it.edge in arcs.getValue(low).toList() }
    val pieces = firsts.zip(listOf("a", "b")).map { (first, tag) ->
        // A file may write each half on a cylinder of its own, the same surface placed from another point on its axis.
        val surface = if (apart && tag == "b") cylinder.copy(frame = axis.copy(origin = axis.origin + axis.z * APART_BY)) else cylinder
        FaceName("${name.value}.$tag").let { own ->
            Face(surface, wall.forward, listOf(half(first)), own, setOf(if (ownNames) own else name))
        }
    }
    val others = body.faces.filter { it !== wall }.map { face ->
        Face(face.surface, face.forward, face.loops.map { loop -> Loop(loop.coedges.flatMap(split)) }, face.name, face.origins)
    }
    return Body(others + pieces).also { assertEquals(emptyList(), BodyCheck.findings(it), "the halved solid is sound") }
}

/** How far up its axis the second half's cylinder is placed from, where the halves lie [apart]. */
private const val APART_BY = 25.0
